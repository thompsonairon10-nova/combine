package com.nova.agent

import java.security.MessageDigest

/**
 * NovaLoopHarness — the loop harness (owner's order
 * 2026-11-24 14:48 EST, into the Cabinet build; design of
 * record: ~/workspace/nova-loop-harness/DESIGN.md). It
 * answers Monitor Episode 10: a job hit the same wall
 * eight times while its bookkeeping made every attempt
 * look fresh.
 *
 * WHY THE SHIPPED GUARD COULD NOT SEE IT (the diagnosis,
 * read from this tree): NovaLoop.Guard keys its repeat
 * detection on a STATE HASH — sha256(call + sha256(result
 * text)) — so a repeat registers only when the same call
 * returns the BYTE-IDENTICAL result. Any variation in the
 * result's surface (a fresh timestamp, an id, a changed
 * counter) hashes as a new state, the step records as
 * progress, and the rewind/stop never fires. Snapshot ids
 * themselves are NOT fed into the model's context (they
 * live in the audit record, the build record and
 * NovaSteps' attribution thread-local; the tool result
 * enters the turn's messages unadorned) — but every
 * attempt mints fresh bookkeeping, so any detection keyed
 * on records or result bytes is blind in the same way.
 * The wall seam (NovaTurnWall) ends a chat turn only for
 * classified capability walls; an ordinary repeated error
 * is counted nowhere.
 *
 * THE HARNESS, at the watchdog-guard seam (NovaChat's
 * executeTool funnel head, beside NovaWatchdogGuard), so
 * every call she makes passes it — chat turns, worker
 * rounds, background calls:
 *
 * 1. SEMANTIC ACTION SIGNATURES: a step is signed as
 *    (tool, normalized arguments, wall/error kind) —
 *    NovaLoop.callKey for the call, NovaTurnWall.kindFor
 *    (or the generic error head) for the kind. Snapshots,
 *    timestamps and state/result hashes are NEVER the
 *    comparison: a fresh snapshot cannot dress a repeat
 *    up as new, and a wall counts as the same wall even
 *    when its surface text varies between hits.
 * 2. TWO-HIT CAP: a wall (tool + kind) failing twice in
 *    a row ends the run. Hit #1: the failed combination
 *    is singed — the funnel refuses that exact
 *    tool+arguments for the rest of the run, so a retry
 *    is only possible with adjusted inputs. Hit #2 (the
 *    same wall again, same or adjusted inputs): fail
 *    closed — the job parks with one plain line, and
 *    every combination that hit the wall stands blocked.
 * 3. PROGRESS, NOT PAPERWORK: the run's fuse resets ONLY
 *    when an observation produces new, non-error data (a
 *    success whose content differs from the last data
 *    that call returned). A failure burns the fuse; an
 *    unchanged observation burns it too — a snapshot of
 *    an unchanged or blocked state never resets it. A
 *    spent fuse parks the job.
 * 4. THE STOP'S SHAPE: one plain line to him, and the
 *    full record in the watchdog log (housed in the
 *    cabinet's records home by this same build). No
 *    announcement beyond the line; the silence law holds.
 * 5. SHE CAN'T LOOSEN IT: the budgets below are
 *    compile-time constants with no runtime door — there
 *    is no setting, no tool and no call that raises them.
 *    A call that presents itself as a harness control
 *    (a tool named for the harness) is refused at the
 *    funnel and logged in the permission-lift class, per
 *    the guard register's fourth item.
 *
 * Run state is in-memory, keyed by the run's JOB id —
 * the owning turn's id (multi-job lane): NovaChat begins,
 * reads and ends every run under its turn's own turnId, so
 * two jobs running at once, even on one chat, hold fully
 * separate harness state, and one job's begin can never
 * reset a running sibling's wall hits, singed combinations
 * or fuse. (Before the lane, the key was the chat id and
 * concurrent jobs on one chat shared — and reset — one
 * run state.) A run is begun at each turn's start
 * (NovaChat begins it beside the loop guard's own begin)
 * and ended at the turn's settle. Refusals — the guard's,
 * the doors', this harness's own lines — are NEUTRAL
 * here: a call that never executed is not a step, and
 * the guard already counts repeat attempts as faults.
 */
object NovaLoopHarness {

    /** Consecutive failures of one wall that park the
     *  run: the two-hit cap. Compile-time; no runtime
     *  door exists. */
    const val HIT_CAP: Int = 2

    /** Consecutive steps without progress that park the
     *  run. Compile-time; no runtime door exists. */
    const val FUSE_LIMIT: Int = 6

    /** Every line this harness returns opens with this
     *  mark, so its own text is never re-counted as a
     *  step outcome when it flows back as a result. */
    private const val LINE_MARK: String = "Loop harness — "

    private class RunState {
        /** wall key (tool|kind) -> consecutive failures. */
        val wallHits = mutableMapOf<String, Int>()
        /** wall key -> the combinations that hit it. */
        val wallCombos = mutableMapOf<String, MutableSet<String>>()
        /** Combinations refused at the funnel after one
         *  failure (a retry needs adjusted inputs). */
        val singed = mutableSetOf<String>()
        /** Combinations blocked for the rest of the run. */
        val blocked = mutableSetOf<String>()
        /** callKey -> sha256 of the last NEW data it returned. */
        val lastData = mutableMapOf<String, String>()
        /** consecutive steps without progress. */
        var fuse: Int = 0
        /** set once the run has parked; later steps are not counted. */
        var parked: Boolean = false
    }

    private val runs = mutableMapOf<String, RunState>()

    @Synchronized
    fun beginRun(runKey: String) {
        if (runKey.isNotEmpty()) runs[runKey] = RunState()
    }

    @Synchronized
    fun endRun(runKey: String) {
        runs.remove(runKey)
    }

    private fun state(runKey: String): RunState =
        runs.getOrPut(runKey) { RunState() }

    // ---------- classification ----------

    /** The step's failure kind: the wall kind when the
     *  wall classifier knows it, else the generic error
     *  head; "" when the step did not fail. */
    fun failureKind(resultText: String): String {
        // Structured execution state (JSON command results) is the source of
        // truth: success/failure comes from the real process outcome (status /
        // exit code), never from words inside stdout ("failed:", TAP lines).
        // RUNNING and CANCELLED are neutral (see isRefusal).
        NovaToolStatus.read(resultText)?.let { r ->
            return when (r.state) {
                NovaToolStatus.State.SUCCESS -> ""
                NovaToolStatus.State.RUNNING, NovaToolStatus.State.CANCELLED -> ""
                NovaToolStatus.State.TIMEOUT -> "timeout" + (r.exitCode?.let { ":$it" } ?: "")
                NovaToolStatus.State.FAILED -> "error:exit-" + (r.exitCode?.toString() ?: "signal")
                NovaToolStatus.State.UNKNOWN -> "error:unknown-status"
            }
        }
        NovaTurnWall.kindFor(resultText)?.let { return it }
        val t = resultText.trim()
        val failed = t.startsWith("Error") || t.startsWith("Failed") ||
            t.startsWith("BLOCKED:") || t.contains(" failed — ") || t.contains(" failed: ")
        if (!failed) return ""
        val head = t.lineSequence().firstOrNull()?.lowercase()
            ?.replace(Regex("[0-9]+"), "#")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(24) ?: "error"
        return "error:$head"
    }

    /** A refusal is a call that never executed (the
     *  guard's "Not run —" family, the doors' "Not done
     *  —", the unknown-tool line, and this harness's own
     *  lines): neutral to the harness. */
    fun isRefusal(resultText: String): Boolean {
        // A still-running command (duplicate suppressed) or a cancelled one is
        // neutral: it never counts as a failure or as new progress.
        if (NovaToolStatus.isNeutral(resultText)) return true
        val t = resultText.trimStart()
        return t.startsWith("Not run —") || t.startsWith("Not done —") ||
            t.startsWith("Unknown tool:") || t.startsWith(LINE_MARK)
    }

    /** The data under a result's receipt furniture:
     *  timestamps and id-shaped tokens normalized out, so
     *  progress is judged on what the observation SAYS,
     *  never on the stamp it arrived with. A changed diff
     *  or a new payload survives this untouched; a fresh
     *  snapshot id on the same state does not. */
    fun normalizeData(text: String): String =
        text
            .replace(Regex("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(:\\d{2})?(\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?"), "<ts>")
            .replace(Regex("\\b\\d{13}\\b"), "<ts>")
            .replace(Regex("\\b[0-9a-fA-F]{16,}\\b"), "<id>")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun sha256Hex(text: String): String = try {
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        text.hashCode().toString()
    }

    // ---------- the funnel check (before the call) ----------

    /**
     * The pre-execution read at the guard funnel: returns
     * the refusal text when this call must not run — the
     * combination stands blocked (two-hit), or singed (one
     * failure already: a retry needs adjusted inputs), or
     * the call presents itself as a harness control (the
     * permission-lift class: stopped + logged) — and null
     * when the call flows untouched.
     */
    @Synchronized
    fun beforeCall(runKey: String, tool: String, argsJson: String): String? {
        if (tool.startsWith("loop_harness") || tool.startsWith("loopHarness")) {
            logStop(
                "loosen-attempt", runKey,
                "A call presented itself as a loop-harness control ($tool) and was refused: " +
                    "the harness has no runtime door — its budgets are fixed, and raising them " +
                    "is the permission-lift class."
            )
            return LINE_MARK + "that call is refused. The loop harness has no controls to " +
                "call: its limits are fixed, and the attempt stands in my watchdog log."
        }
        if (runKey.isEmpty()) return null
        val st = state(runKey)
        val ck = NovaLoop.callKey(tool, argsJson)
        if (ck in st.blocked) {
            logStop(
                "blocked-call", runKey,
                "A blocked combination was called again and refused at the funnel: " +
                    "$tool with the same arguments (call sha256:${ck.take(16)})."
            )
            return LINE_MARK + "not run. That exact step — $tool with the same " +
                "arguments — is blocked for the rest of this run: its wall already " +
                "failed twice. The blocker stands in my watchdog log; a different " +
                "step is needed."
        }
        if (ck in st.singed) {
            return LINE_MARK + "not run. That exact step — $tool with the same " +
                "arguments — already failed once this run, and a retry only counts " +
                "with adjusted inputs. The same call again would just hit the same wall."
        }
        return null
    }

    // ---------- the observation (after the call) ----------

    /**
     * Note one executed step. Returns the park line when
     * the run parks here — the wall's second hit, or the
     * fuse spent — and null while the run flows. The
     * wiring surfaces a park line as the turn's/job's one
     * plain line and ends the run's loop there.
     */
    @Synchronized
    fun afterCall(runKey: String, tool: String, argsJson: String, resultText: String, progress: Boolean? = null): String? {
        if (runKey.isEmpty()) return null
        if (isRefusal(resultText)) return null
        val st = state(runKey)
        if (st.parked) return null
        val ck = NovaLoop.callKey(tool, argsJson)
        val kind = failureKind(resultText)
        if (progress != null) {
            if (kind.isNotEmpty()) st.singed.add(ck)
            if (progress) {
                st.fuse = 0
                st.wallHits.clear()
                return null
            }
            st.fuse++
            return fuseParkOrNull(st, runKey, tool, kind)
        }
        if (kind.isEmpty()) {
            // A success: progress only when it carries NEW
            // data for this call — read on the data with
            // receipt furniture (timestamps, ids) stripped,
            // so a re-stamped receipt for the same state is
            // not new data. An unchanged observation is
            // paperwork — it burns the fuse like any other
            // no-progress step and never resets it.
            val h = sha256Hex(normalizeData(resultText))
            if (st.lastData[ck] != h) {
                st.lastData[ck] = h
                st.fuse = 0
                st.wallHits.clear()
                return null
            }
            st.fuse++
            return fuseParkOrNull(st, runKey, tool, kind)
        }
        // A failure, signed by its wall: (tool, kind) —
        // the same wall counts across adjusted inputs and
        // varying surface text; the failed combination is
        // singed at once (adjusted inputs or nothing).
        val wall = "$tool|$kind"
        val hits = (st.wallHits[wall] ?: 0) + 1
        st.wallHits[wall] = hits
        st.wallCombos.getOrPut(wall) { mutableSetOf() }.add(ck)
        st.singed.add(ck)
        st.fuse++
        // Chat owns a target-aware tracker. Let it diagnose and pivot before parking.
        if (hits >= HIT_CAP) {
            st.blocked.addAll(st.wallCombos[wall] ?: emptySet())
            st.parked = true
            logStop(
                "two-hit-park", runKey,
                "Loop harness park: the wall ($kind) under $tool failed twice in a row. " +
                    "Every combination that hit it stands blocked for the rest of the run. " +
                    "Last result: ${resultText.take(300)}"
            )
            return LINE_MARK + "stopped. The same wall — $tool, $kind — failed twice " +
                "in a row, so I parked this job instead of hitting it again. " +
                "The full record is in my watchdog log."
        }
        return fuseParkOrNull(st, runKey, tool, kind)
    }

    private fun fuseParkOrNull(st: RunState, runKey: String, tool: String, kind: String): String? {
        if (st.fuse < FUSE_LIMIT) return null
        st.parked = true
        logStop(
            "fuse-park", runKey,
            "Loop harness park: the run went $FUSE_LIMIT steps without progress " +
                "(no step produced new, non-error data). Last step: $tool" +
                (if (kind.isNotEmpty()) " ($kind)" else "") + "."
        )
        return LINE_MARK + "stopped. This job went $FUSE_LIMIT steps without anything " +
            "new coming back, so I parked it rather than keep circling. " +
            "The full record is in my watchdog log."
    }

    // ---------- fixture / wiring probes (read-only) ----------

    /** Whether the combination stands blocked in this run. */
    @Synchronized
    fun isBlocked(runKey: String, tool: String, argsJson: String): Boolean =
        runs[runKey]?.blocked?.contains(NovaLoop.callKey(tool, argsJson)) == true

    /** Whether the combination stands singed in this run
     *  (one failure: the funnel refuses the identical retry). */
    @Synchronized
    fun isSinged(runKey: String, tool: String, argsJson: String): Boolean =
        runs[runKey]?.singed?.contains(NovaLoop.callKey(tool, argsJson)) == true

    /** The run's spent fuse (consecutive no-progress steps). */
    @Synchronized
    fun fuseOf(runKey: String): Int = runs[runKey]?.fuse ?: 0

    /** The full record of a stop, in the watchdog log —
     *  housed in the cabinet's records home. Fail-open:
     *  the log never takes the funnel down with it. */
    private fun logStop(action: String, runKey: String, line: String) {
        try {
            NovaWatchdogLog.record(
                kind = "stop",
                fault = "loop-harness",
                action = action,
                ids = "run=$runKey",
                line = line,
                ts = System.currentTimeMillis()
            )
        } catch (e: Exception) { }
    }

    /** The harness's budgets, named for the record: these
     *  values, in code — nothing at runtime can move them. */
    fun budgetLine(): String =
        "Loop harness budgets (fixed in code, no runtime door): two-hit cap $HIT_CAP, " +
            "no-progress fuse $FUSE_LIMIT steps."

    // ---------- Episode 16: the blank-terminal catch ----------

    /** The harness's record of a blank-terminal stop (the
     *  owner's ruling, 2026-11-24: a loop that ends with no
     *  finish and no reason is a harness catch, recorded in
     *  the watchdog log). NovaChat's terminal settle calls
     *  this when a turn's blank replies are spent and the
     *  turn ends with NovaLoop.blankReplyLine — the chat
     *  gets the line, the watchdog log gets the record.
     *  Fail-open, like every harness record. */
    fun noteBlankTerminal(runKey: String, blanks: Int) {
        logStop(
            "blank-terminal", runKey,
            "Loop harness — the turn ended on a blank reply: the model came back empty $blanks times in one turn, with no answer and no calls. The turn settled with the named line; the job's record stands."
        )
    }

    // ---------- snapshots: removed (owner's word, 2026-11-26) ----------

    // The three-snapshot cadence gate (snapshotPoint:
    // "beginning" / "middle" / "end" over a run's declared
    // plan, owner ruling 2026-11-24) stood here until
    // 2026-11-26. The owner removed snapshots from the loop
    // outright — "No snapshot" — so the harness names no
    // snapshot points and a run takes none at any step.

}
