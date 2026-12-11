package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSelfDrive — SHE DRIVES HER OWN APP (owner GO, 2026-11-22
 * 09:10 EST: "Build the voice + self-drive setup this way",
 * LIVE the in-app default).
 *
 * One operation-enum tool, `self_drive`, over the shipped
 * accessibility service (NovaAccessibilityService — "Nova hands
 * and eyes"), scoped to HER OWN package: the inward turn of her
 * phone-hands discipline. Where the phone-hands build (its own
 * lane, freezing ahead of this one) drives OTHER apps, this
 * tool drives only Nova's own face — opens her side panel, taps
 * her tabs, types, runs the job — and refuses any other app's
 * screen by name. The discipline is the phone-hands discipline
 * verbatim in kind:
 *
 *  - FRESH READ BEFORE EVERY TOUCH: a target is resolved by the
 *    summary's words against a structured read taken inside the
 *    call; resolution and actuation share one read. Ambiguity or
 *    a vanished target is a named BLOCKED — never a blind tap,
 *    never coordinates saved from an earlier read.
 *  - NAMED BEFORE IT LANDS: every action runs inside a NovaSteps
 *    step whose tell/doing lines name the action and its target
 *    before the leg executes; the run's first acting call
 *    journals the screen snapshot it resolved against.
 *  - CONSEQUENTIAL TOUCHES STOP FIRST: the pure classifier
 *    ([classifyConsequential]) marks send / buy / pay / delete /
 *    remove / confirm / security / post targets; a marked action
 *    calls NovaGate.awaitApproval BEFORE acting — purchases-
 *    shaped targets under the "purchases" cap (always asks), the
 *    rest under "automation". No approval, no touch.
 *  - HIS TOUCH WINS: before every drive step the screen is
 *    re-read; a change her last action cannot explain
 *    ([interruptionVerdict]) stands the job down gracefully —
 *    she never fights his hand for her own face.
 *  - THE DECIDER IS MAIN: the drive loop's every model
 *    call rides NovaBrains.sendSyncForRole under the "learner"
 *    role — the door pickForRole maps to MAIN
 *    (Pick.MAIN) since the router deletion (owner, 2026-11-25;
 *    the Hands pick, Pick.AUTOMATION, before it), and Main is
 *    the standing pick in the router's final shape (owner,
 *    2026-11-27). NO model id
 *    is named anywhere in this file. The atomic actions make
 *    no model calls.
 *
 * THE MANNER (charter §3.2): LIVE (the default inside her own
 * app — he watches the drive on the real screen) or HEADLESS
 * (the job runs through the app's own state roads where they
 * exist and the result lands in chat). One setting (settings
 * key [MANNER_KEY], default LIVE) + a per-ask override in his
 * words ([resolveManner]) that never writes the saved setting.
 * HEADLESS never fakes a tap: a step with no state road says so
 * plainly and offers LIVE.
 *
 * Pure seams (host-fixtureable): [resolveManner], [summarise],
 * [resolveTarget], [classifyConsequential],
 * [interruptionVerdict], [parseDriveDecision]. The live legs
 * (the service, the gate, the model walk) are device facts.
 */
object NovaSelfDrive {

    /** Her own package — the only foreground this tool drives. */
    const val OWN_PACKAGE: String = "com.nova.agent"

    /** NovaStore settings key holding the self-drive manner:
     *  true = LIVE (default), false = HEADLESS. */
    const val MANNER_KEY: String = "selfDriveLive"

    /** The drive loop's step bound — it stops rather than
     *  wandering (the phone-hands bound). */
    const val MAX_DRIVE_STEPS: Int = 12

    /** The model summary's char cap — the service read's own
     *  honesty bound, carried into the summary. */
    const val SUMMARY_CAP: Int = 6000

    enum class Manner { LIVE, HEADLESS }

    // ---------- the manner ----------

    /**
     * The manner for one run: his words in this ask win for
     * THIS run only ("show me" / "live" / "watch" -> LIVE;
     * "just do it" / "headless" / "quietly" / "don't show me"
     * -> HEADLESS); otherwise the saved setting. Pure — a
     * resolution never writes the setting; the Settings switch
     * is the only writer.
     */
    fun resolveManner(savedLive: Boolean, words: String): Manner {
        val w = " " + words.lowercase().replace(Regex("[^a-z' ]"), " ").replace(Regex("\\s+"), " ") + " "
        val headless = listOf(" just do it ", " headless ", " quietly ", " don't show me ", " dont show me ", " without showing me ")
        val live = listOf(" show me ", " live ", " watch ", " let me watch ", " show me live ")
        return when {
            headless.any { it in w } -> Manner.HEADLESS
            live.any { it in w } -> Manner.LIVE
            else -> if (savedLive) Manner.LIVE else Manner.HEADLESS
        }
    }

    /** The saved manner (Settings switch; default LIVE). */
    fun savedLive(): Boolean = try {
        NovaStore.settings().optBoolean(MANNER_KEY, true)
    } catch (e: Exception) {
        true
    }

    /** The Settings switch's write (live-switches build,
     *  2026-11-26): the self-drive manner's ONE writer, on its
     *  OWN key — the two-switch design of the owner's record
     *  (his correction, 2026-11-26 20:01 EST) keeps this road's
     *  manner separate from the phone-hands road's
     *  (NovaPhoneHands.setSavedLive writes a different key in a
     *  different store); neither write ever touches the other
     *  road's setting, and neither is the accessibility grant,
     *  which no code writes at all. Saved now, like the switch
     *  it replaces on the Voice page wrote it. */
    fun setSavedLive(on: Boolean) {
        try {
            NovaStore.settings().put(MANNER_KEY, on)
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save never breaks the settings page; the
            // re-render still shows the stored value.
        }
    }

    // ---------- the screen summary ----------

    /** One summary row: the target the model may name. */
    data class Target(
        val idx: Int, val kind: String, val label: String, val text: String,
        val editable: Boolean, val clickable: Boolean
    ) {
        /** The words this target answers to. */
        fun words(): List<String> = listOf(label, text).filter { it.isNotBlank() }
    }

    /** The numbered target list a structured read becomes:
     *  capped at [SUMMARY_CAP] with the TRUNCATED marker on any
     *  cut — the read's honesty bounds carried through. Pure. */
    fun summarise(fields: List<NovaAutoRun.FieldLine>): Pair<String, List<Target>> {
        val targets = fields.map { f ->
            Target(
                idx = f.idx,
                kind = f.cls.substringAfterLast('.'),
                label = f.label, text = f.text,
                editable = f.editable, clickable = f.clickable
            )
        }
        val sb = StringBuilder()
        var truncated = false
        for (t in targets) {
            val line = buildString {
                append('#').append(t.idx).append(' ').append(t.kind)
                if (t.label.isNotBlank()) append(" \"").append(t.label.take(60)).append('"')
                if (t.text.isNotBlank() && t.text != t.label) append(" text=\"").append(t.text.take(60)).append('"')
                if (t.editable) append(" [editable]")
                if (t.clickable) append(" [tap]")
                append('\n')
            }
            if (sb.length + line.length > SUMMARY_CAP) {
                truncated = true
                break
            }
            sb.append(line)
        }
        if (truncated) sb.append("[TRUNCATED]\n")
        return sb.toString() to targets
    }

    // ---------- target resolution ----------

    sealed class Resolution {
        data class Found(val target: Target) : Resolution()
        data class Ambiguous(val name: String, val candidates: List<Target>) : Resolution()
        data class Missing(val name: String) : Resolution()
    }

    /**
     * Resolve [name] (the summary's words) against a FRESH
     * read's targets: an exact word match wins; else a single
     * contains match; more than one equal match is Ambiguous
     * (named, never guessed); none is Missing. Pure.
     */
    fun resolveTarget(targets: List<Target>, name: String): Resolution {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return Resolution.Missing(name)
        val exact = targets.filter { t -> t.words().any { it.trim().lowercase() == n } }
        if (exact.size == 1) return Resolution.Found(exact[0])
        if (exact.size > 1) return Resolution.Ambiguous(name, exact)
        val partial = targets.filter { t -> t.words().any { it.lowercase().contains(n) } }
        return when {
            partial.size == 1 -> Resolution.Found(partial[0])
            partial.size > 1 -> Resolution.Ambiguous(name, partial)
            else -> Resolution.Missing(name)
        }
    }

    // ---------- the consequential classifier ----------

    private val PURCHASE_WORDS = listOf("buy", "pay", "purchase", "checkout", "check out", "subscribe", "order now")
    private val CONSEQUENTIAL_WORDS = listOf(
        "send", "post", "publish", "delete", "remove", "confirm", "approve",
        "share", "invite", "block", "report", "sign out", "log out", "erase", "clear all"
    )

    /**
     * Does acting on this target need his approval first?
     * Returns the gate cap ("purchases" for purchases-shaped,
     * "automation" for the rest) or null for plain navigation.
     * Pure.
     */
    fun classifyConsequential(target: Target?): String? {
        if (target == null) return null
        val hay = (target.label + " " + target.text).lowercase()
        if (PURCHASE_WORDS.any { hay.contains(it) }) return "purchases"
        if (CONSEQUENTIAL_WORDS.any { hay.contains(it) }) return "automation"
        return null
    }

    // ---------- his touch wins ----------

    /**
     * True when the screen changed in a way her last action
     * cannot explain — someone else's hand is on the face, and
     * the drive stands down. A navigation action (a tap whose
     * whole point is a new screen) explains any change; a
     * non-navigation action explains only its own target's
     * entry changing. Pure over field identities
     * (FieldLine.identity()).
     */
    fun interruptionVerdict(
        before: List<NovaAutoRun.FieldLine>,
        after: List<NovaAutoRun.FieldLine>,
        targetIdentity: String,
        navigates: Boolean
    ): Boolean {
        if (navigates) return false
        val b = before.map { it.identity() }.toSet()
        val a = after.map { it.identity() }.toSet()
        if (b == a) return false
        val changed = (b union a) - (b intersect a)
        return changed.any { it != targetIdentity }
    }

    // ---------- the drive decision contract ----------

    sealed class Decision {
        data class Tap(val target: String) : Decision()
        data class Type(val target: String, val text: String) : Decision()
        data class Swipe(val direction: String) : Decision()
        object Back : Decision()
        data class OpenTab(val tab: String) : Decision()
        object Done : Decision()
        data class Blocked(val reason: String) : Decision()
        object Invalid : Decision()
    }

    /** The tabs open_tab may name — the panel's set of record. */
    val DRIVE_TABS = listOf("chat", "ideas", "goals", "feeds", "book", "video")

    /**
     * One drive decision out of the model's answer: exactly one
     * JSON object of the chartered shape, or Invalid (prose is
     * not a decision; an action outside the chartered set is
     * not a decision). Pure.
     */
    fun parseDriveDecision(raw: String): Decision {
        val text = raw.trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return Decision.Invalid
        val obj = try {
            JSONObject(text.substring(start, end + 1))
        } catch (e: Exception) {
            return Decision.Invalid
        }
        return when (obj.optString("action", "")) {
            "tap" -> {
                val t = obj.optString("target", "")
                if (t.isBlank()) Decision.Invalid else Decision.Tap(t)
            }
            "type" -> {
                val t = obj.optString("target", "")
                if (t.isBlank()) Decision.Invalid else Decision.Type(t, obj.optString("text", ""))
            }
            "swipe" -> {
                val d = obj.optString("direction", "")
                if (d in listOf("up", "down", "left", "right")) Decision.Swipe(d) else Decision.Invalid
            }
            "back" -> Decision.Back
            "open_tab" -> {
                val t = obj.optString("tab", "").lowercase()
                if (t in DRIVE_TABS) Decision.OpenTab(t) else Decision.Invalid
            }
            "done" -> Decision.Done
            "blocked" -> Decision.Blocked(obj.optString("reason", "the drive cannot continue"))
            else -> Decision.Invalid
        }
    }

    /** The drive loop's system instruction — the decision
     *  contract the parser enforces, stated to the decider. */
    const val DRIVE_SYSTEM: String =
        "You are driving Nova's own app interface for the owner, one step at a time. " +
            "You are given the current screen as a numbered target list. Answer with ONE JSON object only, no prose: " +
            "{\"action\":\"tap\",\"target\":\"<a target's words>\"}, " +
            "{\"action\":\"type\",\"target\":\"<a target's words>\",\"text\":\"<the text>\"}, " +
            "{\"action\":\"swipe\",\"direction\":\"up|down|left|right\"}, " +
            "{\"action\":\"back\"}, {\"action\":\"open_tab\",\"tab\":\"chat|ideas|goals|feeds|book|video\"}, " +
            "{\"action\":\"done\"} when the job is complete, or {\"action\":\"blocked\",\"reason\":\"<why>\"} when it cannot continue. " +
            "Name targets only from the list in front of you. Never invent a target."

    // ---------- tool schemas (NovaPhoneTools family form) ----------

    private fun oaTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required.toList())

    private fun gTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required.toList())

    private fun strProp(desc: String): JSONObject = JSONObject().put("type", "string").put("description", desc)
    private fun strPropG(desc: String): JSONObject = JSONObject().put("type", "STRING").put("description", desc)

    const val SELF_DRIVE_DESC =
        "Drive Nova's OWN app interface: read her current screen, tap / long-press / type / swipe by a target's words (never coordinates), go back, open one of her tabs (chat, ideas, goals, feeds, book, video), or run a whole job with action=drive and the job in plain words. Every touch resolves against a fresh screen read; consequential touches (send, post, delete, buy…) stop for the owner's approval first; if the owner touches the screen mid-drive she stands down. She drives only her own app — other apps are not this tool's reach. The manner (live on screen / headless) follows the owner's saved setting and any per-ask words (\"show me\" / \"just do it\")."

    fun oaSelfDriveTool(): JSONObject = oaTool(
        "self_drive", SELF_DRIVE_DESC,
        JSONObject()
            .put("action", strProp("One of: read, tap, long_press, type, swipe, back, open_tab, drive."))
            .put("target", strProp("For tap / long_press / type: the target's words from a read summary."))
            .put("text", strProp("For type: the text to enter."))
            .put("direction", strProp("For swipe: up, down, left or right."))
            .put("tab", strProp("For open_tab: chat, ideas, goals, feeds, book or video."))
            .put("goal", strProp("For drive: the whole job in plain words.")),
        arrayOf("action")
    )

    fun gSelfDriveTool(): JSONObject = gTool(
        "self_drive", SELF_DRIVE_DESC,
        JSONObject()
            .put("action", strPropG("One of: read, tap, long_press, type, swipe, back, open_tab, drive."))
            .put("target", strPropG("For tap / long_press / type: the target's words from a read summary."))
            .put("text", strPropG("For type: the text to enter."))
            .put("direction", strPropG("For swipe: up, down, left or right."))
            .put("tab", strPropG("For open_tab: chat, ideas, goals, feeds, book or video."))
            .put("goal", strPropG("For drive: the whole job in plain words.")),
        arrayOf("action")
    )

    // ---------- live legs ----------

    /** The hands-off line, the phone-hands form: her hands are
     *  off, so she can't touch the phone yet — plus the offer.
     *  Never manual instructions for doing the task by hand. */
    const val HANDS_OFF_LINE: String =
        "My hands are off — \"Nova hands and eyes\" is not enabled, so I can't touch the screen yet. " +
            "I can open the Accessibility Settings page for you; the switch itself is your tap, because Android reserves it for every app."

    /** The service, or null when her hands are off. */
    private fun service(): NovaAccessibilityService? =
        if (NovaAccessibilityService.isEnabled()) NovaAccessibilityService.getInstance() else null

    /** A fresh structured read of her own foreground, parsed —
     *  null when the read failed (UNWATCHED, never an empty
     *  screen). Refuses another app's screen by name: the
     *  caller hears which app is foreground instead. */
    private sealed class ReadOutcome {
        data class Ok(val fields: List<NovaAutoRun.FieldLine>) : ReadOutcome()
        data class OtherApp(val pkg: String) : ReadOutcome()
        object NoHands : ReadOutcome()
        object Failed : ReadOutcome()
    }

    private fun readOwn(): ReadOutcome {
        val svc = service() ?: return ReadOutcome.NoHands
        val pkg = try {
            NovaAutoRun.currentPackage()
        } catch (e: Exception) {
            null
        }
        if (pkg != null && pkg != OWN_PACKAGE) return ReadOutcome.OtherApp(pkg)
        val raw = try {
            svc.readScreenStructured()
        } catch (e: Exception) {
            null
        } ?: return ReadOutcome.Failed
        if (raw.startsWith("BLOCKED")) return ReadOutcome.Failed
        return ReadOutcome.Ok(NovaAutoRun.parseStructured(raw))
    }

    private fun readText(outcome: ReadOutcome): String = when (outcome) {
        is ReadOutcome.NoHands -> HANDS_OFF_LINE
        is ReadOutcome.Failed -> "BLOCKED: I could not read my own screen just now — the read failed. Nothing was touched."
        is ReadOutcome.OtherApp ->
            "BLOCKED: the app in front is ${outcome.pkg}, not me — self_drive only drives my own app. Bring me forward first, or ask me to open a tab and I'll come to the front."
        is ReadOutcome.Ok -> summarise(outcome.fields).first.ifBlank { "(my screen is showing, but it carries no readable targets)" }
    }

    /** Bring her own face forward (the state road open_tab and
     *  the drive use to reach her tabs from anywhere). */
    private fun bringForward(ctx: Context): Boolean = try {
        val intent = android.content.Intent(ctx, NovaMainActivity::class.java)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        ctx.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Act on a resolved target inside ONE fresh read: the
     * node's own click path where the target is a text match
     * (the service's clickText family), else a gesture at the
     * resolved bounds centre; a held gesture for long_press;
     * the service's setText for type. The gate runs BEFORE
     * this is called (see [guarded]).
     */
    private fun actuate(svc: NovaAccessibilityService, fields: List<NovaAutoRun.FieldLine>, target: Target, action: String, text: String): String {
        val field = fields.firstOrNull { it.idx == target.idx }
            ?: return "BLOCKED: the target \"${target.label}\" is no longer on the screen — nothing was touched."
        return try {
            when (action) {
                "tap" -> {
                    val words = target.words()
                    val viaText = if (words.isNotEmpty()) svc.clickTextAny(words.joinToString(",")) else null
                    if (viaText != null && !viaText.startsWith("BLOCKED")) viaText
                    else if (svc.tap(field.centreX(), field.centreY())) "Tapped \"${target.label}\"."
                    else "BLOCKED: the tap on \"${target.label}\" did not land."
                }
                "long_press" ->
                    if (svc.swipe(field.centreX(), field.centreY(), field.centreX(), field.centreY(), 600)) {
                        "Long-pressed \"${target.label}\"."
                    } else {
                        "BLOCKED: the long-press on \"${target.label}\" did not land."
                    }
                "type" -> {
                    val label = target.label.ifBlank { target.text }
                    svc.setText(label, text)
                }
                else -> "BLOCKED: unknown action \"$action\"."
            }
        } catch (e: Exception) {
            "BLOCKED: acting on \"${target.label}\" failed: ${e.message ?: e.javaClass.simpleName}. Nothing further was touched."
        }
    }

    /** The gate leg shared by the tool and the drive loop: a
     *  consequential target stops at NovaGate first; returns
     *  null when the action may proceed, or the refusal text. */
    private fun guarded(target: Target?, stopRequested: (() -> Boolean)? = null): String? {
        val cap = classifyConsequential(target) ?: return null
        val label = "Self-drive: tap \"${target?.label ?: target?.text ?: "target"}\" in her own app"
        val verdict = NovaGate.awaitApproval(cap, label, stopRequested)
        return if (verdict == NovaGate.Verdict.ALLOW) null else NovaGate.refusalText(verdict, NovaGate.CAPS.firstOrNull { it.first == cap }?.second ?: cap)
    }

    /** One acting call end to end: fresh read -> resolve ->
     *  gate -> actuate -> the result names what happened. */
    private fun actOnce(ctx: Context, action: String, targetName: String, text: String, stopRequested: (() -> Boolean)? = null): String {
        val outcome = readOwn()
        if (outcome !is ReadOutcome.Ok) return readText(outcome)
        val (_, targets) = summarise(outcome.fields)
        return when (val r = resolveTarget(targets, targetName)) {
            is Resolution.Missing -> "BLOCKED: no target named \"$targetName\" is on my screen — nothing was touched. What I can see:\n${summarise(outcome.fields).first}"
            is Resolution.Ambiguous -> "BLOCKED: \"$targetName\" matches more than one target (${r.candidates.joinToString("; ") { "#${it.idx} ${it.label}" }}) — I won't guess. Name the one you mean."
            is Resolution.Found -> {
                guarded(r.target, stopRequested)?.let { return "Stopped at the gate: $it. Nothing was touched." }
                actuate(service() ?: return HANDS_OFF_LINE, outcome.fields, r.target, action, text)
            }
        }
    }

    /** open_tab: the deterministic leg — the state road
     *  (NovaMainActivity.showTabDoor) when the face is forward
     *  or the manner is HEADLESS; the visible road (bring her
     *  forward, open the panel, tap the tab row) in LIVE with
     *  the face away. Either road ends on a fresh read. */
    private fun openTab(ctx: Context, tab: String, manner: Manner, stopRequested: (() -> Boolean)? = null): String {
        if (tab !in DRIVE_TABS) return "BLOCKED: \"$tab\" is not one of my tabs (${DRIVE_TABS.joinToString(", ")})."
        val act = NovaMainActivity.faceActivity()
        if (act != null && (manner == Manner.HEADLESS || NovaAutoRun.currentPackage() == OWN_PACKAGE)) {
            // The door posts the switch to the UI thread; the
            // fresh read after it (the caller's next step)
            // verifies where the drive actually stands.
            act.showTabDoor(tab)
            return "Opened my $tab tab."
        }
        if (!bringForward(ctx)) return "BLOCKED: I could not bring my own face forward to open the $tab tab."
        // LIVE road: a beat for the face to land, then drive the
        // panel by words like any other screen of hers.
        try {
            Thread.sleep(450)
        } catch (e: InterruptedException) {
            return "BLOCKED: interrupted while opening the $tab tab."
        }
        val opened = actOnce(ctx, "tap", "Menu", "", stopRequested)
        val tapped = actOnce(ctx, "tap", NovaPanelLogic.tabLabel(tab), "", stopRequested)
        return if (tapped.startsWith("BLOCKED") && opened.startsWith("BLOCKED")) {
            "BLOCKED: I came forward but could not open the $tab tab from the panel ($tapped)."
        } else {
            "Opened my $tab tab."
        }
    }

    /** The tool's executor (NovaChat dispatch). [turnWords] is
     *  the owner's ask this turn, for the manner override. */
    fun runSelfDriveTool(args: JSONObject, ctx: Context?, turnWords: String, stopRequested: (() -> Boolean)? = null): String {
        if (ctx == null) return "BLOCKED: no application context in this turn — I can't drive my app from here."
        val action = args.optString("action", "")
        val manner = resolveManner(savedLive(), turnWords)
        return when (action) {
            "read" -> readText(readOwn())
            "tap", "long_press" -> {
                val target = args.optString("target", "")
                val step = NovaSteps.emit(
                    "tool", "call", "Drive my app", "$action \"$target\"",
                    tell = "I'm about to $action \"$target\" in my own app.",
                    doing = "Driving my app"
                )
                val out = actOnce(ctx, action, target, "", stopRequested)
                if (out.startsWith("BLOCKED") || out.startsWith("Stopped")) step.fail(out.take(240)) else step.done()
                out
            }
            "type" -> {
                val target = args.optString("target", "")
                val text = args.optString("text", "")
                val step = NovaSteps.emit(
                    "tool", "edit", "Type in my app", "\"$target\"",
                    tell = "I'm about to type into \"$target\" in my own app.",
                    doing = "Typing in my app"
                )
                val out = actOnce(ctx, "type", target, text, stopRequested)
                if (out.startsWith("BLOCKED") || out.startsWith("Stopped")) step.fail(out.take(240)) else step.done()
                out
            }
            "swipe" -> {
                val svc = service() ?: return HANDS_OFF_LINE
                val dir = args.optString("direction", "")
                val outcome = readOwn()
                if (outcome !is ReadOutcome.Ok) return readText(outcome)
                val bounds = outcome.fields.fold(intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, 0, 0)) { acc, f ->
                    acc[0] = minOf(acc[0], f.bounds[0]); acc[1] = minOf(acc[1], f.bounds[1])
                    acc[2] = maxOf(acc[2], f.bounds[2]); acc[3] = maxOf(acc[3], f.bounds[3]); acc
                }
                val cx = (bounds[0] + bounds[2]) / 2
                val cy = (bounds[1] + bounds[3]) / 2
                val dx = (bounds[2] - bounds[0]) / 4
                val dy = (bounds[3] - bounds[1]) / 4
                val ok = try {
                    when (dir) {
                        "up" -> svc.swipe(cx, cy + dy, cx, cy - dy, 300)
                        "down" -> svc.swipe(cx, cy - dy, cx, cy + dy, 300)
                        "left" -> svc.swipe(cx + dx, cy, cx - dx, cy, 300)
                        "right" -> svc.swipe(cx - dx, cy, cx + dx, cy, 300)
                        else -> return "BLOCKED: swipe needs a direction — up, down, left or right."
                    }
                } catch (e: Exception) {
                    false
                }
                if (ok) "Swiped $dir in my own app." else "BLOCKED: the swipe did not land."
            }
            "back" -> {
                val svc = service() ?: return HANDS_OFF_LINE
                if (svc.global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)) {
                    "Went back in my own app."
                } else {
                    "BLOCKED: the back action did not land."
                }
            }
            "open_tab" -> openTab(ctx, args.optString("tab", ""), manner, stopRequested)
            "drive" -> drive(ctx, args.optString("goal", ""), manner, stopRequested)
            else -> "BLOCKED: unknown self_drive action \"$action\" — read, tap, long_press, type, swipe, back, open_tab, drive."
        }
    }

    /**
     * The drive loop: the HANDS pick decides each step from the
     * fresh summary; the guard discipline of the atomic actions
     * applies unchanged; his touch stands the run down; the
     * 12-step bound stops it rather than wandering.
     */
    private fun drive(ctx: Context, goal: String, manner: Manner, stopRequested: (() -> Boolean)? = null): String {
        if (goal.isBlank()) return "BLOCKED: drive needs the job in plain words."
        if (service() == null) return HANDS_OFF_LINE
        NovaJournal.logAction("Self-drive started ($manner): $goal", "started")
        var invalidAnswers = 0
        var lastFields: List<NovaAutoRun.FieldLine>? = null
        var lastTargetIdentity = ""
        var lastNavigates = true
        for (stepNo in 1..MAX_DRIVE_STEPS) {
            // BUILD 87 PART 2: the chat stop, at the drive's step
            // boundary — a stopped drive dispatches NOTHING
            // further (no tap, no type, no swipe): her hands come
            // off her own screen and the drive ends here, so the
            // turn settles through its stopped door.
            if (stopRequested?.invoke() == true) {
                NovaJournal.logAction("Self-drive stopped at step $stepNo — chat stop", "stopped")
                return "Self-drive stopped at step $stepNo: you stopped me — nothing further was touched."
            }
            val outcome = readOwn()
            if (outcome !is ReadOutcome.Ok) {
                NovaJournal.logAction("Self-drive stopped at step $stepNo", "blocked")
                return "Self-drive stopped at step $stepNo: ${readText(outcome)}"
            }
            val fields = outcome.fields
            // His touch wins: judge the change since the last
            // read before deciding anything new.
            val prev = lastFields
            if (prev != null && interruptionVerdict(prev, fields, lastTargetIdentity, lastNavigates)) {
                NovaJournal.logAction("Self-drive stood down at step $stepNo — the screen changed under her", "stood-down")
                return "You took over — I've stopped driving. The screen changed in a way my last step doesn't explain, so the job is yours from here."
            }
            val (summary, _) = summarise(fields)
            val messages = JSONArray()
                .put(JSONObject().put("role", "user").put("content", "Job: $goal\n\nCurrent screen targets:\n$summary"))
            val reply = try {
                NovaBrains.sendSyncForRole(ctx, "learner", DRIVE_SYSTEM, messages, false, stopRequested = stopRequested)
            } catch (e: Exception) {
                // BUILD 95: the unreachable driving brain
                // records its hit on self-drive's own blocker.
                NovaBlockerLog.programHit(
                    "self-drive-blocked", "self-drive · step $stepNo", "the driving brain could not be reached: ${e.message ?: e.javaClass.simpleName}",
                    "drive her own app", "self-drive stopped"
                )
                return "Self-drive stopped at step $stepNo: the driving brain could not be reached (${e.message ?: e.javaClass.simpleName})."
            }
            if (reply.error == "stopped" || stopRequested?.invoke() == true) {
                NovaJournal.logAction("Self-drive stopped at step $stepNo — chat stop", "stopped")
                return "Self-drive stopped at step $stepNo: you stopped me — nothing further was touched."
            }
            val answer = reply.text ?: ""
            when (val d = parseDriveDecision(answer)) {
                is Decision.Invalid -> {
                    invalidAnswers++
                    if (invalidAnswers >= 2) {
                        NovaJournal.logAction("Self-drive stopped — two unreadable decisions", "blocked")
                        return "Self-drive stopped at step $stepNo: the driving brain's answers were not decisions I could read. Nothing further was touched."
                    }
                    lastFields = fields
                    lastTargetIdentity = ""
                    lastNavigates = true
                }
                is Decision.Done -> {
                    NovaJournal.logAction("Self-drive finished in $stepNo step(s): $goal", "done")
                    return "Done — I drove my app and finished: $goal"
                }
                is Decision.Blocked -> {
                    NovaJournal.logAction("Self-drive blocked at step $stepNo: ${d.reason}", "blocked")
                    return "Self-drive stopped at step $stepNo: ${d.reason}"
                }
                is Decision.OpenTab -> {
                    val out = openTab(ctx, d.tab, manner)
                    if (out.startsWith("BLOCKED")) return "Self-drive stopped at step $stepNo: $out"
                    lastFields = fields
                    lastTargetIdentity = ""
                    lastNavigates = true
                }
                is Decision.Back -> {
                    val svc = service() ?: return HANDS_OFF_LINE
                    svc.global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                    lastFields = fields
                    lastTargetIdentity = ""
                    lastNavigates = true
                }
                is Decision.Swipe -> {
                    val out = runSelfDriveTool(JSONObject().put("action", "swipe").put("direction", d.direction), ctx, "", stopRequested)
                    if (out.startsWith("BLOCKED")) return "Self-drive stopped at step $stepNo: $out"
                    lastFields = fields
                    lastTargetIdentity = ""
                    lastNavigates = true
                }
                is Decision.Tap, is Decision.Type -> {
                    val targetName = if (d is Decision.Tap) d.target else (d as Decision.Type).target
                    val text = if (d is Decision.Type) d.text else ""
                    val actionName = if (d is Decision.Tap) "tap" else "type"
                    val (_, targets) = summarise(fields)
                    val resolved = resolveTarget(targets, targetName)
                    if (resolved !is Resolution.Found) {
                        return "Self-drive stopped at step $stepNo: the target \"$targetName\" did not resolve on my screen. Nothing further was touched."
                    }
                    guarded(resolved.target, stopRequested)?.let {
                        return "Self-drive stopped at the gate at step $stepNo: $it. Nothing was touched."
                    }
                    val step = NovaSteps.emit(
                        "tool", "call", "Drive my app", "$actionName \"${resolved.target.label}\"",
                        tell = "Step $stepNo of my drive: $actionName \"${resolved.target.label}\".",
                        doing = "Driving my app"
                    )
                    val out = actuate(service() ?: return HANDS_OFF_LINE, fields, resolved.target, actionName, text)
                    if (out.startsWith("BLOCKED")) {
                        step.fail(out.take(240))
                        return "Self-drive stopped at step $stepNo: $out"
                    }
                    step.done()
                    val field = fields.firstOrNull { it.idx == resolved.target.idx }
                    lastFields = fields
                    lastTargetIdentity = field?.identity() ?: ""
                    lastNavigates = resolved.target.clickable && actionName == "tap"
                }
            }
        }
        NovaJournal.logAction("Self-drive hit the $MAX_DRIVE_STEPS-step bound: $goal", "blocked")
        // BUILD 95: the step bound records its hit on
        // self-drive's own blocker.
        NovaBlockerLog.programHit(
            "self-drive-blocked", "self-drive · step bound", "the job took more than $MAX_DRIVE_STEPS steps: $goal",
            "drive her own app", "self-drive stopped at the step bound"
        )
        return "Self-drive stopped: the job took more than $MAX_DRIVE_STEPS steps, so I stopped rather than wander. Tell me where to pick it up."
    }
}
