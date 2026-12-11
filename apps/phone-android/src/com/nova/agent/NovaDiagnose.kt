package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaDiagnose — vc98 (owner order 2026-11-19 13:21 EST): her
 * self-diagnosis / self-repair flow rebuilt to the owner's ten-step
 * debugging loop (NOVA-DEBUGGING-LOOP.md, the loop of record).
 *
 * A diagnosis is a SESSION: one JSON record under
 *     <storeDir>/archive/diagnoses/<id>.json
 * re-saved at every step and journalled through NovaJournal
 * (kind "diagnosis"). Snapshot collection was removed by the
 * owner on 2026-11-26; snapshot fields remain for old records,
 * but new sessions leave them null and explain that plainly.
 *
 * The steps in session order:
 *  1. [start] captures the exact [Symptom] (error text, failing
 *     step, her version + device/OS facts — they arrive inside
 *     the Symptom; this core holds no Android Context).
 *  2. [Session.recordCheapChecks] records the cheapest checks
 *     first (file integrity, digests, requirements vs the device)
 *     as expected/actual verdicts.
 *  3. [Session.rankCauses] stores the cause list RANKED —
 *     probability descending, then testEase descending — each
 *     cause carrying what it predicts.
 *  4. [Session.beginTest] / [Session.endTest] test ONE cause at
 *     a time; result + log excerpts are recorded and the cause
 *     is marked confirmed or ruled out. Where she can't run a
 *     test, excerpts with timestamps are the evidence.
 *  5. [Session.concludeRootCause] records the root cause with
 *     its evidence chain symptom→cause, so the diagnosis can be
 *     re-checked.
 *  6. [Session.recordFix] records the smallest fix. Per the
 *     owner's coding loop (steer 2026-11-19 13:29 EST, step 6), the fix is
 *     recorded AS A REVIEWABLE PATCH with the original
 *     untouched: the full patch text is stored verbatim in the
 *     session record — for her repair domain, the named
 *     procedure plus the exact keys/values it will set, or the
 *     literal patch where a file changes — so original + patch
 *     together make rollback trivial. This file adds NO repair
 *     power: restores still obey vc96's warrant law in the
 *     caller's hands, and a fix beyond her repair domain is
 *     reported, not attempted (the caller records the root
 *     cause and no fix).
 *  7. [Session.verify] records what was checked and — named,
 *     never smoothed over — what remains unverified.
 *  8. [Session.recordSideEffects] records declared side effects
 *     without snapshot-based before/after comparison.
 *  9. [iterate] is the loop: a NEW session whose previousId
 *     links the old one; the new result is the new baseline and
 *     the old record is left untouched as history.
 *
 * Pure seams, host-testable like the vc97 components (org.json,
 * java.io.File; no Android Context in the core). Every function
 * is total in the house style: failures read as null / a
 * recorded note, never as an exception escaping — this path is
 * consulted from failure reporting itself, which must not fail.
 * Device proof is PENDING for everything here — code-level
 * claims only.
 */
object NovaDiagnose {

    /** The standing note carried by new-session snapshot fields.
     *  The owner removed snapshot collection on 2026-11-26;
     *  these fields stay nullable for compatibility with old records. */
    const val NO_SNAPSHOT_NOTE =
        "no snapshot — snapshots were removed from the loop by the owner's word (2026-11-26)"

    // ---------- the record shapes ----------

    /** Step 1: the exact symptom — error text, failing step, and
     *  her version + device/OS facts, captured untouched. */
    data class Symptom(
        val errorText: String,
        val failingStep: String,
        val appVersion: String,
        val osVersion: String,
        val deviceLabel: String,
        val evidence: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("errorText", errorText)
            .put("failingStep", failingStep)
            .put("appVersion", appVersion)
            .put("osVersion", osVersion)
            .put("deviceLabel", deviceLabel)
            .put("evidence", evidence)

        companion object {
            fun fromJson(o: JSONObject): Symptom = Symptom(
                errorText = o.optString("errorText", ""),
                failingStep = o.optString("failingStep", ""),
                appVersion = o.optString("appVersion", ""),
                osVersion = o.optString("osVersion", ""),
                deviceLabel = o.optString("deviceLabel", ""),
                evidence = o.optString("evidence", "")
            )
        }
    }

    /** Step 2: one cheap check — what was expected, what was
     *  actually seen, and whether the two agree. */
    data class Check(
        val name: String,
        val expected: String,
        val actual: String,
        val ok: Boolean
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("name", name)
            .put("expected", expected)
            .put("actual", actual)
            .put("ok", ok)

        companion object {
            fun fromJson(o: JSONObject): Check = Check(
                name = o.optString("name", ""),
                expected = o.optString("expected", ""),
                actual = o.optString("actual", ""),
                ok = o.optBoolean("ok", false)
            )
        }
    }

    /** Step 3: one likely cause, ranked by [probability]
     *  (0..100, higher = likelier) and [testEase] (0..100,
     *  higher = easier to test), carrying what it [prediction]
     *  predicts would be seen. [verdict] starts "untested" and
     *  is set by [Session.endTest]: "confirmed" | "ruled-out". */
    data class Cause(
        val id: String,
        val label: String,
        val probability: Int,
        val testEase: Int,
        val prediction: String,
        var verdict: String = "untested"
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("label", label)
            .put("probability", probability)
            .put("testEase", testEase)
            .put("prediction", prediction)
            .put("verdict", verdict)

        companion object {
            fun fromJson(o: JSONObject): Cause = Cause(
                id = o.optString("id", ""),
                label = o.optString("label", ""),
                probability = o.optInt("probability", 0),
                testEase = o.optInt("testEase", 0),
                prediction = o.optString("prediction", ""),
                verdict = o.optString("verdict", "untested")
            )
        }
    }

    /** Step 4: one test of one cause — result, log excerpts,
     *  verdict, and nullable snapshot fields retained for old
     *  records. New sessions do not take snapshots. */
    data class Test(
        val id: String,
        val causeId: String,
        var result: String = "",
        var logExcerpts: List<String> = emptyList(),
        var verdict: String = "untested",
        var preSnapshotId: String? = null,
        var preSnapshotNote: String = "",
        var postSnapshotId: String? = null,
        var postSnapshotNote: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("causeId", causeId)
            .put("result", result)
            .put("logExcerpts", JSONArray(logExcerpts))
            .put("verdict", verdict)
            .put("preSnapshotId", preSnapshotId ?: JSONObject.NULL)
            .put("preSnapshotNote", preSnapshotNote)
            .put("postSnapshotId", postSnapshotId ?: JSONObject.NULL)
            .put("postSnapshotNote", postSnapshotNote)

        companion object {
            fun fromJson(o: JSONObject): Test = Test(
                id = o.optString("id", ""),
                causeId = o.optString("causeId", ""),
                result = o.optString("result", ""),
                logExcerpts = stringList(o.optJSONArray("logExcerpts")),
                verdict = o.optString("verdict", "untested"),
                preSnapshotId = o.optStringOrNull("preSnapshotId"),
                preSnapshotNote = o.optString("preSnapshotNote", ""),
                postSnapshotId = o.optStringOrNull("postSnapshotId"),
                postSnapshotNote = o.optString("postSnapshotNote", "")
            )
        }
    }

    // ---------- layout ----------

    private const val ARCHIVE_DIR = "archive"
    private const val DIAGNOSES_DIR = "diagnoses"

    /** The diagnoses home for [storeDir]:
     *  <storeDir>/archive/diagnoses. */
    fun diagnosesDir(storeDir: File): File =
        File(File(storeDir, ARCHIVE_DIR), DIAGNOSES_DIR)

    /** One session record's file, or null when [id] is not a
     *  plain session id (ids come from novaNewId(), never a path). */
    fun sessionFile(storeDir: File, id: String): File? {
        if (!isValidId(id)) return null
        return File(diagnosesDir(storeDir), "$id.json")
    }

    private fun isValidId(id: String): Boolean =
        id.isNotEmpty() && id != "." && id != ".." &&
            id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

    // ---------- the session ----------

    /**
     * One diagnosis session. Constructed only by [start],
     * [iterate] and [load]. Every step method re-saves the
     * record to disk and journals the step (NovaJournal, kind
     * "diagnosis") before it returns.
     */
    class Session internal constructor(
        val storeDir: File,
        val id: String,
        val ts: Long,
        val symptom: Symptom,
        val previousId: String?
    ) {
        internal var baselineSnapshotId: String? = null
        internal var baselineSnapshotNote: String = ""
        internal val checksState = mutableListOf<Check>()
        internal val causesState = mutableListOf<Cause>()
        internal val testsState = mutableListOf<Test>()
        internal var rootCauseId: String? = null
        internal var evidenceChainState: List<String> = emptyList()
        internal var fixDescription: String? = null
        internal var fixPatch: String = ""
        internal var fixSnapshotId: String? = null
        internal var fixSnapshotNote: String = ""
        internal var fixTs: Long = 0L
        internal var verifyChecked: List<String>? = null
        internal var verifyUnverified: List<String> = emptyList()
        internal var verifySnapshotId: String? = null
        internal var verifySnapshotNote: String = ""
        internal var verifyComparisonNote: String = ""
        internal var verifyTs: Long = 0L
        internal var sideEffectsDiff: List<String>? = null
        internal var sideEffectsSnapshotId: String? = null
        internal var sideEffectsSnapshotNote: String = ""
        internal var sideEffectsTs: Long = 0L
        internal var updatedAt: Long = ts

        /** The step-1 baseline snapshot id, or null when its
         *  take was deferred (see [baselineSnapshotNote]). */
        val baselineSnapshot: String? get() = baselineSnapshotId
        val baselineNote: String get() = baselineSnapshotNote

        /** Step 2's checks, in the order they were recorded. */
        val cheapChecks: List<Check> get() = checksState.toList()

        /** Step 3's causes, stored ranked (probability desc,
         *  then testEase desc). The session owns these copies —
         *  [endTest] sets their verdicts here, not on the
         *  caller's objects. */
        val causes: List<Cause> get() = causesState.toList()

        /** Step 4's tests, in the order they were begun. */
        val tests: List<Test> get() = testsState.toList()

        /** Step 5's root-cause cause id, or null until concluded. */
        val rootCause: String? get() = rootCauseId

        /** Step 5's evidence chain, symptom→cause. */
        val evidenceChain: List<String> get() = evidenceChainState

        /** Step 6's backup snapshot id (the originals), or null
         *  when no fix is recorded or its take was deferred. */
        val fixSnapshot: String? get() = fixSnapshotId

        /** Step 6's patch text, stored verbatim (empty until a
         *  fix is recorded). */
        val patch: String get() = fixPatch

        /** Step 7's snapshot id, or null until verify runs or
         *  its take was deferred. */
        val verifySnapshot: String? get() = verifySnapshotId

        /** Step 8's snapshot id, or null until the side-effect
         *  check runs or its take was deferred. */
        val sideEffectsSnapshot: String? get() = sideEffectsSnapshotId

        // ---------- step 2: cheapest checks first ----------

        /** Record the cheap checks (they accumulate in call
         *  order). Re-saves + journals the step. */
        @Synchronized
        fun recordCheapChecks(checks: List<Check>) {
            checksState.addAll(checks.map { it.copy() })
            touch()
            persist()
            journal(
                "cheap-checks",
                "Diagnosis $id: cheap checks recorded (${checks.size} new, " +
                    "${checksState.size} in the record) — " +
                    checks.joinToString("; ") {
                        "${it.name}: expected ${it.expected}, saw ${it.actual} " +
                            if (it.ok) "(ok)" else "(NOT ok)"
                    } + "."
            )
        }

        // ---------- step 3: ranked causes ----------

        /** Store the cause list RANKED: probability descending,
         *  then testEase descending. Replaces any list ranked
         *  before. Re-saves + journals the step. */
        @Synchronized
        fun rankCauses(causes: List<Cause>) {
            causesState.clear()
            causesState.addAll(
                causes.map { it.copy() }.sortedWith(
                    compareByDescending<Cause> { it.probability }
                        .thenByDescending { it.testEase }
                )
            )
            touch()
            persist()
            journal(
                "rank-causes",
                "Diagnosis $id: causes ranked — " +
                    causesState.mapIndexed { i, c ->
                        "${i + 1}. ${c.label} (probability ${c.probability}, " +
                            "test ease ${c.testEase}) — predicts ${c.prediction}"
                    }.joinToString("; ") + "."
            )
        }

        // ---------- step 4: one test at a time ----------

        /** Begin ONE test of cause [causeId]. The result fields
         *  are recorded without taking a snapshot. Returns the
         *  test id, or null when [causeId] is not ranked. */
        @Synchronized
        fun beginTest(causeId: String): String? {
            val cause = causesState.firstOrNull { it.id == causeId }
            if (cause == null) {
                journal(
                    "begin-test",
                    "Diagnosis $id: a test was asked for cause '$causeId', which is " +
                        "not in the ranked cause list — no test was begun and no " +
                        "snapshot was taken."
                )
                return null
            }
            val test = Test(
                id = "test-${novaNewId()}",
                causeId = causeId,
                preSnapshotId = null,
                preSnapshotNote = NO_SNAPSHOT_NOTE
            )
            testsState.add(test)
            touch()
            persist()
            journal(
                "begin-test",
                "Diagnosis $id: test ${test.id} begun for cause '${cause.label}' — " +
                    noSnapshotClause("pre-test snapshot") + "."
            )
            return test.id
        }

        /**
         * End the test [testId]: the result + [logExcerpts] land
         * in the test record (no post-test snapshot — snapshots
         * were removed from the loop by the owner's word,
         * 2026-11-26), and the tested cause is marked with
         * [verdict] ("confirmed" | "ruled-out"). An unknown
         * [testId] records nothing and journals the miss.
         */
        @Synchronized
        fun endTest(testId: String, result: String, logExcerpts: List<String>, verdict: String) {
            val test = testsState.firstOrNull { it.id == testId }
            if (test == null) {
                journal(
                    "end-test",
                    "Diagnosis $id: a test result was reported for test '$testId', " +
                        "which is not in the record — nothing was recorded."
                )
                return
            }
            test.result = result
            test.logExcerpts = logExcerpts.toList()
            test.verdict = verdict
            test.postSnapshotId = null
            test.postSnapshotNote = NO_SNAPSHOT_NOTE
            causesState.firstOrNull { it.id == test.causeId }?.verdict = verdict
            touch()
            persist()
            journal(
                "end-test",
                "Diagnosis $id: test ${test.id} for cause '${labelFor(test.causeId)}' " +
                    "ended — result: $result; verdict: $verdict; " +
                    "${logExcerpts.size} log excerpt(s) saved with the test; " +
                    noSnapshotClause("post-test snapshot") + "."
            )
        }

        // ---------- step 5: root cause ----------

        /** Conclude the root cause: cause [causeId] plus the
         *  [evidenceChain] from symptom to cause, saved so the
         *  diagnosis can be re-checked. Re-saves + journals. */
        @Synchronized
        fun concludeRootCause(causeId: String, evidenceChain: List<String>) {
            rootCauseId = causeId
            evidenceChainState = evidenceChain.toList()
            touch()
            persist()
            journal(
                "root-cause",
                "Diagnosis $id: root cause concluded — '${labelFor(causeId)}' — " +
                    "evidence: ${evidenceChain.joinToString("; ")}."
            )
        }

        // ---------- step 6: smallest fix ----------

        /**
         * Record the smallest fix AS A REVIEWABLE PATCH (the
         * owner's coding loop, steer 2026-11-19 13:29 EST,
         * step 6). [patch] is the FULL patch text — the
         * reviewable change record: for her repair domain, the
         * named procedure plus the exact keys/values it will
         * set, or the literal patch where a file changes — and
         * it is stored VERBATIM in the session record's fix
         * section and cited in the report's Fix line. Until
         * 2026-11-26 a snapshot of the originals was taken at
         * this call as the backup the report cited; the owner
         * removed snapshots from the loop ("No snapshot"), so
         * no backup snapshot stands — the fix section records
         * null + the standing note, never silently, and the
         * patch text itself is the change record a rollback
         * works from.
         */
        @Synchronized
        fun recordFix(description: String, patch: String) {
            fixDescription = description
            fixPatch = patch
            fixSnapshotId = null
            fixSnapshotNote = NO_SNAPSHOT_NOTE
            fixTs = System.currentTimeMillis()
            touch()
            persist()
            journal(
                "fix",
                "Diagnosis $id: fix recorded — $description; the full patch text " +
                    "is stored verbatim in the session record's fix section; " +
                    noSnapshotClause("backup snapshot of the originals") + "."
            )
        }

        // ---------- step 7: verify, and say what's unverified ----------

        /**
         * Record [checked] and [unverified]. No verify snapshot
         * is taken, so no post-fix comparison is claimed. If a
         * historical baseline id exists, it is named without
         * implying a comparison was made.
         * Re-saves + journals the step.
         */
        @Synchronized
        fun verify(checked: List<String>, unverified: List<String>) {
            verifyChecked = checked.toList()
            verifyUnverified = unverified.toList()
            verifySnapshotId = null
            verifySnapshotNote = NO_SNAPSHOT_NOTE
            verifyComparisonNote = if (baselineSnapshotId != null) {
                "No post-fix comparison was made: the verify snapshot was not taken. " +
                    "A historical step-1 baseline snapshot exists ($baselineSnapshotId), " +
                    "but the current post-fix state was not captured against it."
            } else {
                "No post-fix comparison was made: neither a baseline snapshot nor a " +
                    "verify snapshot stands ($baselineSnapshotNote)."
            }
            verifyTs = System.currentTimeMillis()
            touch()
            persist()
            journal(
                "verify",
                "Diagnosis $id: verified — checked: ${checked.joinToString("; ")}; " +
                    "unverified: ${unverified.joinToString("; ")}; " +
                    noSnapshotClause("verify snapshot") + " $verifyComparisonNote"
            )
        }

        // ---------- step 8: side effects ----------

        /** Record the side-effect check: the before/after
         *  [diff] lines supplied by the caller (everything the fix could touch —
         *  settings, permissions, readers of the changed
         *  value) land in the record; no side-effect snapshot
         *  is taken (snapshots removed by the owner's word,
         *  2026-11-26). An empty diff reads as "none seen" in
         *  the report. Re-saves + journals the step. */
        @Synchronized
        fun recordSideEffects(diff: List<String>) {
            sideEffectsDiff = diff.toList()
            sideEffectsSnapshotId = null
            sideEffectsSnapshotNote = NO_SNAPSHOT_NOTE
            sideEffectsTs = System.currentTimeMillis()
            touch()
            persist()
            journal(
                "side-effects",
                "Diagnosis $id: side-effect check recorded — " +
                    (if (diff.isEmpty()) "none seen" else diff.joinToString("; ")) +
                    "; " + noSnapshotClause("side-effect snapshot") + "."
            )
        }

        // ---------- the owner-facing report ----------

        /**
         * The report in the chartered shape — exact section
         * order, plain sentences, snapshot ids cited inline:
         * symptom → ranked causes → tests and verdicts → root
         * cause → fix → verified / unverified → side effects.
         * A section not reached yet says so plainly on its own
         * line rather than disappearing.
         */
        @Synchronized
        fun report(): String {
            val sb = StringBuilder()
            sb.append("Diagnosis: ").append(symptom.errorText)
                .append(" (").append(symptom.failingStep).append(")")
            sb.append("\nCauses, ranked: ")
            if (causesState.isEmpty()) {
                sb.append("none recorded")
            } else {
                sb.append(
                    causesState.mapIndexed { i, c ->
                        "${i + 1}. ${c.label} — predicts ${c.prediction} — ${c.verdict}"
                    }.joinToString("; ")
                )
            }
            if (symptom.evidence.isNotBlank()) {
                sb.append("\nObserved evidence (source and provenance are named inline): ")
                    .append(symptom.evidence)
            }
            sb.append("\nTests: ")
            if (testsState.isEmpty()) {
                sb.append("none recorded")
            } else {
                sb.append(
                    testsState.joinToString("; ") { t ->
                        "${labelFor(t.causeId)}: " +
                            (t.result.ifEmpty { "begun, no result recorded yet" })
                    }
                )
            }
            sb.append("\nRoot cause: ")
            val rc = rootCauseId
            if (rc == null) {
                sb.append("not concluded")
            } else {
                sb.append(labelFor(rc)).append(" — evidence: ")
                    .append(evidenceChainState.joinToString("; "))
            }
            sb.append("\nFix: ")
            val fix = fixDescription
            if (fix == null) {
                sb.append("none recorded")
            } else if (fixSnapshotId != null) {
                sb.append(fix).append(" (backup snapshot ").append(fixSnapshotId)
                    .append("; patch: ").append(fixPatch).append(")")
            } else {
                sb.append(fix).append(" (no backup snapshot: ")
                    .append(fixSnapshotNote)
                    .append("; patch: ").append(fixPatch).append(")")
            }
            sb.append("\nVerified: ")
            val checked = verifyChecked
            if (checked == null) {
                sb.append("not verified yet. Unverified: not recorded.")
            } else {
                sb.append(checked.joinToString("; "))
                    .append(". Unverified: ")
                    .append(verifyUnverified.joinToString("; "))
                    .append(".")
            }
            sb.append("\nSide effects: ")
            val diff = sideEffectsDiff
            if (diff.isNullOrEmpty()) {
                sb.append("none seen")
            } else {
                sb.append(diff.joinToString("; "))
            }
            return sb.toString()
        }

        // ---------- the record ----------

        /** The full session record, in loop order. Sections not
         *  reached yet (rootCause / fix / verify / sideEffects)
         *  are absent until their step lands, so the file gains
         *  each step's section as the loop runs. A null snapshot
         *  id is written as JSON null with its note beside it. */
        @Synchronized
        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("id", id)
            o.put("ts", ts)
            o.put("updatedAt", updatedAt)
            o.put("previousId", previousId ?: JSONObject.NULL)
            o.put("symptom", symptom.toJson())
            o.put("baselineSnapshotId", baselineSnapshotId ?: JSONObject.NULL)
            o.put("baselineSnapshotNote", baselineSnapshotNote)
            val checks = JSONArray()
            for (c in checksState) checks.put(c.toJson())
            o.put("cheapChecks", checks)
            val causes = JSONArray()
            for (c in causesState) causes.put(c.toJson())
            o.put("causes", causes)
            val tests = JSONArray()
            for (t in testsState) tests.put(t.toJson())
            o.put("tests", tests)
            val rc = rootCauseId
            if (rc != null) {
                o.put(
                    "rootCause",
                    JSONObject()
                        .put("causeId", rc)
                        .put("evidenceChain", JSONArray(evidenceChainState))
                )
            }
            val fix = fixDescription
            if (fix != null) {
                o.put(
                    "fix",
                    JSONObject()
                        .put("description", fix)
                        .put("patch", fixPatch)
                        .put("snapshotId", fixSnapshotId ?: JSONObject.NULL)
                        .put("snapshotNote", fixSnapshotNote)
                        .put("ts", fixTs)
                )
            }
            val checked = verifyChecked
            if (checked != null) {
                o.put(
                    "verify",
                    JSONObject()
                        .put("checked", JSONArray(checked))
                        .put("unverified", JSONArray(verifyUnverified))
                        .put("snapshotId", verifySnapshotId ?: JSONObject.NULL)
                        .put("snapshotNote", verifySnapshotNote)
                        .put("comparisonNote", verifyComparisonNote)
                        .put("ts", verifyTs)
                )
            }
            val diff = sideEffectsDiff
            if (diff != null) {
                o.put(
                    "sideEffects",
                    JSONObject()
                        .put("diff", JSONArray(diff))
                        .put("snapshotId", sideEffectsSnapshotId ?: JSONObject.NULL)
                        .put("snapshotNote", sideEffectsSnapshotNote)
                        .put("ts", sideEffectsTs)
                )
            }
            return o
        }

        // ---------- session internals ----------

        internal fun labelFor(causeId: String): String =
            causesState.firstOrNull { it.id == causeId }?.label ?: causeId

        internal fun touch() {
            updatedAt = System.currentTimeMillis()
        }

        /** Re-save the record. False when the write failed —
         *  the in-memory session stands and the next step's
         *  save retries; the failure is never an exception. */
        internal fun persist(): Boolean = writeSession(storeDir, this)

        internal fun journal(stage: String, text: String) {
            journalLine(stage, text)
        }

        // The session's takeSnapshot helper stood here until
        // 2026-11-26: it took the chartered diagnosis
        // snapshots through NovaSnapshots. The owner removed
        // snapshots from the loop outright ("No snapshot"),
        // so the helper is gone and no step takes one; the
        // record's snapshot fields carry null + the standing
        // note (NO_SNAPSHOT_NOTE).

        /** The journal clause for a step's snapshot, in the
         *  removal's standing words. */
        internal fun noSnapshotClause(what: String): String =
            "$what not taken — snapshots were removed from the loop by the owner's word (2026-11-26)"
    }

    // ---------- start / load / iterate ----------

    /**
     * Step 1 (+ the baseline for step 2): start a session for
     * [symptom] under [storeDir]. No baseline snapshot is
     * taken (snapshots were removed from the loop by the
     * owner's word, 2026-11-26 — the field stands null + the
     * standing note); the record lands at
     * <storeDir>/archive/diagnoses/<id>.json and the start is
     * journalled. [previousId] links the session this one
     * follows on from (step 9's history). Returns null only
     * when the record itself could not be written.
     */
    @Synchronized
    fun start(storeDir: File, symptom: Symptom, previousId: String? = null): Session? {
        val session = Session(
            storeDir = storeDir,
            id = novaNewId(),
            ts = System.currentTimeMillis(),
            symptom = symptom,
            previousId = previousId
        )
        session.baselineSnapshotId = null
        session.baselineSnapshotNote = NO_SNAPSHOT_NOTE
        session.touch()
        if (!session.persist()) {
            journalLine(
                "start-failed",
                "Diagnosis ${session.id} could not be started: its record at " +
                    "${sessionFile(storeDir, session.id)?.path} could not be written — " +
                    "no session stands for symptom '${symptom.errorText}'."
            )
            return null
        }
        journalLine(
            "start",
            "Diagnosis ${session.id} started: symptom '${symptom.errorText}' " +
                "(${symptom.failingStep}) on ${symptom.deviceLabel}, " +
                "app ${symptom.appVersion}, OS ${symptom.osVersion}" +
                (if (previousId != null) "; follows on from diagnosis $previousId" else "") +
                "; " + session.noSnapshotClause("baseline snapshot") + "."
        )
        // The Universal Learning Law (owner, 2026-11-23):
        // the lesson check at a debugging job's start — this
        // failing step's kept lessons are scanned and
        // journalled before the session's work begins, so a
        // road that failed before is not walked in blind.
        try {
            NovaLearning.checkpoint(storeDir, "diagnosis: ${symptom.failingStep}")
        } catch (e: Exception) {
            // The check decorates the session; it never
            // blocks one.
        }
        return session
    }

    /**
     * Load the session [id] recorded under [storeDir], exactly
     * as it stands on disk. Null when no readable record with
     * that id stands there. Loading writes nothing, takes no
     * snapshot and journals nothing — it is a read.
     */
    @Synchronized
    fun load(storeDir: File, id: String): Session? {
        val f = sessionFile(storeDir, id) ?: return null
        if (!f.isFile) return null
        val o = try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            return null
        }
        if (o.optString("id", "") != id) return null
        val symptomObj = o.optJSONObject("symptom") ?: return null
        return try {
            val session = Session(
                storeDir = storeDir,
                id = id,
                ts = o.optLong("ts", 0L),
                symptom = Symptom.fromJson(symptomObj),
                previousId = o.optStringOrNull("previousId")
            )
            session.updatedAt = o.optLong("updatedAt", session.ts)
            session.baselineSnapshotId = o.optStringOrNull("baselineSnapshotId")
            session.baselineSnapshotNote = o.optString("baselineSnapshotNote", "")
            val checks = o.optJSONArray("cheapChecks")
            if (checks != null) {
                for (i in 0 until checks.length()) {
                    checks.optJSONObject(i)?.let { session.checksState.add(Check.fromJson(it)) }
                }
            }
            val causes = o.optJSONArray("causes")
            if (causes != null) {
                for (i in 0 until causes.length()) {
                    causes.optJSONObject(i)?.let { session.causesState.add(Cause.fromJson(it)) }
                }
            }
            val tests = o.optJSONArray("tests")
            if (tests != null) {
                for (i in 0 until tests.length()) {
                    tests.optJSONObject(i)?.let { session.testsState.add(Test.fromJson(it)) }
                }
            }
            val rc = o.optJSONObject("rootCause")
            if (rc != null) {
                session.rootCauseId = rc.optString("causeId", "").takeIf { it.isNotEmpty() }
                session.evidenceChainState = stringList(rc.optJSONArray("evidenceChain"))
            }
            val fix = o.optJSONObject("fix")
            if (fix != null) {
                session.fixDescription = fix.optString("description", "")
                // "patch" is the key of record (the verbatim
                // patch text); "patchRef" is read only as a
                // fallback for a record written by this lane's
                // pre-amendment form earlier the same day.
                session.fixPatch =
                    if (fix.has("patch")) fix.optString("patch", "")
                    else fix.optString("patchRef", "")
                session.fixSnapshotId = fix.optStringOrNull("snapshotId")
                session.fixSnapshotNote = fix.optString("snapshotNote", "")
                session.fixTs = fix.optLong("ts", 0L)
            }
            val verify = o.optJSONObject("verify")
            if (verify != null) {
                session.verifyChecked = stringList(verify.optJSONArray("checked"))
                session.verifyUnverified = stringList(verify.optJSONArray("unverified"))
                session.verifySnapshotId = verify.optStringOrNull("snapshotId")
                session.verifySnapshotNote = verify.optString("snapshotNote", "")
                session.verifyComparisonNote = verify.optString("comparisonNote", "")
                session.verifyTs = verify.optLong("ts", 0L)
            }
            val side = o.optJSONObject("sideEffects")
            if (side != null) {
                session.sideEffectsDiff = stringList(side.optJSONArray("diff"))
                session.sideEffectsSnapshotId = side.optStringOrNull("snapshotId")
                session.sideEffectsSnapshotNote = side.optString("snapshotNote", "")
                session.sideEffectsTs = side.optLong("ts", 0L)
            }
            session
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Step 9 — the loop: a new result becomes the new baseline.
     * Starts a NEW session for [newSymptom] with previousId
     * linked to [session]'s id; the old session's record is
     * left exactly as it stands, as history. Null when the new
     * session's record could not be written (see [start]).
     */
    @Synchronized
    fun iterate(storeDir: File, session: Session, newSymptom: Symptom): Session? =
        start(storeDir, newSymptom, previousId = session.id)

    // ---------- persistence + journal helpers ----------

    /** Write [session]'s record atomically-ish (temp file in
     *  the same dir, then rename over — the house discipline),
     *  so a torn write never takes the whole record. */
    private fun writeSession(storeDir: File, session: Session): Boolean {
        val f = sessionFile(storeDir, session.id) ?: return false
        return try {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(session.toJson().toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(session.toJson().toString(), Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun journalLine(stage: String, text: String) {
        try {
            NovaJournal.write("diagnosis", stage, text)
        } catch (e: Exception) {
            // The journal must never take diagnosis down.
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
 *  JSON null, or empty — the session record writes snapshot ids
 *  and previousId as explicit JSON null when there are none. */
private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").ifEmpty { null }
}
