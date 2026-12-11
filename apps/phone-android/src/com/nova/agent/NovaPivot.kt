package com.nova.agent

/**
 * NovaPivot — vc106 (v15.5.19, "when she's blocked, she pivots"):
 * the ONE pure place that holds, for one wall, the read of what
 * he gave her + the alternatives her own documents back +
 * the composition that joins them to the wall line. Before
 * vc106 those three lived scattered across three files keyed
 * three different ways (the PermDoor diagnosis, the builder
 * narrations, the wall reports), and no wall path anywhere
 * read what he gave her or offered a road around the wall —
 * every blocked turn ended at the wall line.
 *
 * PURE: no Activity, no Android, no network, no execution.
 * The host fixture pins the table and the reader's exact
 * words. Consumers:
 *  - the deterministic doors (the /term chat door, the
 *    terminal panel, the build/status/toggle doors) compose
 *    a pivot in code at their settle funnels via [compose],
 *    with [readOf] as the read — the bounded reader below is
 *    the honest limit of what code can say about an arbitrary
 *    command without a brain;
 *  - the model road (NovaChat.runTurn's wall seam) attaches
 *    [alternativesFor]'s entries verbatim to the wall result
 *    and lets the brain do the genuine read with her tools.
 *
 * THE REALITY TABLE IS DATA, NOT STRUCTURE: every row is an
 * entry in [alternativesFor]'s `when`, each citing its
 * backing (a shipped document or a coded capability). An
 * alternative is offered only where a backing exists; rows
 * whose backing says NONE return an empty list and
 * [nearestTrueThingFor] names the nearest true thing, which
 * [compose] states plainly — never dressed as a choice.
 * vc107 retired the outside-builder rows by editing this
 * table's data when that bridge went, and added the inside-
 * engine (Linux) rows in their place; the mechanism does
 * not change.
 *
 * One wording law holds across the whole file:
 *  - A diagnosed wall line (the wall's own spoken line,
 *    carried by the caller) is carried VERBATIM into
 *    [compose]'s wallLine and is never reworded here;
 *    [compose] puts it first, untouched.
 */
object NovaPivot {

    /**
     * The walls the pivot knows — one key per row of the
     * reality table (drafts/pivot-behaviour-text.md §B).
     * The two toggle keys are the table's two toggle rows:
     * the terminal BLOCKED whose own evidence says the direct
     * route was never attempted (helper down — the helper-
     * start offer is real only there), and any other terminal
     * toggle BLOCKED (the direct route was attempted, so that
     * offer must NOT appear).
     * The three vc114 keys are the helper family's rows: a
     * permission-shaped wall met while the helper is not
     * running (HELPER_DOWN), a helper grant the platform
     * refused (GRANT_REFUSED_BY_PLATFORM), and a grant that
     * stands while the read behind it is still refused
     * (GRANTED_BUT_UNREADABLE — a diagnosis case, never a
     * grant to repeat).
     * The vc109 key is the picture door's row: a picture
     * ask that met no router key (IMAGE_NO_ROUTE) — its
     * roads are the router's, and the key is the wall.
     * The vc117 keys are the repo door's rows: a clone
     * that could not be reached at all (REPO_UNREACHABLE)
     * and a clone stopped by the network (REPO_NETWORK).
     */
    enum class Wall {
        LINUX_NOT_SET_UP,
        LINUX_SETUP_FAILED,
        LINUX_ENGINE_KILLED,
        TOGGLE_BLOCKED_HELPER_DOWN,
        TOGGLE_BLOCKED,
        HANDS_OFF,
        PERMISSION_DENIED,
        CONNECTION_SCAN_FAIL,
        CONNECTION_NOT_IMPLEMENTED,
        CONNECTION_NO_ROAD,
        DICTATION_ABSENT,
        SCREENSHOT_UNSUPPORTED,
        FLASHLIGHT_ABSENT,
        HELPER_DOWN,
        GRANT_REFUSED_BY_PLATFORM,
        GRANTED_BUT_UNREADABLE,
        IMAGE_NO_ROUTE,
        REPO_UNREACHABLE,
        REPO_NETWORK
    }

    /** His own tap on a toggle, in phone-settings.md's terms
     *  (the manual path, extended in this build to every
     *  kind): the state named as she reads it. */
    private const val OWN_TAP_ALTERNATIVE: String =
        "you flip it yourself in Quick Settings or on its Settings switch, and I name the state as I read it"

    /**
     * The reality table as data: the alternatives she may
     * offer for [wall], each in its documented form.
     * [goalOriented] is true when his goal at the wall is to
     * build or run something. No current row varies by it —
     * the inside-engine rows offer their road either way (a
     * Linux wall is only ever met on a build/run road) — and
     * the parameter stays because callers on both roads pass
     * it and the table may grow a goal-only row again. An
     * empty list means the table says NONE — [compose] then
     * speaks the plain no-alternative form.
     */
    fun alternativesFor(wall: Wall, goalOriented: Boolean = false): List<String> = when (wall) {
        // Backing: the NovaLinux setup door — the chat
        // status/setup door calls NovaLinux.submitSetup when
        // the engine's state ladder reads NOT_SET_UP. The
        // setup lives inside this app, in her own storage,
        // and is hers to run end to end (extraction + the
        // self-test): no grant, no outside app, no tap of his.
        Wall.LINUX_NOT_SET_UP -> listOf(
            "I run my Linux setup now — it lives inside this app, in my own storage, and running it is mine to do, with no tap needed from you"
        )
        // Backing: the NovaLinux setup record — a failed
        // setup leaves its diagnosis in the setup job's own
        // record (its log, read via NovaLinux.readLogTail,
        // and the core's failureHeadline), and setup re-runs
        // through the same setup door (submitSetup). The
        // offer is the debugging loop's form: read the
        // diagnosis first, name the failing step, re-run.
        Wall.LINUX_SETUP_FAILED -> listOf(
            "I read the setup's diagnosis from its own record, name the step that failed, and re-run the setup"
        )
        // Backing: the NovaLinux job record — a killed job's
        // status and log stay in her jobs folder (the
        // classifier's KILLED verdict is read from those
        // witnesses), and the job re-runs through the same
        // door that submitted it (submitBuild /
        // submitTermCommand).
        Wall.LINUX_ENGINE_KILLED -> listOf(
            "I open the job's record to see where it stopped, and re-run the job"
        )
        // Backing: direct-route.md — starting her direct route
        // is hers to drive. Present ONLY on this row: where the
        // direct route was attempted and failed, this offer is
        // false and the row below governs instead.
        // vc206 (B1): the direct-route start offer stood
        // first on this row — its backing (the helper's start
        // doors) is REMOVED whole, so the offer is gone; his
        // own tap is the row's road now, as on the row below.
        Wall.TOGGLE_BLOCKED_HELPER_DOWN -> listOf(
            OWN_TAP_ALTERNATIVE
        )
        Wall.TOGGLE_BLOCKED -> listOf(OWN_TAP_ALTERNATIVE)
        // Backing: NovaBridge.needHands — the BLOCKED string
        // itself names the chip; Android reserves the enable
        // step to him, she walks him to it.
        Wall.HANDS_OFF -> listOf(
            "I walk you to the enable step, where you turn on “Nova hands and eyes” — that switch is yours alone under Android's rules"
        )
        // Backing: the NovaBridge permission-denied family —
        // the cure (grant in Settings) rides in the wall
        // string; at his word she retries.
        Wall.PERMISSION_DENIED -> listOf(
            "you grant it in Settings, then say the word and I retry"
        )
        // Backing: connection.md's pairing rescues — the same
        // code pasted or typed, or captured as a photo and read
        // from the picture.
        Wall.CONNECTION_SCAN_FAIL -> listOf(
            "you paste or type the same NOVA1- code instead of scanning it",
            "you capture the code as a photo and I read it from the picture"
        )
        // connection.md: named not-implemented, a later build's
        // work — NONE.
        Wall.CONNECTION_NOT_IMPLEMENTED -> emptyList()
        // connection.md: no Tailscale, no road — NONE.
        Wall.CONNECTION_NO_ROAD -> emptyList()
        // NovaBridge dictation leg: no recognizer on this
        // device — NONE.
        Wall.DICTATION_ABSENT -> emptyList()
        // NovaAccessibilityService screenshot leg: below
        // API 30 there is no screenshot road — NONE.
        Wall.SCREENSHOT_UNSUPPORTED -> emptyList()
        // NovaBridge flashlight leg: the phone reports no
        // flashlight — NONE.
        Wall.FLASHLIGHT_ABSENT -> emptyList()
        // Backing: direct-route.md (vc114, this build) — her
        // direct route's start doors are hers to drive from
        // chat, the same start offer the toggle helper-down
        // row carries; behind it stands the Settings errand
        // for her own entry. A permission-shaped wall met
        // while the helper is down offers the helper start
        // first, never the Settings errand alone.
        // vc206 (B1): the direct-route start offer stood
        // first on this row too — removed with the helper
        // whole. The Settings errand is the row's road: a
        // permission-shaped wall offers his grant + her retry.
        Wall.HELPER_DOWN -> listOf(
            "you grant it in Settings › Apps › Nova › Permissions, then say the word and I retry"
        )
        // Backing: direct-route.md (vc114, this build) — the
        // helper's grant leg is an enumerated transaction
        // whose evidence is journalled; when the platform
        // refuses that leg, the one road left is his own
        // grant on her exact Settings entry (the entry named
        // Nova), after which she retries at his word.
        Wall.GRANT_REFUSED_BY_PLATFORM -> listOf(
            "you grant it in Settings › Apps › Nova › Permissions — the entry named Nova — then say the word and I retry"
        )
        // Backing: NovaDiagnose (vc114, this build) — a grant
        // that stands while the read is still refused is a
        // fault to diagnose, not a grant to repeat: her
        // diagnosis sessions work through her own records,
        // both permission witnesses among their cheap checks,
        // to find which side of the grant is lying.
        Wall.GRANTED_BUT_UNREADABLE -> listOf(
            "I open a diagnosis session and work through my own records to find which side of the grant is lying"
        )
        // Backing: the router's built-in key (vc118-A) —
        // the picture roads run on the router (its running
        // is the one predicate, NovaBrains.routerCanRun),
        // and the router's key is baked into the build:
        // there is no key for the user to save, so the row's
        // one road is the pick — /model, which now routes
        // to Settings › Providers API. (vc109's /key
        // alternative died with the /key door, vc118-A
        // Track A §6.3.)
        Wall.IMAGE_NO_ROUTE -> listOf(
            "you open /model and pick the Nova router — it now routes to Settings › Providers API, and the picture roads run through the router, so it has to be the picked brain"
        )
        // Backing: NONE — the repo door clones anonymously,
        // and anonymous git cannot distinguish a missing
        // repo from a private one; no credential road
        // exists in her documents for reaching either.
        Wall.REPO_UNREACHABLE -> emptyList()
        // Backing: the repo door's clone leg (vc117, this
        // build) — a network-stopped clone is retried the
        // same way a permission wall is retried at his
        // word: the clone itself is hers to run again.
        Wall.REPO_NETWORK -> listOf(
            "I retry the clone"
        )
    }

    /**
     * The nearest true thing for a wall whose table row is
     * NONE, stated as a statement (never an equivalent, never
     * a choice) — [compose] appends it after the plain
     * no-alternative form. Null for every wall that has
     * offerable alternatives.
     */
    fun nearestTrueThingFor(wall: Wall): String? = when (wall) {
        Wall.CONNECTION_NOT_IMPLEMENTED ->
            "What the connection carries today is pairing, state and presence: I can open it, hold it, show its state and close it."
        Wall.CONNECTION_NO_ROAD ->
            "The connection only ever travels over your Tailscale — there is no second road to your PC in my documents today."
        Wall.DICTATION_ABSENT ->
            "You can type the message instead — typing needs no recognizer."
        Wall.SCREENSHOT_UNSUPPORTED ->
            "There is no other way for me to take a screenshot on this phone — screenshots through my hands need Android 11 (API 30) or newer."
        Wall.FLASHLIGHT_ABSENT ->
            "This phone reports no flashlight hardware, so there is nothing for me to switch on."
        Wall.REPO_UNREACHABLE ->
            "The nearest true thing: I can clone any public repo the moment you send its link, and I can read anything you send me as files."
        else -> null
    }

    /**
     * The three-part composition, in her voice:
     *  1. [wallLine] VERBATIM first — a diagnosed line is
     *     never reworded, and nothing here re-promises what
     *     the wall ruled out.
     *  2. [read] — the read of what he gave her (on the door
     *     road, [readOf]'s output), appended as-is; null or
     *     blank omits the part (a read she did not do is
     *     never claimed).
     *  3. The offers as ONE question: a single alternative is
     *     asked directly ("Shall I …?" / "Will you …?");
     *     several are named and closed with the one question.
     *     With NO alternatives, the plain no-alternative form
     *     stands instead, plus [nearestTrueThing] as a
     *     statement — no question is faked where there is
     *     nothing to choose.
     */
    fun compose(
        wallLine: String,
        read: String?,
        alternatives: List<String>,
        nearestTrueThing: String? = null
    ): String {
        val sb = StringBuilder(wallLine)
        if (!read.isNullOrBlank()) {
            sb.append(' ').append(read.trim())
        }
        if (alternatives.isEmpty()) {
            sb.append(" There's no other road in my documents for this one today.")
            if (!nearestTrueThing.isNullOrBlank()) {
                sb.append(' ').append(nearestTrueThing.trim())
            }
        } else if (alternatives.size == 1) {
            sb.append(' ').append(questionFor(alternatives[0]))
        } else {
            sb.append(" From here the roads are: ")
            sb.append(alternatives.joinToString("; ") { it.trim().trimEnd('.') })
            sb.append(". Which shall it be?")
        }
        return sb.toString()
    }

    /** One alternative, asked as one question in her voice:
     *  her own acts are "Shall I …?", his are "Will you …?". */
    private fun questionFor(alternative: String): String {
        val f = alternative.trim().trimEnd('.')
        return when {
            f.startsWith("I ") -> "Shall I " + f.substring(2) + "?"
            f.startsWith("you ") -> "Will you " + f.substring(4) + "?"
            else -> "Shall I $f?"
        }
    }

    // ------------------------------------------------------------
    // The bounded pure reader (design §3.1 / draft §C)
    // ------------------------------------------------------------

    /**
     * Read a command string as written — names ONLY what the
     * string itself shows, from a bounded vocabulary:
     *  - the program it runs;
     *  - a download (curl/wget + the URL's host), and whether
     *    what it downloads is a script (a .sh address);
     *  - a pipe into a shell (downloaded code runs on arrival);
     *  - an install verb (pkg/apt/install + the package);
     *  - a clone (git clone + the repo host);
     *  - a named file.
     * Outside the vocabulary it reads honestly as "a command
     * for <program>", with no invented purpose. The reader
     * never fetches and never executes, and the read says so:
     * it is a read of the thing as written, never a claim that
     * anything was fetched, opened or run.
     */
    fun readOf(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) {
            return "There was nothing to read — the input that hit the wall was empty."
        }
        val segments = splitPipeline(text).map { tokenize(it) }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            return "There was nothing to read — the input that hit the wall was empty."
        }
        // A bare link or a bare file name is not a command;
        // read it as what it is, still without fetching/opening.
        if (segments.size == 1 && segments[0].size == 1) {
            val only = segments[0][0]
            val host = hostOf(only)
            if (host != null) {
                return "What you gave me, as written, is a link to `$host` — I haven't fetched it; this read is of the address as written."
            }
            if (looksLikeFile(only)) {
                return "What you gave me, as written, is the file `$only`, named as written — I haven't opened it."
            }
        }
        val first = segments[0]
        val program = programOf(first)

        // Download: the first curl/wget segment carrying a URL.
        var downloadProgram: String? = null
        var downloadHost: String? = null
        var downloadScript = false
        for (seg in segments) {
            val p = programOf(seg)
            if (p == "curl" || p == "wget") {
                val url = seg.firstOrNull { hostOf(it) != null }
                if (url != null) {
                    downloadProgram = p
                    downloadHost = hostOf(url)
                    downloadScript = url.substringBefore('?').substringBefore('#')
                        .lowercase().endsWith(".sh")
                    break
                }
            }
        }
        // Pipe into a shell: a later segment whose program is a shell.
        val shellProgram = segments.drop(1).map { programOf(it) }
            .firstOrNull { it in SHELL_PROGRAMS }
        // Clone: a git segment with the clone verb.
        var cloneHost: String? = null
        var isClone = false
        for (seg in segments) {
            if (programOf(seg) == "git" && seg.any { it.equals("clone", ignoreCase = true) }) {
                isClone = true
                cloneHost = seg.firstOrNull { hostOf(it) != null }?.let { hostOf(it) }
                    ?: seg.firstOrNull { it.contains("@") && it.contains(":") }
                        ?.let { hostOf(it) }
                break
            }
        }
        // Install: an install verb with its package.
        var installProgram: String? = null
        var installPackage: String? = null
        for (seg in segments) {
            val pIdx = programIndex(seg)
            val vIdx = seg.indexOfFirst { it.equals("install", ignoreCase = true) }
            if (vIdx > pIdx) {
                installProgram = programOf(seg)
                installPackage = seg.drop(vIdx + 1)
                    .firstOrNull { !it.startsWith("-") && hostOf(it) == null }
                break
            }
        }
        // A named file, from the first segment past its program.
        val namedFile = first.drop(programIndex(first) + 1)
            .firstOrNull { hostOf(it) == null && looksLikeFile(it) }

        val body = when {
            downloadProgram != null && shellProgram != null -> {
                val what = if (downloadScript) "a script" else "a file"
                val gloss = if (downloadScript) {
                    "an installer script from that site, run the moment it arrives"
                } else {
                    "downloaded code from that site, run the moment it arrives"
                }
                "a `$downloadProgram` download of $what from `$downloadHost`, piped straight into `$shellProgram` — in plain words: $gloss; nothing of it has been read beyond its address"
            }
            isClone -> {
                if (cloneHost != null) "a `git` clone of a repository from `$cloneHost`"
                else "a `git` clone of a repository"
            }
            installProgram != null -> {
                if (installPackage != null) "a `$installProgram` command to install the package `$installPackage`"
                else "a `$installProgram` install command"
            }
            downloadProgram != null -> {
                val what = if (downloadScript) " of a script" else ""
                "a `$downloadProgram` download$what from `$downloadHost`; nothing of it has been fetched — this read is of the command as written"
            }
            else -> {
                val sb = StringBuilder("a command for `$program`")
                if (namedFile != null) sb.append(", naming the file `$namedFile`")
                if (shellProgram != null) {
                    sb.append(", piped straight into `$shellProgram`")
                } else {
                    val next = segments.drop(1).map { programOf(it) }.firstOrNull()
                    if (next != null) sb.append(", piped into `$next`")
                }
                sb.toString()
            }
        }
        return "What you gave me, as written, is $body."
    }

    private val SHELL_PROGRAMS = setOf("bash", "sh", "zsh", "dash", "ksh")

    private val FILE_EXTENSIONS = setOf(
        "txt", "md", "sh", "py", "json", "apk", "zip", "pdf", "csv", "log",
        "properties", "xml", "html", "jpg", "jpeg", "png", "mp3", "mp4"
    )

    /** Split a command into its pipeline segments on '|',
     *  honouring single/double quotes (a '|' inside quotes is
     *  text, not a pipe). */
    private fun splitPipeline(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        for (ch in text) {
            when {
                quote != null -> {
                    cur.append(ch)
                    if (ch == quote) quote = null
                }
                ch == '\'' || ch == '"' -> {
                    quote = ch
                    cur.append(ch)
                }
                ch == '|' -> {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
        }
        out.add(cur.toString())
        return out
    }

    /** Split one segment into tokens on whitespace, honouring
     *  quotes; the quotes themselves are dropped. */
    private fun tokenize(segment: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var inToken = false
        for (ch in segment) {
            when {
                quote != null -> {
                    if (ch == quote) quote = null else cur.append(ch)
                    inToken = true
                }
                ch == '\'' || ch == '"' -> {
                    quote = ch
                    inToken = true
                }
                ch.isWhitespace() -> {
                    if (inToken) {
                        out.add(cur.toString())
                        cur.setLength(0)
                        inToken = false
                    }
                }
                else -> {
                    cur.append(ch)
                    inToken = true
                }
            }
        }
        if (inToken) out.add(cur.toString())
        return out
    }

    /** The index of the program token in a segment: the first
     *  token, stepped over a leading `sudo`. */
    private fun programIndex(tokens: List<String>): Int =
        if (tokens.size > 1 && tokens[0] == "sudo") 1 else 0

    /** The program a segment runs: its program token, reduced
     *  to the bare name (any path it was invoked by is not
     *  part of the name). */
    private fun programOf(tokens: List<String>): String {
        if (tokens.isEmpty()) return ""
        return tokens[programIndex(tokens)].substringAfterLast('/')
    }

    /** The host a URL token names, or null when the token is
     *  not a URL. Handles the scheme form (https://host/…)
     *  and git's scp form (git@host:path). Names the host
     *  only — never fetches anything. */
    private fun hostOf(token: String): String? {
        val schemeIdx = token.indexOf("://")
        if (schemeIdx >= 0) {
            val rest = token.substring(schemeIdx + 3)
            val host = rest.takeWhile { it != '/' && it != '?' && it != '#' }
                .substringAfterLast('@').substringBefore(':')
            return host.ifEmpty { null }
        }
        if (token.contains("@") && token.contains(":")) {
            val host = token.substringAfter('@').substringBefore(':')
                .takeWhile { it != '/' }
            return host.ifEmpty { null }
        }
        return null
    }

    /** Whether a token names a file as written: a path shape
     *  (contains '/', or starts '~'), or a name carrying a
     *  known file extension. Flags and bare words are not
     *  files. */
    private fun looksLikeFile(token: String): Boolean {
        if (token.startsWith("-") || token.isEmpty()) return false
        if (token.contains('/') || token.startsWith("~")) return true
        val ext = token.substringAfterLast('.', "").lowercase()
        return ext.isNotEmpty() && ext != token.lowercase() && ext in FILE_EXTENSIONS
    }
}
