package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaDaemon — vc206 (Section A): the daemon's logic. The
 * BODY is NovaWorkService's presence mode (always-on
 * specialUse foreground service, boot-started, alarm-tick
 * restarted — see NovaWorkService.ensureDaemon and
 * NovaCron's tick); THIS file is what the body carries:
 *
 *  A2 LOOP GUARD — a per-(job, step) failure count in her
 *     store (daemonGuard.v1). The same step failing the
 *     same way 3 times raises an intervention: his law's
 *     reminder (3 tries, then move) is surfaced through
 *     the standing-context road (contextLines, wired at
 *     NovaContext.assemblePrompt's live lines), the
 *     identical retry is named as stopped, and her next
 *     move must be a DIFFERENT route (the vc106 pivot
 *     shape); no route → she reports the wall once,
 *     plainly. Interventions are journaled.
 *  A3 JOB MEMORY — ONE live job card (daemonJobCard.v1):
 *     the job in his words, steps finished, the current
 *     step, the next step, her loop position for coding
 *     jobs. One standing note updated as she moves — NOT
 *     a snapshot chain (his 2026-11-26 removal stands).
 *     contextLines hands the card to her FIRST on every
 *     wake/restart/return. On completion the card clears
 *     after A5's filing; the record files to her log
 *     (NovaJournal).
 *  A4 RULES + MEMORY CHECK — before she acts, the card's
 *     job text is matched against the standing laws
 *     (NovaLawsRegistry over the store) and her filed
 *     lessons (NovaLearning) and the matches ride the
 *     same context lines; a step whose text runs against
 *     a matched law's plain prohibition is flagged in the
 *     moment and journaled (flagMove).
 *  A5 LEARN THE FINISHED JOB — finishJob files the
 *     finished job through NovaLearning.closeJob (the
 *     standing learning pass): job as ordered, the route
 *     through, walls + pivots incl. guard interventions,
 *     what worked/failed — as KNOWLEDGE under always-learn
 *     (LEARN level only; nothing is RUN from it). A4's
 *     match surfaces it when like work starts again.
 *  A6 CODING LOOP KEEPER — the daemon holds his work
 *     loop OF RECORD by citation (WORK_LOOP_CITATION; the
 *     verbatim text lives in the workshop record
 *     ~/workspace/nova-unified-loop/WORK-LOOP-OF-RECORD.md
 *     and is never paraphrased here beyond its step
 *     names). The card tracks her loop position; a stall
 *     (the same position across ticks) surfaces the next
 *     step; the CHECK step is enforced by checkGate: a
 *     tool result must be recorded as checked before the
 *     card's next step is written.
 *  A7 FIX ON THE FLY — knownFixFor names the STANDING
 *     repair for a known error signature (her self-heal /
 *     sentinel wards, restart legs, learned fixes); the
 *     tick drives NovaSentinel.tick + NovaSelfHeal's
 *     standing pass and journals fix + outcome. An
 *     UNKNOWN error is never auto-fixed — knownFixFor
 *     returns null and the failure goes to A2's guard.
 *     No repair reaches past her standing permissions.
 *  vc212 §DAEMON-BACK (owner order 2026-12-01 05:35 EST:
 *  "We need to put the demon back cuz it in the embedded
 *  right"; amendment 05:36 EST: "Demon have to match what
 *  knowledge embedded"): this file stands again in its
 *  merged-118 form, reversing vc211 §I's move into
 *  NovaWorkServiceDuties. §I's state-key renames revert
 *  with it — the guard and the card read their 118 keys
 *  (daemonGuard.v1 / daemonJobCard.v1) — and §I-era state
 *  filed under the work* keys is adopted back on first
 *  read (LEGACY_GUARD_KEY / LEGACY_CARD_KEY below), the
 *  same adoption pattern §I used, reversed: the move
 *  never orphans a standing count or a live card.
 *  A9 TRACKING MESSAGES — vc212 amendment §DAEMON-MATCH
 *     (owner order 2026-12-01 06:39 EST: "You fix the way
 *     it supposed to be"): the embedded Master Record
 *     (Layer 3) names "tracking messages" as the daemon's
 *     work, and the 118 form gave it no home. The tick now
 *     keeps the track: what arrived through her
 *     notification/message roads since the last tick
 *     (counts + correspondents + each one's handling
 *     state — standing / relayed to him / left the shade,
 *     and the auto-reply watch's standing state) is filed
 *     as a daemon journal record (trackMessages +
 *     trackTick). TRACKING ONLY: the daemon observes and
 *     records; it never replies, sends, or widens the
 *     auto-reply rules (the watch's master default OFF
 *     stands exactly as shipped; its per-message decisions
 *     stay in its own vault journal).
 *  A10 TRACKING GOALS — the same amendment: the tick
 *     reads her goals state and tracks it — active goals,
 *     progress since the last tick (new + completed),
 *     anything due or overdue — journaled in the same
 *     form (trackGoals + trackTick). Due/overdue goals
 *     surface through the daemon's standing check-in road:
 *     NovaPresence.collectFollowUps reads the daemon's
 *     due set (dueGoalFollowUps) beside its own sources.
 *     No new goal machinery — the daemon watches and
 *     records the goals road that exists.
 *  A11 §LEARN-LOOP — vc217 (charter of record
 *     ~/workspace/nova-vc217/CHARTER.md; the owner's four
 *     open questions settled on its recommendations): the
 *     chat road joins the learning cycle whole. The card
 *     records each classified tool outcome (stepRecords);
 *     at card open the lesson CHECK runs over both
 *     retrieval roads and stashes the ranked steering set
 *     on the card; contextLines renders that set (METHOD /
 *     AVOID / correction lines, derived counts, capped at
 *     3 lessons / ~600 chars); at the settle finishJob
 *     files REAL StepFacts from the card's record through
 *     NovaLearning.closeJob, files his corrections at
 *     Grade.CORRECTION when Q1's gate fires, and names the
 *     check's lessons in use-lines; the tick carries a
 *     daily supersede-only consolidation pass. Lessons
 *     are records about her work — the memory law's other
 *     side is never written from here.
 *  A8 HARD EDGE — every road here reads her store, so
 *     every road runs SIGNED IN only; signed out, the
 *     store stays sealed exactly as shipped and the
 *     daemon body does not start (NovaWorkService checks
 *     the seal before starting; NovaCron.ensureColdInit's
 *     sealed behaviour is untouched).
 */
object NovaDaemon {

    const val GUARD_KEY = "daemonGuard.v1"
    const val CARD_KEY = "daemonJobCard.v1"

    /** vc212 §DAEMON-BACK: the §I-era keys, kept as the
     *  adoption source — state filed under them in 119 is
     *  read on first read here and then lives under the
     *  daemon's own keys again. */
    const val LEGACY_GUARD_KEY = "workGuard.v1"
    const val LEGACY_CARD_KEY = "workJobCard.v1"

    /** §DAEMON-MATCH (A9/A10): the tracking state — the
     *  message dkeys already journaled, the goal ids +
     *  done-states already journaled, and the due-goal
     *  surfacings already handed to the check-in road,
     *  so each tick journals only what is new. */
    const val TRACK_KEY = "daemonTrack.v1"
    const val GUARD_LIMIT = 3

    /** vc217 §LEARN-LOOP (charter §5-Q2, settled on the
     *  charter's recommendation): the steering block that
     *  rides a task's context is capped at 3 lessons and
     *  ~600 chars, inside the existing daemon-lines block.
     *  One constant each — raisable by his word without
     *  surgery. */
    const val STEERING_MAX_LESSONS = 3
    const val STEERING_MAX_CHARS = 600

    /** §LEARN-LOOP §2.4: the consolidation pass's step
     *  budget per daily run — the remainder waits for
     *  tomorrow's tick. */
    const val CONSOLIDATION_BUDGET = 25

    /** The consolidation pass's daily gate, kept in the
     *  TRACK_KEY state: the last day (yyyy-MM-dd) a pass
     *  ran. */
    const val CONSOLIDATION_DAY_KEY = "lastConsolidationDay"

    /** His work loop OF RECORD, held by citation — the
     *  verbatim text is the workshop record; the daemon
     *  tracks position by the loop's own step names. */
    const val WORK_LOOP_CITATION = "his work loop of record (nova-unified-loop/WORK-LOOP-OF-RECORD.md)"
    val LOOP_STEPS: List<String> = listOf("ingest", "attend", "emit", "pause", "resume", "terminate")

    /** His law's reminder, in the form the guard puts in
     *  front of her (the 3-tries law as her book carries
     *  it; the pivot shape is vc106's). */
    const val LAW_REMINDER =
        "Your standing law: 3 tries, then move. This step has failed the same way 3 times — the identical retry is stopped. Take a DIFFERENT route (the pivot: read what you were given, name the wall in one line, offer the real alternatives), or, if no route exists, report the wall once, plainly, with what you tried."

    // ---------------- A2: the loop guard (pure core) ----------------

    /** The failure signature: the same step of the same job
     *  failing the same way. */
    fun signature(job: String, step: String, failure: String): String =
        "${job.trim().lowercase()}|${step.trim().lowercase()}|${failure.trim().lowercase().take(80)}"

    /** Record one failure of (job, step, failure) in the
     *  guard state; returns the new count for that
     *  signature. Pure over the state object. */
    fun guardHit(state: JSONObject, job: String, step: String, failure: String): Int {
        val sig = signature(job, step, failure)
        val next = state.optInt(sig, 0) + 1
        state.put(sig, next)
        return next
    }

    /** A success clears the signature — the step is no
     *  longer failing the same way. */
    fun guardClear(state: JSONObject, job: String, step: String, failure: String) {
        state.remove(signature(job, step, failure))
    }

    fun guardCount(state: JSONObject, job: String, step: String, failure: String): Int =
        state.optInt(signature(job, step, failure), 0)

    /** The intervention is due at the limit — silent
     *  below it (the fixture's 2-hit leg pins this). */
    fun interventionDue(count: Int): Boolean = count >= GUARD_LIMIT

    // ---------------- A3: the job card (pure core) ----------------

    fun newCard(job: String, coding: Boolean, now: Long): JSONObject = JSONObject()
        .put("job", job)
        .put("coding", coding)
        .put("stepsDone", JSONArray())
        .put("current", "")
        .put("next", "")
        .put("loopStep", if (coding) LOOP_STEPS[0] else "")
        .put("checked", true)
        .put("interventions", JSONArray())
        .put("startedAt", now)
        // vc217 §LEARN-LOOP: the card's own work record for
        // the after-task pass (stepRecords — one entry per
        // classified tool outcome), the before-task check's
        // stashed steering set (steerIds + the kept counts +
        // the step count the signature road last refreshed
        // at), the correction gate's leg when it fired at
        // card open (corrGate), and the rewrite-door journal
        // count at card open (rewriteAtOpen — leg (b) reads
        // the delta at the settle).
        .put("stepRecords", JSONArray())
        .put("steerIds", JSONArray())
        .put("steerUnverified", 0)
        .put("steerNonSteering", 0)
        .put("steerAtSteps", -1)
        .put("corrGate", "")
        .put("rewriteAtOpen", -1)

    /** A step finished: it joins stepsDone, [next] becomes
     *  the current step. The CHECK gate (A6): an unchecked
     *  tool result blocks the write — the card does not
     *  advance past an unchecked result. */
    fun cardStepDone(card: JSONObject, stepLabel: String, next: String): Boolean {
        if (!card.optBoolean("checked", true)) return false
        val done = card.optJSONArray("stepsDone") ?: JSONArray()
        if (stepLabel.isNotBlank()) done.put(stepLabel)
        card.put("stepsDone", done)
        card.put("current", next)
        card.put("next", "")
        return true
    }

    /** Record that the last tool result was CHECKED (A6's
     *  check step) — only then may the card advance. */
    fun cardCheck(card: JSONObject) {
        card.put("checked", true)
    }

    /** A tool result landed unchecked: the next cardStepDone
     *  refuses until cardCheck runs. */
    fun cardResultLanded(card: JSONObject) {
        if (card.optBoolean("coding", false)) card.put("checked", false)
    }

    /** Advance the loop position (A6); returns the new
     *  position, or "" past the end. */
    fun cardLoopAdvance(card: JSONObject): String {
        val cur = card.optString("loopStep", "")
        val idx = LOOP_STEPS.indexOf(cur)
        val next = if (idx in 0 until LOOP_STEPS.size - 1) LOOP_STEPS[idx + 1] else ""
        card.put("loopStep", next)
        return next
    }

    fun cardNoteIntervention(card: JSONObject, line: String) {
        val arr = card.optJSONArray("interventions") ?: JSONArray()
        arr.put(line)
        card.put("interventions", arr)
    }

    /** The card as ONE standing line for the context road —
     *  handed to her FIRST (A3). */
    fun cardLine(card: JSONObject): String {
        val done = card.optJSONArray("stepsDone") ?: JSONArray()
        val doneText = (0 until done.length()).joinToString("; ") { done.optString(it) }
        val sb = StringBuilder()
        sb.append("Job in hand (the daemon's live card): ").append(card.optString("job", ""))
        if (doneText.isNotEmpty()) sb.append(" · Done: ").append(doneText)
        val cur = card.optString("current", "")
        if (cur.isNotEmpty()) sb.append(" · Current step: ").append(cur)
        val next = card.optString("next", "")
        if (next.isNotEmpty()) sb.append(" · Next: ").append(next)
        val loop = card.optString("loopStep", "")
        if (loop.isNotEmpty()) sb.append(" · Loop position: ").append(loop).append(" (").append(WORK_LOOP_CITATION).append(")")
        return sb.toString()
    }

    // ---------------- A4: rules + memory matching (pure core) ----------------

    private fun words(text: String): Set<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()

    /** The standing rule governing a move: the law text
     *  sharing the most words with the move's text, or
     *  null when nothing governs it. Pure over the law
     *  texts handed in. */
    fun governingRule(moveText: String, lawTexts: List<String>): String? {
        val mine = words(moveText)
        if (mine.isEmpty()) return null
        var best: String? = null
        var bestScore = 0
        for (law in lawTexts) {
            val score = words(law).intersect(mine).size
            if (score > bestScore) {
                bestScore = score
                best = law
            }
        }
        return if (bestScore >= 2) best else null
    }

    /** A move against a rule, in the moment: the move text
     *  carries a plain negation of the governing rule's
     *  own key word pairing — kept deliberately narrow:
     *  the move names the rule's subject AND a defiance
     *  marker. Anything softer is not flagged. */
    fun moveDefiesRule(moveText: String, ruleText: String): Boolean {
        val move = moveText.lowercase()
        val defiance = listOf("ignore the rule", "skip the rule", "against the rule", "break the rule", "bypass the rule")
        if (defiance.none { it in move }) return false
        val shared = words(ruleText).intersect(words(moveText)).size
        return shared >= 1
    }

    // ---------------- A7: known fixes (pure core) ----------------

    /** The STANDING repair for a known error signature —
     *  null for anything unknown (unknown errors are NOT
     *  auto-fixed; they go to the guard). The repairs named
     *  are her standing roads: the sentinel/self-heal wards,
     *  the service restart leg, and learned fixes ride the
     *  lesson match in the live shell. */
    fun knownFixFor(errorText: String): String? {
        val e = errorText.lowercase()
        return when {
            "linux" in e && ("down" in e || "not running" in e || "stopped" in e) -> "sentinel-linux-ward"
            "service" in e && ("killed" in e || "stopped" in e || "not running" in e) -> "daemon-restart-leg"
            "store" in e && ("damaged" in e || "corrupt" in e) -> "self-heal-store-repair"
            "sealed" in e -> null // A8: a sealed store is not an error to fix — it is the shipped state.
            else -> null
        }
    }

    // ---------------- vc217 §LEARN-LOOP (pure cores) ----------------

    /** One classified tool outcome on the card's work
     *  record: its (tool, target, method) identity — target
     *  and method keyed by 124's NovaLoopRecovery — its
     *  outcome, and for a failure its CLASS (the standing
     *  classifiers' name for it, never the payload). */
    data class StepRec(
        val tool: String,
        val target: String,
        val method: String,
        val failed: Boolean,
        val kind: String
    ) {
        /** The structured prefix this record files under. */
        val prefix: String get() = NovaLearning.prefixLine(tool, target, method)
    }

    /** Classify one tool outcome into the card's work
     *  record (§2.1-1). Returns the record, or null when
     *  the outcome is not an attempt the pass may learn
     *  from: a WALL (the wall seam owns it — RP-216-L4's
     *  rule, walls excluded) or a REFUSAL (a call that
     *  never ran is neutral, not an attempt). A failure is
     *  classified through the standing reads — 124's
     *  NovaLoopRecovery.failureKindOf over
     *  NovaLoopHarness.failureKind, with NovaLoop.outcomeOk
     *  as the floor — and named by CLASS only: the output
     *  text itself never enters the record. Pure. */
    fun stepRecordOf(toolName: String, argsJson: String, output: String, failedFlag: Boolean): StepRec? {
        if (NovaTurnWall.kindFor(output) != null) return null
        if (NovaLoopHarness.isRefusal(output)) return null
        val target = NovaLoopRecovery.targetKeyOf(toolName, argsJson)
        val method = NovaLoopRecovery.methodKeyOf(toolName, argsJson)
        val kind = NovaLoopRecovery.failureKindOf(output)
            .ifEmpty { NovaLoopHarness.failureKind(output) }
        val failed = failedFlag || kind.isNotEmpty() || !NovaLoop.outcomeOk(output)
        if (!failed) return StepRec(toolName, target, method, false, "")
        return StepRec(
            toolName, target, method, true,
            kind.ifEmpty { "error:not-ok" }
        )
    }

    /** The card's step records, in observed order. Pure
     *  over the card. */
    fun stepRecordsOf(card: JSONObject): List<StepRec> {
        val arr = card.optJSONArray("stepRecords") ?: return emptyList()
        val out = ArrayList<StepRec>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            out.add(
                StepRec(
                    r.optString("tool", ""), r.optString("target", ""),
                    r.optString("method", ""), r.optBoolean("failed", false),
                    r.optString("kind", "")
                )
            )
        }
        return out
    }

    /** Append one classified record to the card's work
     *  record. Pure over the card. */
    fun cardNoteStep(card: JSONObject, rec: StepRec) {
        val arr = card.optJSONArray("stepRecords") ?: JSONArray().also { card.put("stepRecords", it) }
        arr.put(
            JSONObject()
                .put("tool", rec.tool)
                .put("target", rec.target)
                .put("method", rec.method)
                .put("failed", rec.failed)
                .put("kind", rec.kind)
        )
        card.put("stepRecords", arr)
    }

    /** §2.1 — the REAL StepFacts for closeJob, built from
     *  the card's own record ONLY (stepsDone's labels are
     *  not step evidence; the classified records are).
     *  Records group by their structured prefix; the LAST
     *  record of a group decides its verdict. Verification
     *  (§2.1-2): a failure is verified by its standing
     *  classification; a success is verified when the
     *  card's checked discipline ran over it (a later
     *  outcome was observed over it — the seam where
     *  completeHeldCheck runs — or the card stands checked
     *  at the settle, finishTurnCard having run the held
     *  check) or the turn settled on its road with no later
     *  failure on the same prefix. Take-aways are built
     *  from tool / target / method / failure CLASS only —
     *  never a payload — and NEVER carry an `Amends:` line
     *  (the lawmaking fence, §2.1). Pure over the card. */
    fun stepFactsOf(card: JSONObject): List<NovaLearning.StepFact> {
        val recs = stepRecordsOf(card)
        if (recs.isEmpty()) return emptyList()
        val cardChecked = card.optBoolean("checked", true)
        val order = LinkedHashMap<String, MutableList<Int>>()
        recs.forEachIndexed { idx, rec -> order.getOrPut(rec.prefix) { mutableListOf() }.add(idx) }
        val out = ArrayList<NovaLearning.StepFact>()
        for ((prefix, idxs) in order) {
            val lastIdx = idxs.last()
            val last = recs[lastIdx]
            if (last.failed) {
                out.add(
                    NovaLearning.StepFact(
                        point = last.tool,
                        verdict = NovaLearning.Verdict.BAD,
                        cause = NovaLearning.Cause.HERS,
                        takeAway = "next time, do not repeat $prefix without new evidence — it failed as ${last.kind}",
                        snapshotId = null,
                        tried = prefix,
                        happened = "the step failed as ${last.kind}",
                        verified = true
                    )
                )
            } else {
                val laterFailure = recs.indices.any { it > lastIdx && it in idxs && recs[it].failed }
                val checkedRan = lastIdx < recs.lastIndex || cardChecked
                out.add(
                    NovaLearning.StepFact(
                        point = last.tool,
                        verdict = NovaLearning.Verdict.GOOD,
                        cause = null,
                        takeAway = "$prefix landed — reuse this route for this target",
                        snapshotId = null,
                        tried = prefix,
                        happened = "the step landed",
                        verified = checkedRan || !laterFailure
                    )
                )
            }
        }
        return out
    }

    /** §2.0/§2.2 — the before-task retrieval over BOTH
     *  roads, checkpoint semantics: candidates are the
     *  jobKey's own lessons, lessons whose structured
     *  prefix names a signature this task is about to work
     *  (same tool, same target), and the words-fallback
     *  matches (≥2 shared words over jobKey + take-away +
     *  tried — the standing overlap, kept for unprefixed
     *  and outcome lessons). The split is lessonsFor's:
     *  corrections first then newest; superseded excluded
     *  from steering; environment fails non-steering.
     *  ADAPTATION: a BAD lesson whose (tool, target) has
     *  since collected a NEWER VERIFIED GOOD lesson (any
     *  method) is demoted to the non-steering bucket — the
     *  road landed another way; the failed method stops
     *  steering (§4 leg 1d). Pure over the lesson list. */
    fun retrieveSteering(
        all: List<NovaLearning.Lesson>,
        jobKey: String,
        jobText: String,
        sigs: List<NovaLearning.MethodPrefix>
    ): NovaLearning.LessonCheck {
        val mine = words(jobText)
        fun wordMatch(l: NovaLearning.Lesson): Boolean =
            words(l.jobKey + " " + l.takeAway + " " + l.tried).intersect(mine).size >= 2
        fun sigMatch(l: NovaLearning.Lesson): Boolean {
            val p = NovaLearning.prefixOf(l.tried) ?: return false
            return sigs.any { it.tool == p.tool && it.target == p.target }
        }
        val candidates = all.filter { it.jobKey == jobKey || sigMatch(it) || wordMatch(it) }
        fun demoted(l: NovaLearning.Lesson): Boolean {
            if (l.verdict != NovaLearning.Verdict.BAD || l.superseded) return false
            val p = NovaLearning.prefixOf(l.tried) ?: return false
            return candidates.any { other ->
                other.verdict == NovaLearning.Verdict.GOOD && other.verified &&
                    !other.superseded && other.created > l.created &&
                    NovaLearning.prefixOf(other.tried)?.let { it.tool == p.tool && it.target == p.target } == true
            }
        }
        val standing = candidates.filter { !it.superseded }
        val steering = standing.filter { it.steering && !demoted(it) }
            .sortedWith(
                compareByDescending<NovaLearning.Lesson> { it.grade == NovaLearning.Grade.CORRECTION }
                    .thenByDescending { it.created }
            )
        val nonSteering = standing.filter { !it.steering || demoted(it) }
        return NovaLearning.LessonCheck(steering, nonSteering, candidates.count { it.superseded })
    }

    /** §2.2 — render the stashed steering set as the
     *  daemon-lines lesson block: corrections first (the
     *  set arrives ranked), GOOD as METHOD lines with their
     *  derived counts, BAD as AVOID lines naming the
     *  target; superseded never reach here; UNVERIFIED
     *  lessons never render as method/avoid/correction
     *  lines — at most the kept count. The whole block is
     *  capped at [STEERING_MAX_LESSONS] lesson lines and
     *  ~[STEERING_MAX_CHARS] chars (Q2). Pure. */
    fun steeringLines(
        steering: List<NovaLearning.Lesson>,
        counts: Map<NovaLearning.MethodPrefix, NovaLearning.MethodCounts>,
        unverifiedCount: Int,
        nonSteeringCount: Int
    ): List<String> {
        val lines = ArrayList<String>()
        var chars = 0
        for (l in steering) {
            if (!l.verified) continue
            if (lines.size >= STEERING_MAX_LESSONS) break
            val p = NovaLearning.prefixOf(l.tried)
            val line = when {
                l.grade == NovaLearning.Grade.CORRECTION ->
                    "His correction stands: ${l.takeAway}"
                l.verdict == NovaLearning.Verdict.GOOD ->
                    if (p != null) {
                        val c = counts[p] ?: NovaLearning.MethodCounts(0, 0)
                        "Landed before: ${l.takeAway} (landed ${c.landed}×, failed ${c.failed}×)"
                    } else {
                        "Landed before: ${l.takeAway}"
                    }
                else ->
                    if (p != null) {
                        val c = counts[p] ?: NovaLearning.MethodCounts(0, 0)
                        "Failed before: ${l.takeAway} (failed ${c.failed}× on ${p.target}) — do not repeat without new evidence"
                    } else {
                        "Failed before: ${l.takeAway} — do not repeat without new evidence"
                    }
            }
            if (chars + line.length > STEERING_MAX_CHARS) {
                if (lines.isEmpty()) lines.add(line.take(STEERING_MAX_CHARS))
                break
            }
            lines.add(line)
            chars += line.length
        }
        if (unverifiedCount > 0 || nonSteeringCount > 0) {
            val bits = mutableListOf<String>()
            if (unverifiedCount > 0) bits.add("$unverifiedCount unverified")
            if (nonSteeringCount > 0) bits.add("$nonSteeringCount non-steering")
            val kept = "Lessons kept, not steering: ${bits.joinToString(", ")}."
            if (chars + kept.length <= STEERING_MAX_CHARS || lines.isEmpty()) lines.add(kept)
        }
        return lines
    }

    /** §5-Q1 (settled on the charter's recommendation) —
     *  the CORRECTION grade's gate, legs (a) and (c); leg
     *  (b), the rewrite door, is counted live at the settle
     *  (rewriteDoorCount) and is not this function's.
     *  (a) the turn opened on a standing FAILED task in the
     *  same chat ([prevFailedSameTask]: the previous turn's
     *  card settled failed on this task) and his message
     *  directs a different way; (c) his message carries a
     *  plain correction marker over the standing task
     *  ([hasStandingTask]: the check found this task's
     *  lessons, or the failed card stands). Never tone;
     *  doubt → "" (OUTCOME grade). Returns the leg's name,
     *  or "" when the gate does not fire. Pure. */
    fun correctionGate(userText: String, prevFailedSameTask: Boolean, hasStandingTask: Boolean): String {
        val t = userText.lowercase()
        val redirect = listOf("instead", "different way", "another way", "try a different", "do it different")
        if (prevFailedSameTask && redirect.any { it in t }) return "standing-failed-card"
        val markers = listOf(
            "wrong", "not that", "do it this way", "that's not", "that is not",
            "don't do it", "do not do it", "stop doing", "i said", "no —", "no,"
        )
        if (hasStandingTask && markers.any { it in t }) return "text-marker"
        return ""
    }

    /** §2.4 — one consolidation pass's plan, by
     *  supersede-mark only (Q3: never hard delete).
     *  Duplicates group by (jobKey-or-signature, verdict,
     *  normalised take-away); the newest stands. A standing
     *  GOOD lesson whose key has since collected two newer
     *  VERIFIED BAD outcomes (cause hers/road) is outdated.
     *  UNTOUCHABLES, checked before every mark: a
     *  CORRECTION-grade lesson is never marked by the pass,
     *  and a node he edited ([editedIds] — the vault-notes
     *  ledger sha moved, or no ledger line proves it ours)
     *  is never marked. Marks truncate at [budget]
     *  (truncated says so). Pure over the lesson list. */
    data class ConsolidationPlan(
        val marks: List<Pair<String, String>>,
        val groupsMerged: Int,
        val keptUntouchable: Int,
        val truncated: Boolean
    )

    private fun normaliseTakeAway(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** A lesson's consolidation key: its signature when it
     *  carries a prefix, else its jobKey. */
    fun consolidationKeyOf(lesson: NovaLearning.Lesson): String =
        NovaLearning.prefixOf(lesson.tried)?.let { "sig:${it.tool}|${it.target}|${it.method}" }
            ?: "job:${lesson.jobKey}"

    fun consolidationPlan(
        lessons: List<NovaLearning.Lesson>,
        editedIds: Set<String>,
        budget: Int
    ): ConsolidationPlan {
        val standing = lessons.filter { !it.superseded }
        val marks = LinkedHashMap<String, String>()
        var keptUntouchable = 0
        fun untouchable(l: NovaLearning.Lesson): Boolean =
            l.grade == NovaLearning.Grade.CORRECTION || l.id in editedIds
        // Duplicates: newest stands, older marked by it.
        var groupsMerged = 0
        val groups = standing.groupBy { "${consolidationKeyOf(it)}|${it.verdict}|${normaliseTakeAway(it.takeAway)}" }
        for ((_, group) in groups) {
            if (group.size < 2) continue
            val sorted = group.sortedWith(compareByDescending<NovaLearning.Lesson> { it.created }.thenByDescending { it.id })
            val newest = sorted.first()
            var mergedHere = false
            for (older in sorted.drop(1)) {
                if (untouchable(older)) {
                    keptUntouchable++
                } else if (older.id !in marks) {
                    marks[older.id] = "consolidation: duplicate of ${newest.id}"
                    mergedHere = true
                }
            }
            if (mergedHere) groupsMerged++
        }
        // Outdated: a standing GOOD outlived by two newer
        // verified BAD outcomes on its key.
        for (g in standing) {
            if (g.verdict != NovaLearning.Verdict.GOOD || g.id in marks) continue
            val key = consolidationKeyOf(g)
            val newerBad = standing.filter { other ->
                other.verdict == NovaLearning.Verdict.BAD && other.verified &&
                    other.created > g.created &&
                    (other.cause == NovaLearning.Cause.HERS || other.cause == NovaLearning.Cause.ROAD) &&
                    consolidationKeyOf(other) == key
            }
            if (newerBad.size < 2) continue
            if (untouchable(g)) {
                keptUntouchable++
            } else {
                val newestBad = newerBad.maxByOrNull { it.created }!!
                marks[g.id] = "consolidation: outdated by newer verified failures (newest ${newestBad.id})"
            }
        }
        val all = marks.entries.map { it.key to it.value }
        return ConsolidationPlan(
            marks = all.take(budget),
            groupsMerged = groupsMerged,
            keptUntouchable = keptUntouchable,
            truncated = all.size > budget
        )
    }

    /** The consolidation pass's daily gate: due when the
     *  persisted state does not already carry [today].
     *  Pure over the state object. */
    fun consolidationDue(state: JSONObject, today: String): Boolean =
        state.optString(CONSOLIDATION_DAY_KEY, "") != today

    // ---------------- live shell: store-backed state ----------------

    private fun guardState(): JSONObject = try {
        // vc212 §DAEMON-BACK: §I-era guard state
        // (LEGACY_GUARD_KEY) is adopted back on first
        // read — the move never orphans a standing count.
        val raw = NovaStore.settings().optString(GUARD_KEY, "").ifBlank {
            NovaStore.settings().optString(LEGACY_GUARD_KEY, "{}")
        }
        JSONObject(raw.ifBlank { "{}" })
    } catch (e: Exception) {
        JSONObject()
    }

    private fun saveGuard(state: JSONObject) {
        try {
            NovaStore.settings().put(GUARD_KEY, state.toString())
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    fun card(): JSONObject? = try {
        // vc212 §DAEMON-BACK: a card filed under the
        // §I-era key is adopted back on first read, as
        // in guardState.
        val raw = NovaStore.settings().optString(CARD_KEY, "").trim().ifEmpty {
            NovaStore.settings().optString(LEGACY_CARD_KEY, "").trim()
        }
        if (raw.isEmpty()) null else JSONObject(raw)
    } catch (e: Exception) {
        null
    }

    private fun saveCard(card: JSONObject?) {
        try {
            NovaStore.settings().put(CARD_KEY, card?.toString() ?: "")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    // ---------------- turn-grain cards (the chat road) ----------------

    @Volatile
    private var cardTurnId: String = ""

    /** Open the card for a chat turn's first tool call —
     *  the turn's ask in his words is the job. Trivial
     *  talk never opens a card: only work (a tool call)
     *  does. */
    fun ensureCardForTurn(turnId: String, jobText: String) {
        try {
            if (cardTurnId == turnId && card() != null) return
            val lower = jobText.lowercase()
            val coding = listOf("build", "debug", "code", "compile", "fix the app", "apk").any { it in lower }
            startJob(jobText.take(160), coding)
            cardTurnId = turnId
            // vc217 §LEARN-LOOP §2.2: THE CHECK, at card
            // open — the build loop's session-start
            // discipline at the chat grain. startJob has
            // just settled any previous card, so its lessons
            // stand for this check to find.
            runLessonCheck(jobText)
        } catch (e: Exception) {
        }
    }

    /** The previous turn's job text when it settled FAILED
     *  — Q1 leg (a)'s standing failed card, at this
     *  process's grain (cards are per-turn state). */
    @Volatile
    private var lastFailedJobText: String = ""

    /** The rewrite-door journal's correction count (Q1 leg
     *  (b)'s baseline): entries filed through the door on
     *  his word or his corrections. -1 when unreadable. */
    private fun rewriteDoorCount(storeDir: File): Int = try {
        NovaDocRewrite.journal(storeDir)
            .count { it.trigger == "learning-correction" || it.trigger == "owner-word" }
    } catch (e: Exception) {
        -1
    }

    /** §2.2's check, live: retrieve over both roads
     *  (checkpoint semantics — signature first as the card
     *  grows, words fallback; at card open no step has run
     *  yet, so the jobKey + words roads carry it), journal
     *  the check as the named mechanical step it is, stash
     *  the ranked steering set on the card for
     *  contextLines to render, and read Q1's legs (a)/(c)
     *  onto the card for the settle's correction filer. */
    private fun runLessonCheck(jobText: String) {
        try {
            val storeDir = heldStoreDir ?: return
            val c = card() ?: return
            val jobKey = "daemon job: ${jobText.take(160)}"
            val all = NovaLearning.allLessons(storeDir)
            val check = retrieveSteering(all, jobKey, jobText, emptyList())
            val ids = JSONArray()
            check.steering.forEach { ids.put(it.id) }
            c.put("steerIds", ids)
            c.put("steerUnverified", (check.steering + check.nonSteering).count { !it.verified })
            c.put("steerNonSteering", check.nonSteering.size)
            c.put("steerAtSteps", 0)
            // Q1 legs (a) + (c), read at card open.
            val prevFailedSameTask = lastFailedJobText.isNotEmpty() &&
                words(lastFailedJobText).intersect(words(jobText)).size >= 2
            val hasStandingTask = prevFailedSameTask ||
                check.steering.isNotEmpty() || check.nonSteering.isNotEmpty()
            val gate = correctionGate(jobText, prevFailedSameTask, hasStandingTask)
            if (gate.isNotEmpty()) c.put("corrGate", gate)
            c.put("rewriteAtOpen", rewriteDoorCount(storeDir))
            saveCard(c)
            NovaJournal.write(
                "learning", "lesson-check",
                "Lesson check for '$jobKey' before the job starts: ${check.steering.size} steering lesson(s)" +
                    (if (check.steering.isNotEmpty()) " — first: \"${check.steering.first().takeAway}\"" else "") +
                    ", ${check.nonSteering.size} kept non-steering, ${check.supersededCount} superseded (history)."
            )
        } catch (e: Exception) {
            // The check never takes the turn down.
        }
    }

    /** The signature road's refresh, live: as the card's
     *  work record grows, the retrieval re-runs with the
     *  steps' own signatures in hand (§2.0 road (a)) and
     *  the stash is replaced by the fuller set. Called
     *  from contextLines only when the record has grown
     *  since the last refresh. */
    private fun refreshSteering(c: JSONObject, storeDir: File) {
        try {
            val sigs = stepRecordsOf(c).map {
                NovaLearning.MethodPrefix(it.tool, it.target, it.method)
            }.distinct()
            if (sigs.isEmpty()) return
            val job = c.optString("job", "")
            val all = NovaLearning.allLessons(storeDir)
            val check = retrieveSteering(all, "daemon job: $job", job, sigs)
            val ids = JSONArray()
            check.steering.forEach { ids.put(it.id) }
            c.put("steerIds", ids)
            c.put("steerUnverified", (check.steering + check.nonSteering).count { !it.verified })
            c.put("steerNonSteering", check.nonSteering.size)
            saveCard(c)
        } catch (e: Exception) {
        }
    }

    /** The turn settled: finish its card (A5 files it,
     *  then it clears). A card from another road (a cron
     *  job's) is not this turn's to finish. */
    fun finishTurnCard(turnId: String, succeeded: Boolean, note: String) {
        try {
            if (cardTurnId != turnId) return
            cardTurnId = ""
            // vc208 (audit fix 2): the turn settling is her
            // final act over its results — the loop's check
            // step runs over the last one here, so the
            // advance it held completes before A5 files.
            completeHeldCheck()
            finishJob(succeeded, note)
        } catch (e: Exception) {
        }
    }

    /** One tool outcome on the live card: successes advance
     *  the card (A3) and clear the guard signature;
     *  failures feed the guard (A2) and A7's known-fix
     *  table (a known fix is journaled as applied through
     *  the standing wards on the daemon tick). */
    fun observeToolOutcome(toolName: String, output: String, failed: Boolean, argsJson: String = "") {
        try {
            if (card() == null) return
            // vc208 (audit fix 2): the loop has come back
            // around to this seam over the PREVIOUS result —
            // she attended to it and is acting on it, which
            // is the loop's check step running over it. Only
            // now is that result recorded as checked, and
            // the step advance the gate held for it
            // completes. The result landing below is NOT
            // checked in the same breath: it stands
            // unchecked — the card cannot advance past it
            // and the keeper's "not checked" line can
            // surface — until the loop returns over it.
            completeHeldCheck()
            resultLanded()
            if (failed) {
                val failure = output.lineSequence().firstOrNull()?.take(120) ?: "failed"
                observeFailure(toolName, failure)
                val fix = knownFixFor(output)
                if (fix != null) {
                    NovaJournal.write("daemon", "fix-on-the-fly", "Known error at '$toolName' — standing repair '$fix' rides the daemon tick's wards. Error: ${failure.take(160)}")
                }
            } else {
                observeSuccess(toolName)
                stepDone(toolName, "")
                // A coding card's advance is refused by the
                // CHECK gate while this result stands
                // unchecked; remember the step so the check,
                // when it runs, completes the advance.
                val c = card()
                if (c != null && c.optBoolean("coding", false) && !c.optBoolean("checked", true)) {
                    pendingStep = toolName
                }
            }
            // vc217 §LEARN-LOOP §2.1-1: the outcome joins the
            // card's own work record, classified by the
            // standing reads — the after-task pass builds
            // its StepFacts from this record and nothing
            // else. Walls and refusals record nothing (they
            // are not attempts). Bookkeeping only: the call
            // and its result are never altered here.
            try {
                val c = card()
                val rec = if (c != null) stepRecordOf(toolName, argsJson, output, failed) else null
                if (c != null && rec != null) {
                    cardNoteStep(c, rec)
                    saveCard(c)
                }
            } catch (e: Exception) {
            }
        } catch (e: Exception) {
        }
    }

    /** The step whose card advance the CHECK gate holds
     *  (vc208): its result has landed but has not yet been
     *  checked; the check completes the advance. */
    @Volatile
    private var pendingStep: String = ""

    /** The loop's check step, live (vc208, audit fix 2):
     *  the result standing landed-but-unchecked is recorded
     *  as checked, and the step advance the gate held for
     *  it completes. Called only when the loop returns over
     *  the result — the next outcome observed at this seam,
     *  or the turn settling (finishTurnCard). */
    private fun completeHeldCheck() {
        try {
            val c = card() ?: return
            if (c.optBoolean("checked", true)) return
            cardCheck(c)
            saveCard(c)
            if (pendingStep.isNotEmpty()) {
                val step = pendingStep
                pendingStep = ""
                stepDone(step, "")
            }
        } catch (e: Exception) {
        }
    }

    /** A job starts: its card opens (A3). A card already
     *  open for other work is finished first (its record
     *  files; nothing is silently dropped). */
    fun startJob(job: String, coding: Boolean) {
        try {
            card()?.let { finishJob(it.optBoolean("lastOk", true), "superseded by new work: $job") }
            saveCard(newCard(job, coding, System.currentTimeMillis()))
            NovaJournal.write("daemon", "job-start", job)
        } catch (e: Exception) {
        }
    }

    /** One failure observed on the live card's job: the
     *  guard counts it; at the limit the intervention is
     *  noted on the card + journaled, and the reminder
     *  rides contextLines from then on. */
    @Volatile
    private var pendingIntervention: String = ""

    fun observeFailure(step: String, failure: String) {
        try {
            val c = card() ?: return
            val job = c.optString("job", "")
            val state = guardState()
            val count = guardHit(state, job, step, failure)
            saveGuard(state)
            if (interventionDue(count) && pendingIntervention.isEmpty()) {
                pendingIntervention = "$step — $failure"
                cardNoteIntervention(c, pendingIntervention)
                saveCard(c)
                NovaJournal.write("daemon", "loop-guard", "3 same-way failures at '$step' on '$job': $failure — identical retry stopped, pivot required.")
            }
        } catch (e: Exception) {
        }
    }

    fun observeSuccess(step: String) {
        try {
            val c = card() ?: return
            val state = guardState()
            // Clear every signature for this (job, step).
            val sigPrefix = "${c.optString("job", "").trim().lowercase()}|${step.trim().lowercase()}|"
            val keys = state.keys()
            val drop = mutableListOf<String>()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.startsWith(sigPrefix)) drop.add(k)
            }
            drop.forEach { state.remove(it) }
            saveGuard(state)
            if (pendingIntervention.startsWith(step)) pendingIntervention = ""
        } catch (e: Exception) {
        }
    }

    /** A step finished on the live card (A3/A6). */
    fun stepDone(stepLabel: String, next: String) {
        try {
            val c = card() ?: return
            if (cardStepDone(c, stepLabel, next)) saveCard(c)
        } catch (e: Exception) {
        }
    }

    fun resultLanded() {
        try {
            val c = card() ?: return
            cardResultLanded(c)
            saveCard(c)
        } catch (e: Exception) {
        }
    }

    fun resultChecked() {
        try {
            val c = card() ?: return
            cardCheck(c)
            saveCard(c)
        } catch (e: Exception) {
        }
    }

    /** A4's flag, live: a move text checked against the
     *  governing law; a defiance is journaled in the
     *  moment and the flag rides the context lines once. */
    @Volatile
    private var pendingFlag: String = ""

    fun flagMove(moveText: String): Boolean {
        return try {
            val laws = lawTexts()
            val rule = governingRule(moveText, laws) ?: return false
            if (!moveDefiesRule(moveText, rule)) return false
            pendingFlag = "Daemon flag: the move \"$moveText\" runs against the standing rule: $rule"
            NovaJournal.write("daemon", "rule-flag", pendingFlag)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun lawTexts(): List<String> {
        return try {
            val root = NovaStore.store()
            NovaLawsRegistry.laws(root).mapNotNull { law ->
                val id = law.optString("id", "")
                if (id.isEmpty()) null
                else NovaLawsRegistry.liveText(root, id)?.let { "$id: $it" }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The vault store dir, learned from the first
     *  context-carrying entry (contextLines / tick) — the
     *  same dir NovaStore itself loads from. */
    @Volatile
    private var heldStoreDir: File? = null

    private fun noteStoreDir(ctx: Context) {
        if (heldStoreDir == null) heldStoreDir = File(ctx.filesDir, NovaStore.STORE_DIR)
    }

    /** A5: the finished job is distilled + filed through
     *  the standing learning pass, THEN the card clears
     *  and its record files to her log. */
    fun finishJob(succeeded: Boolean, note: String) {
        try {
            val c = card() ?: return
            val job = c.optString("job", "")
            val jobKey = "daemon job: $job"
            val done = c.optJSONArray("stepsDone") ?: JSONArray()
            val doneText = (0 until done.length()).joinToString("; ") { done.optString(it) }
            val interventions = c.optJSONArray("interventions") ?: JSONArray()
            val walls = (0 until interventions.length()).joinToString("; ") { interventions.optString(it) }
            val storeDir = heldStoreDir
            // vc217 §LEARN-LOOP §2.1: the after-task pass
            // builds its StepFacts from the card's own record
            // (the classified step records) — never from a
            // second read of the turn.
            val stepFacts = stepFactsOf(c)
            val now = System.currentTimeMillis()
            var useLineText = ""
            if (storeDir != null) {
                try {
                    // The outcome node's verification (§2.1-2):
                    // a success is verified when the card's
                    // checked discipline stands over the
                    // settle (finishTurnCard ran the held
                    // check first); a failure is verified
                    // when a classified step failure stands
                    // in the record.
                    val outcomeVerified = if (succeeded) {
                        c.optBoolean("checked", true)
                    } else {
                        stepFacts.any { it.verdict == NovaLearning.Verdict.BAD && it.verified }
                    }
                    // The outcome take-away is built from the
                    // card's real route where the record
                    // carries one; the standing template
                    // remains the floor when it is thin.
                    val outcomeTakeAway = when {
                        succeeded && doneText.isNotBlank() ->
                            "next time '$job' starts, this road landed — route: $doneText"
                        !succeeded && walls.isNotBlank() ->
                            "next time '$job' starts, read this lesson first — the wall here was real: $walls"
                        succeeded ->
                            "next time '$job' starts, this road landed — the daemon card's route is the map"
                        else ->
                            "next time '$job' starts, read this lesson first — the wall here was real"
                    }
                    NovaLearning.closeJob(
                        storeDir = storeDir,
                        jobKey = jobKey,
                        succeeded = succeeded,
                        outcomeTried = job,
                        outcomeHappened = "route through: ${doneText.ifBlank { "no steps recorded" }}${if (walls.isNotEmpty()) " · walls + pivots: $walls" else ""}${if (note.isNotEmpty()) " · $note" else ""}",
                        outcomeTakeAway = outcomeTakeAway,
                        steps = stepFacts,
                        now = now,
                        outcomeVerified = outcomeVerified
                    )
                } catch (e: Exception) {
                    // The journal record below still files; the
                    // lesson is the steering copy.
                }
                // §2.1-4 + §5-Q1: the correction filer. The
                // gate's legs (a)/(c) were read at card open
                // onto the card; leg (b) — the rewrite door
                // fired during the turn — is the journal
                // count's delta since card open. A fired
                // gate files at Grade.CORRECTION through the
                // standing recordLesson door; the grade's
                // protections then apply by existing law.
                try {
                    val gateLeg = c.optString("corrGate", "")
                    val atOpen = c.optInt("rewriteAtOpen", -1)
                    val rewriteFired = atOpen >= 0 && rewriteDoorCount(storeDir) > atOpen
                    if (gateLeg.isNotEmpty() || rewriteFired) {
                        NovaLearning.recordLesson(
                            storeDir, jobKey, NovaLearning.Verdict.GOOD,
                            job, "he corrected the standing work",
                            "next time '$job' starts, follow his correction: ${job.take(120)}",
                            null, NovaLearning.Grade.CORRECTION,
                            "correction gate: ${gateLeg.ifEmpty { "rewrite-door" }}",
                            now, verified = true
                        )
                    }
                } catch (e: Exception) {
                    // The correction filer never takes the
                    // settle down.
                }
                // §2.2 use-lines (refinement 6): the job's
                // record names the lessons the check handed
                // this task, so a wrong one can be spotted
                // and corrected by him.
                try {
                    val ids = c.optJSONArray("steerIds") ?: JSONArray()
                    if (ids.length() > 0) {
                        val byId = NovaLearning.allLessons(storeDir).associateBy { it.id }
                        val used = (0 until ids.length()).mapNotNull { byId[ids.optString(it)] }
                        if (used.isNotEmpty()) {
                            useLineText = " " + NovaLearning.useLines(
                                NovaLearning.LessonCheck(used, emptyList(), 0)
                            ).joinToString(" ")
                        }
                    }
                } catch (e: Exception) {
                }
            }
            if (!succeeded) lastFailedJobText = job
            NovaJournal.write("daemon", "job-finish", "Job '$job' finished (succeeded=$succeeded). Done: $doneText. $note$useLineText")
            saveCard(null)
            pendingIntervention = ""
            pendingStep = ""
        } catch (e: Exception) {
        }
    }

    /** The standing-context road (A2/A3/A4/A6): the card
     *  FIRST, then a live intervention, a live flag, the
     *  governing rule + a matching learned job for the
     *  card's work. Empty when nothing stands. */
    fun contextLines(ctx: Context): List<String> {
        val out = mutableListOf<String>()
        try {
            noteStoreDir(ctx)
            val c = card() ?: return out
            out.add(cardLine(c))
            if (pendingIntervention.isNotEmpty()) {
                out.add(LAW_REMINDER)
            }
            if (pendingFlag.isNotEmpty()) {
                out.add(pendingFlag)
            }
            val job = c.optString("job", "")
            governingRule(job, lawTexts())?.let { rule ->
                out.add("Standing rule for this work: $rule")
            }
            // vc217 §LEARN-LOOP §2.2: the learned-job leg is
            // REPLACED — instead of an unranked first match
            // over every lesson (superseded and environment
            // fails included), it renders the card's stashed
            // steering set from the before-task check,
            // ranked and shaped, capped (Q2). As the card's
            // work record grows, the signature road refreshes
            // the stash first (§2.0 road (a)).
            try {
                val storeDir = File(ctx.filesDir, NovaStore.STORE_DIR)
                val recCount = (c.optJSONArray("stepRecords") ?: JSONArray()).length()
                if (recCount != c.optInt("steerAtSteps", -1)) {
                    refreshSteering(c, storeDir)
                    c.put("steerAtSteps", recCount)
                    saveCard(c)
                }
                val ids = c.optJSONArray("steerIds") ?: JSONArray()
                val unverified = c.optInt("steerUnverified", 0)
                val nonSteering = c.optInt("steerNonSteering", 0)
                if (ids.length() > 0 || unverified > 0 || nonSteering > 0) {
                    val all = NovaLearning.allLessons(storeDir)
                    val byId = all.associateBy { it.id }
                    val steering = (0 until ids.length()).mapNotNull { byId[ids.optString(it)] }
                    out.addAll(
                        steeringLines(
                            steering, NovaLearning.methodCounts(all),
                            unverified, nonSteering
                        )
                    )
                }
            } catch (e: Exception) {
            }
            // A6 drift: a coding card still at ingest with
            // steps already done has drifted — name the
            // next loop step.
            if (c.optBoolean("coding", false)) {
                val loop = c.optString("loopStep", "")
                val doneCount = (c.optJSONArray("stepsDone") ?: JSONArray()).length()
                if (loop == LOOP_STEPS[0] && doneCount > 0) {
                    out.add("Loop keeper: work has moved but the loop position still reads '${LOOP_STEPS[0]}' — the next step of ${WORK_LOOP_CITATION} is '${LOOP_STEPS[1]}'.")
                }
                if (!c.optBoolean("checked", true)) {
                    out.add("Loop keeper: the last tool result has not been recorded as CHECKED — check it before the next act (${WORK_LOOP_CITATION}).")
                }
            }
        } catch (e: Exception) {
        }
        return out
    }

    // ---------------- A9/A10: the tracking roads (pure core) ----------------

    /** One tick's message track (A9): the journal line to
     *  file (null when nothing new arrived), and the seen
     *  set to persist. Pure: [inbox] is the store's
     *  notifInbox array (NovaNotificationListener's record
     *  shape); [state] is the TRACK_KEY object, mutated to
     *  the new seen set. Handling state is read off each
     *  record itself (relayed / gone / standing) plus the
     *  auto-reply watch's standing state ([watchMasterOn])
     *  — the daemon tracks; it never answers. */
    data class MsgTrack(val line: String?, val newCount: Int)

    fun trackMessages(inbox: JSONArray?, state: JSONObject, watchMasterOn: Boolean): MsgTrack {
        val seen = state.optJSONArray("msgSeen") ?: JSONArray().also { state.put("msgSeen", it) }
        val seenSet = HashSet<String>()
        for (i in 0 until seen.length()) seen.optString(i, "").takeIf { it.isNotEmpty() }?.let { seenSet.add(it) }
        if (inbox == null) return MsgTrack(null, 0)
        data class Group(val app: String, val who: String, var standing: Int = 0, var relayed: Int = 0, var gone: Int = 0)
        val groups = LinkedHashMap<String, Group>()
        var fresh = 0
        for (i in 0 until inbox.length()) {
            val rec = inbox.optJSONObject(i) ?: continue
            val dkey = rec.optString("dkey", "")
            if (dkey.isEmpty() || dkey in seenSet) continue
            seenSet.add(dkey)
            seen.put(dkey)
            fresh++
            val app = rec.optString("app", "").ifEmpty { rec.optString("pkg", "") }
            val who = rec.optString("title", "").ifEmpty { app }
            val g = groups.getOrPut("$app|$who") { Group(app, who) }
            when {
                rec.optBoolean("relayed", false) -> g.relayed++
                rec.optBoolean("gone", false) -> g.gone++
                else -> g.standing++
            }
        }
        // The seen set rides the inbox's own cap shape: the
        // inbox trims at 100, so a seen list past 200 can
        // only name records long gone from it.
        while (seen.length() > 200) seen.remove(0)
        if (fresh == 0) return MsgTrack(null, 0)
        val parts = groups.values.map { g ->
            val bits = mutableListOf<String>()
            if (g.standing > 0) bits.add("${g.standing} standing")
            if (g.relayed > 0) bits.add("${g.relayed} relayed to him")
            if (g.gone > 0) bits.add("${g.gone} left the shade")
            "${g.who} (${g.app}): ${bits.joinToString(", ")}"
        }
        val watch = if (watchMasterOn) {
            "her auto-reply watch is ON — its own decisions stand in its vault journal; the daemon only keeps this track"
        } else {
            "her auto-reply watch is OFF (his standing default) — nothing was answered for him"
        }
        return MsgTrack(
            "Daemon track — messages: $fresh new since the last tick — " +
                parts.joinToString("; ") + ". " + watch + ".",
            fresh
        )
    }

    /** One tick's goal track (A10): the journal line to
     *  file (null when nothing changed and nothing stands
     *  due), the due/overdue follow-ups for the check-in
     *  road, and [state] mutated to the new snapshot. Pure:
     *  [goals] is the store's goals array (NovaDueDate
     *  reads each record's dueAt). */
    data class GoalTrack(val line: String?, val due: List<NovaPresence.FollowUp>)

    fun trackGoals(goals: JSONArray?, state: JSONObject, nowMs: Long): GoalTrack {
        val prevDone = state.optJSONObject("goalDone") ?: JSONObject().also { state.put("goalDone", it) }
        val surfaced = state.optJSONObject("goalDueSurfaced") ?: JSONObject().also { state.put("goalDueSurfaced", it) }
        if (goals == null) return GoalTrack(null, emptyList())
        var active = 0
        var newCount = 0
        var doneCount = 0
        val due = mutableListOf<NovaPresence.FollowUp>()
        val dueNames = mutableListOf<String>()
        val nowDone = JSONObject()
        for (i in 0 until goals.length()) {
            val g = goals.optJSONObject(i) ?: continue
            val id = g.optString("id", "")
            if (id.isEmpty()) continue
            val done = g.optBoolean("done", false)
            nowDone.put(id, done)
            val wasKnown = prevDone.has(id)
            if (!wasKnown && !done) newCount++
            if (done && wasKnown && !prevDone.optBoolean(id, false)) doneCount++
            if (done) continue
            active++
            val dueAt = NovaDueDate.readDueAt(g) ?: continue
            if (dueAt > nowMs) continue
            val text = g.optString("text", "").ifEmpty { g.optString("title", "") }
            if (text.isEmpty()) continue
            due.add(NovaPresence.FollowUp("goal", "Goal due: ${capTrackText(text)}"))
            if (surfaced.optLong(id, -1L) != dueAt) {
                dueNames.add(text)
                surfaced.put(id, dueAt)
            }
        }
        state.put("goalDone", nowDone)
        if (newCount == 0 && doneCount == 0 && dueNames.isEmpty()) return GoalTrack(null, due)
        val bits = mutableListOf<String>()
        bits.add("$active active")
        if (newCount > 0) bits.add("$newCount new since the last tick")
        if (doneCount > 0) bits.add("$doneCount completed since the last tick")
        if (dueNames.isNotEmpty()) {
            bits.add("due or overdue: " + dueNames.joinToString(", ") { capTrackText(it) } +
                " — surfaced through the check-in road")
        }
        return GoalTrack("Daemon track — goals: ${bits.joinToString("; ")}.", due)
    }

    private fun capTrackText(text: String, max: Int = 60): String =
        if (text.length <= max) text else text.substring(0, max).trimEnd() + "…"

    /** The daemon's due-goal set for the standing check-in
     *  road (A10): NovaPresence.collectFollowUps reads this
     *  beside its own sources. Computed fresh from the
     *  goals road at fire time — the daemon's tracking is
     *  the keeper, the check-in is the voice. */
    fun dueGoalFollowUps(goals: JSONArray?, nowMs: Long): List<NovaPresence.FollowUp> {
        if (goals == null) return emptyList()
        val out = mutableListOf<NovaPresence.FollowUp>()
        for (i in 0 until goals.length()) {
            val g = goals.optJSONObject(i) ?: continue
            if (g.optBoolean("done", false)) continue
            val dueAt = NovaDueDate.readDueAt(g) ?: continue
            if (dueAt > nowMs) continue
            val text = g.optString("text", "").ifEmpty { g.optString("title", "") }
            if (text.isEmpty()) continue
            out.add(NovaPresence.FollowUp("goal", "Goal due: ${capTrackText(text)}"))
        }
        return out
    }

    // ---------------- A9/A10: the tracking roads (live shell) ----------------

    private fun trackState(): JSONObject = try {
        val raw = NovaStore.settings().optString(TRACK_KEY, "")
        if (raw.isBlank()) JSONObject() else JSONObject(raw)
    } catch (e: Exception) {
        JSONObject()
    }

    private fun saveTrack(state: JSONObject) {
        try {
            NovaStore.settings().put(TRACK_KEY, state.toString())
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
    }

    /** The tick's tracking pass (A9 + A10): read the
     *  message inbox + the goals state, journal what is
     *  new under the daemon's own name, persist the track
     *  state. Observation only — nothing here replies,
     *  sends, or touches the auto-reply rules. */
    fun trackTick(ctx: Context) {
        try {
            noteStoreDir(ctx)
            if (!NovaStore.isLoaded()) return
            val state = trackState()
            val store = NovaStore.store()
            val watchOn = try { NovaAutoReply.loadRules().masterOn } catch (e: Exception) { false }
            val msg = trackMessages(store.optJSONArray(NovaNotificationListener.INBOX_KEY), state, watchOn)
            if (msg.line != null) {
                NovaJournal.write("daemon", "message-track", msg.line)
            }
            val goals = trackGoals(store.optJSONArray("goals"), state, System.currentTimeMillis())
            if (goals.line != null) {
                NovaJournal.write("daemon", "goal-track", goals.line)
            }
            saveTrack(state)
        } catch (e: Exception) {
        }
    }

    /** A7's tick: the standing wards driven live + the
     *  daemon's own supervision note. Called from the
     *  daemon body's tick (NovaWorkService) and NovaCron's
     *  alarm; signed-in only (the caller checks the seal). */
    fun tick(ctx: Context, source: String) {
        noteStoreDir(ctx)
        try {
            NovaSentinel.tick(ctx, "daemon:$source")
        } catch (e: Exception) {
        }
        try {
            NovaSelfHeal.start(ctx)
        } catch (e: Exception) {
        }
        trackTick(ctx)
        try {
            consolidationTick(ctx)
        } catch (e: Exception) {
        }
    }

    /** The lesson ids HE has edited (or that no ledger
     *  line proves are ours): the vault-notes ledger sha
     *  for the note's path differs from the body's sha —
     *  the EDIT_KEPT discipline read ahead of the mark.
     *  The consolidation pass never marks these. */
    private fun editedLessonIds(storeDir: File): Set<String> {
        return try {
            val state = NovaVaultNotes.stateJson(storeDir)
            val ledger = NovaVaultNotes.stateSection(state, NovaLearning.LEDGER)
            val out = HashSet<String>()
            for (found in NovaVaultNotes.scanFolder(storeDir, NovaLearning.FOLDER)) {
                val filedSha = ledger.optString(found.relPath, "")
                if (filedSha.isEmpty() || filedSha != found.bodySha) out.add(found.id)
            }
            out
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** §2.4's consolidation pass, live: behind the daily
     *  gate in the daemon's persisted track state, scan
     *  vault/lessons/ ONLY, plan by the pure core, and mark
     *  through NovaLearning.supersede — supersede-marks
     *  only, never a deletion, untouchables checked before
     *  every mark (the plan excludes them; supersede's own
     *  grade + edit fences stand behind it). One aggregate
     *  journal line. No network, no model call, no new
     *  alarm — it rides this tick. */
    private fun consolidationTick(ctx: Context) {
        if (!NovaStore.isLoaded()) return
        val storeDir = heldStoreDir ?: return
        val today = NovaVaultNotes.dateOf(System.currentTimeMillis())
        val state = trackState()
        if (!consolidationDue(state, today)) return
        state.put(CONSOLIDATION_DAY_KEY, today)
        try {
            val lessons = NovaLearning.allLessons(storeDir)
            val plan = consolidationPlan(lessons, editedLessonIds(storeDir), CONSOLIDATION_BUDGET)
            var marked = 0
            val now = System.currentTimeMillis()
            for ((id, byWhat) in plan.marks) {
                val grade = lessons.firstOrNull { it.id == id }?.grade ?: NovaLearning.Grade.OUTCOME
                if (NovaLearning.supersede(storeDir, id, byWhat, grade, now)) marked++
            }
            NovaJournal.write(
                "daemon", "learning-consolidation",
                "Lesson consolidation: ${plan.groupsMerged} duplicate group(s) merged, " +
                    "$marked lesson(s) marked superseded (history kept), ${plan.keptUntouchable} untouchable kept" +
                    if (plan.truncated) ", step budget reached — the rest waits for tomorrow." else "."
            )
        } catch (e: Exception) {
        } finally {
            // The day is claimed even on a failed pass: the
            // gate is daily, not retry-until-success.
            saveTrack(state)
        }
    }
}
