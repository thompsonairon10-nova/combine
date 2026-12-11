package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * vc225 (build 34) — LEG 4 PERSISTENT JOBS (bundle
 * nova-setup/RUNTIME.md §Persistent tasks and memory).
 *
 * NovaJobs: durable jobs on NovaStore — NO Room is
 * introduced (the tree has none, and the module map
 * settles the store as the database of record on the
 * device). The "jobs" + "events" arrays are seeded in
 * NovaStore.ensureTopLevelDefaults, so they inherit the
 * account seal, the snapshot/rollback net and the export
 * like every array there.
 *
 * Durable states, exactly as the contract names them:
 * QUEUED, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED,
 * CANCELLED, INTERRUPTED. Every state move passes
 * [transition], which enforces the table; an illegal
 * move is refused, never silently applied.
 *
 * Idempotency: every job carries the key its caller
 * passed. [create] with a key that already exists returns
 * the EXISTING job — the side effect is never run twice
 * for one key (ACCEPTANCE.md #15).
 *
 * Events: the transactional event sequence — every job
 * move appends one event (event_id, sequence,
 * conversation_id, job_id, timestamp, type, payload),
 * sequenced under NovaStore.mutate so the sequence never
 * forks. The sequence is the resume point for
 * /v1/events?after= (NovaLiveStream's reconnect road).
 *
 * Process death: [reconcileOnStart] runs at boot. A job
 * left RUNNING is moved to INTERRUPTED with a review
 * event — its side effects are UNCERTAIN, so they go to
 * review, never auto-replayed. A job left QUEUED never
 * started, so it stays QUEUED. A job left
 * WAITING_APPROVAL stays waiting — the owner's decision
 * is still owed, not assumed.
 */
object NovaJobs {

    /** The contract's durable job states, exactly as named. */
    enum class JobState {
        QUEUED, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED
    }

    data class ReconcileReport(
        val interrupted: Int,
        val keptQueued: Int,
        val keptWaitingApproval: Int,
        val reviewedJobIds: List<String>
    )

    private fun jobsArray(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("jobs")
        if (arr == null) {
            arr = JSONArray()
            root.put("jobs", arr)
        }
        return arr
    }

    private fun eventsArray(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("events")
        if (arr == null) {
            arr = JSONArray()
            root.put("events", arr)
        }
        return arr
    }

    /** The next event sequence number (monotonic, never
     *  reused — the resume point for /v1/events). */
    fun nextSequence(): Long {
        val root = NovaStore.store()
        val next = root.optLong("eventSeq", 0L) + 1L
        root.put("eventSeq", next)
        return next
    }

    fun listJobs(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val arr = try { jobsArray() } catch (e: Exception) { return out }
        for (i in 0 until arr.length()) {
            (arr.opt(i) as? JSONObject)?.let { out.add(it) }
        }
        return out
    }

    fun findById(id: String): JSONObject? {
        if (id.isEmpty()) return null
        return listJobs().firstOrNull { it.optString("id", "") == id }
    }

    fun findByKey(key: String): JSONObject? {
        if (key.isEmpty()) return null
        return listJobs().firstOrNull { it.optString("key", "") == key }
    }

    /**
     * Create a job, idempotent by [key]. A key that already
     * exists returns the existing job (same id, same state)
     * — the caller must not run the side effect again.
     * A blank key is refused (null): idempotency without a
     * key is not idempotency. [payloadJson] is stored as
     * written (a JSON object string); malformed payload
     * text is stored as {"raw": …} rather than refused —
     * the job's own validation judges it at run time.
     */
    fun create(key: String, kind: String, payloadJson: String, conversationId: String = ""): JSONObject? {
        if (key.isBlank() || kind.isBlank()) return null
        findByKey(key)?.let { return it }
        val payload = try {
            JSONObject(payloadJson)
        } catch (e: Exception) {
            JSONObject().put("raw", payloadJson)
        }
        val job = JSONObject()
            .put("id", novaNewId())
            .put("key", key)
            .put("kind", kind)
            .put("state", JobState.QUEUED.name)
            .put("payload", payload)
            .put("conversation_id", conversationId)
            .put("created", System.currentTimeMillis())
            .put("updated", System.currentTimeMillis())
            .put("attempts", 0)
            .put("evidence", "")
        NovaStore.mutate {
            jobsArray().put(job)
        }
        NovaStore.saveNow()
        appendEvent(job.optString("id"), conversationId, "job.created", JSONObject().put("kind", kind).put("key", key))
        return job
    }

    /** The legal state moves. Terminal states never move. */
    private val allowed: Map<JobState, Set<JobState>> = mapOf(
        JobState.QUEUED to setOf(JobState.RUNNING, JobState.CANCELLED),
        JobState.RUNNING to setOf(
            JobState.WAITING_APPROVAL, JobState.SUCCEEDED, JobState.FAILED,
            JobState.CANCELLED, JobState.INTERRUPTED
        ),
        JobState.WAITING_APPROVAL to setOf(JobState.RUNNING, JobState.CANCELLED, JobState.FAILED),
        JobState.SUCCEEDED to emptySet(),
        JobState.FAILED to emptySet(),
        JobState.CANCELLED to emptySet(),
        JobState.INTERRUPTED to emptySet()
    )

    /**
     * Move a job to [to], with [evidence] (the verifiable
     * fact: an exit status, a count, a file fingerprint —
     * never model text). Returns false when the job does
     * not exist or the move is illegal; the job is left
     * exactly where it was.
     */
    fun transition(id: String, to: JobState, evidence: String = ""): Boolean {
        val job = findById(id) ?: return false
        val from = try {
            JobState.valueOf(job.optString("state", ""))
        } catch (e: Exception) {
            return false
        }
        if (to == from) return true
        if (allowed[from]?.contains(to) != true) return false
        NovaStore.mutate {
            job.put("state", to.name)
            job.put("updated", System.currentTimeMillis())
            if (evidence.isNotEmpty()) job.put("evidence", evidence)
            if (to == JobState.RUNNING) job.put("attempts", job.optInt("attempts", 0) + 1)
        }
        NovaStore.saveNow()
        appendEvent(id, job.optString("conversation_id", ""), "job." + to.name.lowercase(), JSONObject().put("evidence", evidence))
        return true
    }

    /**
     * Append one event to the transactional sequence.
     * The sequence number is assigned under the same
     * mutate as the append, so two writers can never fork
     * it. Returns the event object.
     */
    fun appendEvent(jobId: String, conversationId: String, type: String, payload: JSONObject): JSONObject {
        val event = JSONObject()
        NovaStore.mutate {
            val seq = nextSequence()
            event.put("seq", seq)
            event.put("event_id", novaNewId())
            event.put("conversation_id", conversationId)
            event.put("job_id", jobId)
            event.put("timestamp", System.currentTimeMillis())
            event.put("type", type)
            event.put("payload", payload)
            eventsArray().put(event)
        }
        NovaStore.saveSoon()
        return event
    }

    /** Events after [sequence], in order — the resume
     *  road for GET /v1/events?after=. */
    fun eventsAfter(sequence: Long): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val arr = try { eventsArray() } catch (e: Exception) { return out }
        for (i in 0 until arr.length()) {
            val e = arr.opt(i) as? JSONObject ?: continue
            if (e.optLong("seq", -1L) > sequence) out.add(e)
        }
        return out.sortedBy { it.optLong("seq", 0L) }
    }

    /**
     * Reconcile after a restart / process death. RUNNING
     * jobs become INTERRUPTED with a review event — their
     * side effects are uncertain and are NEVER auto-
     * replayed; the review (journal + event) names them.
     * QUEUED jobs stay queued; WAITING_APPROVAL jobs stay
     * waiting. Returns what changed, so the caller can say
     * it plainly.
     */
    fun reconcileOnStart(): ReconcileReport {
        var interrupted = 0
        var keptQueued = 0
        var keptWaiting = 0
        val reviewed = ArrayList<String>()
        for (job in listJobs()) {
            when (job.optString("state", "")) {
                JobState.RUNNING.name -> {
                    val id = job.optString("id", "")
                    NovaStore.mutate {
                        job.put("state", JobState.INTERRUPTED.name)
                        job.put("updated", System.currentTimeMillis())
                        job.put("evidence", "process ended while RUNNING — side effects uncertain, review before any retry")
                    }
                    appendEvent(
                        id, job.optString("conversation_id", ""), "job.interrupted",
                        JSONObject().put("reason", "process death during RUNNING — uncertain side effects, review required")
                    )
                    interrupted++
                    reviewed.add(id)
                    try {
                        NovaJournal.logAction(
                            "Job ${job.optString("kind", "?")} ($id) was RUNNING when the process ended — marked INTERRUPTED. Its side effects are uncertain: review before any retry, never auto-replayed.",
                            "failed"
                        )
                    } catch (e: Exception) { }
                }
                JobState.QUEUED.name -> keptQueued++
                JobState.WAITING_APPROVAL.name -> keptWaiting++
            }
        }
        if (interrupted > 0) NovaStore.saveNow()
        return ReconcileReport(interrupted, keptQueued, keptWaiting, reviewed)
    }
}
