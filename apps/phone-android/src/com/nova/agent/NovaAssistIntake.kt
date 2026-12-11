package com.nova.agent

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * ASSIST FACE (owner order 2026-11-21 20:37 EST): the door an
 * assistant call walks through. NovaVoiceSessionService hands
 * the framework's assist payload here; this door reads it
 * (NovaAssistRead), and delivers it into her chat through the
 * ONE unified send path — NovaChat.sendUser, the same funnel
 * share-in text takes (vc117), so intake, the doors and the
 * sorter apply to an assistant call exactly as they apply to
 * anything he sends. No side channel, no private brain call.
 *
 * The honesty rules of the door:
 *  - what she keeps is what she SHOWS: a readable screen lands
 *    as one visible send whose body carries the whole read
 *    (and whose screenshot, when the system handed one over
 *    and it fits her own attachment cap, rides as the send's
 *    image attachment);
 *  - a screen she could not read starts NO turn: one plain
 *    note (NovaAssistRead.composeEmptyNote) is posted and
 *    nothing else is kept;
 *  - this door writes NOTHING to her store itself. When her
 *    signed-in face does not exist yet (cold process, account
 *    gate), the payload waits in a transient postbox file in
 *    her own files dir and is delivered — shown — by
 *    NovaMainActivity the moment the face exists; the postbox
 *    is deleted on delivery;
 *  - an identical payload arriving twice inside five seconds
 *    (a platform that fires both assist callbacks) is dropped
 *    once, and the drop is journalled.
 */
object NovaAssistIntake {

    /** Raw walker budget: the pure reader bounds what is KEPT
     *  (NovaAssistRead.MAX_NODES); this bounds what is WALKED,
     *  so a pathological tree cannot make the door itself
     *  chew memory before the reader's caps apply. */
    private const val WALK_BUDGET: Int = 2_000

    private const val DEDUPE_WINDOW_MS: Long = 5_000

    private const val POSTBOX_JSON: String = "nova-assist-postbox.json"
    private const val POSTBOX_SHOT: String = "nova-assist-postbox.jpg"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var lastKey: String = ""
    @Volatile private var lastAtMs: Long = 0L

    /** One assembled payload, ready to deliver or to hold. */
    private class Payload(
        val appPackage: String,
        val appLabel: String,
        val screenText: String,
        val readable: Boolean,
        val reason: NovaAssistRead.EmptyReason?,
        val screenshotJpeg: ByteArray?,
        val screenshotDropped: Boolean
    )

    // ---------- the session's hand-off ----------

    /**
     * Accept one invocation's payload from the session
     * service. Called on the session's thread; the reading and
     * the screenshot compression run on a worker, and the
     * delivery itself is posted to the main thread (the send
     * funnel's home). Never throws: a door that fails takes
     * the FAILED road or drops the call, it never traps the
     * owner's gesture.
     */
    fun accept(
        ctx: Context,
        structure: AssistStructure?,
        content: AssistContent?,
        screenshot: Bitmap?,
        showFlags: Int,
        disabledMask: Int,
        structureFailed: Boolean
    ) {
        val appCtx = ctx.applicationContext ?: ctx
        Thread {
            try {
                val payload = assemble(appCtx, structure, content, screenshot, disabledMask, structureFailed)
                deliverOrHold(appCtx, payload)
            } catch (e: Exception) {
                try {
                    NovaJournal.logAction("Assistant call intake failed: ${e.message}", "failed")
                } catch (ignored: Exception) {
                }
            }
        }.start()
    }

    private fun assemble(
        ctx: Context,
        structure: AssistStructure?,
        content: AssistContent?,
        screenshot: Bitmap?,
        disabledMask: Int,
        structureFailed: Boolean
    ): Payload {
        val component = try {
            structure?.activityComponent
        } catch (e: Exception) {
            null
        }
        val pkg = component?.packageName ?: ""
        val label = if (pkg.isNotEmpty()) appLabel(ctx, pkg) else ""

        val root = structure?.let { walkStructure(it) }
        val extras = ArrayList<String>()
        try {
            val clip = content?.clipData
            if (clip != null && clip.itemCount > 0) {
                val t = clip.getItemAt(0)?.coerceToText(ctx)?.toString()
                if (!t.isNullOrBlank()) extras.add(t)
            }
            val web = content?.webUri
            if (web != null) extras.add("Link: $web")
        } catch (e: Exception) {
            // Extras are a bonus road; their failure never sinks
            // the structure's own read.
        }

        val reading = NovaAssistRead.read(root, pkg, extras)

        var shotJpeg: ByteArray? = null
        var shotDropped = false
        if (screenshot != null) {
            shotJpeg = compressShot(screenshot)
            if (shotJpeg != null) {
                val b64Len = (shotJpeg.size + 2) / 3 * 4
                if (b64Len > NovaAttach.MAX_IMAGE_BASE64) {
                    shotJpeg = null
                    shotDropped = true
                }
            }
        }

        val reason = if (reading.readable) {
            null
        } else if (structureFailed) {
            NovaAssistRead.EmptyReason.FAILED
        } else if (disabledMask and android.service.voice.VoiceInteractionSession.SHOW_WITH_ASSIST != 0) {
            NovaAssistRead.EmptyReason.SWITCH_OFF
        } else {
            NovaAssistRead.EmptyReason.GAVE_NOTHING
        }

        return Payload(pkg, label, reading.text, reading.readable, reason, shotJpeg, shotDropped)
    }

    private fun appLabel(ctx: Context, pkg: String): String {
        return try {
            val pm = ctx.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
        } catch (e: Exception) {
            pkg
        }
    }

    /** Walk the framework structure into the pure Node model,
     *  under the raw budget. Windows in order, each window's
     *  root in order. */
    private fun walkStructure(structure: AssistStructure): NovaAssistRead.Node? {
        var budget = WALK_BUDGET
        fun walk(vn: AssistStructure.ViewNode): NovaAssistRead.Node {
            budget--
            val kids = ArrayList<NovaAssistRead.Node>()
            if (budget > 0) {
                val n = try {
                    vn.childCount
                } catch (e: Exception) {
                    0
                }
                for (i in 0 until n) {
                    if (budget <= 0) break
                    val child = try {
                        vn.getChildAt(i)
                    } catch (e: Exception) {
                        null
                    } ?: continue
                    kids.add(walk(child))
                }
            }
            return NovaAssistRead.Node(
                try {
                    vn.text?.toString()
                } catch (e: Exception) {
                    null
                },
                try {
                    vn.contentDescription?.toString()
                } catch (e: Exception) {
                    null
                },
                kids
            )
        }
        val roots = ArrayList<NovaAssistRead.Node>()
        try {
            for (w in 0 until structure.windowNodeCount) {
                val rootVn = try {
                    structure.getWindowNodeAt(w)?.rootViewNode
                } catch (e: Exception) {
                    null
                } ?: continue
                roots.add(walk(rootVn))
                if (budget <= 0) break
            }
        } catch (e: Exception) {
            // A structure that breaks mid-walk keeps whatever
            // windows were already read.
        }
        return if (roots.isEmpty()) null else NovaAssistRead.Node(null, null, roots)
    }

    private fun compressShot(bmp: Bitmap): ByteArray? {
        return try {
            val scaled = if (bmp.width > 1080) {
                val h = (bmp.height.toLong() * 1080 / bmp.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bmp, 1080, h, true)
            } else {
                bmp
            }
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            baos.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    // ---------- delivery ----------

    private fun deliverOrHold(ctx: Context, payload: Payload) {
        val key = payload.appPackage + "|" + digest(payload.screenText) + "|" + (payload.screenshotJpeg != null)
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastAtMs < DEDUPE_WINDOW_MS) {
            try {
                NovaJournal.logAction("Assistant call dropped as a duplicate of the one just delivered", "done")
            } catch (ignored: Exception) {
            }
            return
        }
        lastKey = key
        lastAtMs = now

        val ready = try {
            NovaAccounts.gate() == NovaLoginLogic.Gate.UNLOCKED && NovaMainActivity.current != null
        } catch (e: Exception) {
            false
        }
        if (ready) {
            mainHandler.post { deliver(payload) }
        } else {
            holdForFace(ctx, payload)
        }
    }

    /** Deliver one payload into the chat. Main thread. The
     *  readable road is ONE send through the unified funnel;
     *  the empty roads are ONE note and no turn. */
    private fun deliver(payload: Payload) {
        try {
            if (payload.readable) {
                val body = NovaAssistRead.composeSendText(payload.appLabel, readingOf(payload), payload.screenshotDropped)
                val shot = payload.screenshotJpeg
                if (shot != null) {
                    val att = JSONObject()
                        .put("name", NovaAssistRead.screenshotName(payload.appLabel))
                        .put("mime", "image/jpeg")
                        .put("base64", Base64.encodeToString(shot, Base64.NO_WRAP))
                    NovaChat.sendUser(body, att)
                } else {
                    NovaChat.sendUser(body)
                }
            } else {
                NovaChat.surfaceNote(
                    NovaAssistRead.composeEmptyNote(
                        payload.reason ?: NovaAssistRead.EmptyReason.GAVE_NOTHING,
                        payload.appLabel
                    )
                )
            }
        } catch (e: Exception) {
            try {
                NovaJournal.logAction("Assistant call delivery failed: ${e.message}", "failed")
            } catch (ignored: Exception) {
            }
        }
    }

    private fun readingOf(payload: Payload): NovaAssistRead.Reading =
        NovaAssistRead.Reading(
            payload.appPackage,
            if (payload.screenText.isEmpty()) emptyList() else payload.screenText.split("\n"),
            payload.screenText,
            payload.readable
        )

    // ---------- the postbox (face not ready) ----------

    private fun holdForFace(ctx: Context, payload: Payload) {
        try {
            val dir = ctx.filesDir ?: return
            val shot = payload.screenshotJpeg
            if (shot != null) {
                File(dir, POSTBOX_SHOT).writeBytes(shot)
            }
            val json = JSONObject()
                .put("appPackage", payload.appPackage)
                .put("appLabel", payload.appLabel)
                .put("screenText", payload.screenText)
                .put("readable", payload.readable)
                .put("reason", payload.reason?.name ?: "")
                .put("screenshotDropped", payload.screenshotDropped)
                .put("hasShot", shot != null)
            File(dir, POSTBOX_JSON).writeText(json.toString())
            try {
                NovaJournal.logAction("Assistant call held for her face (no signed-in face yet)", "done")
            } catch (ignored: Exception) {
            }
        } catch (e: Exception) {
            // A payload that cannot even be held is dropped,
            // never silently half-kept.
        }
    }

    /** True when a held payload waits for the face. */
    fun hasPending(ctx: Context): Boolean {
        return try {
            val dir = ctx.filesDir ?: return false
            File(dir, POSTBOX_JSON).exists()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Deliver a held payload now that the signed-in face
     * exists (NovaMainActivity's buildFace + onNewIntent
     * doors, in the vc117 mould). The postbox is deleted
     * BEFORE delivery, so a payload lands exactly once.
     * Returns true when a payload was delivered.
     */
    fun deliverPending(ctx: Context): Boolean {
        val dir = try {
            ctx.filesDir
        } catch (e: Exception) {
            null
        } ?: return false
        val jsonFile = File(dir, POSTBOX_JSON)
        if (!jsonFile.exists()) return false
        val payload = try {
            val json = JSONObject(jsonFile.readText())
            val shotFile = File(dir, POSTBOX_SHOT)
            val shot = if (json.optBoolean("hasShot", false) && shotFile.exists()) {
                shotFile.readBytes()
            } else {
                null
            }
            Payload(
                json.optString("appPackage", ""),
                json.optString("appLabel", ""),
                json.optString("screenText", ""),
                json.optBoolean("readable", false),
                try {
                    NovaAssistRead.EmptyReason.valueOf(json.optString("reason", ""))
                } catch (e: Exception) {
                    null
                },
                shot,
                json.optBoolean("screenshotDropped", false)
            )
        } catch (e: Exception) {
            null
        }
        try {
            jsonFile.delete()
        } catch (ignored: Exception) {
        }
        try {
            File(dir, POSTBOX_SHOT).delete()
        } catch (ignored: Exception) {
        }
        if (payload == null) return false
        deliver(payload)
        return true
    }

    private fun digest(text: String): String {
        return try {
            val d = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            d.joinToString("") { "%02x".format(it) }.take(16)
        } catch (e: Exception) {
            text.length.toString()
        }
    }
}
