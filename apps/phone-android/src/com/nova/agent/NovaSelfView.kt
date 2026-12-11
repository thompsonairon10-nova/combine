package com.nova.agent

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSelfView — the self-view tool (self-view lane, 2026-11-23;
 * owner order 2026-11-23 07:39 EST: "make that an urgent
 * build"). Her eyes existed — the accessibility screenshot and
 * the structured screen reads — but every surface aimed them
 * OUTWARD, at the active window: his app of the moment, her
 * hands' target. Asked about her own layout, she answered from
 * her carried source (what the code intends) and never from a
 * look (what the screen rendered) — the hands-misread family:
 * report from the plan, not from the live state.
 *
 * This file is the wiring that aims the eyes at HERSELF, in
 * the shipped tool shape (schema builders + a step-narrated
 * executor, mirroring NovaPhoneTools):
 *
 *  - look — her own window's live view tree, through the
 *    bridge's readOwnWindow (the service's
 *    readOwnWindowStructured: her own package's window, every
 *    visible node, rendered bounds). THE reasoning surface for
 *    any question about her face.
 *  - shot — a screenshot of her own screen (the accessibility
 *    screenshot through NovaBridgeHost.requestScreenshot),
 *    JPEG-checked by the pure core, published through
 *    NovaImage.publishPicture (Pictures/Nova) and stashed for
 *    the turn's terminal reply exactly as generate_image
 *    stashes its record — he SEES the picture in chat, and it
 *    is filed in his pictures. Her chat pipeline carries image
 *    parts on USER messages only; a tool result is text in the
 *    shipped wire shape, so the picture is for him — her own
 *    reasoning rides the tree. Stated, not papered over.
 *  - open — navigate her own face to a named screen
 *    (NovaMainActivity.current + show(), the seam NovaChat
 *    itself uses), settle, then look.
 *  - set — his chain, mechanical: open the page that owns the
 *    setting, look BEFORE, write through the SAME writer the
 *    Settings page uses, re-show the page, look AFTER, and
 *    report the control as SEEN in the looks (NovaSelfViewCore
 *    composes the seen-report). The set table is enumerated in
 *    NovaSelfViewCore.SET_SPECS — her OWN state only (the
 *    two manners — hands and self-drive, kept separate —
 *    theme, picture size, approval modes). Android's own
 *    surfaces for her package (its app-settings pages, the
 *    accessibility grant) are his taps by platform law and are
 *    NOT in the table; the executor says so if asked.
 *
 * The pure half (look parsing, control-state reads, the
 * seen-report, the tables) is NovaSelfViewCore — host-proved
 * by tests/fixtures/SelfViewFixture.kt.
 */
object NovaSelfView {

    // ---------- shared plumbing (NovaPhoneTools' shape) ----------

    private data class LegResult(val ok: Boolean, val text: String)

    private fun bridge(): NovaBridge? = try {
        NovaBridgeHost.bridge
    } catch (t: Throwable) {
        null
    }

    private fun runTool(icon: String, title: String, detail: String, tell: String, doing: String = "", leg: () -> LegResult): String {
        val step = try {
            NovaSteps.emit("tool", icon, title, detail, tell = tell, doing = doing)
        } catch (t: Throwable) {
            null
        }
        // vc238 §DEEP-PARTS (build 146): this seam's
        // [detail] is the call's own named object (the
        // screen or setting key the call names) — stamp
        // it as the step's target.
        if (detail.isNotEmpty()) {
            try { step?.target = detail } catch (t: Throwable) { }
        }
        val r = try {
            leg()
        } catch (t: Throwable) {
            LegResult(false, "Not done: the tool failed on this phone (${t.message ?: t.javaClass.simpleName}). Nothing was claimed done.")
        }
        try {
            if (r.ok) step?.done() else step?.fail(r.text.take(140))
        } catch (t: Throwable) {
            // A broken step sink never breaks the tool result.
        }
        return r.text
    }

    private fun oaEnum(vararg values: String): JSONObject = NovaToolSchema.oaEnum(*values)

    private fun gEnum(vararg values: String): JSONObject = NovaToolSchema.gEnum(*values)

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required.toList())

    private fun gTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required.toList())

    // ---------- the published shot (generate_image's pattern) ----------

    @Volatile
    private var publishedRecord: JSONObject? = null

    /** The shot this turn published, consumed once by the
     *  dispatch arm (which stashes it on the turn context as
     *  generate_image's arm does). */
    fun consumePublishedRecord(): JSONObject? {
        val r = publishedRecord
        publishedRecord = null
        return r
    }

    // ---------- schemas ----------

    const val SELF_VIEW_DESC =
        "Look at YOUR OWN face — Nova's own window, not the phone's other apps. Actions: \"look\" (the live view tree of your own current screen: every visible view, its text, and its RENDERED bounds in pixels — answer any question about your layout, your UI, what's on your screen, or how your screens look FROM THIS LOOK, never from your source or your docs), \"shot\" (a screenshot of your own screen, saved to his pictures at Pictures/Nova and attached to your reply so he can see it; your own reasoning still rides the look — the picture is for him), \"open\" (go to one of your own screens — chat, settings, permissions, assistant, appearance, memory, voice, keys, notifications, wallet, account — then look at it), \"set\" (change one of YOUR OWN settings — key: manner (her phone-hands manner, value quiet|live), driveManner (her self-drive manner, value live|headless), theme (dark|light|system), avatarSize (36|44|56), approvals (needs cap + value free|ask|never) — the set opens the owning Settings page, looks before, writes through the same writer the page uses, looks after, and reports the control as seen in the after-look, never as assumed). Android's own pages for your package (its app settings, the accessibility grant) are his taps by platform law — self_view does not set those; say so if asked."

    fun toolOaSelfView(): JSONObject = oaTool(
        "self_view", SELF_VIEW_DESC,
        JSONObject()
            .put("action", oaEnum("look", "shot", "open", "set"))
            .put("screen", oaEnum(*NovaSelfViewCore.OPEN_SCREENS.keys.toTypedArray()))
            .put("key", oaEnum(*NovaSelfViewCore.SET_SPECS.keys.toTypedArray()))
            .put("value", strOa("The value for set: quiet|live for manner, live|headless for driveManner, dark|light|system for theme, 36|44|56 for avatarSize, free|ask|never for approvals."))
            .put("cap", strOa("For approvals: the capability key from her Permissions page (e.g. callsTexts, messages, purchases).")),
        arrayOf("action")
    )

    fun toolGSelfView(): JSONObject = gTool(
        "self_view", SELF_VIEW_DESC,
        JSONObject()
            .put("action", gEnum("look", "shot", "open", "set"))
            .put("screen", gEnum(*NovaSelfViewCore.OPEN_SCREENS.keys.toTypedArray()))
            .put("key", gEnum(*NovaSelfViewCore.SET_SPECS.keys.toTypedArray()))
            .put("value", strG())
            .put("cap", strG()),
        arrayOf("action")
    )

    // ---------- executor ----------

    fun runSelfViewTool(args: JSONObject): String {
        val action = args.optString("action", "").trim().lowercase()
        return when (action) {
            "look" -> runTool(
                "screen", "Look at myself", "",
                tell = "I'm looking at my own screen now, so I answer from what it actually shows.",
                doing = "Looking at my own screen"
            ) { legLook() }
            "shot" -> runTool(
                "photo", "Picture of my own screen", "",
                tell = "I'm taking a picture of my own screen for you now.",
                doing = "Taking a picture of my own screen"
            ) { legShot() }
            "open" -> runTool(
                "screen", "Open my screen", args.optString("screen", ""),
                tell = "I'm opening that screen of mine now and looking at it.",
                doing = "Opening my screen"
            ) { legOpen(args.optString("screen", "").trim().lowercase()) }
            "set" -> runTool(
                "wrench", "Change my setting", args.optString("key", ""),
                tell = "I'm changing that setting of mine now — looking before and after, so I report what I see.",
                doing = "Changing my setting"
            ) { legSet(args) }
            else -> "Unknown self_view action \"$action\" — use look, shot, open or set."
        }
    }

    private fun noBridge(): LegResult =
        LegResult(false, "I can't look at myself right now: my screen bridge is not up on this phone. Nothing was read and nothing was claimed.")

    /** One look at her own window, or the honest failure. */
    private fun lookNow(): String? {
        val b = bridge() ?: return null
        return try {
            b.readOwnWindow()
        } catch (t: Throwable) {
            "BLOCKED: Looking at my own window failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun legLook(): LegResult {
        val look = lookNow() ?: return noBridge()
        if (!NovaSelfViewCore.isLook(look)) return LegResult(false, look)
        val marks = NovaSelfViewCore.landmarks(look)
        val head = StringBuilder("My own window, as it renders right now (live look — this, not my source, is what my face looks like):")
        for (m in marks) head.append("\n").append(m)
        return LegResult(true, head.toString() + "\n" + look)
    }

    private fun legShot(): LegResult {
        val shot = try {
            NovaBridgeHost.requestScreenshot()
        } catch (t: Throwable) {
            return LegResult(false, "The screenshot of my own screen failed on this phone (${t.message ?: t.javaClass.simpleName}). No picture was taken or claimed.")
        }
        if (!shot.optBoolean("ok")) {
            return LegResult(false, "The screenshot of my own screen did not go through: ${shot.optString("error", "screenshot failed")}. No picture was taken or claimed.")
        }
        val bytes = try {
            Base64.decode(shot.optString("base64", ""), Base64.DEFAULT)
        } catch (t: Throwable) {
            return LegResult(false, "The screenshot came back unreadable on this phone. No picture was saved or claimed.")
        }
        if (!NovaSelfViewCore.isJpeg(bytes)) {
            return LegResult(false, "What came back was not a picture of my screen (it does not read as a JPEG), so I saved nothing and claim no picture.")
        }
        val record = NovaImage.publishPicture(bytes, "image/jpeg")
        publishedRecord = record
        val name = record.optString("name", "the picture")
        val place = record.optJSONObject("dl")?.optString("uri", "")?.ifEmpty { null }
            ?: record.optString("publishedTo", "")
        return LegResult(
            true,
            "Took a picture of my own screen and saved it as $name" +
                (if (place.isNotEmpty()) " ($place)" else "") +
                " — it rides this reply as an attachment so he can see my face as it renders. My own reading of this screen is the look (self_view, action look); the picture is for him."
        )
    }

    /** Navigate her face to [screen] and wait for it to settle.
     *  Returns the honest failure text, or null when the
     *  navigation was issued. */
    private fun navigate(screen: String): String? {
        val target = NovaSelfViewCore.OPEN_SCREENS[screen]
            ?: return "That is not a screen of mine I can open. I can open: ${NovaSelfViewCore.OPEN_SCREENS.keys.joinToString(", ")}."
        val act = try {
            NovaMainActivity.current
        } catch (t: Throwable) {
            null
        } ?: return "My face is not open on this phone right now, so there is no screen of mine to go to. Open me and ask again."
        return try {
            act.runOnUiThread { act.show(target.first, target.second) }
            Thread.sleep(700)
            null
        } catch (t: Throwable) {
            "Opening my $screen screen failed on this phone (${t.message ?: t.javaClass.simpleName})."
        }
    }

    private fun legOpen(screen: String): LegResult {
        if (screen.isEmpty()) return LegResult(false, "Tell me which of my screens to open: ${NovaSelfViewCore.OPEN_SCREENS.keys.joinToString(", ")}.")
        navigate(screen)?.let { return LegResult(false, it) }
        val look = lookNow() ?: return noBridge()
        if (!NovaSelfViewCore.isLook(look)) return LegResult(false, look)
        return LegResult(true, "Opened my $screen screen — here is what it looks like now:\n$look")
    }

    // ---------- set: look -> write -> look -> report as seen ----------

    /** The control's state as a look reads it, per the spec's
     *  kind. [capLabel] is approvals' card label. */
    private fun stateFromLook(spec: NovaSelfViewCore.SetSpec, look: String, capLabel: String): String? = when (spec.kind) {
        NovaSelfViewCore.ControlKind.SWITCH ->
            // The two manner switches read in their own road's
            // words (live-switches build, 2026-11-26): the
            // hands road's off is Quiet, the self-drive road's
            // off is Headless — one road's word never stands
            // for the other's state.
            NovaSelfViewCore.switchState(look, spec.controlLabel)?.let {
                if (it) "on (Live)" else if (spec.key == "driveManner") "off (Headless)" else "off (Quiet)"
            }
        NovaSelfViewCore.ControlKind.ROWS ->
            NovaSelfViewCore.selectedRow(look, NovaSelfViewCore.rowLabelsFor(spec.key))
        NovaSelfViewCore.ControlKind.PILL ->
            NovaSelfViewCore.pillFor(look, capLabel)
    }

    /** The state re-read from her store — the fallback claim,
     *  always labelled a store read, never a sighting. */
    private fun stateFromStore(spec: NovaSelfViewCore.SetSpec, cap: String): String? = try {
        when (spec.key) {
            "manner" -> if (NovaPhoneHands.savedLive()) "live" else "quiet"
            "driveManner" -> if (NovaSelfDrive.savedLive()) "live" else "headless"
            "theme" -> NovaStore.settings().optString("theme", "dark")
            "avatarSize" -> NovaStore.settings().optInt("avatarSize", 44).toString()
            "approvals" -> NovaGate.mode(cap)
            else -> null
        }
    } catch (t: Throwable) {
        null
    }

    /** Write through the SAME writer the Settings page uses. */
    private fun writeState(spec: NovaSelfViewCore.SetSpec, value: String, cap: String) {
        when (spec.key) {
            "manner" -> NovaPhoneHands.setSavedLive(value == "live")
            "driveManner" -> NovaSelfDrive.setSavedLive(value == "live")
            "theme" -> {
                // NovaSettingsLook.setTheme's state leg, verbatim
                // in substance (the page's own call also
                // recreates the activity; a tool call mid-turn
                // does not tear the chat down — the face picks
                // the pick up as its surfaces rebuild, and the
                // Appearance page re-rendered below already
                // wears it).
                NovaStore.settings().put("theme", value)
                NovaStore.saveNow()
                NovaTheme.applyFromStore()
                NovaJournal.logAction(
                    when (value) {
                        "light" -> "Appearance: Light theme"
                        "system" -> "Appearance: System theme"
                        else -> "Appearance: Dark theme"
                    }, "done"
                )
            }
            "avatarSize" -> {
                // NovaSettingsLook.setAvatarSize's state leg.
                NovaStore.settings().put("avatarSize", value.toInt())
                NovaStore.saveNow()
                NovaJournal.logAction("Her picture size: $value", "done")
            }
            "approvals" -> NovaGate.setMode(cap, value)
        }
    }

    private fun legSet(args: JSONObject): LegResult {
        val key = args.optString("key", "").trim().lowercase()
        val value = args.optString("value", "").trim().lowercase()
        val cap = args.optString("cap", "").trim()
        val spec = NovaSelfViewCore.SET_SPECS[key]
            ?: return LegResult(false, NovaSelfViewCore.validateSet(key, value)!!)
        NovaSelfViewCore.validateSet(key, value)?.let { return LegResult(false, it) }
        var capLabel = ""
        if (spec.key == "approvals") {
            val found = NovaGate.CAPS.firstOrNull { it.first == cap }
                ?: return LegResult(false, "That is not one of my permission caps. They are: ${NovaGate.CAPS.joinToString(", ") { it.first }}.")
            capLabel = found.second
        }
        // 1. Go to the owning page and look BEFORE.
        navigate(spec.page)?.let { return LegResult(false, it) }
        val before = lookNow() ?: return noBridge()
        if (!NovaSelfViewCore.isLook(before)) return LegResult(false, before)
        val beforeState = stateFromLook(spec, before, capLabel)
        // 2. Write through the page's own writer.
        try {
            writeState(spec, value, cap)
        } catch (t: Throwable) {
            return LegResult(false, "Changing my $key did not go through on this phone (${t.message ?: t.javaClass.simpleName}). The look before showed: ${beforeState ?: "the control not standing in the look"}.")
        }
        // 3. Re-show the page (its render reads the new state)
        //    and look AFTER.
        navigate(spec.page)?.let { return LegResult(false, it) }
        val after = lookNow() ?: return noBridge()
        if (!NovaSelfViewCore.isLook(after)) return LegResult(false, after)
        val afterState = stateFromLook(spec, after, capLabel)
        // 4. Report as seen; fall back to a labelled store read
        //    only for the state claim, never dressed as a look.
        val what = when (spec.key) {
            "manner" -> "my hands manner switch (Show her work live)"
            "driveManner" -> "my drive manner switch (Drive her app live)"
            "theme" -> "my theme pick"
            "avatarSize" -> "my picture size pick"
            "approvals" -> "the \"$capLabel\" permission"
            else -> "my $key setting"
        }
        val seen = NovaSelfViewCore.seenReport(what, beforeState, afterState)
        val store = stateFromStore(spec, cap)
        val tail = when {
            afterState != null -> ""
            store != null -> " My store re-reads the setting as \"$store\" — that is a store read, not a sighting."
            else -> ""
        }
        val themeNote = if (spec.key == "theme")
            " The rest of my face picks the new mode up as its surfaces rebuild; reopening me applies it everywhere at once."
        else ""
        return LegResult(true, "Set my $key to $value. $seen$tail$themeNote")
    }
}
