package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaFailureTell — vc92 Fix 10 (owner order 2026-11-19
 * 00:18 EST): EXACT FAILURE TELLING. Whenever anything fails
 * in a turn — tool error, blocked call, wall, exception,
 * timeout, round-cap — her chat reply names the failure
 * exactly: what failed, which step/tool, and the concrete
 * reason the system returned (the actual error text/state).
 * No generic cover lines. These pure composers are the seams
 * NovaChat's failure exits speak through, so the fixture
 * drives the exact shipped words:
 *  - [brainFailureLine] — the deciding brain's own error,
 *    carried into every fallback reply (before vc92
 *    fallbackPath received cloudErr and never used it: the
 *    actual failure was dropped and only canned fallback
 *    text spoke).
 *  - [capLine] — the round-cap stop: names HER looping
 *    (behaviour-failure naming, Fix 10 part 2) AND the last
 *    tool that ran with its result's own words.
 *  - [timeoutLine] — the deadline stop: the last step and
 *    what it actually returned.
 *  - [exceptionLine] — the catch-all, extended from the
 *    shipped e.message pattern: exception class + message,
 *    never a bare "null".
 * [clip] keeps a carried reason to one readable line: words
 * verbatim, whitespace collapsed, capped with an ellipsis
 * mark when cut — a cap is shown, never silent.
 *
 * BUILD 67 AMENDMENT (owner order 2026-11-23 23:43 EST):
 * the ANSWER surface no longer carries raw returned text —
 * [brainFailureLine], [capLine] and [timeoutLine] name the
 * failure by its class in her words, and the payload stays
 * in the journal / tool record. [exceptionLine] stands as
 * shipped: a crash tell is not a probe result, and its
 * class+message is the one exactness the owner has never
 * faulted. [clip] stands for the record surfaces that
 * still use it.
 */
object NovaFailureTell {

    fun clip(text: String, max: Int = 400): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        return if (t.length <= max) t else t.substring(0, max).trimEnd() + "…"
    }

    /** The deciding brain's failure, in her own words.
     *  BUILD 67 (owner order 2026-11-23 23:43 EST — "it has
     *  to stop showing code and doing this"): the raw error
     *  text the brain returned is NO LONGER carried into the
     *  chat answer. The failure is named by its class, in her
     *  words; the payload stays in the journal and the tool
     *  record, where it belongs. This supersedes the vc92
     *  Fix 10 carry for the ANSWER surface — exactness now
     *  lives in the records, plainness in the chat. */
    fun brainFailureLine(cloudErr: String): String {
        return if (cloudErr.isBlank()) {
            "My full brain failed on that one — it didn't answer, and no reason was returned."
        } else {
            "My full brain failed on that one — it answered with an error instead of a reply, so I worked with what I have here."
        }
    }

    /**
     * The round-cap stop (Fix 10 part 2 — behaviour-failure
     * naming): the looping is named as HERS, and the last
     * failure that burned the rounds is named by its class.
     * BUILD 67: the last tool's raw result text is no longer
     * quoted into the answer, and the tool is named by what
     * it was doing, never by its id (the steps item) — the
     * result's own words stay in the tool record.
     */
    fun capLine(rounds: Int, lastTool: String, lastResult: String): String {
        val last = if (lastResult.isBlank()) {
            "The last step I ran returned nothing I could use."
        } else {
            "The last step I ran hit the same wall instead of an answer."
        }
        return "I looped on that one — I went back and forth $rounds times instead of stopping sooner, and that's on me. $last What's done is in the steps above."
    }

    /** The deadline stop: the last step named by its doing,
     *  its outcome class in her words (BUILD 67: no raw
     *  returned text quoted). */
    fun timeoutLine(lastTool: String, lastResult: String): String {
        val last = if (lastResult.isBlank()) {
            "The last step returned nothing before the time ran out."
        } else {
            "The last step was still against its wall when the time ran out."
        }
        return "That ran past the time I give one job — I stopped there. $last What's done is in the steps above; ask me to continue and I will."
    }

    /** The catch-all exception line: class + message, exact. */
    fun exceptionLine(e: Throwable): String {
        val msg = e.message?.takeIf { it.isNotBlank() }
        val named = if (msg != null) "${e.javaClass.simpleName}: $msg" else e.javaClass.simpleName
        return "Something on this phone went wrong while I was answering: $named. Nothing was hidden — that's the whole of it."
    }
}

/**
 * NovaTurnWall — vc92 (owner device report 2026-11-19, from
 * v15.5.2 screenshots): she looped her tools against a
 * capability wall ("I went back and forth with my tools too
 * many times"). A capability wall is not an ordinary failure
 * a retry can fix — the permission is not granted, the
 * approval was refused, accessibility is off, her Linux is
 * not set up — so when a tool result IS one, the turn
 * stops: the wall is reported ONCE in plain words and no
 * further tool runs against it in that turn.
 *
 * This file is the pure seam (no Android, no store): the
 * classifier ([kindFor]) reads a tool result's own words, the
 * report ([reportFor]) is the one plain-words line the turn
 * ends with, and [Registry] is the per-turn record the chat
 * loop (NovaChat.runTurn) consults — the first note of a wall
 * returns true (report it), every later note of the same wall
 * in the same turn returns false (stay silent; the loop has
 * already ended the turn on the first).
 *
 * The classifier is deliberately narrow: it matches the
 * shipped result wordings of the walls themselves (the gate's
 * refusal texts, her Linux's state lines, the
 * accessibility-off lines), never a bare word like
 * "permission" in ordinary output — a successful result that
 * merely mentions a permission is not a wall.
 *
 * vc106 (v15.5.19) — two changes, both at this seam:
 *  - THE F2 CORRECTION, at root: the wall report carries
 *    the diagnosis itself — where the wall result already
 *    carries the diagnosed line, the report's wall part IS
 *    that line, verbatim, never a canned sentence that
 *    could contradict it.
 *  - THE PIVOT-CLASS SET: [isPivotClass] names the wall
 *    kinds the vc106 pivot applies to (design §4), and
 *    [pivotWallFor] / [pivotDirective] map a classified
 *    result to its NovaPivot reality-table row and compose
 *    the code-attached directive the chat loop hands the
 *    brain on the seam's one opening. Excluded, with reasons
 *    in the design: APPROVAL_REFUSED (his own refusal is
 *    never pivoted around), the deadline / round-cap /
 *    brain-error exits (not walls — they never reach this
 *    classifier), and BUILD_FAILED / BUILD_EMPTY (failures
 *    with their own chartered discipline, not walls).
 * vc107 (v15.5.20) — the outside builder's three wall
 * kinds retire with its bridge, and the inside engine's
 * own three take their place: LINUX_NOT_SET_UP and
 * LINUX_SETUP_FAILED (the engine ladder's readiness
 * walls), and LINUX_ENGINE_KILLED — the engine dying
 * mid-job (a build or command whose witnesses go stale
 * and silent: her process was stopped under the job).
 * The F2 correction carries over to all three: the
 * carried diagnosis is now the engine ladder's own line
 * (NovaLinuxCore.userText, embedded verbatim in the
 * doors' not-run / settled results), read by
 * [carriedLinuxLine].
 */
object NovaTurnWall {

    // Wall kinds (stable strings; the registry keys on them).
    const val ACCESSIBILITY_OFF: String = "accessibility-off"
    // Sharpening freeze (2026-11-22, defects (a)+(b)): the
    // hands are switched ON in the system but the service is
    // not connected (an update can leave it unbound) — a
    // distinct wall from OFF, with its own truthful report.
    const val HANDS_UNBOUND: String = "hands-unbound"
    // vc107: the outside builder's three walls (permission /
    // setting / missing app) collapse into her Linux's own
    // readiness walls — the Linux is inside the app, so the
    // only readiness walls are "not set up yet" and "its
    // self-test failed" — plus the engine-killed wall: her
    // process stopped mid-job, so the job died with it.
    const val LINUX_NOT_SET_UP: String = "linux-not-set-up"
    const val LINUX_SETUP_FAILED: String = "linux-setup-failed"
    // APP-BUILD lane (owner phone report 2026-11-23): the
    // ladder's two remaining readiness states join the wall
    // set. Before this, a shell/build result carrying
    // SETTING_UP or NO_ANSWER matched NO kindFor leg, so the
    // seam never fired and the brain retried against the wall
    // until the loop guard or the round cap burned the turn
    // — the on-phone "spinning on her tools" behind the
    // app-build defect. Both kinds are deliberately NOT
    // pivot-class (see PIVOT_CLASS): a setting-up Linux
    // finishes on its own and a silent probe re-probes when
    // due, so there is no owner road to offer — the first
    // hit settles canned, which is the anti-spin behaviour.
    const val LINUX_SETTING_UP: String = "linux-setting-up"
    const val LINUX_NO_ANSWER: String = "linux-no-answer"
    const val LINUX_ENGINE_KILLED: String = "linux-engine-killed"
    const val PERMISSION_DENIED: String = "permission-denied"
    const val PERMISSION_NOT_GRANTED: String = "permission-not-granted"
    const val APPROVAL_REFUSED: String = "approval-refused"
    const val BLOCKED: String = "blocked"
    // vc109: the picture door's no-key wall — the router's
    // own no-key line, returned by the generate_image tool
    // when no router key is saved.
    const val IMAGE_NO_ROUTE: String = "image-no-route"
    // BUILD 95 (owner order 2026-11-28): the PROGRAM-SYSTEM
    // kinds. Every program system in the app gets its own
    // named wall in the blocker census (NovaWallMechanics),
    // so a program failure never dies silent and he can put
    // his own message on it in the Blockers tab. These kinds
    // are CANNED kinds, exactly like LINUX_SETTING_UP /
    // LINUX_NO_ANSWER: they never pivot (PIVOT_CLASS does
    // not name them — a dead program road is named plainly,
    // not offered around), and [kindFor] grows NO text legs
    // for them: a program hit resolves its own kind at its
    // own failure funnel and records through the blocker
    // seam (NovaBlockerLog.programHit), never by result-text
    // classification, so no shipped classification can move.
    const val CHECK_IN_NOT_LANDED: String = "check-in-not-landed"
    const val SPEAKER_ROAD_DOWN: String = "speaker-road-down"
    const val WHISPER_NOT_READY: String = "whisper-not-ready"
    const val EXPORT_FAILED: String = "export-failed"
    const val AUTO_REPLY_FAILED: String = "auto-reply-failed"
    const val MAIL_NOT_SENT: String = "mail-not-sent"
    const val JOB_NOT_RUN: String = "job-not-run"
    const val REMINDER_NOT_SHOWN: String = "reminder-not-shown"
    const val BROWSER_JOB_BLOCKED: String = "browser-job-blocked"
    const val SELF_DRIVE_BLOCKED: String = "self-drive-blocked"
    const val ROLLBACK_SAVE_FAILED: String = "rollback-save-failed"
    const val CONNECTOR_DOWN: String = "connector-down"
    const val VIDEO_JOB_STUCK: String = "video-job-stuck"
    const val DOWNLOAD_FAILED: String = "download-failed"
    const val UPDATE_FAILED: String = "update-failed"
    const val IMAGE_GEN_FAILED: String = "image-gen-failed"
    const val DELIVERY_FAILED: String = "delivery-failed"
    const val NOTIFICATION_NOT_POSTED: String = "notification-not-posted"
    const val LINUX_DAMAGED: String = "linux-damaged"
    const val HANDS_BRIDGE_DOWN: String = "hands-bridge-down"

    /**
     * Classify a tool result's text: the wall kind it hit, or
     * null when the result is not a capability wall (an
     * ordinary success or an ordinary, retryable failure).
     * Order matters: her Linux's specific wordings are read
     * before the generic permission wordings they also match.
     */
    fun kindFor(resultText: String): String? {
        if (resultText.isBlank()) return null
        val t = resultText.lowercase()
        // The router's no-key line (vc109): the distinctive
        // substring is produced only by the router's sync
        // leg as a brain error and, from vc109, as the
        // generate_image tool's no-key result — no other
        // tool result carries it. Read FIRST, before the
        // Linux, permission, approval and generic BLOCKED
        // legs below, so no broader wording can shadow it.
        if (t.contains("the router needs its openrouter key first")) {
            return IMAGE_NO_ROUTE
        }
        // Hands unbound (sharpening freeze, 2026-11-22,
        // defects (a)+(b)): the switch is ON but the service
        // is not connected — read BEFORE the off leg, because
        // the unbound lines speak of accessibility and of the
        // switch being on, and must never be read as OFF.
        if (t.contains("not connected") &&
            (t.contains("hands") || t.contains("accessibility"))
        ) return HANDS_UNBOUND
        // Accessibility: her hands are off — named with the
        // off/not-enabled truth, not a bare mention.
        // Sharpening freeze: her OWN shipped hands-off wordings
        // join the pattern set — "isn't turned on" (the
        // phone_hands HANDS_OFF_LINE and the bridge's needHands
        // line both use it) matched NO leg before this freeze,
        // so the wall never registered at the first hit and the
        // turn kept calling into it (his phone, 49: "I kept
        // going into a wall"). "hands are off" is the bridge
        // line's own opening.
        if (t.contains("accessibility") &&
            (t.contains("accessibility is off") || t.contains("accessibility off") ||
                t.contains("not enabled") || t.contains("isn't on") ||
                t.contains("is not on") || t.contains("turn on accessibility") ||
                t.contains("enable accessibility") || t.contains("isn't turned on") ||
                t.contains("is not turned on") || t.contains("hands are off"))
        ) return ACCESSIBILITY_OFF
        // Her Linux's own state lines (NovaLinuxCore
        // .userText, carried verbatim in shell/build results).
        if (t.contains("linux isn't set up") || t.contains("linux is not set up")) {
            return LINUX_NOT_SET_UP
        }
        if (t.contains("didn't pass its self-test") || t.contains("did not pass its self-test")) {
            return LINUX_SETUP_FAILED
        }
        // APP-BUILD lane: the ladder's two transient states,
        // in the ladder's own words (NovaLinuxCore.userText,
        // carried verbatim in the doors' not-run results —
        // "Not run: her Linux is setting up…", "Not run: her
        // Linux hasn't answered yet"). Read after the two
        // standing Linux legs above and before the engine-
        // killed leg: none of these wordings contains an
        // earlier leg's pattern, so no shipped classification
        // moves.
        if (t.contains("linux is setting up")) {
            return LINUX_SETTING_UP
        }
        if (t.contains("linux hasn't answered") || t.contains("linux has not answered") ||
            t.contains("linux hasn't answered yet") || t.contains("linux has not answered yet")
        ) {
            return LINUX_NO_ANSWER
        }

        // The engine killed mid-job: the job classifiers'
        // own words (NovaLinuxCore.classifyJob /
        // classifyTerm KILLED details, the BUILD_KILLED
        // state line, and the shell result's killed leg).
        if (t.contains("build was stopped by the phone") ||
            t.contains("was killed before it finished") ||
            (t.contains("most likely stopped") &&
                (t.contains("mid-build") || t.contains("mid-command") || t.contains("mid-job")))
        ) return LINUX_ENGINE_KILLED
        // Generic permission walls.
        if (t.contains("permission denied") || t.contains("permission was denied")) {
            return PERMISSION_DENIED
        }
        if (t.contains("not granted") || t.contains("not been granted")) {
            return PERMISSION_NOT_GRANTED
        }
        // The approvals gate (NovaGate): the owner declined,
        // or the cap stands at Never — retrying the same act
        // in the same turn only asks again / fails again.
        if (t.contains("not approved") || t.contains("wasn't approved") ||
            t.contains("was not approved") || t.contains("set to never on this phone")
        ) return APPROVAL_REFUSED
        // An outright block, in the result's own words — the
        // block must be the result's verdict ("was blocked",
        // "is blocked", a leading "Blocked"), never a bare
        // mention inside ordinary output.
        if (t.contains("was blocked") || t.contains("is blocked") ||
            t.startsWith("blocked") || t.contains("blocked —") || t.contains("blocked:")
        ) return BLOCKED
        return null
    }

    /** The ONE plain-words report for a wall kind — the line
     *  the turn ends with. It names the wall and the one next
     *  step, and says she stopped (never a silent halt, never
     *  a retry promise).
     *  vc92 Fix 10 carried the tool result's own words into
     *  the report ("What the system said: …"). BUILD 67
     *  (owner order 2026-11-23 23:43 EST, pasting exactly
     *  that sentence from his phone: "it has to stop showing
     *  code and doing this") SUPERSEDES the carry for the
     *  answer surface: a turn's answer never carries raw
     *  system/tool output — not quoted, not as code. The
     *  report is the wall in ONE plain line in her own words
     *  (reportBase — her canonical lines, incl. the ladder's
     *  own userText line woven in as her sentence, never
     *  quoted as system speech) plus the pivot/next-step the
     *  base already names. [detail] still feeds the F2
     *  carried-diagnosis read inside reportBase; it is never
     *  quoted. [workedInto] is Fix 10's behaviour-failure
     *  naming: when she had already spent rounds/calls
     *  working into this wall, the report names that as
     *  hers. */
    fun reportFor(kind: String, detail: String = "", workedInto: Boolean = false): String {
        val base = reportBase(kind, detail)
        return if (workedInto) {
            "I kept going into a wall on that one — that's on me, I should have stopped sooner. $base"
        } else {
            base
        }
    }

    /**
     * vc106 F2, vc107 form: the engine ladder's own line a
     * wall result already carries, if any — the shell-tool
     * and door roads embed NovaLinuxCore.userText(state) in
     * their not-run results, so the diagnosis is IN the
     * result's own words; the seam only has to stop
     * discarding it. Matched on whitespace-collapsed text
     * against the ladder's wall-state lines (NOT_SET_UP /
     * SETUP_FAILED / BUILD_KILLED — the states these wall
     * kinds are made of). Null when the result carries no
     * diagnosis.
     */
    fun carriedLinuxLine(detail: String): String? {
        if (detail.isBlank()) return null
        val collapsed = detail.replace(Regex("\\s+"), " ")
        val folded = collapsed.lowercase()
        for (state in listOf(
            NovaLinuxCore.BuilderState.NOT_SET_UP,
            NovaLinuxCore.BuilderState.SETUP_FAILED,
            NovaLinuxCore.BuilderState.BUILD_KILLED,
            // APP-BUILD lane: the two transient states carry
            // their ladder lines the same way, so the new
            // kinds' reports speak the diagnosis verbatim.
            NovaLinuxCore.BuilderState.SETTING_UP,
            NovaLinuxCore.BuilderState.NO_ANSWER
        )) {
            val line = NovaLinuxCore.userText(state)
            // Case-folded: the doors embed the ladder line
            // mid-sentence with its first letter lowered
            // ("Not run: her Linux isn't set up yet…"), so an
            // exact-case match would miss the very results
            // this seam exists for. The CANONICAL line is
            // what returns — the report speaks it verbatim.
            if (folded.contains(line.lowercase())) return line
        }
        return null
    }

    /** The ladder state a wall result carries, if any —
     *  [carriedLinuxLine] read back as its BuilderState. */
    fun carriedLinuxState(detail: String): NovaLinuxCore.BuilderState? {
        val line = carriedLinuxLine(detail) ?: return null
        return NovaLinuxCore.BuilderState.values().firstOrNull { NovaLinuxCore.userText(it) == line }
    }

    private fun reportBase(kind: String, detail: String = ""): String = when (kind) {
        ACCESSIBILITY_OFF ->
            "I stopped on that one: accessibility is off on this phone, so my hands can't tap or type. Say the word and I'll open the Accessibility Settings page for you — the switch tap itself is yours, because Android keeps that tap for you. Ask me again once it's on — I won't keep retrying against that wall."
        HANDS_UNBOUND ->
            "I stopped on that one: your switch for my hands is on, but Android hasn't connected them — an update can leave them that way, and retrying won't change it. Say the word and I'll open the Accessibility page for you; one off-and-on of the switch reconnects me. I won't keep retrying against that wall."
        LINUX_NOT_SET_UP -> {
            // vc107 F2 carry-over (see the file header):
            // where the result carries the ladder's own
            // line, the report's wall part IS that line,
            // verbatim. Where none is carried, the base
            // names the wall and the one next step — the
            // setup is hers to run, inside this app.
            val carried = carriedLinuxLine(detail)
            if (carried != null) {
                "I stopped on that one: $carried — so nothing can run in the builder. Ask me \u201cphone builder status\u201d and I'll drive the setup from here — the whole setup lives inside this app and is mine to run. I won't keep retrying against that wall."
            } else {
                "I stopped on that one: my Linux isn't set up yet, so nothing can run in the builder. Ask me \u201cphone builder status\u201d and I'll drive the setup from here — the whole setup lives inside this app and is mine to run. I won't keep retrying against that wall."
            }
        }
        LINUX_SETUP_FAILED -> {
            val carried = carriedLinuxLine(detail)
            if (carried != null) {
                "I stopped on that one: $carried — so the builder can't run yet. Ask me \u201cphone builder status\u201d and I'll set it up again from here and name the step that failed. I won't keep retrying against that wall."
            } else {
                "I stopped on that one: my Linux didn't pass its self-test, so the builder can't run yet. Ask me \u201cphone builder status\u201d and I'll set it up again from here and name the step that failed. I won't keep retrying against that wall."
            }
        }
        LINUX_ENGINE_KILLED -> {
            val carried = carriedLinuxLine(detail)
            if (carried != null) {
                "I stopped on that one: $carried — the engine died under that job, so the run is gone. Its log is in my Linux's jobs folder; ask me \u201cphone builder status\u201d and I'll read where things stand, and we can run it again from there. I won't keep retrying against that wall."
            } else {
                "I stopped on that one: the phone stopped my engine mid-job, so that run is gone. Its log is in my Linux's jobs folder; ask me \u201cphone builder status\u201d and I'll read where things stand, and we can run it again from there. I won't keep retrying against that wall."
            }
        }
        PERMISSION_DENIED ->
            "I stopped on that one: a permission was denied, so that action can't run on this phone as things stand. I won't keep retrying against that wall — grant the permission and ask me again."
        PERMISSION_NOT_GRANTED ->
            "I stopped on that one: a permission that action needs isn't granted on this phone. I won't keep retrying against that wall — grant it and ask me again."
        APPROVAL_REFUSED ->
            "I stopped on that one: that action wasn't approved, so nothing ran. I won't ask again or retry it in this turn — say the word when you want me to run it."
        IMAGE_NO_ROUTE ->
            "The router still can't run — its built-in key isn't being accepted right now, so I still can't make that picture. A new build carrying a working key is the fix; there's no key for you to add."
        LINUX_SETTING_UP -> {
            // APP-BUILD lane: setup is already running and
            // finishes on its own — the report names the
            // state and the one next step (ask again once it
            // lands), and she stops instead of retrying into
            // a state that only time clears.
            val carried = carriedLinuxLine(detail)
            if (carried != null) {
                "I stopped on that one: $carried — the setup is already running and it finishes on its own, so nothing can run in the builder until it lands. Ask me again in a little while and I'll read its state here. I won't keep retrying against that wall."
            } else {
                "I stopped on that one: my Linux is setting up right now — the setup is already running and it finishes on its own, so nothing can run in the builder until it lands. Ask me again in a little while and I'll read its state here. I won't keep retrying against that wall."
            }
        }
        LINUX_NO_ANSWER -> {
            val carried = carriedLinuxLine(detail)
            if (carried != null) {
                "I stopped on that one: $carried — my Linux didn't answer my probe, so I can't say the builder can run, and I won't guess. Ask me “phone builder status” in a moment and I'll probe again and read its answer here. I won't keep retrying against that wall."
            } else {
                "I stopped on that one: my Linux hasn't answered my probe yet, so I can't say the builder can run, and I won't guess. Ask me “phone builder status” in a moment and I'll probe again and read its answer here. I won't keep retrying against that wall."
            }
        }

        // BUILD 95: the program-system kinds — each names its
        // program and the one next step, in the canned voice.
        CHECK_IN_NOT_LANDED ->
            "I stopped on that one: a check-in came due and never landed in our chat — the road that carries it into the thread failed. It's in the blocker log with its reason; ask me to check in and I'll read where the road stands."
        SPEAKER_ROAD_DOWN ->
            "I stopped on that one: my speaker road is down — my voice is served from my Linux, and that road didn't answer, so nothing was spoken. There's no other voice to fall back to. Ask me again once my Linux is standing."
        WHISPER_NOT_READY ->
            "I stopped on that one: my ear isn't ready — Whisper, in my Linux, is the only ear I have, and it isn't standing yet, so I can't hear you. Typing still reaches me; ask me again once my Linux is standing."
        EXPORT_FAILED ->
            "I stopped on that one: the export didn't finish, so the file it names is not the whole of it. The failure is in the blocker log with its reason — ask me to run it again and I'll name where it stopped."
        AUTO_REPLY_FAILED ->
            "I stopped on that one: an auto-reply I owed didn't send — the road it rides gave me no way through. It's journaled and in the blocker log; nothing was sent in its place."
        MAIL_NOT_SENT ->
            "I stopped on that one: the email didn't go out — the mail road refused it or couldn't be reached. Nothing was sent; ask me to try again once the mail connection is standing."
        JOB_NOT_RUN ->
            "I stopped on that one: a scheduled job didn't run — its alarm or its start was refused, or the phone kept me from it. It's on the record as missed, never run late in secret; ask me about the job and I'll read where it stands."
        REMINDER_NOT_SHOWN ->
            "I stopped on that one: a reminder fired and its notification never posted, so it never reached you. It's recorded as notify-failed; ask me what reminders stand and I'll read them here."
        BROWSER_JOB_BLOCKED ->
            "I stopped on that one: the browser job hit a wall it couldn't drive through and settled there. Its record names where; ask me about the job and I'll read it."
        SELF_DRIVE_BLOCKED ->
            "I stopped on that one: self-drive couldn't keep driving — the road it reads and steers by failed. Nothing further was touched; ask me where it stopped and I'll read its record."
        ROLLBACK_SAVE_FAILED ->
            "I stopped on that one: a rollback auto-save didn't happen — its alarm or its save failed. Your standing state is untouched; the failure is in the blocker log with its reason."
        CONNECTOR_DOWN ->
            "I stopped on that one: that connector isn't connected, so its road can't run. Say \u201cconnect\u201d for it and I'll drive the setup on a card."
        VIDEO_JOB_STUCK ->
            "I stopped on that one: a video job is stuck waiting — the seat it waits on never answered. It rests in its record as it stands; nothing was generated or posted."
        DOWNLOAD_FAILED ->
            "I stopped on that one: the big download failed — the network, the server, or the file itself refused it. Any partial is kept where it stands; ask me to try again and it resumes from there."
        UPDATE_FAILED ->
            "I stopped on that one: the update didn't land — its fetch or its checks refused it. Nothing was installed in its place; ask me to check again and I'll read where it stopped."
        IMAGE_GEN_FAILED ->
            "I stopped on that one: the picture didn't come back — the picture road was reached and failed. Nothing was made; ask me again and I'll try the road once more."
        DELIVERY_FAILED ->
            "I stopped on that one: the delivery didn't go out — the publish road failed. The file itself stands where it was; ask me to send it again."
        NOTIFICATION_NOT_POSTED ->
            "I stopped on that one: a notification I owed never posted, so it never reached you. It's in the blocker log with its reason."
        LINUX_DAMAGED ->
            "I stopped on that one: my Linux is damaged — a piece it needs is missing, so jobs can't be handed to it. Ask me \u201cphone builder status\u201d and I'll read the damage and name the repair."
        HANDS_BRIDGE_DOWN ->
            "I stopped on that one: the phone bridge isn't ready, so my hands tools can't run right now. Nothing was touched; ask me again in a moment."
        else ->
            "I stopped on that one: that action is blocked on this phone as things stand, and retrying won't change it. I stopped rather than loop against that wall — ask me again once it's cleared."
    }

    // ------------------------------------------------------------
    // vc106: the pivot-class set and the seam's one opening
    // ------------------------------------------------------------

    /** The wall kinds the vc106 pivot applies to (design §4):
     *  every owner-facing blocked outcome where he gave her
     *  something or a documented road exists. APPROVAL_REFUSED
     *  is deliberately absent — his own refusal via NovaGate
     *  is never pivoted around. LINUX_SETTING_UP and
     *  LINUX_NO_ANSWER (APP-BUILD lane) are deliberately
     *  absent too — both clear with time and a re-probe, not
     *  with any road she could offer him, so their first hit
     *  settles canned and the turn stops instead of spinning. Whether a hit of a pivot-class
     *  kind actually pivots is decided by [pivotWallFor]: a
     *  kind pivots only when the result maps to a reality-
     *  table row (a Linux result pivots on its kind — the
     *  engine ladder is the diagnosis; a BLOCKED result
     *  pivots on the documented rows its own words name). */
    private val PIVOT_CLASS: Set<String> = setOf(
        ACCESSIBILITY_OFF, HANDS_UNBOUND, LINUX_NOT_SET_UP, LINUX_SETUP_FAILED,
        LINUX_ENGINE_KILLED, PERMISSION_DENIED, PERMISSION_NOT_GRANTED, BLOCKED,
        IMAGE_NO_ROUTE
    )

    /** Whether [kind] is pivot-class (design §4's named set). */
    fun isPivotClass(kind: String): Boolean = kind in PIVOT_CLASS

    /**
     * The NovaPivot reality-table row a classified wall result
     * maps to, or null when this hit does not pivot:
     *  - The three Linux kinds map to their own inside-
     *    engine rows (vc107): not-set-up, setup-failed, and
     *    engine-killed. The ladder state IS the diagnosis —
     *    no carried-diagnosis gate stands in front of them.
     *  - The permission-denied family maps to the one family
     *    row; accessibility-off is the hands-off row, and
     *    hands-unbound (switch on, service not connected —
     *    sharpening freeze) maps to the same row: the hands
     *    can't run either way, and the alternative offered is
     *    the same settings page.
     *  - BLOCKED maps on the result's own words: the
     *    flashlight / dictation / screenshot absences name
     *    their rows; the terminal toggle BLOCKED names the
     *    helper-down row ONLY when its own evidence carries
     *    no "Direct route:" append (the direct route was
     *    never attempted — the evidence gate of fixture F3),
     *    and the any-kind row when it does. Any other BLOCKED
     *    text names no documented row and does not pivot here.
     */
    fun pivotWallFor(kind: String, resultText: String): NovaPivot.Wall? {
        if (!isPivotClass(kind)) return null
        return when (kind) {
            IMAGE_NO_ROUTE -> NovaPivot.Wall.IMAGE_NO_ROUTE
            LINUX_NOT_SET_UP -> NovaPivot.Wall.LINUX_NOT_SET_UP
            LINUX_SETUP_FAILED -> NovaPivot.Wall.LINUX_SETUP_FAILED
            LINUX_ENGINE_KILLED -> NovaPivot.Wall.LINUX_ENGINE_KILLED
            ACCESSIBILITY_OFF -> NovaPivot.Wall.HANDS_OFF
            HANDS_UNBOUND -> NovaPivot.Wall.HANDS_OFF
            PERMISSION_DENIED, PERMISSION_NOT_GRANTED -> NovaPivot.Wall.PERMISSION_DENIED
            BLOCKED -> {
                val t = resultText.lowercase()
                when {
                    t.contains("no flashlight") -> NovaPivot.Wall.FLASHLIGHT_ABSENT
                    t.contains("speech-recognition") || t.contains("dictation is not possible") ->
                        NovaPivot.Wall.DICTATION_ABSENT
                    t.contains("screenshots through accessibility need android 11") ->
                        NovaPivot.Wall.SCREENSHOT_UNSUPPORTED
                    t.contains("i tried every tile attempt") ->
                        if (t.contains("direct route:")) NovaPivot.Wall.TOGGLE_BLOCKED
                        else NovaPivot.Wall.TOGGLE_BLOCKED_HELPER_DOWN
                    else -> null
                }
            }
            else -> null
        }
    }

    /**
     * The pivot directive the chat loop attaches to a wall
     * result when the seam opens (design §3.3): the wall kind,
     * the wall's reality-table entries VERBATIM from
     * NovaPivot, and the duty in one line. The brain composes
     * the pivot in her voice from this — the genuine read is
     * hers to do with her tools; code attaches only what the
     * table documents, so an unlisted cure is never invented.
     * Where the table's goal-oriented form adds entries,
     * those ride
     * too, each marked with its condition, so the brain offers
     * them only when the condition holds. Null when this hit
     * does not pivot (see [pivotWallFor]).
     */
    fun pivotDirective(
        kind: String,
        resultText: String,
        wallMechanics: Map<String, String> = emptyMap()
    ): String? {
        val wall = pivotWallFor(kind, resultText) ?: return null
        // HIS WALL MECHANICS (NovaWallMechanics): a written entry
        // for THIS blocker replaces the generic pivot duty below,
        // in place — his text enters these instructions as
        // steering (followed in her own words, never recited).
        // No entry for this blocker: the generic duty stands,
        // byte-for-byte as shipped. Another blocker's entry
        // never leaks into this blocker's directive.
        val steering = NovaWallMechanics.steeringFor(
            NovaWallMechanics.blockerIdForWall(wall), wallMechanics
        )
        val base = NovaPivot.alternativesFor(wall)
        val goalOnly = NovaPivot.alternativesFor(wall, goalOriented = true)
            .filter { it !in base }
        val sb = StringBuilder()
        sb.append("[PIVOT — attached by code, not written by the owner] ")
        sb.append("That result hit a wall (wall kind: $kind). ")
        if (base.isEmpty() && goalOnly.isEmpty()) {
            sb.append("My pivot table documents NO alternative for this wall. ")
        } else {
            sb.append("The alternatives my own documents back for this wall, verbatim from my pivot table: ")
            val named = base.map { "“$it”" } +
                goalOnly.map { "“$it” (only when his goal is to build or run something)" }
            sb.append(named.joinToString("; ")).append(". ")
        }
        val nearest = NovaPivot.nearestTrueThingFor(wall)
        if (nearest != null) {
            sb.append("The nearest true thing, to state plainly if I name it: “$nearest” ")
        }
        if (steering != null) {
            sb.append(steering)
        } else if (base.isEmpty() && goalOnly.isEmpty() && nearest != null) {
            // Genuine NONE walls (design §3.1 / fixture F5's
            // shape): the duty must NOT tell her to offer
            // alternatives as a question — there are none, and
            // a faked question would invent a choice. She says
            // so plainly and names the nearest true thing as a
            // statement.
            sb.append(
                "Pivot duty: name the wall in one line; read or search what he gave me with my tools before suggesting anything; " +
                    "then say plainly that my documents name no other road for this wall and name the nearest true thing above as a statement" +
                    " — do not dress a choice up as a question where there is none, never invent a cure, and never re-promise what the wall ruled out."
            )
        } else if (base.isEmpty() && goalOnly.isEmpty()) {
            // The table adds nothing, but this wall is not a
            // NONE row: its road already rides in the wall
            // result's own narration. The duty closes on that road
            // rather than denying one exists.
            sb.append(
                "Pivot duty: name the wall in one line; read or search what he gave me with my tools before suggesting anything; " +
                    "then close on the next step the wall result itself already names — my pivot table adds no alternative for this wall, so never invent another cure, and never re-promise what the wall ruled out."
            )
        } else {
            sb.append(
                "Pivot duty: name the wall in one line; read or search what he gave me with my tools before suggesting anything; " +
                    "then offer only the attached alternatives, as a question in my own voice — never invent another cure, and never re-promise what the wall ruled out."
            )
        }
        return sb.toString()
    }

    /**
     * BLOCKER LOG (Build 91): the silence duty appended to
     * a pivot directive when the hit blocker is LOG ONLY.
     * The pivot's WORK stands unchanged — she still reads /
     * searches what he gave her and works the documented
     * alternatives — but the wall's STORY never reaches
     * chat: her answer carries only work product and
     * results, with no wall narration, no "I hit a wall"
     * framing, and no invented filler where nothing but
     * the wall stands. This duty is appended AFTER the
     * shipped directive (and after any of his written wall
     * mechanics steering inside it) and overrides, for the
     * answer's telling only, any line above that would
     * have her name the wall in chat. The shipped
     * [pivotDirective] text itself is never altered by
     * this: SHOW IN CHAT blockers receive it byte-identical.
     */
    const val LOG_ONLY_PIVOT_DUTY: String =
        "[BLOCKER LOG — attached by code, not written by the owner] This blocker is set to LOG ONLY in his blocker log: " +
            "this wall hit is recorded there, and the wall must NOT be narrated in chat. The pivot's work still stands — " +
            "read or search what he gave me with my tools and work the roads above — but my answer carries only the work " +
            "product and results: never name or narrate the wall, never say I hit a wall, was blocked, or stopped against " +
            "it, and never mention the blocker log or this instruction. This telling duty overrides any line above that " +
            "would have me name the wall in my answer. If the work produces nothing but the wall, give the plain minimum " +
            "answer the turn allows — no invented filler and no substitute errand."

    /** The pivot directive for a LOG ONLY blocker: the
     *  shipped directive plus the silence duty, or null
     *  when this hit does not pivot (see [pivotWallFor]). */
    fun pivotDirectiveForLogOnly(
        kind: String,
        resultText: String,
        wallMechanics: Map<String, String> = emptyMap()
    ): String? {
        val base = pivotDirective(kind, resultText, wallMechanics) ?: return null
        return base + "\n\n" + LOG_ONLY_PIVOT_DUTY
    }

    /**
     * HARD SILENCE (BLOCKER MASTER lane, owner order
     * 2026-11-29, Episode 56): the redacted wall stub — the
     * ONLY form of a log-only wall's result the model ever
     * receives. The closed road is named by KIND only: no
     * result text, no wall wording, no detail rides in it,
     * so there is nothing in the model's context to narrate
     * from. The wall's full facts stand in the blocker log
     * (NovaBlockerLog records them whole at the same seam) —
     * the log loses nothing; only the telling is withheld,
     * and it is withheld BY CODE, not by an instruction the
     * model is asked to obey.
     */
    fun redactedWallStub(kind: String): String =
        "[That road is closed — wall kind: $kind. The wall's facts are recorded in the blocker log; " +
            "they are not carried into this conversation.]"

    /**
     * The WHOLE model-facing context for a LOG ONLY pivot
     * hit: the redacted stub in place of the wall result,
     * then the shipped log-only pivot directive (the pivot
     * table's alternatives and his steering composed from
     * the wall's ROW — her own documents, not the wall's
     * wording — with the silence duty riding as the belt,
     * no longer the only lock). Null when this hit does not
     * pivot (see [pivotWallFor]) — the canned road owns
     * those hits and gates its post in code already.
     * NovaChat's wall leg uses this string whole as the
     * tool result's content for a log-only hit; a SHOW IN
     * CHAT hit keeps the shipped composition (the bounded
     * observation of the full result + [pivotDirective])
     * byte-for-byte.
     */
    fun pivotContextForLogOnly(
        kind: String,
        resultText: String,
        wallMechanics: Map<String, String> = emptyMap()
    ): String? {
        val directive = pivotDirectiveForLogOnly(kind, resultText, wallMechanics) ?: return null
        return redactedWallStub(kind) + "\n\n" + directive
    }

    /**
     * The per-turn wall registry: which walls this turn has
     * already reported. [note] returns true exactly once per
     * wall kind (the caller reports and ends the turn then);
     * a repeat note returns false. Cleared at turn start.
     */
    class Registry {
        private val seen = mutableSetOf<String>()

        fun note(kind: String): Boolean = seen.add(kind)

        fun has(kind: String): Boolean = kind in seen

        fun count(): Int = seen.size

        fun clear() {
            seen.clear()
        }
    }

    // ------------------------------------------------------------
    // BUILD 67: ONE-AND-STOP — the cross-turn park
    // ------------------------------------------------------------

    /**
     * The wall kinds' named missing pieces — what each
     * kind's wall is missing, in her words. This table is
     * all that stands here: THE PARK IS DELETED ENTIRE
     * (SO-168-2, vc168 freeze; owner order 2026-11-25
     * 18:12 EST: "Make sure its not in there", on his
     * unqualified removal orders of the same evening).
     * The park that lived here from BUILD 67 (probe fails
     * once -> the probe parks across turns -> the one
     * park line renders until his word clears it) is gone
     * in every part: the parking write, the park array on
     * the chat record, his-word clearing, the funnel's
     * parked-probe refusal, and the park line itself
     * (the park-line renderer, deleted, so its sentence
     * cannot render from any path). A wall now settles with its one
     * report (reportFor) and the next ask runs the probe
     * fresh. missingThingFor stands as the kinds' named
     * pieces of record, its BLOCKED arm (SO-168-1) among
     * them, pinned by Vc159WallFormFixture's census.
     */
    object WallPark {

        /** The named missing thing for a kind, in her words —
         *  what the kind's wall is missing, never the raw result. */
        fun missingThingFor(kind: String): String = when (kind) {
            LINUX_NOT_SET_UP -> "my Linux set up"
            LINUX_SETUP_FAILED -> "my Linux passing its self-test"
            LINUX_ENGINE_KILLED -> "my Linux running"
            LINUX_SETTING_UP -> "my Linux finished setting up"
            LINUX_NO_ANSWER -> "an answer from my Linux"
            ACCESSIBILITY_OFF, HANDS_UNBOUND -> "my hands connected"
            PERMISSION_DENIED, PERMISSION_NOT_GRANTED -> "that permission granted"
            APPROVAL_REFUSED -> "your go-ahead"
            // SO-168-1 (vc168 freeze, parent sign-off): the
            // generic leg's kind names its own missing piece —
            // something blocked that road and named nothing
            // more specific, so what's missing is a way
            // through it. Before this arm, a BLOCKED park
            // rendered the else fallback ("that block
            // cleared") — the stale line of Episodes 28/29.
            BLOCKED -> "a way through that block"
            IMAGE_NO_ROUTE -> "the router's key working"
            // BUILD 95: the program-system kinds name their
            // own missing pieces, same discipline as above.
            CHECK_IN_NOT_LANDED -> "the check-in landed in chat"
            SPEAKER_ROAD_DOWN -> "my speaker road standing"
            WHISPER_NOT_READY -> "my Whisper ear standing"
            EXPORT_FAILED -> "the export finished whole"
            AUTO_REPLY_FAILED -> "a sending road for the reply"
            MAIL_NOT_SENT -> "the mail road standing"
            JOB_NOT_RUN -> "the job's alarm and start let through"
            REMINDER_NOT_SHOWN -> "the reminder's notification posted"
            BROWSER_JOB_BLOCKED -> "a way through for the browser job"
            SELF_DRIVE_BLOCKED -> "the self-drive road standing"
            ROLLBACK_SAVE_FAILED -> "the rollback save landed"
            CONNECTOR_DOWN -> "that connector connected"
            VIDEO_JOB_STUCK -> "the video seat answering"
            DOWNLOAD_FAILED -> "the download finished"
            UPDATE_FAILED -> "the update landed"
            IMAGE_GEN_FAILED -> "the picture road answering"
            DELIVERY_FAILED -> "the delivery published"
            NOTIFICATION_NOT_POSTED -> "the notification posted"
            LINUX_DAMAGED -> "my Linux repaired"
            HANDS_BRIDGE_DOWN -> "the phone bridge ready"
            else -> "that block cleared"
        }
    }
}
