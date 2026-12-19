package com.nova.agent

import android.content.Context
import android.os.Build

/**
 * NovaSupportMail — THE SUPPORT EMAIL (build 94, owner
 * orders 2026-11-28 06:28–06:31 EST): Help & support works
 * like the Muse road — the user describes what's wrong
 * and it reaches Airon BY EMAIL, at his address, with her
 * build and the device written under the words. TWO doors
 * send the SAME email through this one seam:
 *  - the Help & support page's describe box + Send, and
 *  - the chat road: tell Nova in chat what's wrong and ask
 *    her to email Airon — she sends it herself.
 *
 * THE ROAD: her standing mail machinery was REMOVED
 * (owner order) — no mailbox is connected on this phone, so
 * every send refuses honestly at this seam and the result
 * text names it plainly, never covered over.
 *
 * The payload is PURE (host-fixture proven): the user's
 * words first, then the build line (versionName +
 * versionCode) and the device line (model + Android
 * release) under them. Nothing else rides: no chat
 * content, no keys, no account facts.
 */
object NovaSupportMail {

    /** His address — Nova's public publisher contact, the
     *  one the Help & support preview showed and he
     *  approved (2026-11-28 06:29 EST). */
    const val SUPPORT_ADDRESS: String = "thompsonairon10@gmail.com"

    /** The subject: the build names itself, so his inbox
     *  sorts reports by the build they came from. */
    fun supportSubject(versionName: String): String =
        "Nova support — " + (if (versionName.isEmpty()) "build unread" else "v$versionName")

    /**
     * The body, pure: the description as written, then the
     * facts under it —
     *   <description>
     *   —
     *   Build: Nova v<versionName> (<versionCode>)
     *   Device: <model> · Android <release>
     * An unread fact names itself UNREAD rather than
     * inventing a value.
     */
    fun supportBody(
        description: String,
        versionName: String,
        versionCode: Long,
        deviceModel: String,
        androidRelease: String
    ): String {
        val build = "Build: Nova " +
            (if (versionName.isEmpty()) "UNREAD" else "v$versionName") +
            (if (versionCode > 0) " ($versionCode)" else "")
        val device = "Device: " +
            (if (deviceModel.isEmpty()) "UNREAD" else deviceModel) +
            " · Android " +
            (if (androidRelease.isEmpty()) "UNREAD" else androidRelease)
        return description.trim() + "\n\n—\n" + build + "\n" + device
    }

    // ---------- the chat door's phrasing (pure) ----------

    /** The trigger phrases that mean "email Airon" — his
     *  name is the address's name; no other person's name
     *  opens this door. */
    private val TRIGGERS = listOf(
        "email airon", "tell airon", "message airon",
        "send airon", "write airon", "write to airon"
    )

    /**
     * The problem text out of a chat ask, or null when the
     * ask is not for this door. The problem is what stands
     * after the trigger ("email Airon: the speaker stacks")
     * or before it ("the speaker stacks — email Airon");
     * separators and a leading "that"/"about" are phrasing,
     * not problem. An ask with a trigger but no problem
     * returns "" — the door answers by asking what to tell
     * him, and sends nothing.
     */
    fun problemFrom(text: String): String? {
        val low = text.lowercase()
        var at = -1
        var len = 0
        for (trig in TRIGGERS) {
            val i = low.indexOf(trig)
            if (i >= 0 && (at < 0 || i < at)) {
                at = i
                len = trig.length
            }
        }
        if (at < 0) return null
        val after = text.substring(at + len)
            .trim().trimStart(':', '-', '—', ' ').trim()
            .removePrefix("that ").removePrefix("about ").trim()
        if (after.isNotEmpty()) return after
        val before = text.substring(0, at)
            .trim().trimEnd(',', '-', '—', ' ').trim()
        return before
    }

    /** The device line's model, as the phone names itself. */
    fun deviceModel(): String {
        val m = (Build.MODEL ?: "").trim()
        val maker = (Build.MANUFACTURER ?: "").trim()
        return when {
            m.isEmpty() -> ""
            maker.isEmpty() || m.startsWith(maker, ignoreCase = true) -> m
            else -> "$maker $m"
        }
    }

    /**
     * THE SEND — both doors ride this. Runs the blocking
     * mail seam on a worker thread and reports back on the
     * caller's thread through [done]: (true, "") when the
     * seam accepted the send, (false, the seam's own
     * refusal text) when it did not. Journalled either
     * way — the fact of a support send (or its failure),
     * never the description's words beyond the journal's
     * own action line.
     */
    fun sendSupport(ctx: Context, description: String, done: (Boolean, String) -> Unit) {
        val appCtx = ctx.applicationContext
        Thread {
            val (versionName, versionCode) = try {
                val info = appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
                (info.versionName ?: "") to
                    (if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong())
            } catch (e: Exception) {
                "" to 0L
            }
            val body = supportBody(
                description, versionName, versionCode,
                deviceModel(), Build.VERSION.RELEASE ?: ""
            )
            val (ok, word) = false to "Email not sent — no mail service is connected on this phone any more. Nothing was sent."
            try {
                NovaJournal.logAction(
                    if (ok) "Support email sent to Airon" else "Support email could not be sent",
                    if (ok) "done" else "failed"
                )
            } catch (e: Exception) {
            }
            // BUILD 95: a support email that didn't go out
            // records its hit on the mail road's own blocker.
            if (!ok) {
                NovaBlockerLog.programHit(
                    "mail-not-sent", "support mail", word,
                    "send the support email", "the email did not go out"
                )
            }
            done(ok, word)
        }.start()
    }
}
