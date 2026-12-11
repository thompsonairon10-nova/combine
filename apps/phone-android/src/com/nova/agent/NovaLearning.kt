package com.nova.agent

import java.io.File
import org.json.JSONObject

/**
 * NovaLearning — the Universal Learning Law as machinery
 * (owner, voice call 2026-11-23 07:55 EST: "use that same
 * rule for learning for all messages, all builds, all
 * debugging and all coding"; the six refinements adopted
 * 07:58 EST: "That's what I want to do"; placed on build
 * 58, urgent, 07:59 EST).
 *
 * THE LAW (its canonical text lives in
 * docs/architecture/memory-and-documents.md, "The Universal
 * Learning Law"): everywhere she learns — messages, builds,
 * debugging, coding, snapshots — she keeps the GOOD and the
 * BAD as lessons, deletes what's not good, and REUSES what
 * she kept on the next similar job.
 *
 * The machinery, one set of doors for every domain:
 *
 *  - LESSON NODES in the vault (`vault/lessons/`, kind
 *    `lesson`, one node per kept lesson, filed through
 *    NovaVaultNotes — his edits win, re-filing never
 *    duplicates). A lesson's body carries the fixed lines:
 *    Tried / Happened / Take-away / Cause / Grade / Status /
 *    Evidence. A lesson without a take-away line is data,
 *    not a lesson — the filing door REFUSES it (refinement
 *    2: every kept lesson carries "next time, do X").
 *  - THE LESSON CHECK ([checkpoint]) — a named, mechanical
 *    step at a job's start, not a hope (refinement 1): it
 *    scans the job's lessons, journals what it found, and
 *    returns the steering set — correction-grade lessons
 *    first (refinement 3), superseded lessons excluded
 *    (refinement 4), environment-caused fails returned in
 *    the non-steering bucket (refinement 5: kept, but they
 *    never steer — no superstitions from a dead network or
 *    a full disk).
 *  - THE CULL ([closeJob]) — the learning pass at a job's
 *    end. Capture was total; retention is the cull: one
 *    outcome node (the meaningful past) + one node per fail
 *    + one node per reusable good; the job's step snapshots
 *    (the heavy kind — NovaSnapshots store copies, the
 *    `auto-<runId>-<point>` family, ~8 per run) are deleted
 *    except the final state's and each fail's (a fail's
 *    evidence is its lesson's payload — reuse may need what
 *    it holds). The cull is journalled in aggregate: taken /
 *    filed / kept / deleted, never silent. `diagnosis-*`
 *    snapshots are NEVER culled here — they are repair
 *    backups under the verified-backup law; their retention
 *    stays under the shipped byte cap.
 *  - CORRECTION lessons (grade `correction`, from his
 *    corrections) are UN-CULLABLE: no door in this file
 *    deletes a lesson node at all, and a correction is
 *    never superseded by an outcome — only by a newer
 *    correction (refinement 3).
 *  - SUPERSEDE ([supersede]): when a job SUCCEEDS on a road,
 *    its close marks that road's standing bad outcome
 *    lessons superseded — kept as history, out of the
 *    steering set (refinement 4).
 *  - THE USE-LINE ([useLines]): when a job consumed lessons,
 *    its report says so, one line per lesson — "Used the
 *    lesson from <date>: <take-away>" — so a wrong lesson
 *    can be spotted and corrected by him (refinement 6,
 *    which feeds refinement 3).
 *
 * The two snapshot kinds, honestly: her loop's per-step
 * snapshots are hash/reference journal records (light —
 * bytes per step; they stay in the journal as the audit
 * trail, and this pass reads the session's step records
 * derived from them). The STORE snapshots are the heavy
 * kind and are what the cull deletes.
 *
 * Domains: the job key names the job's home (the pinpoint
 * rule's home): a build run, a diagnosis session, a drive,
 * a chat/correction context. The doors are domain-blind.
 * Dir-based on storeDir; nothing throws into a caller.
 */
object NovaLearning {

    const val FOLDER = "lessons"
    const val LEDGER = "lessonLedger"

    enum class Verdict { GOOD, BAD }

    /** A fail's cause (refinement 5): hers (her own error),
     *  road (the road itself is broken), environment (the
     *  world failed — kept, never steering). */
    enum class Cause { HERS, ROAD, ENVIRONMENT }

    /** CORRECTION = born from his correction (un-cullable,
     *  top-ranked). OUTCOME = judged from a job's outcome. */
    enum class Grade { CORRECTION, OUTCOME }

    data class Lesson(
        val id: String,
        val jobKey: String,
        val verdict: Verdict,
        val cause: Cause?,
        val grade: Grade,
        val superseded: Boolean,
        val supersededBy: String,
        val takeAway: String,
        val tried: String,
        val happened: String,
        val evidence: String,
        val created: String,
        val relPath: String,
        /** vc217 §LEARN-LOOP (the codec's verification line):
         *  true only when the filing caller handed in real
         *  evidence (a checked success, a classified failure,
         *  his correction). A body with no `Verified:` line —
         *  every lesson filed before this build — parses as
         *  unverified, honestly. Unverified lessons are kept
         *  but never steer (§2.2). */
        val verified: Boolean = false
    ) {
        /** Steering = standing, and not an environment fail. */
        val steering: Boolean
            get() = !superseded && !(verdict == Verdict.BAD && cause == Cause.ENVIRONMENT)
    }

    data class LessonCheck(
        val steering: List<Lesson>,
        val nonSteering: List<Lesson>,
        val supersededCount: Int
    )

    // ---------- the lesson body codec ----------

    private fun bodyOf(
        jobKey: String, verdict: Verdict, tried: String, happened: String,
        takeAway: String, cause: Cause?, grade: Grade,
        status: String, evidence: String, date: String,
        verified: Boolean = false
    ): String {
        val sb = StringBuilder()
        sb.append("# ").append(jobKey).append(" — ")
            .append(if (verdict == Verdict.GOOD) "good" else "bad")
            .append(" lesson · ").append(date).append('\n')
        sb.append("\nTried: ").append(tried.replace('\n', ' '))
        sb.append("\nHappened: ").append(happened.replace('\n', ' '))
        sb.append("\nTake-away: ").append(takeAway.replace('\n', ' '))
        if (verdict == Verdict.BAD && cause != null) {
            sb.append("\nCause: ").append(cause.name.lowercase())
        }
        sb.append("\nGrade: ").append(grade.name.lowercase())
        sb.append("\nStatus: ").append(status)
        // vc217 §LEARN-LOOP: the verification line is ALWAYS
        // written by this codec from the caller's evidence —
        // never defaulted to verified. Absence (a legacy
        // body) parses as unverified in parseLesson.
        sb.append("\nVerified: ").append(if (verified) "verified" else "unverified")
        if (evidence.isNotEmpty()) sb.append("\nEvidence: ").append(evidence.replace('\n', ' '))
        sb.append('\n')
        return sb.toString()
    }

    private fun parseLesson(found: NovaVaultNotes.Found): Lesson? {
        val jobKey = found.props["source"] ?: return null
        if (jobKey.isEmpty()) return null
        fun line(prefix: String): String =
            found.body.lines().firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim() ?: ""
        val head = found.body.lines().firstOrNull { it.startsWith("# ") } ?: ""
        val verdict = when {
            head.contains("— bad lesson") -> Verdict.BAD
            head.contains("— good lesson") -> Verdict.GOOD
            else -> return null
        }
        val cause = when (line("Cause: ").lowercase()) {
            "hers" -> Cause.HERS
            "road" -> Cause.ROAD
            "environment" -> Cause.ENVIRONMENT
            else -> null
        }
        val grade = if (line("Grade: ").lowercase() == "correction") Grade.CORRECTION else Grade.OUTCOME
        val status = line("Status: ")
        return Lesson(
            id = found.id,
            jobKey = jobKey,
            verdict = verdict,
            cause = cause,
            grade = grade,
            superseded = status.startsWith("superseded"),
            supersededBy = status.removePrefix("superseded by ").takeIf { status.startsWith("superseded") } ?: "",
            takeAway = line("Take-away: "),
            tried = line("Tried: "),
            happened = line("Happened: "),
            evidence = line("Evidence: "),
            created = found.props["created"] ?: "",
            relPath = found.relPath,
            verified = line("Verified: ").lowercase() == "verified"
        )
    }

    /** Every lesson node for [jobKey], parsed. */
    fun lessons(storeDir: File, jobKey: String): List<Lesson> =
        NovaVaultNotes.scanFolder(storeDir, FOLDER)
            .mapNotNull { parseLesson(it) }
            .filter { it.jobKey == jobKey }

    /** All lesson nodes, every job (the index's raw material
     *  and the cull's census). */
    fun allLessons(storeDir: File): List<Lesson> =
        NovaVaultNotes.scanFolder(storeDir, FOLDER).mapNotNull { parseLesson(it) }

    // ---------- vc217 §LEARN-LOOP: the structured prefix + method counts ----------

    /** One worked step's identity (§2.0): the attempt's
     *  (tool, target, method), keyed by 124's
     *  NovaLoopRecovery.targetKeyOf / methodKeyOf at filing
     *  time and carried inside the lesson's free-text Tried
     *  line as the structured prefix
     *  `tool <name> on <target> via <method>` — a convention
     *  inside the codec's existing line, no codec break:
     *  older lessons simply have no prefix and match by
     *  jobKey/words only. */
    data class MethodPrefix(val tool: String, val target: String, val method: String)

    /** The structured prefix line for a worked step. */
    fun prefixLine(tool: String, target: String, method: String): String =
        "tool $tool on $target via $method"

    /** Parse a Tried line's structured prefix, or null when
     *  the line carries none (every pre-125 lesson). The
     *  prefix may sit anywhere in the line; the tool name
     *  ends at " on ", the target at " via ". */
    fun prefixOf(tried: String): MethodPrefix? {
        val start = tried.indexOf("tool ")
        if (start < 0) return null
        val rest = tried.substring(start + 5)
        val onIdx = rest.indexOf(" on ")
        if (onIdx <= 0) return null
        val afterTool = rest.substring(onIdx + 4)
        val viaIdx = afterTool.indexOf(" via ")
        if (viaIdx < 0) return null
        val tool = rest.substring(0, onIdx).trim()
        val target = afterTool.substring(0, viaIdx).trim()
        val method = afterTool.substring(viaIdx + 5).trim()
        if (tool.isEmpty() || method.isEmpty()) return null
        return MethodPrefix(tool, target, method)
    }

    /** Landed / failed tallies for one method prefix. */
    data class MethodCounts(val landed: Int, val failed: Int)

    /** §2.3 — method counts DERIVED at check time by
     *  scanning the lesson store; no counts file, no
     *  counters to drift. Landed = GOOD lessons carrying
     *  the prefix (standing, plus superseded-by-success
     *  history — a superseded GOOD is still a landing);
     *  failed = BAD lessons carrying the prefix whose cause
     *  is hers or the road (environment fails never count
     *  against a method — no superstitions). */
    fun methodCounts(lessons: List<Lesson>): Map<MethodPrefix, MethodCounts> {
        val out = LinkedHashMap<MethodPrefix, MethodCounts>()
        for (l in lessons) {
            val p = prefixOf(l.tried) ?: continue
            val cur = out[p] ?: MethodCounts(0, 0)
            out[p] = when {
                l.verdict == Verdict.GOOD -> cur.copy(landed = cur.landed + 1)
                l.verdict == Verdict.BAD && (l.cause == Cause.HERS || l.cause == Cause.ROAD) ->
                    cur.copy(failed = cur.failed + 1)
                else -> cur
            }
        }
        return out
    }

    // ---------- filing ----------

    /**
     * File one lesson node. Returns its id, or null when the
     * lesson is refused — a kept lesson MUST carry its
     * take-away line (refinement 2); a bad lesson must carry
     * its cause (refinement 5). His-edit discipline applies:
     * re-filing the same lesson is a no-op, and an edited
     * node is never overwritten.
     */
    fun recordLesson(
        storeDir: File,
        jobKey: String,
        verdict: Verdict,
        tried: String,
        happened: String,
        takeAway: String,
        cause: Cause?,
        grade: Grade,
        evidence: String,
        now: Long,
        /** vc217 §LEARN-LOOP: verification is stamped from
         *  the CALLER's evidence, never defaulted — a caller
         *  with no evidence files unverified (the parameter's
         *  only default is the honest one). */
        verified: Boolean = false
    ): String? {
        if (takeAway.isBlank()) return null
        if (verdict == Verdict.BAD && cause == null) return null
        return try {
            val date = NovaVaultNotes.dateOf(now)
            val id = "lesson-${NovaMemoryVault.slugOf(jobKey)}-" +
                NovaVaultNotes.sha("$jobKey|$tried|$happened|$takeAway|$now").take(10)
            val body = bodyOf(jobKey, verdict, tried, happened, takeAway, cause, grade, "standing", evidence, date, verified)
            val state = NovaVaultNotes.stateJson(storeDir)
            val r = NovaVaultNotes.fileNote(
                storeDir, state, LEDGER, FOLDER, "", id, "lesson",
                "$jobKey lesson", "$jobKey: $takeAway",
                "Tried: $tried · Happened: $happened",
                jobKey, body, now
            )
            NovaVaultNotes.saveStateJson(storeDir, state)
            if (r.outcome == NovaVaultNotes.Outcome.EDIT_KEPT) {
                NovaJournal.write("learning", "lesson-edit-kept", "His edit to ${r.relPath} stands; the lesson was not re-filed over it.")
            }
            id
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the check (refinement 1: a step, not a hope) ----------

    /** The pure read: the job's lessons, split into the
     *  steering set (corrections first, then newest), the
     *  kept-but-non-steering set, and the superseded count. */
    fun lessonsFor(storeDir: File, jobKey: String): LessonCheck {
        val all = lessons(storeDir, jobKey)
        val standing = all.filter { !it.superseded }
        val steering = standing.filter { it.steering }
            .sortedWith(compareByDescending<Lesson> { it.grade == Grade.CORRECTION }.thenByDescending { it.created })
        val nonSteering = standing.filter { !it.steering }
        return LessonCheck(steering, nonSteering, all.count { it.superseded })
    }

    /**
     * THE LESSON CHECK — the named mechanical step at a
     * job's start (wired at the build loop's session start
     * and the diagnosis session's open): scan the job's kept
     * lessons, journal the check, return the steering set
     * for the job to work under.
     */
    fun checkpoint(storeDir: File, jobKey: String): LessonCheck {
        val check = lessonsFor(storeDir, jobKey)
        try {
            NovaJournal.write(
                "learning", "lesson-check",
                "Lesson check for '$jobKey' before the job starts: ${check.steering.size} steering lesson(s)" +
                    (if (check.steering.isNotEmpty()) " — first: \"${check.steering.first().takeAway}\"" else "") +
                    ", ${check.nonSteering.size} kept non-steering, ${check.supersededCount} superseded (history)."
            )
        } catch (e: Exception) {
            // The journal never takes the check down.
        }
        return check
    }

    /** The use-lines for a job's report (refinement 6): one
     *  per steering lesson the check handed the job. */
    fun useLines(check: LessonCheck): List<String> =
        check.steering.map { "Used the lesson from ${it.created}: ${it.takeAway}" }

    // ---------- supersede (refinement 4) ----------

    /**
     * Mark one lesson superseded by [byWhat]: kept, readable,
     * out of the steering set. A correction-grade lesson is
     * superseded ONLY by a newer correction (grade of the
     * superseding lesson [byGrade]); an outcome never
     * supersedes a correction. A node HE edited is left
     * standing and journalled, never rewritten.
     */
    fun supersede(storeDir: File, lessonId: String, byWhat: String, byGrade: Grade, now: Long): Boolean {
        return try {
            val found = NovaVaultNotes.findById(storeDir, FOLDER, lessonId) ?: return false
            val lesson = parseLesson(found) ?: return false
            if (lesson.superseded) return true
            if (lesson.grade == Grade.CORRECTION && byGrade != Grade.CORRECTION) return false
            val state = NovaVaultNotes.stateJson(storeDir)
            val ledger = NovaVaultNotes.stateSection(state, LEDGER)
            val filedSha = ledger.optString(found.relPath, "")
            if (filedSha.isNotEmpty() && found.bodySha != filedSha) {
                NovaJournal.write("learning", "lesson-supersede-kept", "His edit to ${found.relPath} stands; the supersede mark was not written over it.")
                return false
            }
            val newBody = found.body.lines().joinToString("\n") { line ->
                if (line.startsWith("Status: ")) "Status: superseded by $byWhat" else line
            }.let { if (it.endsWith("\n")) it else it + "\n" }
            val r = NovaVaultNotes.fileNote(
                storeDir, state, LEDGER, FOLDER, "", lesson.id, "lesson",
                "${lesson.jobKey} lesson", found.l0, found.l1, lesson.jobKey, newBody, now
            )
            NovaVaultNotes.saveStateJson(storeDir, state)
            if (r.outcome == NovaVaultNotes.Outcome.UPDATED || r.outcome == NovaVaultNotes.Outcome.UNCHANGED) {
                NovaJournal.write("learning", "lesson-superseded", "Lesson ${lesson.id} ('${lesson.takeAway}') marked superseded by $byWhat — kept as history, no longer steering.")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    // ---------- the cull (the learning pass at job end) ----------

    /** One step of a finished job, as the wiring recorded
     *  it: its point name, its verdict (null = neutral —
     *  neither taught nor failed), its cause when bad, its
     *  take-away when it carries one, and the store snapshot
     *  it took, when it took one. */
    data class StepFact(
        val point: String,
        val verdict: Verdict?,
        val cause: Cause?,
        val takeAway: String,
        val snapshotId: String?,
        /** vc217 §LEARN-LOOP: the caller's own Tried line
         *  when it carries one (the chat road's structured
         *  prefix rides here); blank keeps the standing
         *  "step <point>" form. */
        val tried: String = "",
        /** The caller's own Happened line; blank keeps the
         *  standing forms ("the step failed" / "landed"). */
        val happened: String = "",
        /** The caller's verification evidence for this step
         *  (§2.1-2); no evidence files unverified. */
        val verified: Boolean = false
    )

    data class CloseReport(
        val outcomeNodeId: String?,
        val lessonIds: List<String>,
        val snapshotsKept: Int,
        val snapshotsDeleted: Int,
        val superseded: Int
    )

    /**
     * THE LEARNING PASS at a job's end: file the outcome
     * node + the fail nodes + the reusable-good nodes; cull
     * the job's step snapshots to (final state + each fail);
     * on success, supersede the road's standing bad outcome
     * lessons; journal the aggregate. [steps] are the job's
     * own records — the pass judges only what it is handed.
     * Snapshot deletion is fenced to the `auto-` step family
     * by the snapshot's own recorded name: a snapshot whose
     * name is not in that family (diagnosis backups above
     * all) is never deleted here, whatever it is handed.
     */
    fun closeJob(
        storeDir: File,
        jobKey: String,
        succeeded: Boolean,
        outcomeTried: String,
        outcomeHappened: String,
        outcomeTakeAway: String,
        steps: List<StepFact>,
        now: Long,
        outcomeCause: Cause = Cause.ROAD,
        /** vc217 §LEARN-LOOP: the caller's verification
         *  evidence for the OUTCOME node itself (§2.1-2);
         *  no evidence files it unverified. */
        outcomeVerified: Boolean = false
    ): CloseReport {
        val filed = ArrayList<String>()
        var kept = 0
        var deleted = 0
        var supersededCount = 0
        // The lessons standing BEFORE this job filed its own:
        // supersede-on-success judges only these — a fail this
        // job filed and recovered from in-job is a live
        // lesson, not a fixed road.
        val priorBad = try {
            lessons(storeDir, jobKey)
                .filter {
                    !it.superseded && it.verdict == Verdict.BAD && it.grade == Grade.OUTCOME &&
                        it.cause != Cause.ENVIRONMENT // an environment fail's cause is not repaired by this job's success
                }
                .map { it.id }
        } catch (e: Exception) {
            emptyList()
        }
        try {
            // The outcome node — the meaningful past, always.
            recordLesson(
                storeDir, jobKey,
                if (succeeded) Verdict.GOOD else Verdict.BAD,
                outcomeTried, outcomeHappened, outcomeTakeAway,
                if (succeeded) null else outcomeCause,
                Grade.OUTCOME, "job outcome", now,
                verified = outcomeVerified
            )?.let { filed.add(it) }
            // Fail nodes + reusable-good nodes.
            for (s in steps) {
                when (s.verdict) {
                    Verdict.BAD -> recordLesson(
                        storeDir, jobKey, Verdict.BAD,
                        s.tried.ifBlank { "step ${s.point}" },
                        s.happened.ifBlank { "the step failed" },
                        s.takeAway.ifBlank { "next time, read the ${s.point} step's failure before trusting this road" },
                        s.cause ?: Cause.HERS, Grade.OUTCOME,
                        s.snapshotId?.let { "snapshot $it" } ?: "step ${s.point}", now,
                        verified = s.verified
                    )?.let { filed.add(it) }
                    Verdict.GOOD -> if (s.takeAway.isNotBlank()) {
                        recordLesson(
                            storeDir, jobKey, Verdict.GOOD,
                            s.tried.ifBlank { "step ${s.point}" },
                            s.happened.ifBlank { "the step landed" }, s.takeAway,
                            null, Grade.OUTCOME,
                            s.snapshotId?.let { "snapshot $it" } ?: "step ${s.point}", now,
                            verified = s.verified
                        )?.let { filed.add(it) }
                    }
                    null -> { /* neutral: no node — the cull's whole point */ }
                }
            }
            // The snapshot cull: keep the final state's + each
            // fail's; delete the rest of the auto- family.
            val entries = try { NovaSnapshots.list(storeDir) } catch (e: Exception) { emptyList() }
            val byId = entries.associateBy { it.id }
            val keepIds = HashSet<String>()
            // The final state = the last step snapshot in the
            // job's own (auto-) family — a foreign-family
            // snapshot handed in with the steps is not the
            // job's final state and is never the cull's to judge.
            steps.lastOrNull { s ->
                s.snapshotId != null && byId[s.snapshotId]?.name?.startsWith("auto-") == true
            }?.snapshotId?.let { keepIds.add(it) }
            for (s in steps) if (s.verdict == Verdict.BAD) s.snapshotId?.let { keepIds.add(it) }
            val seen = HashSet<String>()
            for (s in steps) {
                val id = s.snapshotId ?: continue
                if (!seen.add(id)) continue
                val entry = byId[id]
                if (entry == null) continue
                if (!entry.name.startsWith("auto-")) continue // not the step family: never culled here
                if (id in keepIds) {
                    kept++
                } else if (NovaSnapshots.deleteSnapshot(storeDir, id)) {
                    deleted++
                }
            }
            // On success, the road's standing bad outcome
            // lessons are superseded by this job.
            if (succeeded) {
                for (id in priorBad) {
                    if (id in filed) continue
                    if (supersede(storeDir, id, "$jobKey (${NovaVaultNotes.dateOf(now)})", Grade.OUTCOME, now)) supersededCount++
                }
            }
            NovaJournal.write(
                "learning", "learning-cull",
                "Learning pass for '$jobKey': ${steps.size} step(s) taken, ${filed.size} lesson node(s) filed (the good and the bad kept), " +
                    "$kept step snapshot(s) kept (final state + fails), $deleted deleted, $supersededCount lesson(s) superseded. The rest was working material and is gone."
            )
        } catch (e: Exception) {
            try {
                NovaJournal.write("learning", "learning-cull-failed", "The learning pass for '$jobKey' failed (${e.javaClass.simpleName}); the job's own record stands and no snapshot was culled past the failure point.")
            } catch (ignored: Exception) {
            }
        }
        // LAWMAKING (build 65 freeze; the doc-rewrite lane's
        // DESIGN §4.1 + §7): after the lessons are filed, the
        // pass offers standing lessons carrying an `Amends:`
        // line to NovaDocRewrite.amendFromLesson — the ONE
        // seat where lawmaking enters. The Amends: line names
        // the target; the lesson's take-away, minus that line,
        // is the replacement text. Idempotent: a lesson whose
        // amendment already stands in the rewrite journal is
        // not re-offered.
        try {
            offerAmendments(storeDir, now)
        } catch (e: Exception) {
            // Lawmaking never takes the learning pass down.
        }
        return CloseReport(filed.firstOrNull(), filed, kept, deleted, supersededCount)
    }

    /** The lawmaking offer (DESIGN §4.1): scan the standing
     *  lessons for an `Amends:` line and hand each new one to
     *  the amendment door. Every outcome is journaled; a
     *  landed amendment is named by the rewrite journal's own
     *  report line (DESIGN §4.2's never-silent discipline). */
    private fun offerAmendments(storeDir: File, now: Long) {
        val already = try {
            NovaDocRewrite.journal(storeDir)
                .filter { it.trigger == "self-amendment" || it.trigger == "learning-correction" }
                .map { it.lessonId }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        val root = try {
            NovaStore.store()
        } catch (e: Exception) {
            JSONObject()
        }
        for (lesson in allLessons(storeDir)) {
            if (lesson.superseded) continue
            if (lesson.id in already) continue
            val lines = lesson.takeAway.lines()
            val amendsIdx = lines.indexOfFirst { it.trim().startsWith("Amends:") }
            if (amendsIdx < 0) continue
            val target = lines[amendsIdx].trim().removePrefix("Amends:").trim()
            if (target.isEmpty()) continue
            val body = lines.filterIndexed { i, _ -> i != amendsIdx }.joinToString("\n").trim()
            if (body.isEmpty()) continue
            val r = NovaDocRewrite.amendFromLesson(storeDir, root, lesson.id, target, body, now)
            if (r.ok) {
                val entry = try {
                    NovaDocRewrite.journal(storeDir).firstOrNull { it.journalId == r.journalId }
                } catch (e: Exception) {
                    null
                }
                NovaJournal.write(
                    "learning", "lawmaking",
                    if (entry != null) NovaDocRewrite.reportLine(entry)
                    else "Law amended: $target — from lesson ${lesson.id} (${r.journalId})"
                )
                try {
                    NovaStore.saveNow()
                } catch (e: Exception) {
                    // The amendment's own layers persisted;
                    // the store save is retried by the store's
                    // own discipline.
                }
            } else {
                NovaJournal.write(
                    "learning", "lawmaking-refused",
                    "Lesson ${lesson.id} offered an amendment of $target; the door refused: ${r.reason}"
                )
            }
        }
    }
}
