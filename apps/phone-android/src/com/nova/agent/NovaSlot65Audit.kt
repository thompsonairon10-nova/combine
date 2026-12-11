package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSlot65Audit — the Slot 65 audit events (SLOT-65-SPEC §5;
 * schemas of record: the owner's reference package,
 * scripts/verify_slot65.py SLOT65_ONLY_EVENT_SCHEMAS). The
 * Slot 64 pattern carried one slot over: every event her
 * browser-job runtime emits is composed here as a JSON object
 * carrying the schema's keys, and written through her JSONL
 * audit sink — NovaJournal, as a journal entry
 * {kind: "slot65", stage: <event name>, text: <the event
 * JSON>}. The composers are pure; [validate] is the port of
 * the reference validator's per-record rules (envelope keys,
 * known event, required keys, and the semantic invariants:
 * browser_step_executed verified=true and redacted=true,
 * order_approval_requested committed=false, order_committed
 * authorization_mode in {explicit_user_approval,
 * pre_authorized_policy} with a non-empty confirmation_id,
 * user_input_requested lease_retained=true,
 * user_input_received redacted=true). Host-pinned by
 * Slot65BrowserFixture.
 *
 * Redaction is by construction, not by scrubbing after the
 * fact: no composer here accepts a secret value. A fill is
 * journalled by field name and scope only; a provided input
 * (an OTP he typed) is journalled as received + redacted,
 * never as its value — the standing rule of her credential
 * machinery ("a credential VALUE never enters a journal line,
 * a step, or a record") applied to the browser job's events.
 */
object NovaSlot65Audit {

    /** The reference SLOT65_ONLY_EVENT_SCHEMAS, verbatim
     *  (verify_slot65.py). */
    val EVENT_SCHEMAS: Map<String, Set<String>> = mapOf(
        "browser_step_executed" to setOf(
            "ts", "event", "job_id", "step_id", "action", "url", "verified", "redacted"
        ),
        "form_fields_populated" to setOf(
            "ts", "event", "job_id", "step_id", "form_url", "field_names",
            "secret_fields_redacted"
        ),
        "order_approval_requested" to setOf(
            "ts", "event", "job_id", "merchant_or_portal", "total_amount_usd", "committed"
        ),
        "order_committed" to setOf(
            "ts", "event", "job_id", "merchant_or_portal", "total_amount_usd",
            "authorization_mode", "confirmation_id"
        ),
        "user_input_requested" to setOf(
            "ts", "event", "job_id", "step_id", "challenge_type", "url", "lease_retained"
        ),
        "user_input_received" to setOf(
            "ts", "event", "turn_id", "job_id", "challenge_type", "redacted"
        )
    )

    /** The authorization modes the validator accepts. The
     *  second is un-emittable while no pre-authorization
     *  policy exists (Decision D2: no policy exists; she
     *  always asks) — the schema carries it because the
     *  model of record does, not because her runtime can
     *  produce it. */
    val AUTHORIZATION_MODES: Set<String> = setOf("explicit_user_approval", "pre_authorized_policy")

    const val AUTH_EXPLICIT: String = "explicit_user_approval"

    private fun base(event: String): JSONObject =
        JSONObject().put("ts", System.currentTimeMillis()).put("event", event)

    private fun names(list: List<String>): JSONArray {
        val a = JSONArray()
        for (n in list) a.put(n)
        return a
    }

    /** One executed browser step, verified by its post-action
     *  read. [url] names the surface as read (the host or app
     *  she is driving — a Chrome drive proves arrival by
     *  screen read, not by status code). */
    fun browserStepExecuted(
        jobId: String, stepId: Int, action: String, url: String, verified: Boolean
    ): JSONObject = base("browser_step_executed")
        .put("job_id", jobId)
        .put("step_id", stepId)
        .put("action", action)
        .put("url", url)
        .put("verified", verified)
        .put("redacted", true)

    /** A form fill: field NAMES only, never values.
     *  [secretFieldsRedacted] is true whenever a stored entry
     *  or a reserved field was among the fills — by
     *  construction it is the only state this composer can
     *  express for such a fill, since no value reaches it. */
    fun formFieldsPopulated(
        jobId: String, stepId: Int, formUrl: String,
        fieldNames: List<String>, secretFieldsRedacted: Boolean
    ): JSONObject = base("form_fields_populated")
        .put("job_id", jobId)
        .put("step_id", stepId)
        .put("form_url", formUrl)
        .put("field_names", names(fieldNames))
        .put("secret_fields_redacted", secretFieldsRedacted)

    /** The commitment gate was reached and the job parked for
     *  his answer. committed is false here by the schema's
     *  invariant — this event can only ever name a pause. */
    fun orderApprovalRequested(
        jobId: String, merchantOrPortal: String, totalAmountUsd: Double
    ): JSONObject = base("order_approval_requested")
        .put("job_id", jobId)
        .put("merchant_or_portal", merchantOrPortal)
        .put("total_amount_usd", totalAmountUsd)
        .put("committed", false)

    /** The commit fired and a confirmation was captured.
     *  [authorizationMode] is AUTH_EXPLICIT in every run her
     *  runtime can produce today (D2). */
    fun orderCommitted(
        jobId: String, merchantOrPortal: String, totalAmountUsd: Double,
        authorizationMode: String, confirmationId: String
    ): JSONObject = base("order_committed")
        .put("job_id", jobId)
        .put("merchant_or_portal", merchantOrPortal)
        .put("total_amount_usd", totalAmountUsd)
        .put("authorization_mode", authorizationMode)
        .put("confirmation_id", confirmationId)

    /** A human-only challenge parked the job (CAPTCHA, OTP,
     *  login wall, unknown required field). [leaseRetained]
     *  is the auditable form of the heartbeat-through-park
     *  requirement: the composer is only called by the park
     *  path that keeps the lease alive, and the validator
     *  enforces true. */
    fun userInputRequested(
        jobId: String, stepId: Int, challengeType: String, url: String, leaseRetained: Boolean
    ): JSONObject = base("user_input_requested")
        .put("job_id", jobId)
        .put("step_id", stepId)
        .put("challenge_type", challengeType)
        .put("url", url)
        .put("lease_retained", leaseRetained)

    /** His provided input was received and handed to the fill
     *  door. The value itself appears nowhere — [redacted] is
     *  true by construction. */
    fun userInputReceived(
        turnId: String, jobId: String, challengeType: String
    ): JSONObject = base("user_input_received")
        .put("turn_id", turnId)
        .put("job_id", jobId)
        .put("challenge_type", challengeType)
        .put("redacted", true)

    /** Emit one composed event through her audit sink. */
    fun emit(event: JSONObject) {
        try {
            NovaJournal.write("slot65", event.optString("event", ""), event.toString())
        } catch (e: Exception) {
            // The journal never takes the product down (its own law).
        }
    }

    /**
     * The reference validator's per-record rules, ported
     * (verify_slot65.py validate_slot65_audit_jsonl, the
     * Slot 65 half): envelope keys, a known event, every
     * schema key present, and the semantic invariants.
     * Returns the error list (empty = valid) for ONE parsed
     * record.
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
            errors.add("unknown Slot 65 audit event '$eventName'")
            return errors
        }
        val missing = expected.filter { !record.has(it) }.sorted()
        if (missing.isNotEmpty()) {
            errors.add("event '$eventName' missing required keys: ${missing.joinToString(", ")}")
        }
        when (eventName) {
            "browser_step_executed" -> {
                if (record.opt("verified") != true) errors.add("'browser_step_executed' must have verified=true")
                if (record.opt("redacted") != true) errors.add("'browser_step_executed' must have redacted=true")
            }
            "order_approval_requested" -> {
                if (record.opt("committed") != false) errors.add("'order_approval_requested' must have committed=false")
            }
            "order_committed" -> {
                val mode = record.optString("authorization_mode", "")
                if (mode !in AUTHORIZATION_MODES) {
                    errors.add("'order_committed' invalid authorization_mode '$mode'")
                }
                val conf = record.optString("confirmation_id", "")
                if (conf.isBlank()) errors.add("'order_committed' requires a non-empty confirmation_id")
            }
            "user_input_requested" -> {
                if (record.opt("lease_retained") != true) errors.add("'user_input_requested' must have lease_retained=true")
            }
            "user_input_received" -> {
                if (record.opt("redacted") != true) errors.add("'user_input_received' must have redacted=true")
            }
        }
        return errors
    }
}
