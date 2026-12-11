package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaBuildLoop — vc98 (owner steer 2026-11-19 13:28 EST): her
 * multi-step work / run machinery (NovaAutoRun) adopts the
 * owner's app-building loop (NOVA-APP-BUILDING-LOOP.md, the loop
 * of record). The loop's discipline, mapped onto a run:
 *
 *  1. GOAL PINNED FIRST: at run start the record captures the
 *     run's goal (its task text) and its acceptance checks. The
 *     checks are derived honestly from what the run machinery
 *     knows — the planned actions are the checks (recorded when
 *     the batch plan reaches [Record.recordPlan]); a run that
 *     begins with no plan yet records the goal and an EMPTY
 *     check list rather than inventing checks.
 *  2. ENVIRONMENT READ FIRST: at run start, her measured
 *     environment facts ([Env]: app version, OS / SDK level,
 *     device label, ABI) land in the record BEFORE the first
 *     work step. The facts arrive inside [Env] — this core holds
 *     no Android Context; the wiring in NovaAutoRun reads them
 *     from the tree's existing reads (PackageManager via the
 *     app context, android.os.Build statics — the same reads
 *     NovaSelfHeal's diagnosis symptom and NovaDeviceProfile
 *     already make). No new probe surface, no new permissions.
 *  3. SMALLEST SLICES, NO SNAPSHOTS: a run takes no snapshot
 *     at any step (owner's word, 2026-11-26: "No snapshot" —
 *     superseding the 2026-11-24 three-snapshot cadence and
 *     the vc97 run-start snapshot). A step's record carries
 *     snapshotId null + the standing note saying why — never
 *     a silent skip.
 *  4. TEST AS SHE GOES: a step's failure writes its REAL error
 *     text — the action record's detail, verbatim, no
 *     paraphrase, no smoothing — into the record AND into the
 *     error journal (NovaLog, the write path NovaErrorJournal
 *     reads), plus a NovaJournal line (kind "build-loop").
 *  5. BREAKS DROP INTO THE DEBUGGING LOOP: a step failure
 *     (outcome FAIL-BLOCKED or REFUSED — the run's hard
 *     failures; UNCONFIRMED / HANDED-OFF / NEEDS-OWNER are
 *     owner-or-handoff states, not machinery failures, and are
 *     recorded as steps and named as gaps without a diagnosis)
 *     starts a NovaDiagnose session whose symptom is the
 *     failing step + its real error text, and the record cites
 *     the diagnosis id. Bounded: starting the session IS the
 *     drop-in — no test loop runs here and the run never waits
 *     on the diagnosis; the run's own failure handling
 *     continues exactly as it did before this component.
 *  6. SIDE EFFECTS: at run end, the acceptance checks pinned
 *     at the start are re-read against the run's action records
 *     and the record states which were re-checked and which
 *     could not be. Honest scope: this is a re-READ, never a
 *     re-execution — re-running phone actions at settle would
 *     repeat their side effects, so a check whose step never
 *     ran or left no record is named as not re-checked, never
 *     assumed.
 *  7. FINAL REPORT: [Record.finish] composes the loop's
 *     closing statement — what ran, what didn't, gaps named —
 *     which NovaAutoRun appends to the run's completion
 *     reporting (its own journal line, the run record, and this
 *     record). Existing report text is never rewritten.
 * Loop steps 8 (polish and package) and 10 (repeat per feature)
 * belong to her builder and to the next run respectively, not
 * to a single automation run; they are named here so the gap is
 * on the record rather than implied covered.
 *
 * A build record is one JSON file under
 *     <storeDir>/archive/builds/<runId>.json
 * (the vc97 archive home beside diagnoses/ and snapshots/),
 * re-saved at every step and journalled at every step through
 * NovaJournal (kind "build-loop"), in the vc97 components'
 * idiom: dir-based seam, total functions — a failure reads as
 * null / a recorded note, never as an exception escaping,
 * because this path is consulted from failure handling itself.
 * Device proof is PENDING for everything here — code-level
 * claims only.
 */
object NovaBuildLoop {

    // ---------- the record shapes ----------

    /** Step 2 of the loop: her measured environment, read first.
     *  Filled by the caller's existing reads (see the header);
     *  an unreadable fact arrives as its honest fallback string
     *  ("unknown…") or 0 / empty, never as a guess. */
    data class Env(
        val appVersion: String,
        val osVersion: String,
        val sdkInt: Int,
        val deviceLabel: String,
        val abi: String,
        val abis: List<String>
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("appVersion", appVersion)
            .put("osVersion", osVersion)
            .put("sdkInt", sdkInt)
            .put("deviceLabel", deviceLabel)
            .put("abi", abi)
            .put("abis", JSONArray(abis))

        companion object {
            fun fromJson(o: JSONObject): Env = Env(
                appVersion = o.optString("appVersion", ""),
                osVersion = o.optString("osVersion", ""),
                sdkInt = o.optInt("sdkInt", 0),
                deviceLabel = o.optString("deviceLabel", ""),
                abi = o.optString("abi", ""),
                abis = stringList(o.optJSONArray("abis"))
            )
        }
    }

    /** Step 1 of the loop: one acceptance check — one planned
     *  action, expected to complete with outcome PASS. Derived
     *  from the run's plan; never invented. */
    data class Check(
        val tool: String,
        val label: String
    ) {
        /** The check in plain words, for the record and reports. */
        fun text(): String =
            "$tool${if (label.isNotEmpty()) " '$label'" else ""} completes with outcome PASS"

        fun toJson(): JSONObject = JSONObject()
            .put("tool", tool)
            .put("label", label)
            .put("expected", "PASS")
            .put("text", text())

        companion object {
            fun fromJson(o: JSONObject): Check = Check(
                tool = o.optString("tool", ""),
                label = o.optString("label", "")
            )
        }
    }

    /** One completed step of the run: its outcome, its REAL
     *  detail text (the error text when it failed), the
     *  snapshot fields (null + the standing note since the
     *  owner's 2026-11-26 removal — no step takes a
     *  snapshot), and the diagnosis session a failure
     *  started. */
    data class Step(
        val index: Int,
        val tool: String,
        val label: String,
        val outcome: String,
        val detail: String,
        val ts: Long,
        var snapshotId: String? = null,
        var snapshotNote: String = "",
        var knownGood: Boolean = false,
        var diagnosisId: String? = null,
        var diagnosisNote: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("index", index)
            .put("tool", tool)
            .put("label", label)
            .put("outcome", outcome)
            .put("detail", detail)
            .put("ts", ts)
            .put("snapshotId", snapshotId ?: JSONObject.NULL)
            .put("snapshotNote", snapshotNote)
            .put("knownGood", knownGood)
            .put("diagnosisId", diagnosisId ?: JSONObject.NULL)
            .put("diagnosisNote", diagnosisNote)

        companion object {
            fun fromJson(o: JSONObject): Step = Step(
                index = o.optInt("index", 0),
                tool = o.optString("tool", ""),
                label = o.optString("label", ""),
                outcome = o.optString("outcome", ""),
                detail = o.optString("detail", ""),
                ts = o.optLong("ts", 0L),
                snapshotId = o.optStringOrNull("snapshotId"),
                snapshotNote = o.optString("snapshotNote", ""),
                knownGood = o.optBoolean("knownGood", false),
                diagnosisId = o.optStringOrNull("diagnosisId"),
                diagnosisNote = o.optString("diagnosisNote", "")
            )
        }
    }

    /** One action outcome as the run machinery recorded it at
     *  settle time — the input to [Record.finish]'s re-check. */
    data class ActionOutcome(
        val tool: String,
        val label: String,
        val outcome: String
    )

    /** Outcomes that are machinery failures and drop into the
     *  debugging loop (step 5 above). Every other non-PASS
     *  outcome is an owner / handoff state. */
    val FAILURE_OUTCOMES: Set<String> = setOf("FAIL-BLOCKED", "REFUSED")

    fun isFailure(outcome: String): Boolean = outcome in FAILURE_OUTCOMES

    // ---------- layout ----------

    private const val ARCHIVE_DIR = "archive"
    private const val BUILDS_DIR = "builds"

    /** The build records home for [storeDir]:
     *  <storeDir>/archive/builds. */
    fun buildsDir(storeDir: File): File =
        File(File(storeDir, ARCHIVE_DIR), BUILDS_DIR)

    /** One build record's file, or null when [runId] is not a
     *  plain run id (run ids come from novaNewId(), never a path). */
    fun recordFile(storeDir: File, runId: String): File? {
        if (!isValidId(runId)) return null
        return File(buildsDir(storeDir), "$runId.json")
    }

    private fun isValidId(id: String): Boolean =
        id.isNotEmpty() && id != "." && id != ".." &&
            id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

    // ---------- the record ----------

    /**
     * One run's build record. Constructed only by [start] and
     * [load]. Every step method re-saves the record to disk and
     * journals the step (NovaJournal, kind "build-loop") before
     * it returns.
     */
    class Record internal constructor(
        val storeDir: File,
        val runId: String,
        val origin: String,
        val goal: String,
        val env: Env,
        val ts: Long
    ) {
        internal val checksState = mutableListOf<Check>()
        internal val stepsState = mutableListOf<Step>()

        /** The use-lines of the lessons this run's start
         *  check handed it (Universal Learning Law,
         *  refinement 6): the closing statement speaks them,
         *  so the learning is visible in the run's report. */
        internal val lessonsConsultedState = mutableListOf<String>()

        /** The job's home for the learning law: the goal
         *  names the job (the pinpoint rule's home); a
         *  goalless run falls back to its run id. */
        internal fun jobKey(): String = goal.ifBlank { "build $runId" }
        internal var recheckedState: List<Check>? = null
        internal val recheckOutcomes = mutableListOf<String>()
        internal val notRecheckedState = mutableListOf<String>()
        internal var settledState: String? = null
        internal var settleNoteState: String = ""
        internal var finalReportState: String? = null
        internal var finishedAt: Long = 0L
        internal var updatedAt: Long = ts

        /** Step 1's acceptance checks, in plan order. */
        val checks: List<Check> get() = checksState.toList()

        /** The completed steps, in the order they completed. */
        val steps: List<Step> get() = stepsState.toList()

        /** The closing statement, or null until [finish] runs. */
        val finalReport: String? get() = finalReportState

        // ---------- step 1: the plan, when the machinery has one ----------

        /** Record the run's plan as its acceptance checks. The
         *  wiring calls this when a batch's actions are known
         *  (NovaAutoRun.runBatch), before the first of them
         *  runs. Before any step has completed a later call
         *  replaces the list (the plan was restated); once steps
         *  stand, calls append (a further slice was planned).
         *  Re-saves + journals. */
        @Synchronized
        fun recordPlan(checks: List<Check>) {
            if (stepsState.isEmpty()) checksState.clear()
            checksState.addAll(checks.map { it.copy() })
            touch()
            persist()
            journal(
                "plan",
                "Build record $runId: acceptance checks pinned from the run's plan — " +
                    checksState.joinToString("; ") { it.text() } + "."
            )
        }

        // ---------- steps 3/4/5: one slice at a time ----------

        /**
         * Record one completed step ([tool] / [label] with its
         * [outcome] and its REAL [detail] text), then take the
         * step's snapshot when the step is one of the run's
         * three cadence points (step 3). On a failure outcome
         * (step 4/5): the real error text is written to the
         * error journal (NovaLog — NovaErrorJournal's read path)
         * verbatim as the failure's message, and a NovaDiagnose
         * session is started with the symptom = this failing
         * step + its real error text; the session's id is cited
         * on the step (or the honest note when no session could
         * be started). Starting the session is all that happens
         * here — the run's own failure handling continues
         * outside, unblocked. Returns the recorded step.
         */
        @Synchronized
        fun recordStep(tool: String, label: String, outcome: String, detail: String): Step {
            val step = Step(
                index = stepsState.size + 1,
                tool = tool,
                label = label,
                outcome = outcome,
                detail = detail,
                ts = System.currentTimeMillis()
            )
            stepsState.add(step)
            // Step 3 — SNAPSHOTS: NONE. The owner removed
            // snapshots from the loop outright (2026-11-26,
            // "No snapshot"), superseding the 2026-11-24
            // three-snapshot cadence (beginning / middle /
            // end) and the per-step form before it. A step
            // takes no snapshot at any point of the run, and
            // its record says so plainly — never a silent
            // skip. The step's snapshot fields stand in the
            // record schema (older records carry real ids);
            // a step of this build carries null + this note.
            step.snapshotId = null
            step.snapshotNote = "no snapshot — snapshots were removed from the loop by the owner's word (2026-11-26)"
            step.knownGood = outcome == "PASS"
            if (isFailure(outcome)) {
                // Step 4: the REAL error text into the error
                // journal, verbatim — NovaLog prefixes its own
                // class-name formatting; the message is the
                // step's detail exactly as the machinery wrote it.
                try {
                    NovaLog.w("NovaBuildLoop", RuntimeException(detail))
                } catch (e: Exception) {
                    // The error journal must never take a run down.
                }
                // Step 5: drop into the debugging loop — start
                // the session, cite its id, and stop there.
                val session = try {
                    NovaDiagnose.start(
                        storeDir,
                        NovaDiagnose.Symptom(
                            errorText = detail,
                            failingStep = "run $runId step ${step.index}: " +
                                "$tool${if (label.isNotEmpty()) " '$label'" else ""}",
                            appVersion = env.appVersion,
                            osVersion = env.osVersion,
                            deviceLabel = env.deviceLabel
                        )
                    )
                } catch (e: Exception) {
                    null
                }
                if (session != null) {
                    step.diagnosisId = session.id
                } else {
                    step.diagnosisNote = "diagnosis session could not be started: its " +
                        "record could not be written under ${buildsDir(storeDir).parentFile?.path ?: "the archive home"} " +
                        "— the failure stands in this record and the error journal without one"
                }
            }
            touch()
            persist()
            journal(
                "step",
                "Build record $runId: step ${step.index} $tool" +
                    (if (label.isNotEmpty()) " '$label'" else "") +
                    " → $outcome" +
                    (if (step.knownGood) "; snapshot ${step.snapshotId ?: "not taken"} is the known-good point after this piece"
                    else "; snapshot ${step.snapshotId ?: "not taken"} records the state after this step (not a known-good point)") +
                    (if (step.snapshotNote.isNotEmpty()) " (${step.snapshotNote})" else "") +
                    (step.diagnosisId?.let { "; diagnosis session $it started for this failure" } ?: "") +
                    (if (isFailure(outcome)) "; error text recorded verbatim: $detail" else "") +
                    "."
            )
            return step
        }

        // ---------- steps 6/7: side effects + the closing statement ----------

        /**
         * Finish the record at run settle: re-read the pinned
         * acceptance checks against the run's action records
         * ([actions], in run order — a check is re-checked when
         * a matching action record stands, and its outcome is
         * the one that record carries), then compose the
         * closing statement and return it for the wiring to
         * append to the run's completion reporting. A check
         * with no matching record is named in the
         * not-re-checked list with its reason — never assumed.
         * Re-saves + journals. Idempotent in effect: a second
         * call recomputes over the same inputs (NovaAutoRun's
         * settle is first-wins, so this runs once per run).
         */
        @Synchronized
        fun finish(state: String, note: String, actions: List<ActionOutcome>): String {
            settledState = state
            settleNoteState = note
            val consumed = BooleanArray(actions.size)
            val rechecked = mutableListOf<Check>()
            val outcomes = mutableListOf<String>()
            val notRechecked = mutableListOf<String>()
            for (check in checksState) {
                var hit = -1
                for (i in actions.indices) {
                    if (!consumed[i] && actions[i].tool == check.tool && actions[i].label == check.label) {
                        hit = i
                        break
                    }
                }
                if (hit >= 0) {
                    consumed[hit] = true
                    rechecked.add(check)
                    outcomes.add(actions[hit].outcome)
                } else {
                    notRechecked.add(
                        "${check.text()} — no action record for this check stands at run end " +
                            "(the step never ran, or its record was dropped), so it could not be re-checked"
                    )
                }
            }
            recheckedState = rechecked
            recheckOutcomes.clear()
            recheckOutcomes.addAll(outcomes)
            notRecheckedState.clear()
            notRecheckedState.addAll(notRechecked)
            finishedAt = System.currentTimeMillis()
            // No end snapshot: snapshots were removed from
            // the loop by the owner's word (2026-11-26) — the
            // run closes with its record alone.
            val closing = closingStatement(state, note)
            // Refinement 6: the closing statement says which
            // lessons the run used, one line each.
            val report = if (lessonsConsultedState.isEmpty()) {
                closing
            } else {
                closing + " Lessons used: " + lessonsConsultedState.joinToString(" ")
            }
            finalReportState = report
            touch()
            persist()
            journal("run-finish", "Build record $runId: $report")
            // vc108 G3 prerequisite wiring (Track B: this loop
            // journalled ZERO result lines into the actions ring,
            // so build outcomes were invisible to her search
            // door's memory stage): at settle, one RESULT line
            // lands in the actions ring carrying the outcome and
            // the ref to the full record — searchable through
            // NovaRetrieval like every other action, with the
            // record file as the full text behind it.
            try {
                NovaJournal.logAction(
                    "Build result: goal '$goal' settled $state ($note) — full record on file at archive/builds/$runId.json (ref: build $runId)",
                    state
                )
            } catch (e: Exception) {
                // The settle stands on the journal line above;
                // the result line is a search courtesy, never a
                // settle gate.
            }
            // The Universal Learning Law (owner, 2026-11-23):
            // the learning pass at job end — file the outcome
            // + fail lessons into the vault and cull the run's
            // step snapshots to the final state + the fails
            // (the rest was working material). The run-start
            // snapshot is not a step snapshot and stands
            // outside the cull (the run's restore point; its
            // retention is the shipped byte cap's). Best-
            // effort: the pass never takes a settle down.
            try {
                NovaLearning.closeJob(
                    storeDir = storeDir,
                    jobKey = jobKey(),
                    succeeded = state == "done",
                    outcomeTried = "build run $runId: $goal",
                    outcomeHappened = "the run settled $state ($note)",
                    outcomeTakeAway = if (state == "done") {
                        "next time, this road landed for '$goal' — the run's record (archive/builds/$runId.json) is the map"
                    } else {
                        "next time, read this run's record (archive/builds/$runId.json) and its fail lessons before retrying '$goal'"
                    },
                    steps = stepsState.map { s ->
                        NovaLearning.StepFact(
                            point = "step-${s.index} ${s.tool}".trim(),
                            verdict = when {
                                s.outcome == "PASS" -> NovaLearning.Verdict.GOOD
                                isFailure(s.outcome) -> NovaLearning.Verdict.BAD
                                else -> null
                            },
                            cause = if (isFailure(s.outcome)) NovaLearning.Cause.HERS else null,
                            takeAway = "",
                            snapshotId = s.snapshotId
                        )
                    },
                    now = System.currentTimeMillis()
                )
            } catch (e: Exception) {
                // The pass decorates the settle, like the
                // result line above.
            }
            return report
        }

        /** The loop's closing statement (step 7 of the run
         *  mapping): what ran, what didn't, gaps named. Plain
         *  sentences over the record's own facts only. */
        @Synchronized
        fun closingStatement(state: String, note: String): String {
            val total = stepsState.size
            val passed = stepsState.count { it.outcome == "PASS" }
            val failed = stepsState.count { isFailure(it.outcome) }
            val other = total - passed - failed
            val sb = StringBuilder()
            sb.append("Build loop: goal '").append(goal).append("' settled ").append(state)
                .append(" (").append(note).append("). ")
            sb.append("$total step(s) ran: $passed passed, $failed failed")
            if (other > 0) sb.append(", $other ended in an owner/handoff state (not a machinery failure)")
            sb.append(". ")
            if (checksState.isEmpty()) {
                sb.append("No acceptance checks were pinned for this run — it began without a plan, " +
                    "so there was nothing to re-check at the end; that gap is named, not covered over. ")
            } else {
                val rechecked = recheckedState ?: emptyList()
                sb.append("Acceptance checks re-read at run end: ${rechecked.size} of ${checksState.size} " +
                    "(re-read from the run's action records — actions are not re-run at settle, " +
                    "because re-running them would repeat their side effects). ")
                if (notRecheckedState.isNotEmpty()) {
                    sb.append("Not re-checked: ").append(notRecheckedState.joinToString("; ")).append(". ")
                }
            }
            val gaps = mutableListOf<String>()
            // No snapshot gaps are reported: snapshots were
            // removed from the loop by the owner's word
            // (2026-11-26), so a step without one is the
            // standing state, never a gap.
            val diagnoses = stepsState.mapNotNull { it.diagnosisId }
            if (diagnoses.isNotEmpty()) {
                gaps.add("diagnosis session(s) started for the failure(s): ${diagnoses.joinToString(", ")} — " +
                    "the session is the record; the run did not wait on it")
            }
            val noDiagnosis = stepsState.filter { isFailure(it.outcome) && it.diagnosisId == null }
            if (noDiagnosis.isNotEmpty()) {
                gaps.add("${noDiagnosis.size} failure(s) have no diagnosis session (${noDiagnosis.first().diagnosisNote})")
            }
            if (gaps.isEmpty()) {
                sb.append("Gaps: none seen in the record. ")
            } else {
                sb.append("Gaps: ").append(gaps.joinToString("; ")).append(". ")
            }
            sb.append("Build record: archive/builds/$runId.json.")
            return sb.toString()
        }

        // ---------- the record ----------

        /** The full build record, in loop order. Sections not
         *  reached yet (recheck / finalReport) are absent until
         *  [finish] lands, so the file gains each step's section
         *  as the loop runs. A null snapshot / diagnosis id is
         *  written as JSON null with its note beside it. */
        @Synchronized
        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("runId", runId)
            o.put("origin", origin)
            o.put("ts", ts)
            o.put("updatedAt", updatedAt)
            o.put("goal", goal)
            o.put("environment", env.toJson())
            val checks = JSONArray()
            for (c in checksState) checks.put(c.toJson())
            o.put("acceptanceChecks", checks)
            val steps = JSONArray()
            for (s in stepsState) steps.put(s.toJson())
            o.put("steps", steps)
            o.put("lessonsConsulted", JSONArray(lessonsConsultedState))
            val stateNow = settledState
            if (stateNow != null) {
                o.put("settledState", stateNow)
                o.put("settleNote", settleNoteState)
                o.put("finishedAt", finishedAt)
                val rechecked = JSONArray()
                val rc = recheckedState ?: emptyList()
                for (i in rc.indices) {
                    rechecked.put(
                        JSONObject()
                            .put("tool", rc[i].tool)
                            .put("label", rc[i].label)
                            .put("text", rc[i].text())
                            .put("outcome", recheckOutcomes.getOrNull(i) ?: "")
                    )
                }
                o.put(
                    "recheck",
                    JSONObject()
                        .put(
                            "note",
                            "re-read from the run's action records at settle; actions were not re-executed"
                        )
                        .put("checked", rechecked)
                        .put("notRechecked", JSONArray(notRecheckedState))
                )
                o.put("finalReport", finalReportState ?: "")
            }
            return o
        }

        // ---------- record internals ----------

        internal fun touch() {
            updatedAt = System.currentTimeMillis()
        }

        /** Re-save the record. False when the write failed —
         *  the in-memory record stands and the next step's save
         *  retries; the failure is never an exception. */
        internal fun persist(): Boolean = writeRecord(storeDir, this)

        internal fun journal(stage: String, text: String) {
            journalLine(stage, text)
        }

        // The record's takeSnapshot helper stood here until
        // 2026-11-26: it took the run's cadence snapshots
        // through NovaSnapshots. The owner removed snapshots
        // from the loop outright ("No snapshot"), so the
        // helper is gone and no step takes one.
    }

    // ---------- start / load ----------

    /**
     * Steps 1+2: start the build record for run [runId] under
     * [storeDir] — the goal ([goal], the run's task text), the
     * acceptance [checks] the machinery already knows (empty
     * when the run has no plan yet), and the measured [env],
     * recorded before the first work step. The record lands at
     * <storeDir>/archive/builds/<runId>.json and the start is
     * journalled. Returns null only when the record itself
     * could not be written — the wiring treats a missing record
     * as a no-op, never as a reason to block the run.
     */
    @Synchronized
    fun start(
        storeDir: File,
        runId: String,
        origin: String,
        goal: String,
        env: Env,
        checks: List<Check>
    ): Record? {
        val record = Record(
            storeDir = storeDir,
            runId = runId,
            origin = origin,
            goal = goal,
            env = env,
            ts = System.currentTimeMillis()
        )
        record.checksState.addAll(checks.map { it.copy() })
        record.touch()
        if (!record.persist()) {
            journalLine(
                "start-failed",
                "Build record $runId could not be started: its record at " +
                    "${recordFile(storeDir, runId)?.path} could not be written — " +
                    "the run proceeds with no build record."
            )
            return null
        }
        journalLine(
            "start",
            "Build record $runId started: goal '$goal' ($origin) on ${env.deviceLabel}, " +
                "app ${env.appVersion}, OS ${env.osVersion}, ABI ${env.abi.ifEmpty { "unknown" }}; " +
                (if (checks.isEmpty()) {
                    "no acceptance checks pinned yet — the run has no plan at start, so none were invented"
                } else {
                    "acceptance checks pinned: " + checks.joinToString("; ") { it.text() }
                }) + "."
        )
        // The Universal Learning Law (owner, 2026-11-23):
        // the lesson check is a STEP at a job's start, not a
        // hope — this goal's kept lessons are scanned before
        // the run moves, the steering set's use-lines ride
        // the record, and the closing statement speaks them.
        try {
            val check = NovaLearning.checkpoint(storeDir, record.jobKey())
            record.lessonsConsultedState.addAll(NovaLearning.useLines(check))
            if (check.steering.isNotEmpty()) record.persist()
        } catch (e: Exception) {
            // The check decorates the run; its failure never
            // blocks one.
        }
        return record
    }

    /**
     * Load the build record [runId] recorded under [storeDir],
     * exactly as it stands on disk. Null when no readable
     * record with that id stands there. Loading writes
     * nothing, takes no snapshot and journals nothing — it is
     * a read.
     */
    @Synchronized
    fun load(storeDir: File, runId: String): Record? {
        val f = recordFile(storeDir, runId) ?: return null
        if (!f.isFile) return null
        val o = try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            return null
        }
        if (o.optString("runId", "") != runId) return null
        val envObj = o.optJSONObject("environment") ?: return null
        return try {
            val record = Record(
                storeDir = storeDir,
                runId = runId,
                origin = o.optString("origin", ""),
                goal = o.optString("goal", ""),
                env = Env.fromJson(envObj),
                ts = o.optLong("ts", 0L)
            )
            record.updatedAt = o.optLong("updatedAt", record.ts)
            val checks = o.optJSONArray("acceptanceChecks")
            if (checks != null) {
                for (i in 0 until checks.length()) {
                    checks.optJSONObject(i)?.let { record.checksState.add(Check.fromJson(it)) }
                }
            }
            val steps = o.optJSONArray("steps")
            if (steps != null) {
                for (i in 0 until steps.length()) {
                    steps.optJSONObject(i)?.let { record.stepsState.add(Step.fromJson(it)) }
                }
            }
            if (o.has("settledState")) {
                record.settledState = o.optString("settledState", "")
                record.settleNoteState = o.optString("settleNote", "")
                record.finishedAt = o.optLong("finishedAt", 0L)
                record.finalReportState = o.optString("finalReport", "").ifEmpty { null }
                val recheck = o.optJSONObject("recheck")
                if (recheck != null) {
                    val checked = recheck.optJSONArray("checked")
                    val rc = mutableListOf<Check>()
                    if (checked != null) {
                        for (i in 0 until checked.length()) {
                            val co = checked.optJSONObject(i) ?: continue
                            rc.add(Check.fromJson(co))
                            record.recheckOutcomes.add(co.optString("outcome", ""))
                        }
                    }
                    record.recheckedState = rc
                    record.notRecheckedState.addAll(stringList(recheck.optJSONArray("notRechecked")))
                }
            }
            record
        } catch (e: Exception) {
            null
        }
    }

    // ---------- persistence + journal helpers ----------

    /** Write [record]'s file atomically-ish (temp file in the
     *  same dir, then rename over — the house discipline), so a
     *  torn write never takes the whole record. */
    private fun writeRecord(storeDir: File, record: Record): Boolean {
        val f = recordFile(storeDir, record.runId) ?: return false
        return try {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(record.toJson().toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(record.toJson().toString(), Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun journalLine(stage: String, text: String) {
        try {
            NovaJournal.write("build-loop", stage, text)
        } catch (e: Exception) {
            // The journal must never take the build loop down.
        }
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }
}

/** A JSON string field that reads as null when it is absent,
 *  JSON null, or empty — the build record writes snapshot and
 *  diagnosis ids as explicit JSON null when there are none.
 *  (NovaDiagnose.kt declares the same private helper for its
 *  own file; this one is this file's, in the same idiom.) */
private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").ifEmpty { null }
}
