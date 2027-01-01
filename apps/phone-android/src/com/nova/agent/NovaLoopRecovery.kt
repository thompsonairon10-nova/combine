package com.nova.agent

import org.json.JSONObject

/**
 * NovaLoopRecovery — §LOOP-RECOVERY (vc216 amendment 2, owner
 * order 2026-12-01 21:59 EST: "Implement the missing
 * progress-based loop recovery"; his clarification of
 * 21:59–22:01 EST is the design heart: Nova must measure
 * PROGRESS, not just repetition).
 *
 * THE DEFECT OF RECORD. On his phone she went back and forth
 * 8 times correcting a diff. Every attempt differed a little —
 * different arguments, different error texts — so the shipped
 * guards never fired: NovaLoop.Guard keys on the BYTE-IDENTICAL
 * (call, result) pair; NovaTurnWall classifies only capability
 * walls; NovaLoopHarness keys its two-hit cap on classified
 * wall kinds and its fuse on data novelty. An ordinary failure,
 * retried with fresh paperwork against an UNMOVED world, was
 * counted nowhere. She burned to the round cap and the turn
 * settled with the cap line.
 *
 * THE MEASURE (RP-216-L1). Progress is a property of the
 * WORLD's footprint, never of the paperwork:
 *  - for a file-working attempt, the footprint is the hash of
 *    each target file's bytes BEFORE and AFTER the attempt
 *    (the wiring resolves and hashes; this file stays pure);
 *  - for a phone_hands attempt, the footprint is the screen
 *    signature — the normalized result's hash, so a fresh
 *    timestamp or id on the same screen never dresses a
 *    return as a new screen;
 *  - where no footprint can be measured, the fallback of the
 *    order's own text: the failure's IDENTITY moved (its kind
 *    + its normalized first error line — a build error that
 *    moved is convergence; an identical identity is not).
 * A failure is read through the standing classifiers
 * (NovaLoopHarness.failureKind, the shell exit-state forms,
 * NovaLoop.outcomeOk) — never through identical arguments or
 * identical error text.
 *
 * THE RECOVERY. Per (tool, target) — the attempt's OBJECT —
 * the Tracker counts CONSECUTIVE failures without verified
 * progress. At [FAILURE_STREAK_LIMIT]:
 *  - if the turn's recovery budget stands, the failed
 *    APPROACH — (tool, target, method); the method is the
 *    shell verb / the tool's action — is closed for the turn
 *    at the funnel door, the budget is spent, and the owner's
 *    directive ([PIVOT_DIRECTIVE], verbatim, RP-216-L3) is
 *    handed to the wiring to inject as a code-attached note;
 *  - if the budget is spent, the verdict is Blocked and the
 *    wiring settles the turn naming the exact blocker.
 * A different method on the same target is admitted (its
 * failures feed the same target streak); the same method
 * re-dressed stays closed; NEW EVIDENCE — any call returning
 * new non-error data after the closure — reopens a closed
 * approach. The streak resets ONLY on verified progress
 * (RP-216-L2's companion: progress resets streaks, never the
 * budget).
 *
 * THE BUDGET (RP-216-L2, owner addition 2026-12-01 22:01
 * EST). [MAX_RECOVERY_PIVOTS] = 1 per turn, compile-time, no
 * runtime door — she can't loosen it. His reason, of record:
 * otherwise Nova could loop indefinitely by switching between
 * different failing methods. Method A fails twice → pivot →
 * method B fails twice → NO second pivot: the turn settles
 * BLOCKED. The round cap stands unchanged behind all of it
 * as the final safety.
 *
 * WHAT THIS IS NOT. Walls are not attempts (RP-216-L4): a
 * wall-classified result belongs to the wall seam, which
 * settles or pivots it before this Tracker is ever noted;
 * refusals are calls that never ran and are neutral here.
 * The Tracker never rewinds (RP-216-L5): the Guard's
 * rollbackTo discards reasoning on an exact repeat, but the
 * attempts happened in the world, and un-seeing them would
 * let a rewind launder a streak. The Tracker is a val inside
 * NovaLoop.Guard — born and dies with the turn by
 * construction, so a new request starts with clean recovery
 * state (the owner's verification case g).
 */
object NovaLoopRecovery {

    /** The owner's directive, verbatim (owner order
     *  2026-12-01 21:59 EST, item 6 of his implementation
     *  list). Injected into the planning context as a
     *  code-attached note when a retry path closes. Never
     *  edited, never paraphrased (RP-216-L3). */
    const val PIVOT_DIRECTIVE: String =
        "The previous action failed to make progress. Do not repeat the same action " +
            "or navigation sequence. Inspect the current state, identify the obstacle, " +
            "and select a different supported method. Verify the result before continuing."

    /** Consecutive no-progress failures of one (tool,
     *  target) that close the approach and fire the pivot
     *  (or, the budget spent, settle the turn). */
    const val FAILURE_STREAK_LIMIT: Int = 2

    /** THE TURN RECOVERY BUDGET: pivots one turn may spend.
     *  Compile-time; no runtime door. One — the owner's
     *  worked example is the specification (RP-216-L2). */
    const val MAX_RECOVERY_PIVOTS: Int = 3 // Allow additional supported approaches before settling.

    // ---------- the attempt's object (target) ----------

    /** Arg fields that name an attempt's object outright,
     *  in the order they are read. "query" stands last: a
     *  search's object IS its query — a different query is a
     *  different approach, the same query retried is the
     *  same one. */
    private val TARGET_ARG_KEYS: List<String> =
        listOf("path", "file", "target", "filename", "doc", "document", "query")

    /** File extensions that make a command token an
     *  INSTRUMENT rather than the object — the patch she
     *  applies, the log she tees to, the patch's own
     *  leftovers. The object is what the instrument works
     *  ON. */
    private val INSTRUMENT_EXTS: Set<String> =
        setOf("patch", "log", "tmp", "rej", "orig", "idsig", "bak")

    /** Files that commands commonly rewrite as diagnostic or
     *  packaging noise. Their changing bytes cannot prove the
     *  underlying build or edit made progress. Patch files stay
     *  measurable because editing a patch can be real progress. */
    private val NON_PROGRESS_EXTS: Set<String> =
        setOf("log", "tmp", "rej", "orig", "idsig", "bak")

    private val FILE_TOKEN_RE =
        Regex("""[A-Za-z0-9_./~+\-]+\.[A-Za-z]{1,6}""")

    /** The file-shaped tokens a shell command names, in
     *  order, quotes and trailing punctuation stripped. */
    fun namedFilesIn(command: String): List<String> {
        val out = mutableListOf<String>()
        for (m in FILE_TOKEN_RE.findAll(command)) {
            val tok = m.value.trim('"', '\'', '`', ',', ';', ')', '(', ':')
            if (tok.length >= 3 && tok.contains('.') && !tok.startsWith(".")) {
                if (tok !in out) out.add(tok)
            }
        }
        return out
    }

    private fun extOf(path: String): String =
        path.substringAfterLast('.', "").lowercase()

    /** The shell command a call carries (the tool's own arg
     *  names: "command", else "cmd"). */
    fun commandOf(argsJson: String): String {
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            return ""
        }
        return args.optString("command", "").ifEmpty { args.optString("cmd", "") }
    }

    /** Shell cwd from the explicit field or a leading cd command. */
    private fun workingDirOf(argsJson: String): String {
        val args = try { JSONObject(argsJson) } catch (e: Exception) { JSONObject() }
        val explicit = args.optString("cwd", "").trim()
        if (explicit.isNotEmpty()) return explicit
        val prefix = Regex("""^\s*cd\s+(?:'([^']+)'|"([^"]+)"|([^;&\s]+))""")
            .find(commandOf(argsJson)) ?: return ""
        return prefix.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    private fun pathFromShellHome(path: String, cwd: String): String {
        val p = path.trim()
        if (p.startsWith("/")) return p
        val base = cwd.trim().trimEnd('/')
        return if (base.isEmpty() || base == "." || p == base || p.startsWith("$base/")) p else "$base/$p"
    }

    /**
     * THE ATTEMPT'S OBJECT — what the attempt is working ON,
     * as a stable key:
     *  - an explicit path/file/target arg wins (the path as
     *    given, trimmed);
     *  - phone_hands works on the screen: the constant
     *    "screen";
     *  - shell: the primary file the command names — the
     *    first (sorted) NON-instrument named file; when only
     *    instruments are named, the first instrument; when
     *    no file is named, the command's working directory
     *    (or her Linux home), not the changing command text;
     *  - any other tool: its "command" arg when it carries
     *    one (same shell rule), else "" — the tool itself is
     *    the target, and the streak is per-tool.
     */
    fun targetKeyOf(tool: String, argsJson: String): String {
        val resolved = NovaBrains.resolveToolName(tool)
        if (resolved == "phone_hands") return "screen"
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            null
        }
        if (args != null) {
            for (k in TARGET_ARG_KEYS) {
                val v = args.optString(k, "").trim()
                if (v.isNotEmpty()) return v
            }
        }
        val command = commandOf(argsJson)
        if (command.isNotBlank()) {
            val named = namedFilesIn(command)
            val objects = named.filter { extOf(it) !in INSTRUMENT_EXTS }
            val cwd = workingDirOf(argsJson)
            if (objects.isNotEmpty()) return pathFromShellHome(objects.sorted().first(), cwd)
            if (named.isNotEmpty()) return pathFromShellHome(named.first(), cwd)
            val explicitCwd = args?.optString("cwd", "")?.trim().orEmpty()
            val cdPrefix = Regex("""^\s*cd\s+(?:'([^']+)'|"([^"]+)"|([^;&\s]+))""")
                .find(command)
            val commandCwd = cdPrefix?.let {
                it.groupValues.drop(1).firstOrNull { group -> group.isNotEmpty() }.orEmpty()
            }.orEmpty()
            val dir = explicitCwd.ifEmpty { commandCwd }.ifEmpty { "home" }
            return "shell-dir:" + dir.replace(Regex("/+$"), "").ifEmpty { "/" }
        }
        return ""
    }

    /**
     * THE ATTEMPT'S METHOD — HOW the object was worked, as a
     * stable key: for shell, the command's verb (its first
     * token; for git, verb + subcommand — "git apply" is a
     * different method from "git status"); for any other
     * tool, its "action" arg when it carries one, else "".
     * A closure is on (tool, target, method): re-dressing
     * the same method (a different patch file under the same
     * verb) keeps the closure; a different verb reopens.
     */
    fun methodKeyOf(tool: String, argsJson: String): String {
        val command = commandOf(argsJson)
        if (command.isNotBlank()) {
            // The verb is the command's own first program —
            // a leading "cd <dir> &&" (her shell starts in
            // her home; jobs cd first) and leading VAR=value
            // assignments are the road to the verb, not the
            // method.
            var body = command.trim()
            val cd = Regex("""^cd\s+\S+\s*(&&|;)\s*""")
            while (cd.containsMatchIn(body)) body = cd.replace(body, "")
            val tokens = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
                .dropWhile { it.contains('=') && !it.startsWith("-") }
            if (tokens.isEmpty()) return ""
            val verb = tokens[0].substringAfterLast('/')
            return if (verb == "git" && tokens.size > 1) "git " + tokens[1] else verb
        }
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            null
        }
        return args?.optString("action", "")?.trim() ?: ""
    }

    /** Every file whose bytes are the attempt's measurable
     *  state: for shell, named files except generated
     *  diagnostic/package noise (an edited patch stays in,
     *  because changing the patch can be real progress); for
     *  an explicit-path tool, that path; otherwise none. */
    fun stateFilesOf(tool: String, argsJson: String): List<String> {
        val command = commandOf(argsJson)
        if (command.isNotBlank()) {
            val cwd = workingDirOf(argsJson)
            return namedFilesIn(command)
                .filter { extOf(it) !in NON_PROGRESS_EXTS }
                .map { pathFromShellHome(it, cwd) }
        }
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        for (k in TARGET_ARG_KEYS) {
            val v = args.optString(k, "").trim()
            if (v.isNotEmpty()) return listOf(v)
        }
        return emptyList()
    }

    /**
     * THE STATE FOOTPRINT of an attempt: one hash per state
     * file the wiring could read (its [hashOf] resolves a
     * named path to a content fingerprint, or null when the
     * file cannot be read), joined in named order. "" when
     * nothing could be measured — the failure-identity
     * fallback then governs (RP-216-L6). phone_hands carries
     * no file state: its footprint is the screen signature,
     * read from the result at note time.
     */
    fun stateFootprint(tool: String, argsJson: String, hashOf: (String) -> String?): String {
        if (NovaBrains.resolveToolName(tool) == "phone_hands") return ""
        val parts = mutableListOf<String>()
        for (f in stateFilesOf(tool, argsJson)) {
            val h = try {
                hashOf(f)
            } catch (e: Exception) {
                null
            }
            if (h != null) parts.add("$f=$h")
        }
        return parts.joinToString("|")
    }

    /** The screen signature of a phone_hands result: the
     *  normalized result's hash (NovaLoopHarness.normalizeData
     *  strips timestamps and id-shaped tokens, so the same
     *  screen re-served never hashes as a new one). A proxy
     *  for the screen — the drive-internal field signature
     *  (NovaPhoneHands.driveSigOf) governs within one drive
     *  run; this is the across-calls turn-level read
     *  (RP-216-L6 iii). */
    fun screenSigOf(resultText: String): String =
        NovaLoop.sha256Hex(NovaLoopHarness.normalizeData(resultText))

    // ---------- failure: classification + identity ----------

    /**
     * The failure KIND of a result, or "" when the result
     * did not fail. Read through the standing classifiers —
     * never through the arguments or the error text's exact
     * bytes: NovaLoopHarness.failureKind (the wall kind when
     * the wall classifier knows it — but walls are filtered
     * by the caller before this is consulted — else the
     * generic error head, digits normalized), the shell
     * exit-state forms (a failed/killed shell names its own
     * head), and NovaLoop.outcomeOk as the floor (a wall, a
     * refusal-shaped or unknown-tool result is not a
     * success). A still-running shell is NOT a failure: the
     * job lives on in her Linux and a later step reads it.
     */
    fun failureKindOf(resultText: String): String {
        // The shell's exit-state head is authoritative for
        // shell-shaped results: the result OPENS with the
        // exit state, and its tail can carry any words at
        // all (a successful command whose output speaks of
        // failures is still a success — exit 0 said so).
        val t = resultText.trimStart()
        if (t.startsWith("Shell command finished")) return ""
        if (t.startsWith("Shell command is still running")) return ""
        if (t.startsWith("Shell command failed")) return NovaRustRecovery.failure(t)
        if (t.startsWith("Shell command was killed")) return "error:shell command killed"
        NovaLoopHarness.failureKind(resultText).let { if (it.isNotEmpty()) return it }
        if (!NovaLoop.outcomeOk(resultText)) return "error:not-ok"
        return ""
    }

    /** The failure's IDENTITY for the unmeasurable-state
     *  fallback: its kind + its first error-shaped line,
     *  normalized (digits folded, whitespace collapsed) so
     *  a re-stamped or re-numbered serving of the SAME
     *  failure keeps one identity, and a genuinely different
     *  failure reads as a different one. */
    fun failureIdentityOf(resultText: String): String {
        val kind = failureKindOf(resultText)
        val line = resultText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() } ?: ""
        val norm = line.lowercase()
            .replace(Regex("[0-9]+"), "#")
            .replace(Regex("\\s+"), " ")
            .take(64)
        return "$kind|$norm"
    }

    // ---------- the texts ----------

    /** The door-closed refusal for a closed approach: the
     *  call already failed twice without progress on this
     *  turn, by this method, with nothing new in hand.
     *  Starts "Not run —" so the standing reads
     *  (NovaLoop.outcomeOk, NovaLoopHarness.isRefusal) take
     *  it as a refusal — neutral everywhere it flows back. */
    fun doorClosedText(tool: String, targetKey: String): String =
        "Not run — that approach is closed for the rest of this turn: $tool" +
            (if (targetKey.isNotEmpty()) " on $targetKey" else "") +
            " already failed twice without making progress, and the same method " +
            "with nothing new in hand would hit the same wall. A different method " +
            "stays open, and new evidence (read the target, check the state) " +
            "reopens this one. Don't retry this approach."

    /** The code-attached note the pivot leaves in the turn's
     *  messages (the rewindNote mould): the frame is code's
     *  — it names the closed path — and the directive inside
     *  it is the owner's text, verbatim (RP-216-L3). */
    fun pivotNote(tool: String, targetKey: String, kind: String = ""): String =
        "[LOOP RECOVERY — attached by code, not a new conversation: $tool" +
            (if (targetKey.isNotEmpty()) " on $targetKey" else "") +
            " has failed twice without progress, so that approach is closed " +
            "until new evidence arrives. Inspect the exit status and first diagnostic. " +
            (if (tool == "shell") NovaRustRecovery.nextCheck(kind) else "") +
            "Prefer an authorized read-only check or a different tool. " + PIVOT_DIRECTIVE + "]"

    /** The BLOCKED settle line: the budget is spent and a
     *  second method has failed twice — the turn ends
     *  naming the exact blocker (the tool, its object, and
     *  the failure's kind; the failure's own words stand in
     *  the steps and the tool record, per the NovaFailureTell
     *  mould — BUILD 67: the answer names the class, the
     *  records carry the exactness). */
    fun blockedLine(tool: String, targetKey: String, kind: String): String =
        "I couldn’t complete this task after trying different approaches: " +
            "$tool" + (if (targetKey.isNotEmpty()) " on $targetKey" else "") +
            " kept failing ($kind) without progress, and the recovery limit was reached. " +
            "The exact failure stands " +
            "in the steps above and in my tool record. What's done is in the steps above."

    /** The funnel door: the refusal when this call's
     *  approach stands closed on [tracker] at the evidence
     *  the turn currently holds; null when it may proceed. */
    fun doorRefusalFor(tracker: Tracker, tool: String, argsJson: String): String? {
        val resolved = NovaBrains.resolveToolName(tool)
        val target = targetKeyOf(resolved, argsJson)
        val method = methodKeyOf(resolved, argsJson)
        return if (tracker.approachClosed(resolved, target, method)) {
            doorClosedText(resolved, target)
        } else {
            null
        }
    }

    // ---------- the per-turn tracker ----------

    /**
     * The per-turn recovery record. Pure state — the wiring
     * (NovaChat) performs the file hashing, the journal
     * writes, the note injection and the settle; the Tracker
     * decides. One Tracker per turn, held inside
     * NovaLoop.Guard; it is never rewound (RP-216-L5).
     */
    class Tracker {

        /** What noting an executed attempt decided. */
        sealed class Decision {
            object Continue : Decision()

            /** The streak reached the limit with budget
             *  standing: the approach is closed, the budget
             *  is spent — the wiring injects [pivotNote] and
             *  breaks the round so the brain re-plans. */
            data class Pivot(val tool: String, val targetKey: String, val kind: String = "") : Decision()

            /** The streak reached the limit with the budget
             *  spent: the wiring settles the turn with
             *  [blockedLine] — [kind] is the last failure's
             *  kind, the blocker the settle names. */
            data class Blocked(val tool: String, val targetKey: String, val kind: String) : Decision()
        }

        private class Streak {
            var count: Int = 0
            var lastFailureIdentity: String = ""
            val failures = mutableMapOf<String, Int>()
            fun failed(method: String): Int {
                count = (failures[method] ?: 0) + 1
                failures[method] = count
                return count
            }

            /** methodKey -> the evidence sequence at closure.
             *  An approach reopens when the turn's evidence
             *  has moved past the sequence it closed at. */
            val closedMethods = mutableMapOf<String, Int>()
        }

        private val streaks = mutableMapOf<String, Streak>()

        /** callKey -> hash of the last NEW data it returned
         *  (the harness's novelty read, kept here so evidence
         *  is this file's own record). */
        private val seenEvidence = linkedSetOf<String>()
        val evidence: Set<String> get() = seenEvidence.toSet()
        val progressCount: Int get() = evidenceSeq
        private fun remember(value: String): Boolean {
            if (!seenEvidence.add(NovaLoop.sha256Hex(value))) return false
            failedRoutes.clear()
            methodClosures.clear()
            evidenceSeq++
            return true
        }

        /** Screen signatures visited this turn (phone_hands). */
        private val visitedScreens = mutableSetOf<String>()

        /** Monotonic evidence sequence: incremented whenever
         *  any call returns new non-error data. A closure
         *  records the sequence; new evidence is any later
         *  increment. */
        private var evidenceSeq: Int = 0
        // Persist fingerprints only. Raw tool arguments and diagnostics stay out of the queue.
        private val failedRoutes = linkedSetOf<String>()
        private val methodClosures = linkedSetOf<String>()
        private fun route(tool: String, target: String, method: String) =
            NovaLoop.sha256Hex(listOf(tool,target,method).joinToString("|") { "${it.length}:$it" })
        fun checkpoint(): String = listOf(seenEvidence.takeLastDigests(256),
            failedRoutes.takeLastDigests(64), methodClosures.takeLastDigests(64)).joinToString(";")
        private fun Set<String>.takeLastDigests(limit: Int) = toList().takeLast(limit).joinToString(",")
        fun restore(value: String) {
            val fields = value.split(';')
            if (fields.size != 3 || value.length > 26000) return
            val valid = Regex("[0-9a-f]{64}")
            listOf(seenEvidence, failedRoutes, methodClosures).forEachIndexed { i, set ->
                set.addAll(fields[i].split(',').filter { valid.matches(it) })
            }
        }
        fun retryClosed(tool: String, args: String): Boolean {
            val resolved = NovaBrains.resolveToolName(tool)
            if (NovaLoop.callKey(resolved,args) in failedRoutes) return true
            if (methodClosures.isEmpty()) return false
            return route(resolved,targetKeyOf(resolved,args),methodKeyOf(resolved,args)) in methodClosures
        }

        /** Pivots spent this turn, against
         *  [MAX_RECOVERY_PIVOTS]. Never refills (RP-216-L2). */
        private var evidenceAtPivot = 0
        var pivotsSpent: Int = 0
            private set

        private fun key(tool: String, targetKey: String): String = "$tool|$targetKey"

        private fun streak(tool: String, targetKey: String): Streak =
            streaks.getOrPut(key(tool, targetKey)) { Streak() }

        /** The current consecutive no-progress failure count
         *  for (tool, target) — the fixture's probe. */
        fun streakOf(tool: String, targetKey: String): Int =
            streaks[key(NovaBrains.resolveToolName(tool), targetKey)]?.count ?: 0

        /** Whether (tool, target, method) stands closed at
         *  the turn's current evidence. */
        fun approachClosed(tool: String, targetKey: String, methodKey: String): Boolean {
            val st = streaks[key(tool, targetKey)] ?: return false
            val closedAt = st.closedMethods[methodKey] ?: return false
            return evidenceSeq <= closedAt
        }

        /** Note a new-data success's evidence movement: the
         *  call produced data this turn has not seen from it
         *  (normalized, so a re-stamped receipt is not new).
         *  Returns true when the evidence moved. */
        private fun noteEvidence(tool: String, argsJson: String, resultText: String): Boolean {
            val data = NovaLoopHarness.normalizeData(resultText)
            if (data.isBlank() || data.equals("ok", true) || data.equals("done", true) ||
                data.startsWith("Shell command is still running")) return false
            // A different invocation alone does not make an old result new.
            return remember("result:$tool:$data")
        }

        /** The streak decision at the limit, shared by every
         *  family: budget standing → close the method, spend
         *  the pivot, restart the streak for whatever method
         *  comes next; budget spent → Blocked. */
        private fun atLimit(
            st: Streak, tool: String, targetKey: String, methodKey: String, kind: String
        ): Decision {
            runCatching { NovaSelfRepair.recordFailure("$tool:$targetKey:$methodKey", kind) }
            val earned = evidenceSeq > evidenceAtPivot && pivotsSpent < MAX_RECOVERY_PIVOTS * 2
            return if (pivotsSpent < MAX_RECOVERY_PIVOTS || earned) {
                evidenceAtPivot = evidenceSeq
                pivotsSpent++
                st.closedMethods[methodKey] = evidenceSeq
                methodClosures.add(route(tool,targetKey,methodKey))
                st.failures.remove(methodKey)
                st.count = 0
                Decision.Pivot(tool, targetKey, kind)
            } else {
                Decision.Blocked(tool, targetKey, kind)
            }
        }

        /**
         * Note one executed attempt and decide. [preState] /
         * [postState] are the attempt's state footprints
         * (stateFootprint, the wiring's hashes) from before
         * and after it ran. Walls and refusals are answered
         * before this is called by the wiring's own seams,
         * and are re-guarded here: either reads as Continue
         * and moves nothing (RP-216-L4).
         */
        fun note(
            tool: String,
            argsJson: String,
            preState: String,
            postState: String,
            resultText: String
        ): Decision {
            val resolved = NovaBrains.resolveToolName(tool)
            // A shell's exit-state head is authoritative. Its output tail
            // is untrusted command text and can mention "permission denied"
            // or "refused" without making the call itself a wall.
            val shellFailure = resolved == "shell" &&
                (resultText.trimStart().startsWith("Shell command failed") ||
                    resultText.trimStart().startsWith("Shell command was killed"))
            // A killed shell is a wall in its own right. Do not let
            // its diagnostic tail count as a failed retry.
            if (resultText.trimStart().startsWith("Shell command was killed")) return Decision.Continue
            if (!shellFailure && NovaTurnWall.kindFor(resultText) != null) {
                failedRoutes.add(NovaLoop.callKey(resolved,argsJson))
                return Decision.Continue
            }
            if (!shellFailure && NovaLoopHarness.isRefusal(resultText)) return Decision.Continue
            val target = targetKeyOf(resolved, argsJson)
            val method = methodKeyOf(resolved, argsJson)
            val st = streak(resolved, target)
            val kind = failureKindOf(resultText)
            val failed = kind.isNotEmpty()
            if (failed) failedRoutes.add(NovaLoop.callKey(resolved,argsJson))

            // ---- phone_hands: the screen is the state ----
            if (resolved == "phone_hands") {
                if (failed) {
                    st.count++
                    st.lastFailureIdentity = failureIdentityOf(resultText)
                    return if (st.count >= FAILURE_STREAK_LIMIT) {
                        atLimit(st, resolved, target, method, kind)
                    } else {
                        Decision.Continue
                    }
                }
                val sig = screenSigOf(resultText)
                val fresh = sig.isNotEmpty() && sig !in visitedScreens
                if (fresh) {
                    visitedScreens.add(sig)
                    st.count = 0
                    st.lastFailureIdentity = ""
                    noteEvidence(resolved, argsJson, resultText)
                    return Decision.Continue
                }
                // A revisited screen: the call may have read
                // as success, but the navigation is circling
                // — no progress, and the streak advances
                // (the owner's case e: A→B→A→B).
                st.count++
                return if (st.count >= FAILURE_STREAK_LIMIT) {
                    atLimit(st, resolved, target, method,
                        if (kind.isNotEmpty()) kind else "error:no-progress")
                } else {
                    Decision.Continue
                }
            }

            // ---- the general family ----
            val changed = postState.isNotBlank() && postState != preState &&
                remember("state:$postState")
            if (!failed) {
                // A success: progress only when the world
                // moved (a measured footprint change) or the
                // call brought new data. Paperwork — an OK
                // result with neither — neither resets nor
                // advances the streak. The evidence note runs
                // on every success, progressed or not: new
                // data anywhere in the turn is what reopens a
                // closed approach.
                // A failed tool result is not new evidence, even when each
                // retry produces a different log tail. In particular, a
                // build failure must not reset its own no-progress streak
                // just because the compiler or packaging script emitted a
                // fresh diagnostic. File-state movement remains the proof
                // of progress for measurable attempts.
                val changedState = changed
                val newData = !changed && noteEvidence(resolved, argsJson, resultText)
                val progressed = changedState || newData
                if (progressed) {
                    st.failures.clear()
                    st.count = 0
                    st.lastFailureIdentity = ""
                }
                return Decision.Continue
            }
            // A changed diagnostic alone does not prove progress. A
            // measured state change can establish progress even when the
            // operation failed. Without a measurement, retain the streak.
            val identity = failureIdentityOf(resultText)
            val progressed = changed
            if (progressed) {
                st.failures.clear()
                st.count = 0
                st.lastFailureIdentity = identity
                return Decision.Continue
            }
            st.failed(method)
            st.lastFailureIdentity = identity
            return if (st.count >= FAILURE_STREAK_LIMIT) {
                atLimit(st, resolved, target, method, kind)
            } else {
                Decision.Continue
            }
        }
    }
}
