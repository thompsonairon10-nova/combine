package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSlot64Audit — the Slot 64 audit events (SPEC-SLOT64
 * §2 step 4; schemas of record: the owner's reference
 * package, scripts/verify_slot64.py EVENT_SCHEMAS). Every
 * event her runtime emits is composed here as a JSON
 * object carrying the schema's keys, and written through
 * her JSONL audit sink — NovaJournal, as a journal entry
 * {kind: "slot64", stage: <event name>, text: <the event
 * JSON>}. The composers are pure; [validate] is the
 * line-for-line port of the reference validator's
 * per-record rules (envelope keys, known event, required
 * keys, and the boolean invariants:
 * folded_into_existing_job=false on job_created /
 * turn_disambiguation_requested / job_superseded,
 * mutated_any_job=false on question_answered /
 * turn_disambiguation_requested). Host-pinned by
 * ConcurrentFixture.
 *
 * Events her runtime emits: turn_routed, job_created,
 * question_answered, turn_disambiguation_requested,
 * job_control_applied, lease_acquired, lease_contention,
 * lease_released, job_finished, display_updated.
 * job_superseded is in the schema map (the validator knows
 * it) but her runtime does not emit it: her control
 * surface supersedes IN PLACE — the bend (clarify_prompt)
 * targets the same job and is audited as
 * job_control_applied — and a replace-job supersede door
 * is not a shipped shape on her chat surface (job-named
 * control belongs to the cron door). Named in the lane
 * report as the one un-emitted schema.
 */
object NovaSlot64Audit {

    /** The reference EVENT_SCHEMAS, verbatim (verify_slot64.py). */
    val EVENT_SCHEMAS: Map<String, Set<String>> = mapOf(
        "turn_routed" to setOf(
            "ts", "event", "turn_id", "turn_class", "message",
            "active_job_ids_at_ingress", "queued_job_ids_at_ingress"
        ),
        "job_created" to setOf(
            "ts", "event", "turn_id", "job_id", "title", "goal",
            "folded_into_existing_job", "required_leases"
        ),
        "question_answered" to setOf(
            "ts", "event", "turn_id", "answered_in_place",
            "mutated_any_job", "observed_job_ids"
        ),
        "turn_disambiguation_requested" to setOf(
            "ts", "event", "turn_id", "message", "candidate_job_ids",
            "folded_into_existing_job", "mutated_any_job"
        ),
        "job_control_applied" to setOf(
            "ts", "event", "turn_id", "job_id", "action", "new_status"
        ),
        "job_superseded" to setOf(
            "ts", "event", "turn_id", "superseded_job_id",
            "replacement_job_id", "released_leases", "folded_into_existing_job"
        ),
        "lease_acquired" to setOf(
            "ts", "event", "lease_id", "job_id", "resource_key", "mode"
        ),
        "lease_contention" to setOf(
            "ts", "event", "job_id", "holder_job_id", "resource_key", "mode", "action"
        ),
        "lease_released" to setOf(
            "ts", "event", "lease_id", "job_id", "resource_key", "mode"
        ),
        "job_finished" to setOf(
            "ts", "event", "job_id", "status"
        ),
        "display_updated" to setOf(
            "ts", "event", "trigger", "is_pinned", "active_count",
            "queued_count", "visible_job_ids"
        )
    )

    private fun base(event: String): JSONObject =
        JSONObject().put("ts", System.currentTimeMillis()).put("event", event)

    private fun ids(list: List<String>): JSONArray {
        val a = JSONArray()
        for (id in list) a.put(id)
        return a
    }

    /** The spec's mode word for a lease mode. */
    fun modeWord(mode: NovaJobLeases.Mode): String = when (mode) {
        NovaJobLeases.Mode.SHARED_READ -> "shared_read"
        NovaJobLeases.Mode.EXCLUSIVE_WRITE -> "exclusive_write"
    }

    /**
     * The spec's turn class for a concurrent-sort verdict
     * (and, for a BEND, its route): QUERY (side question /
     * conversation), NEW_JOB (a fresh job), JOB_CONTROL
     * (cancel, or the targeted supersede/clarify), AMBIGUOUS
     * (a referential edit with more than one candidate job).
     * Pure.
     */
    fun turnClassOf(
        verdict: NovaAnswerStraight.ConcurrentSort,
        bend: NovaAnswerStraight.BendRoute?
    ): String = when (verdict) {
        NovaAnswerStraight.ConcurrentSort.STOP -> "JOB_CONTROL"
        NovaAnswerStraight.ConcurrentSort.STATE_ANSWER -> "QUERY"
        NovaAnswerStraight.ConcurrentSort.QUESTION -> "QUERY"
        NovaAnswerStraight.ConcurrentSort.TALK -> "QUERY"
        NovaAnswerStraight.ConcurrentSort.ORDER -> "NEW_JOB"
        NovaAnswerStraight.ConcurrentSort.BEND -> when (bend) {
            NovaAnswerStraight.BendRoute.ASK_WHICH -> "AMBIGUOUS"
            else -> "JOB_CONTROL"
        }
    }

    fun turnRouted(
        turnId: String, turnClass: String, message: String,
        activeJobIds: List<String>, queuedJobIds: List<String>
    ): JSONObject = base("turn_routed")
        .put("turn_id", turnId)
        .put("turn_class", turnClass)
        .put("message", message)
        .put("active_job_ids_at_ingress", ids(activeJobIds))
        .put("queued_job_ids_at_ingress", ids(queuedJobIds))

    fun jobCreated(
        turnId: String, jobId: String, title: String, goal: String,
        requiredLeases: List<NovaJobLeases.LeaseRequest>
    ): JSONObject {
        val leases = JSONArray()
        for (r in requiredLeases) {
            leases.put(JSONArray().put(r.resourceKey).put(modeWord(r.mode)))
        }
        return base("job_created")
            .put("turn_id", turnId)
            .put("job_id", jobId)
            .put("title", title)
            .put("goal", goal)
            .put("folded_into_existing_job", false)
            .put("required_leases", leases)
    }

    fun questionAnswered(
        turnId: String, answeredInPlace: Boolean, observedJobIds: List<String>
    ): JSONObject = base("question_answered")
        .put("turn_id", turnId)
        .put("answered_in_place", answeredInPlace)
        .put("mutated_any_job", false)
        .put("observed_job_ids", ids(observedJobIds))

    fun disambiguationRequested(
        turnId: String, message: String, candidateJobIds: List<String>
    ): JSONObject = base("turn_disambiguation_requested")
        .put("turn_id", turnId)
        .put("message", message)
        .put("candidate_job_ids", ids(candidateJobIds))
        .put("folded_into_existing_job", false)
        .put("mutated_any_job", false)

    fun jobControlApplied(
        turnId: String, jobId: String, action: String, newStatus: String
    ): JSONObject = base("job_control_applied")
        .put("turn_id", turnId)
        .put("job_id", jobId)
        .put("action", action)
        .put("new_status", newStatus)

    fun leaseAcquired(lease: NovaJobLeases.Lease): JSONObject = base("lease_acquired")
        .put("lease_id", lease.leaseId)
        .put("job_id", lease.holderJobId)
        .put("resource_key", lease.resourceKey)
        .put("mode", modeWord(lease.mode))

    fun leaseContention(
        jobId: String, holderJobId: String, resourceKey: String,
        mode: NovaJobLeases.Mode, action: String = "wait_fifo"
    ): JSONObject = base("lease_contention")
        .put("job_id", jobId)
        .put("holder_job_id", holderJobId)
        .put("resource_key", resourceKey)
        .put("mode", modeWord(mode))
        .put("action", action)

    fun leaseReleased(lease: NovaJobLeases.Lease): JSONObject = base("lease_released")
        .put("lease_id", lease.leaseId)
        .put("job_id", lease.holderJobId)
        .put("resource_key", lease.resourceKey)
        .put("mode", modeWord(lease.mode))

    fun jobFinished(jobId: String, status: String): JSONObject = base("job_finished")
        .put("job_id", jobId)
        .put("status", status)

    fun displayUpdated(
        trigger: String, isPinned: Boolean, activeCount: Int,
        queuedCount: Int, visibleJobIds: List<String>
    ): JSONObject = base("display_updated")
        .put("trigger", trigger)
        .put("is_pinned", isPinned)
        .put("active_count", activeCount)
        .put("queued_count", queuedCount)
        .put("visible_job_ids", ids(visibleJobIds))

    /** Emit one composed event through her audit sink. */
    fun emit(event: JSONObject) {
        try {
            NovaJournal.write("slot64", event.optString("event", ""), event.toString())
        } catch (e: Exception) {
            // The journal never takes the product down (its own law).
        }
    }

    /**
     * The reference validator's per-record rules, ported
     * (verify_slot64.py validate_audit_jsonl): envelope keys,
     * a known event, every schema key present, and the
     * boolean invariants. Returns the error list (empty =
     * valid) for ONE parsed record.
     */
    fun validate(record: JSONObject): List<String> {
        val errors = ArrayList<String>()
        for (baseKey in listOf("ts", "event")) {
            if (!record.has(baseKey)) errors.add("missing required envelope key '$baseKey'")
        }
        val eventName = record.optString("event", "")
        if (eventName.isEmpty()) {
            errors.add("invalid or missing 'event' name")
            return errors
        }
        val expected = EVENT_SCHEMAS[eventName]
        if (expected == null) {
            errors.add("unknown Slot 64 audit event '$eventName'")
            return errors
        }
        val missing = expected.filter { !record.has(it) }.sorted()
        if (missing.isNotEmpty()) {
            errors.add("event '$eventName' missing required keys: ${missing.joinToString(", ")}")
        }
        fun falseInvariant(key: String, events: Set<String>) {
            if (eventName in events && (!record.has(key) || record.opt(key) != false)) {
                errors.add("'$eventName' must have $key=false")
            }
        }
        falseInvariant(
            "folded_into_existing_job",
            setOf("job_created", "turn_disambiguation_requested", "job_superseded")
        )
        falseInvariant(
            "mutated_any_job",
            setOf("turn_disambiguation_requested", "question_answered")
        )
        return errors
    }
}
