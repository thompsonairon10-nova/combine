package com.nova.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

/**
 * NovaReach — the reach layer (linuxaccess lane, 2026-11-22).
 *
 * WHY THIS FILE EXISTS (INVESTIG-REACH.md): her shell runs as the
 * app's uid with no storage model of its own, the photos leg checked
 * a permission modern Android can never grant (RC-1), the broad
 * all-files door was never wired (RC-2), and no code anywhere
 * classified a path before a job ran into its wall (RC-3). This
 * file is the one reach model: a pure core ([NovaReachCore]) that
 * classifies paths into zones, decides per access — REQUIRED vs
 * CONDITIONAL vs DYNAMIC (the owner's riders 1–8, DESIGN.md) — and
 * renders the decision log and the plain-words reports; and a thin
 * shell ([NovaReach]) that reads the live grant state, fires the
 * in-app asks, and journals the decisions. The shell never throws:
 * a state read that fails reads as its honest ungranted form.
 *
 * The honest boundary, in code as in words: her own storage is hers
 * (a refusal there is a defect, never an ask); shared storage and
 * photos open behind grants she asks for in-app; other apps'
 * private storage is sealed by Android for every app — a limit,
 * reported in the sealed wording, never a defect and never retried.
 */
object NovaReachCore {

    const val OWN_PACKAGE: String = "com.nova.agent"

    enum class Zone { HOME, APP_FILES, APP_EXTERNAL, MEDIA, SHARED, SEALED, UNKNOWN }
    enum class Necessity { REQUIRED, CONDITIONAL, DYNAMIC }
    enum class MediaState { FULL, PARTIAL, NONE }
    enum class Verdict { OPEN, ASK, SEALED, DEFERRED, HOME_REFUSED }
    enum class Miss { NONE, MISSING_INPUT, INVALID_TARGET }
    enum class Presence { PRESENT, NULL, EMPTY, ABSENT }

    /** The device roots a classification is judged against (pure
     *  data — the glue fills them from the real context; the
     *  fixture fills them with stand-ins). */
    data class Roots(
        val linuxRoot: String,
        val filesDir: String,
        val appExternal: String?,
        val sharedRoot: String,
        val ownPackage: String = OWN_PACKAGE
    )

    /** The live grant state, as data (the glue reads it; the
     *  fixture states it). */
    data class State(
        val sdkInt: Int,
        val allFiles: Boolean,
        val legacyStorage: Boolean,
        val media: MediaState
    )

    /**
     * One access a job may make. [path] is null while a DYNAMIC
     * access is unresolved; [rawExpr] is the expression/token as
     * written; [unresolvedVars] names what it waits on;
     * [rootHint] is a DYNAMIC access's known literal root prefix
     * (rider 3: the root may be judged, the fabricated full path
     * never is); [resolverOutput] / [defaultUsed] record the
     * substitution pair at the read point (rider 4); [miss]
     * distinguishes MISSING_INPUT from INVALID_TARGET (rider 5).
     */
    data class Access(
        val rawExpr: String,
        val path: String?,
        val necessity: Necessity,
        val branch: String = "",
        val unresolvedVars: List<String> = emptyList(),
        val rootHint: String? = null,
        val resolverOutput: String? = null,
        val defaultUsed: String? = null,
        val miss: Miss = Miss.NONE
    )

    data class Decision(
        val access: Access,
        val zone: Zone,
        val permState: String,
        val verdict: Verdict
    )

    // ------------------------------------------------------------
    // The permission pick (RC-1's root fix, pure)
    // ------------------------------------------------------------

    /** The media permission for the DEVICE's regime — the OS
     *  version decides, never the app's target (her target is
     *  pinned at 28 by the Linux foundation, which is what made
     *  the old target-gated pick a dead branch). */
    fun mediaPermFor(sdkInt: Int): String =
        if (sdkInt >= 33) "android.permission.READ_MEDIA_IMAGES"
        else "android.permission.READ_EXTERNAL_STORAGE"

    // ------------------------------------------------------------
    // Zones
    // ------------------------------------------------------------

    private fun under(path: String, root: String): Boolean =
        path == root || path.startsWith(root + "/")

    /** Classify one path string (pure). Sealed is judged before
     *  shared: another app's folder inside shared storage is
     *  sealed, not shared. Relative paths and $HOME / ~ forms
     *  resolve against her shell's cwd, which is always her
     *  Linux home. */
    fun zoneFor(path: String, roots: Roots): Zone {
        val p = path.trim()
        if (p.isEmpty()) return Zone.UNKNOWN
        if (!p.startsWith("/")) return Zone.HOME
        if (p.startsWith("\$HOME/") || p == "\$HOME" || p.startsWith("~/")) return Zone.HOME
        if (under(p, roots.linuxRoot)) return Zone.HOME
        // Another app's private roots, wherever they sit.
        for (base in listOf("/data/data/", "/data/user/0/", "/data/user/10/")) {
            if (p.startsWith(base)) {
                val pkg = p.removePrefix(base).substringBefore('/')
                return if (pkg == roots.ownPackage) Zone.APP_FILES else Zone.SEALED
            }
        }
        if (roots.appExternal != null && under(p, roots.appExternal)) return Zone.APP_EXTERNAL
        if (under(p, roots.filesDir)) return Zone.APP_FILES
        if (under(p, roots.sharedRoot)) {
            for (mid in listOf("/Android/data/", "/Android/obb/", "/Android/media/")) {
                if (p.startsWith(roots.sharedRoot + mid)) {
                    val pkg = p.removePrefix(roots.sharedRoot + mid).substringBefore('/')
                    return if (pkg == roots.ownPackage) Zone.APP_EXTERNAL else Zone.SEALED
                }
            }
            return Zone.SHARED
        }
        return Zone.UNKNOWN
    }

    /** Whether shared storage is open under [state] (pure). */
    fun sharedOpen(state: State): Boolean =
        if (state.sdkInt >= 30) state.allFiles else state.legacyStorage

    private fun permStateFor(zone: Zone, state: State): String = when (zone) {
        Zone.HOME, Zone.APP_FILES, Zone.APP_EXTERNAL -> "own"
        Zone.MEDIA -> when (state.media) {
            MediaState.FULL -> "media:full"
            MediaState.PARTIAL -> "media:partial"
            MediaState.NONE -> "media:none"
        }
        Zone.SHARED -> if (sharedOpen(state)) "all-files:granted" else "all-files:denied"
        Zone.SEALED -> "isolation"
        Zone.UNKNOWN -> "system"
    }

    // ------------------------------------------------------------
    // Decisions
    // ------------------------------------------------------------

    /** Decide one access (pure). The riders' rules, in order:
     *  her own zones always open; sealed blocks only a REQUIRED
     *  access up front (conditional/dynamic defer to the JIT
     *  check at materialization); an ungranted grant-zone blocks
     *  a REQUIRED access with an ask and defers the rest; a
     *  DYNAMIC access is judged at its known root only, never at
     *  a fabricated full path. */
    fun decideOne(access: Access, roots: Roots, state: State): Decision {
        if (access.necessity == Necessity.DYNAMIC && access.path == null) {
            val hint = access.rootHint
            if (hint != null) {
                val hz = zoneFor(hint, roots)
                if (hz == Zone.SHARED && !sharedOpen(state)) {
                    return Decision(access, hz, permStateFor(hz, state), Verdict.ASK)
                }
                return Decision(access, hz, permStateFor(hz, state), Verdict.DEFERRED)
            }
            return Decision(access, Zone.UNKNOWN, "capability-only", Verdict.DEFERRED)
        }
        val zone = if (access.path == null) Zone.UNKNOWN else zoneFor(access.path, roots)
        val perm = permStateFor(zone, state)
        val verdict = when (zone) {
            Zone.HOME, Zone.APP_FILES, Zone.APP_EXTERNAL, Zone.UNKNOWN -> Verdict.OPEN
            Zone.SEALED ->
                if (access.necessity == Necessity.REQUIRED) Verdict.SEALED else Verdict.DEFERRED
            Zone.MEDIA -> when (state.media) {
                MediaState.FULL, MediaState.PARTIAL -> Verdict.OPEN
                MediaState.NONE ->
                    if (access.necessity == Necessity.REQUIRED) Verdict.ASK else Verdict.DEFERRED
            }
            Zone.SHARED ->
                if (sharedOpen(state)) Verdict.OPEN
                else if (access.necessity == Necessity.REQUIRED) Verdict.ASK
                else Verdict.DEFERRED
        }
        return Decision(access, zone, perm, verdict)
    }

    fun decide(accesses: List<Access>, roots: Roots, state: State): List<Decision> =
        accesses.map { decideOne(it, roots, state) }

    /** The just-in-time check (pure): the same decision over a
     *  path at the moment it materializes, judged REQUIRED. */
    fun jitDecide(path: String, roots: Roots, state: State): Decision =
        decideOne(Access(rawExpr = path, path = path, necessity = Necessity.REQUIRED), roots, state)

    /** The first up-front block in a decision list (pure): the
     *  first ASK or SEALED verdict, in access order. */
    fun upfrontBlock(decisions: List<Decision>): Decision? =
        decisions.firstOrNull { it.verdict == Verdict.ASK || it.verdict == Verdict.SEALED }

    fun deferred(decisions: List<Decision>): List<Decision> =
        decisions.filter { it.verdict == Verdict.DEFERRED }

    // ------------------------------------------------------------
    // The decision log (rider 2's shape, extended by riders 3–5)
    // ------------------------------------------------------------

    fun decisionLogLine(jobId: String, d: Decision): String {
        val a = d.access
        val unresolved = if (a.unresolvedVars.isEmpty()) "-" else a.unresolvedVars.joinToString(",")
        val miss = if (a.miss == Miss.NONE) "-" else a.miss.name
        return "reach job=$jobId path=${a.path ?: "UNRESOLVED"} need=${a.necessity.name} " +
            "zone=${d.zone.name} perm=${d.permState} verdict=${d.verdict.name} " +
            "expr=${a.rawExpr} unresolved=$unresolved resolver=${a.resolverOutput ?: "-"} " +
            "default=${a.defaultUsed ?: "-"} miss=$miss"
    }

    fun decisionLog(jobId: String, decisions: List<Decision>): List<String> =
        decisions.map { decisionLogLine(jobId, it) }

    // ------------------------------------------------------------
    // Trace + presence (riders 6–8)
    // ------------------------------------------------------------

    fun presenceOf(value: String?, keyPresent: Boolean): Presence = when {
        !keyPresent -> Presence.ABSENT
        value == null -> Presence.NULL
        value.isEmpty() -> Presence.EMPTY
        else -> Presence.PRESENT
    }

    fun traceLine(
        jobId: String, field: String, seat: String,
        presence: Presence, value: String? = null
    ): String =
        "reach-trace job=$jobId field=$field at=$seat presence=${presence.name} value=${value ?: "-"}"

    /** Fields present outbound and absent inbound (pure) — the
     *  boundary drop set, in outbound order. */
    fun boundaryDrops(outbound: List<String>, inbound: Set<String>): List<String> =
        outbound.filter { it !in inbound }

    /** The drop seat in a presence trace (pure): the first seat
     *  whose presence is not PRESENT after a seat that was — the
     *  exact address of a field's disappearance (rider 6).
     *  Null when the field never dropped. */
    fun firstDropSeat(trace: List<Pair<String, Presence>>): String? {
        var seenPresent = false
        for ((seat, presence) in trace) {
            if (presence == Presence.PRESENT) seenPresent = true
            else if (seenPresent) return seat
        }
        return null
    }

    // ------------------------------------------------------------
    // Report wording (pinned shapes — DESIGN §4/§5)
    // ------------------------------------------------------------

    /** The sealed-path report (pure, pinned): names the path,
     *  names Android's isolation as the wall's owner, refuses
     *  the permission frame, offers no retry. Never contains
     *  "Permission denied" as its substance. */
    fun sealedText(path: String, alternative: String? = null): String {
        var s = "Not done: $path is inside another app's private storage. " +
            "Android keeps every app's private storage sealed from every other app — " +
            "that wall belongs to the system, not to Nova: it is not a missing permission, " +
            "it is not her failure, and no grant or setting opens it, so she stops there instead of retrying."
        if (alternative != null) s += " The reachable road is $alternative."
        return s
    }

    /** The up-front ask report for a grant zone (pure, pinned
     *  shape): what the job will touch, what is missing, that
     *  she has opened the system's screen, and his one tap. */
    fun askText(d: Decision): String {
        val where = d.access.path ?: d.access.rootHint ?: d.access.rawExpr
        return if (d.zone == Zone.MEDIA) {
            "Before I start: this job reads your photos ($where), and I don't have photo access yet. " +
                "I asked Android for it — grant it in the prompt, then ask me again and the job runs from the top."
        } else {
            "Before I start: this job will use $where in shared storage, and I don't have all-files access yet. " +
                "I have opened the system's All files access screen for Nova — grant it there with your one tap, " +
                "then ask me again and the job runs from the top."
        }
    }

    /** The self-check report lines (pure): what is open, what is
     *  walled, and the sealed limit stated once as a limit. */
    fun reportLines(state: State): List<String> {
        val lines = mutableListOf<String>()
        lines.add("My Linux home and my own app storage: open — they are mine; if anything there ever refuses me, that is a defect, not a permission.")
        lines.add(
            if (sharedOpen(state)) "Shared storage (the storage root, Downloads, Pictures, Documents): open."
            else "Shared storage: walled — I need All files access; I can open that system's screen for you, and your one tap there grants it."
        )
        lines.add(
            when (state.media) {
                MediaState.FULL -> "Photos: open (full access)."
                MediaState.PARTIAL -> "Photos: partly open — you selected some photos for me; the rest stay invisible until you widen it."
                MediaState.NONE -> "Photos: walled — I need photo access; I can ask Android for it in a prompt."
            }
        )
        lines.add("Other apps' private folders: sealed by Android for every app on the phone — a limit of the system, not a defect.")
        return lines
    }

    // ------------------------------------------------------------
    // Shell-command access extraction (pure)
    // ------------------------------------------------------------

    private val VAR_RE = Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)\}?""")
    private val PATH_TOKEN_RE = Regex("""[/\$~][^\s'";|&<>]*""")

    /**
     * Extract the accesses a shell command declares (pure).
     * Segments split at top-level `&&` / `;` / newlines are
     * REQUIRED; a segment behind `||` is CONDITIONAL (branch
     * "fallback") — it runs only when the earlier segment failed
     * (rider 2's branch rule). A token carrying a `$VAR` or a
     * command substitution is DYNAMIC: its raw expression and
     * unresolved variables are recorded, its known literal root
     * kept as [Access.rootHint], and its path left null — the
     * fabricated full path is never judged (riders 3–4).
     */
    fun extractAccesses(command: String): List<Access> {
        val out = mutableListOf<Access>()
        val seen = mutableSetOf<String>()
        var necessity = Necessity.REQUIRED
        var branch = ""
        var seg = StringBuilder()
        fun flush() {
            val text = seg.toString()
            seg = StringBuilder()
            for (m in PATH_TOKEN_RE.findAll(text)) {
                val tok = m.value.trimEnd('/', ')', '}', ',')
                if (tok.length < 2) continue
                val vars = VAR_RE.findAll(tok).map { it.groupValues[1] }.toList()
                val dynamic = vars.isNotEmpty() || tok.contains("$(") || tok.contains('`')
                val key: String
                val access: Access
                if (dynamic) {
                    val dollar = tok.indexOf('$')
                    val prefix = if (dollar > 0) tok.substring(0, dollar) else ""
                    val hint = if (prefix.startsWith("/") && prefix.contains('/')) prefix else null
                    key = "dyn:$tok:$necessity"
                    access = Access(
                        rawExpr = tok, path = null, necessity = Necessity.DYNAMIC,
                        branch = branch, unresolvedVars = vars, rootHint = hint
                    )
                } else {
                    key = "path:$tok:$necessity"
                    access = Access(rawExpr = tok, path = tok, necessity = necessity, branch = branch)
                }
                if (seen.add(key)) out.add(access)
            }
        }
        var i = 0
        var quote: Char? = null
        while (i < command.length) {
            val c = command[i]
            if (quote != null) {
                seg.append(c)
                if (c == quote) quote = null
                i++
                continue
            }
            when {
                c == '\'' || c == '"' -> { quote = c; seg.append(c); i++ }
                command.startsWith("||", i) -> { flush(); necessity = Necessity.CONDITIONAL; branch = "fallback"; i += 2 }
                command.startsWith("&&", i) -> { flush(); necessity = Necessity.REQUIRED; branch = ""; i += 2 }
                c == ';' || c == '\n' -> { flush(); necessity = Necessity.REQUIRED; branch = ""; i++ }
                else -> { seg.append(c); i++ }
            }
        }
        flush()
        return out
    }

    // ------------------------------------------------------------
    // Post-run classification (the JIT moment + the home defect)
    // ------------------------------------------------------------

    /**
     * Classify a settled job's log tail against its pre-flight
     * decisions (pure): a "Permission denied" line naming a
     * DEFERRED path is that path's just-in-time moment (its
     * [jitDecide] verdict); a refusal naming one of her own
     * zones is HOME_REFUSED — a defect, reported as one. Lines
     * that name neither produce nothing.
     */
    fun classifyRunReach(
        logTail: String,
        decisions: List<Decision>,
        roots: Roots,
        state: State
    ): List<Decision> {
        if (!logTail.contains("Permission denied")) return emptyList()
        val out = mutableListOf<Decision>()
        val deferredPaths = deferred(decisions).mapNotNull { it.access.path }.toSet()
        for (line in logTail.lines()) {
            if (!line.contains("Permission denied")) continue
            for (m in PATH_TOKEN_RE.findAll(line)) {
                val tok = m.value.trimEnd('/', ')', '}', ',', ':')
                if (tok.length < 2 || tok.contains('$')) continue
                val zone = zoneFor(tok, roots)
                when {
                    zone == Zone.HOME || zone == Zone.APP_FILES || zone == Zone.APP_EXTERNAL ->
                        out.add(
                            Decision(
                                Access(rawExpr = tok, path = tok, necessity = Necessity.REQUIRED),
                                zone, "own", Verdict.HOME_REFUSED
                            )
                        )
                    tok in deferredPaths -> out.add(jitDecide(tok, roots, state))
                }
            }
        }
        return out.distinctBy { it.access.path }
    }
}

/**
 * The thin Android shell over [NovaReachCore]: live state reads,
 * the in-app asks, the journal, and the two consumer seams (the
 * shell tool's pre-flight and the device_files shared wall).
 * Every function is fail-soft: a read that throws reads as its
 * honest ungranted form, never as a guessed grant.
 */
object NovaReach {

    /** Pre-flight outcome for the shell door: [blockText] non-null
     *  means do not submit — the text is the whole report. */
    data class Outcome(
        val blockText: String?,
        val decisions: List<NovaReachCore.Decision>,
        val deferredNotes: List<String>
    )

    fun roots(ctx: Context): NovaReachCore.Roots = NovaReachCore.Roots(
        linuxRoot = try { NovaLinux.rootDir(ctx).absolutePath } catch (t: Throwable) { "/nonexistent/linux" },
        filesDir = try { ctx.filesDir.absolutePath } catch (t: Throwable) { "/nonexistent/files" },
        appExternal = try { ctx.getExternalFilesDir(null)?.absolutePath } catch (t: Throwable) { null },
        sharedRoot = try {
            Environment.getExternalStorageDirectory().absolutePath
        } catch (t: Throwable) {
            "/storage/emulated/0"
        }
    )

    fun state(ctx: Context): NovaReachCore.State {
        val sdk = Build.VERSION.SDK_INT
        val allFiles = try {
            sdk >= 30 && Environment.isExternalStorageManager()
        } catch (t: Throwable) {
            false
        }
        fun granted(perm: String): Boolean = try {
            ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
        val legacy = granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val media = when {
            granted(Manifest.permission.READ_MEDIA_IMAGES) -> NovaReachCore.MediaState.FULL
            granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") -> NovaReachCore.MediaState.PARTIAL
            sdk < 33 && legacy -> NovaReachCore.MediaState.FULL
            else -> NovaReachCore.MediaState.NONE
        }
        return NovaReachCore.State(sdk, allFiles, legacy, media)
    }

    /** Fire the all-files ask from inside the app: the system's
     *  own screen for HER package, the general screen as fallback.
     *  Returns true when a screen was dispatched — never a claim
     *  that anything was granted; the state re-read decides. */
    fun askAllFiles(ctx: Context): Boolean {
        val act = NovaMainActivity.current
        fun fire(intent: Intent): Boolean = try {
            if (act != null) act.startActivity(intent)
            else ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (t: Throwable) {
            false
        }
        val pkg = Uri.parse("package:" + ctx.packageName)
        if (Build.VERSION.SDK_INT >= 30) {
            if (fire(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg))) return true
            if (fire(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))) return true
        }
        return false
    }

    /** Fire the media ask through the shipped per-feature door. */
    fun askMedia(ctx: Context): Boolean = try {
        NovaMainActivity.current?.requestPermissions(
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
            ),
            7791
        )
        NovaMainActivity.current != null
    } catch (t: Throwable) {
        false
    }

    private fun fireAsk(ctx: Context, d: NovaReachCore.Decision) {
        when (d.zone) {
            NovaReachCore.Zone.MEDIA -> askMedia(ctx)
            else -> askAllFiles(ctx)
        }
    }

    /**
     * The shell tool's pre-flight: extract, decide, journal the
     * decision log + the trace seats, and — on an up-front block —
     * fire the ask (for an ASK) and return the report text.
     * Sealed returns its report with no ask fired: no ask exists.
     */
    fun preflightShell(ctx: Context, jobId: String, command: String): Outcome {
        val st = state(ctx)
        val rts = roots(ctx)
        try {
            NovaJournal.write(
                "reach", "trace",
                NovaReachCore.traceLine(
                    jobId, "command", "source",
                    NovaReachCore.presenceOf(command, true), null
                )
            )
        } catch (t: Throwable) {
        }
        val accesses = NovaReachCore.extractAccesses(command)
        val decisions = NovaReachCore.decide(accesses, rts, st)
        try {
            for (line in NovaReachCore.decisionLog(jobId, decisions)) {
                NovaJournal.write("reach", "preflight", line)
            }
        } catch (t: Throwable) {
        }
        val block = NovaReachCore.upfrontBlock(decisions)
        if (block != null) {
            if (block.verdict == NovaReachCore.Verdict.ASK) fireAsk(ctx, block)
            val text = if (block.verdict == NovaReachCore.Verdict.SEALED) {
                NovaReachCore.sealedText(block.access.path ?: block.access.rawExpr)
            } else {
                NovaReachCore.askText(block)
            }
            return Outcome(text, decisions, emptyList())
        }
        val notes = NovaReachCore.deferred(decisions).map { d ->
            "Reach note: ${d.access.path ?: d.access.rawExpr} is conditional — if the job turns onto it, its check fires then."
        }
        return Outcome(null, decisions, notes)
    }

    /**
     * After a shell job settles: classify its log tail (the JIT
     * moment + the home-refusal defect), fire a JIT ask once when
     * a deferred path was touched and a grant can open it, and
     * return the lines to append to the job's result ("" when the
     * run's reach was clean).
     */
    fun afterRunShell(ctx: Context, decisions: List<NovaReachCore.Decision>, logTail: String): String {
        if (decisions.isEmpty()) return ""
        val st = state(ctx)
        val rts = roots(ctx)
        val hits = try {
            NovaReachCore.classifyRunReach(logTail, decisions, rts, st)
        } catch (t: Throwable) {
            emptyList()
        }
        if (hits.isEmpty()) return ""
        val lines = mutableListOf<String>()
        for (hit in hits) {
            try {
                NovaJournal.write("reach", "jit", NovaReachCore.decisionLogLine("shell-jit", hit))
            } catch (t: Throwable) {
            }
            when (hit.verdict) {
                NovaReachCore.Verdict.HOME_REFUSED ->
                    lines.add("Reach defect: ${hit.access.path} is inside my own storage and refused me — that is a defect in me, not a permission, and it is on record.")
                NovaReachCore.Verdict.SEALED ->
                    lines.add(NovaReachCore.sealedText(hit.access.path ?: hit.access.rawExpr))
                NovaReachCore.Verdict.ASK -> {
                    fireAsk(ctx, hit)
                    lines.add("Reach check, just in time: the job turned onto ${hit.access.path}, which needs a grant I don't have — I have opened the ask now; grant it and rerun, and that path opens.")
                }
                else -> {}
            }
        }
        return if (lines.isEmpty()) "" else "\n" + lines.joinToString("\n")
    }

    /** The device_files shared wall: for a path in shared storage
     *  with the grant missing, the up-front ask report (the ask
     *  fired); null when the path is reachable or not shared. */
    fun sharedWall(ctx: Context, path: String): String? {
        val st = state(ctx)
        val d = NovaReachCore.jitDecide(path, roots(ctx), st)
        if (d.zone != NovaReachCore.Zone.SHARED || d.verdict != NovaReachCore.Verdict.ASK) return null
        fireAsk(ctx, d)
        return NovaReachCore.askText(d)
    }

    /** The plain-words reach self-check (DESIGN §5). */
    fun report(ctx: Context): String =
        NovaReachCore.reportLines(state(ctx)).joinToString("\n")
}
