package com.nova.agent

import java.io.File

/**
 * NovaAppBuild — APP-BUILD lane (owner phone report + fix order,
 * voice call 2026-11-23 07:19–07:20 EST). The pure core of her
 * on-phone app-build road: the decisions the road makes before,
 * during and after a build, in one place, host-fixture driven
 * (AppBuildFixture). The Android seams live in
 * NovaChatDoors.buildProjectTool (the job machinery) and in the
 * settle seam (NovaDeliver); this file holds no Android Context.
 *
 * The three defects it exists to close, from his report:
 *
 *  D-3 SILENT WEB DEFAULT — he asked for "an app" and she built
 *  a web app on her own. [routeFor] is the default in code: an
 *  app ask that names no platform is an APK ask; web is built
 *  only when he asks for web.
 *
 *  D-1 THE WALL / SPINNING — a blocked build must stop and
 *  name its wall. [wallLineFor] is the one plain-words wall +
 *  next step per not-ready builder state, composed so the
 *  turn's wall seam (NovaTurnWall.kindFor) classifies it and
 *  the turn settles on the first hit — for EVERY state,
 *  including the two transient ones (SETTING_UP / NO_ANSWER)
 *  whose results matched no wall kind before this lane.
 *
 *  D-4 DELEGATION + FISHING — a simple build ask was staffed
 *  to a roster worker ("developer community builder") who
 *  spent its rounds searching his email instead of building.
 *  [isDirectBuildAsk] keeps build asks on her own road (she
 *  builds them herself; a build ask is never delegated, by
 *  the owner's standing rule), and the PINPOINT RULE —
 *  [workerMailAllowed] +
 *  [PINPOINT_WORKER_TEXT] — governs any agent on a job, in
 *  the owner's refined order (2026-11-23 07:44 EST): (1) the
 *  vault first; (2) not there → create it / start the job;
 *  (3) then the web, for reference. Storage, email and
 *  conversations are not stops for a job. (The search-order
 *  behaviour freezes at build 58; this lane's implementation
 *  stands as its reference and evidence.)
 *
 *  D-2 ORDER + NO CODE IN CHAT (his correction, 07:20 EST:
 *  "I don't even want the code in the chat. If I ask for it,
 *  then yes.") — the delivery is the COMPLETE PACKAGE, handed
 *  over in the same turn: the installable APK, the app shown
 *  (the install card), and the full project kept as files —
 *  with zero code text in the chat. [chatCodeFindings] is the
 *  guard that flags code text in a delivery message;
 *  [deliveryGaps] is the checklist that names whatever piece
 *  of the package is missing; [projectFilesPresent] is the
 *  on-disk half of that checklist.
 */
object NovaAppBuild {

    // ---------- D-3: what road an ask takes ----------

    enum class Route { APK, WEB, NONE }

    /** Explicit web markers: any one of these in the ask
     *  means he asked for web, and web is what gets built.
     *  Matched on the lowercased ask. */
    private val WEB_MARKERS: List<String> = listOf(
        "web app", "webapp", "website", "web site", "webpage", "web page",
        "html page", "browser app", "web-based", "web based"
    )

    /** App words, word-bounded so "apple" / "apply" never
     *  read as "app". */
    private val APP_WORD: Regex = Regex("""\b(apps?|apk|android)\b""")

    /** The bare word "html", word-bounded: an ask that names
     *  HTML names the web road in words. */
    private val HTML_WORD: Regex = Regex("""\bhtml\b""")

    /** A build verb: the ask is to MAKE something. */
    private val BUILD_VERB: Regex = Regex("""\b(build|make|create)\b""")

    /**
     * The road an ask takes. WEB only on an explicit web
     * marker — he asked for web in words (a named web shape,
     * the bare word "html", or a build verb with
     * "interactive": an interactive artifact is her web
     * road's own shape, the in-chat interactive preview).
     * APK on any app word with no web marker: the bare word
     * "app" is an APK ask (his ruling: an app ask produces
     * the installable APK; no silent default to web, ever).
     * NONE when the ask names neither — not an app-build ask
     * at all.
     */
    fun routeFor(ask: String): Route {
        val t = ask.lowercase()
        if (WEB_MARKERS.any { t.contains(it) }) return Route.WEB
        if (HTML_WORD.containsMatchIn(t)) return Route.WEB
        if (BUILD_VERB.containsMatchIn(t) && t.contains("interactive")) return Route.WEB
        if (APP_WORD.containsMatchIn(t)) return Route.APK
        return Route.NONE
    }

    // ---------- D-4: direct builds + the pinpoint rule ----------

    /**
     * A DIRECT build ask: a build verb over something her
     * own build road makes (an app, a web artifact). Direct
     * build asks are built by Nova herself — they are never
     * staffed to a roster worker (D-4: his interactive-
     * calculator ask was handed to a "developer community
     * builder" who could only gather, never build — workers
     * are read-only — and who spent its rounds searching his
     * email for a spec that was already complete in the
     * chat). NovaChat.rosterStaffingBlock consults this
     * before any staffing engages.
     */
    fun isDirectBuildAsk(ask: String): Boolean {
        val t = ask.lowercase()
        if (!BUILD_VERB.containsMatchIn(t)) return false
        return routeFor(ask) != Route.NONE
    }

    /** Mail words in a JOB text: the job itself is a mail
     *  job, so mail tools are its work, not its fishing. */
    private val MAIL_WORD: Regex = Regex("""\b(e-mail|email|mail|inbox)\b""")

    /**
     * Whether a roster worker on this job may touch the mail
     * tools at all. The pinpoint rule (the owner's gate for
     * agent work, 2026-11-23, refined 07:44 EST): a job's
     * search order is the vault → create/start → the web for
     * reference — email is never a search stop for a job,
     * and phone storage is not a stop either. The one honest
     * exception is a job that IS a mail job (its text names
     * mail): there the mail tools are the work itself.
     * NovaChat.executeWorkerTool consults this for every
     * email_* branch.
     */
    fun workerMailAllowed(jobText: String): Boolean =
        MAIL_WORD.containsMatchIn(jobText.lowercase())

    /**
     * The pinpoint rule as the worker's standing text —
     * appended to every roster worker's system text by
     * NovaChat.runRosterWorker. It governs JOBS (building /
     * creating work an agent is put on); the Turn Gate's
     * chain for QUESTIONS (active chat → vault →
     * conversations → phone storage last) is a different
     * scope and stands as shipped — neither swallows the
     * other, and this text says so.
     */
    const val PINPOINT_WORKER_TEXT: String =
        "PINPOINT RULE — for this job, before any searching: the gate pinpoints where the job lives first, and its home is her memory vault. " +
            "The search order for a job is three steps and nothing else: (1) the memory vault first — if the work already stands there, work from what is there; " +
            "(2) if it does not stand there, the job CREATES it there — absence is a start order, never a wandering order; " +
            "(3) then the web, for more reference. " +
            "Email is not a search stop for a job, phone storage is not the next hop, and conversations are not a stop either — a spec the owner gave in chat is complete in the chat and is never hunted through his mail or his files. " +
            "(This is the rule for jobs. Questions she answers under the Turn Gate's own chain — that scope is separate and unchanged.)"

    // ---------- D-1: the named wall, per state ----------

    /**
     * The one plain-words wall + next step for a not-ready
     * builder state, or null when the builder is READY (no
     * wall). Composed over the ladder's own line
     * (NovaLinuxCore.userText) so NovaTurnWall.kindFor
     * classifies the text back to the state's wall kind —
     * the fixture pins that round-trip for all four not-ready
     * states, so a build blocked on any of them settles the
     * turn with the wall named instead of spinning.
     */
    fun wallLineFor(state: NovaLinuxCore.BuilderState): String? = when (state) {
        NovaLinuxCore.BuilderState.READY -> null
        NovaLinuxCore.BuilderState.NOT_SET_UP ->
            "Not built: her Linux isn't set up yet — that is the wall. " +
                "The setup is hers to run from chat (“run the phone builder setup”); the build waits until it lands, then runs. Nothing was submitted."
        NovaLinuxCore.BuilderState.SETTING_UP ->
            "Not built: her Linux is setting up — that is the wall. " +
                "The setup already running finishes on its own; the build waits until it lands, then runs. Nothing was submitted."
        NovaLinuxCore.BuilderState.SETUP_FAILED ->
            "Not built: her Linux didn't pass its self-test — that is the wall. " +
                "The setup record names the exact failing step; she re-runs the setup from chat (“run the phone builder setup”) and the build waits until it passes. Nothing was submitted."
        NovaLinuxCore.BuilderState.NO_ANSWER ->
            "Not built: her Linux hasn't answered her probe yet — that is the wall. " +
                "She probes again when one is due and reads the answer before building; she does not guess the state. Nothing was submitted."
        else ->
            "Not built: the builder isn't ready (it reads ${NovaLinuxCore.userText(state)}). Nothing was submitted."
    }

    // ---------- D-2: no code in chat ----------

    /** A line that is plainly source code or markup, not
     *  prose: a language keyword opening, a markup tag
     *  opening, or a brace-only line. Conservative on
     *  purpose — one such line is a mention; a RUN of them
     *  (or any fenced block) is code in the chat. */
    private val SOURCE_LINE: Regex = Regex(
        """^\s*(package\s|import\s|fun\s|val\s|var\s|class\s|object\s|public\s|private\s|protected\s|function\s|const\s|let\s|<!DOCTYPE|<html[\s>]|<head[\s>]|<body[\s>]|<div[\s>]|<script[\s>]|document\.|window\.|@\w+)"""
    )

    /**
     * Flag code text in a chat message: a fenced block
     * (``` … ```) anywhere in it, or a run of three or more
     * consecutive source-shaped lines. Returns one finding
     * per offence, in the claim-guard idiom (an empty list is
     * a clean message). Scoped by its callers to app-delivery
     * answers: the rule is that a BUILD's chat carries no
     * code — code he explicitly asks for in a later message
     * is a different turn and not this guard's subject.
     */
    fun chatCodeFindings(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val findings = ArrayList<String>()
        if (text.contains("```")) {
            findings.add("a fenced code block stands in the delivery text — on a build, code lives in the project files and enters the chat only when he asks for it")
        }
        var run = 0
        var runFound = false
        for (line in text.lines()) {
            if (SOURCE_LINE.containsMatchIn(line)) {
                run++
                if (run >= 3) { runFound = true; break }
            } else {
                run = 0
            }
        }
        if (runFound) {
            findings.add("a run of source-shaped lines stands in the delivery text — on a build, code lives in the project files and enters the chat only when he asks for it")
        }
        return findings
    }

    // ---------- D-2: the complete package ----------

    /**
     * The complete-package checklist (his words: "I want
     * everything"): the pieces an app delivery must have,
     * named for whichever are missing — an empty list is a
     * complete delivery. [apkVerified] is a VERIFIED
     * NovaDeliver receipt for the APK; [installCardShown] is
     * the app shown in chat (the delivery's install card);
     * [projectPresent] is [projectFilesPresent] over the
     * project the build ran; [deliveryText] is the chat text
     * the delivery rides in, checked by [chatCodeFindings].
     */
    fun deliveryGaps(
        apkVerified: Boolean,
        installCardShown: Boolean,
        projectPresent: Boolean,
        deliveryText: String
    ): List<String> {
        val gaps = ArrayList<String>()
        if (!apkVerified) gaps.add("the installable APK, verified from the file itself")
        if (!installCardShown) gaps.add("the app shown in chat (the install card) — he should never have to ask “let me see it”")
        if (!projectPresent) gaps.add("the full project kept as files with the build")
        if (chatCodeFindings(deliveryText).isNotEmpty()) gaps.add("the no-code rule: code text stands in the chat, and on a build it belongs in the project files unless he asks for it")
        return gaps
    }

    /**
     * The on-disk half of the package: the project stands
     * complete when its marker and manifest stand at its
     * root and at least one source file stands under src/ —
     * the shape the pipeline packaged from, kept whole for
     * him to take whenever he asks.
     */
    fun projectFilesPresent(projectDir: File): Boolean {
        if (!File(projectDir, "nova-apk.project").isFile) return false
        if (!File(projectDir, "AndroidManifest.xml").isFile) return false
        val src = File(projectDir, "src")
        if (!src.isDirectory) return false
        return src.walkTopDown().any { it.isFile && (it.name.endsWith(".kt") || it.name.endsWith(".java")) }
    }
}
