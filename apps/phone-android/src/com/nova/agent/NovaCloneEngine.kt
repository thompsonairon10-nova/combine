package com.nova.agent

import java.io.File

/**
 * NovaCloneEngine — the CLONING ENGINE (build 97, item 15;
 * owner word 2026-11-29: "give nova a cloning engine as
 * well"). vc117 shipped the repo door: NovaRepoLink's
 * closed grammar, the clone job, the repos index. This is
 * the pure engine core that door and its siblings now
 * decide through — every decision the clone roads take is
 * made HERE, in one Android-free place, so the host
 * fixture can drive the whole road end to end:
 *
 *  - [plan]: the clone door's legs, in the door's own
 *    order — SSH form refused, already-held short-circuit
 *    (a repeat link NEVER re-clones), Linux state walls,
 *    the intake cap, the one-slot-plus-one-queue
 *    discipline, start.
 *  - [installPlan]: Amendment 3's install door — a held
 *    clone may be built exactly as cloned and installed,
 *    on the owner's word for that clone; her own source
 *    is refused by name (a changed her rides the
 *    self-build signing road, never this engine).
 *  - [classifyCloneFailure] / [commitOf]: the clone job
 *    log's readers — the failure wall (the shipped
 *    repo-unreachable / repo-network blockers, via
 *    NovaPivot's rows) and the landed commit, read from
 *    the log's own words exactly as the narration read
 *    them inline before this engine existed.
 *  - [inventory] / [measure]: the clone's file inventory
 *    (Amendment 1: the clone is EXACT and COMPLETE — the
 *    whole tree as it stands, UI and source alike — and
 *    the inventory is how that is proven, never assumed).
 *  - The self-clone constants (Amendment 4): her own
 *    carried source (vc125) clones through this same
 *    engine under the identity [SELF_IDENTITY], indexed
 *    and reviewed like any repo.
 *
 * Nothing here executes anything from a clone. The engine
 * decides, measures and reads; the clone itself is only
 * ever copied in whole by the composed job scripts and
 * read. Running a clone — building it for install — is
 * the install door, and only on the owner's word.
 */
object NovaCloneEngine {

    // ---------- the clone door's decision ----------

    /** The clone door's legs, in the order the door has
     *  always settled them. The door computes the inputs
     *  (the held entry's presence, her Linux's state, the
     *  intake's bytes, the slot) and acts on the plan; the
     *  decision itself lives here so it is one code path
     *  on the phone and in the fixture. */
    enum class Plan {
        REFUSE_SSH, ALREADY_HELD, LINUX_UNREADABLE, LINUX_NOT_READY,
        INTAKE_FULL, QUEUE, QUEUE_FULL, START
    }

    fun plan(
        sshOnly: Boolean,
        held: Boolean,
        linuxStateKnown: Boolean,
        linuxReady: Boolean,
        intakeBytes: Long,
        slotBusy: Boolean,
        queueOccupied: Boolean
    ): Plan = when {
        sshOnly -> Plan.REFUSE_SSH
        held -> Plan.ALREADY_HELD
        !linuxStateKnown -> Plan.LINUX_UNREADABLE
        !linuxReady -> Plan.LINUX_NOT_READY
        intakeBytes >= NovaArchive.REPO_INTAKE_CAP_BYTES -> Plan.INTAKE_FULL
        slotBusy && queueOccupied -> Plan.QUEUE_FULL
        slotBusy -> Plan.QUEUE
        else -> Plan.START
    }

    // ---------- the install door's decision (Amendment 3) ----------

    /** Installing a clone is the owner's word on a clone
     *  she holds: not held is a named refusal, her own
     *  source is refused by name (the signing road is not
     *  this engine's), then the builder's own walls, then
     *  the one-job discipline, then the build. */
    enum class InstallPlan {
        NOT_HELD, REFUSE_SELF, LINUX_UNREADABLE, LINUX_NOT_READY, BUSY, BUILD
    }

    fun installPlan(
        held: Boolean,
        isSelf: Boolean,
        linuxStateKnown: Boolean,
        linuxReady: Boolean,
        busy: Boolean
    ): InstallPlan = when {
        !held -> InstallPlan.NOT_HELD
        isSelf -> InstallPlan.REFUSE_SELF
        !linuxStateKnown -> InstallPlan.LINUX_UNREADABLE
        !linuxReady -> InstallPlan.LINUX_NOT_READY
        busy -> InstallPlan.BUSY
        else -> InstallPlan.BUILD
    }

    // ---------- the owner's-word grammars ----------

    /**
     * The install door's grammar, closed like the repo
     * grammar it rides: the WHOLE message is `install `
     * (or `install repo `) + one repo link NovaRepoLink
     * claims. Anything else is null and falls through —
     * a plain repo link never matches here (it carries no
     * prefix), and an install ask naming no repo link is
     * not this door's.
     */
    fun installMatch(raw: String): NovaRepoLink.Match? {
        val s = raw.trim()
        val low = s.lowercase()
        val rest = when {
            low.startsWith("install repo ") -> s.substring("install repo ".length).trim()
            low.startsWith("install ") -> s.substring("install ".length).trim()
            else -> return null
        }
        if (rest.isEmpty()) return null
        return NovaRepoLink.match(rest)
    }

    /**
     * The clone-herself ask (Amendment 4), a closed set
     * said to her about her own source: "clone yourself",
     * "clone your source", "clone nova", "clone my
     * source" (case-insensitive, one trailing sentence
     * mark forgiven). Anything else is not the ask.
     */
    fun isCloneSelfAsk(raw: String): Boolean {
        val n = raw.trim().lowercase().trimEnd('.', '?', '!')
        return n in setOf(
            "clone yourself", "clone your source", "clone nova", "clone my source"
        )
    }

    // ---------- her own source, as a repo identity (Amendment 4) ----------

    const val SELF_HOST = "self"
    const val SELF_PATH = "nova/nova"
    const val SELF_IDENTITY = "self/nova/nova"
    const val SELF_URL = "her carried source (vc125)"

    /** Her own source wearing the repo match's shape, so
     *  the whole engine — door, index, narration, review —
     *  takes it exactly like any repo. Its clone is a copy
     *  of the carried source tree (vc125), never a network
     *  fetch; [SELF_URL] names that truth where a clone
     *  URL would stand. */
    fun selfMatch(): NovaRepoLink.Match = NovaRepoLink.Match(
        host = SELF_HOST,
        path = SELF_PATH,
        name = SELF_PATH,
        cloneUrl = SELF_URL,
        identity = SELF_IDENTITY,
        form = NovaRepoLink.Form.WEB,
        sshOnly = false
    )

    fun isSelf(identity: String): Boolean =
        identity.equals(SELF_IDENTITY, ignoreCase = true)

    // ---------- the clone log's readers ----------

    /**
     * The wall a failed clone's log tail names, in the
     * narration's own words-before-engine: auth/existence
     * failures are REPO_UNREACHABLE (the shipped
     * repo-unreachable blocker), transport failures are
     * REPO_NETWORK (repo-network). No named wall in the
     * tail is null — an ordinary failure, reported as one.
     */
    fun classifyCloneFailure(logTail: String): NovaPivot.Wall? = when {
        logTail.contains("Authentication failed") || logTail.contains("could not read Username") ||
            logTail.contains("does not exist") -> NovaPivot.Wall.REPO_UNREACHABLE
        logTail.contains("Could not resolve") || logTail.contains("unable to access") ||
            logTail.contains("SSL certificate") || logTail.contains("Connection") ||
            logTail.contains("timed out") -> NovaPivot.Wall.REPO_NETWORK
        else -> null
    }

    /**
     * vc217 §CLONE-TELL: the tail's DECISIVE line — git's
     * own error line, the one her failure tell quotes. The
     * scan runs from the tail's end: the LAST line carrying
     * a failure marker wins (git states its verdict last);
     * no marker anywhere → the last non-blank line; an
     * empty tail → "". Pure; the caller scrubs + caps
     * through the payload door before the line enters a
     * record or a note.
     */
    fun decisiveLine(logTail: String): String {
        val lines = logTail.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        val markers = listOf(
            "fatal:", "error:", "Error", "failed", "Authentication",
            "could not", "Could not", "unable to", "does not exist",
            "Permission denied", "not found", "timed out", "Connection"
        )
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (markers.any { line.contains(it) }) return line
        }
        return lines.last()
    }

    /** The landed commit in a clone job's log: its last
     *  40-hex token (rev-parse's line for a repo clone;
     *  the tree fingerprint's line for a self clone — the
     *  self-clone script emits it in the same shape). */
    fun commitOf(logTail: String): String =
        Regex("""\b[0-9a-fA-F]{40}\b""").findAll(logTail).lastOrNull()?.value ?: ""

    // ---------- the clone's measure + inventory ----------

    /** Bytes + file count of a landed clone, walked off
     *  the tree itself (the narration's measure, moved
     *  here unchanged: every file under the root counts,
     *  git's own included — it is the holding's size). */
    fun measure(root: File): Pair<Long, Int> {
        var bytes = 0L
        var files = 0
        try {
            root.walkTopDown().forEach { f ->
                if (f.isFile) {
                    bytes += f.length()
                    files++
                }
            }
        } catch (e: Exception) {
        }
        return Pair(bytes, files)
    }

    /**
     * The clone's file inventory: every file under [root]
     * as a '/'-joined relative path, sorted, EXCLUDING
     * git's internals (.git/) — the repo's own files, UI
     * and source alike. Amendment 1's proof shape: this
     * list, set against the source tree's tracked list,
     * is what "exact and complete" means in a check.
     */
    fun inventory(root: File): List<String> {
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<String>()
        root.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = f.relativeTo(root).path.replace('\\', '/')
                if (rel != ".git" && !rel.startsWith(".git/")) out.add(rel)
            }
        }
        return out.sorted()
    }

    /** What [expected] names that [actual] does not hold
     *  — the completeness gap, named file by file. Empty
     *  is the exact-and-complete verdict. */
    fun missingFrom(expected: List<String>, actual: List<String>): List<String> {
        val held = actual.toSet()
        return expected.filter { it !in held }
    }

    /** A clone at/over the report line (250 MB) is named
     *  prominently — the size discipline's per-clone leg,
     *  beside NovaArchive's intake caps. */
    fun isBigClone(bytes: Long): Boolean = bytes > NovaArchive.REPO_REPORT_BYTES
}
