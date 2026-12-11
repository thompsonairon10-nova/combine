package com.nova.agent

import org.json.JSONObject

/**
 * NovaFreshness — LD-5 (layered design §5): freshness & the
 * stale bar. Pure (org.json + java.util only), in the
 * NovaReminderPlanner mould.
 *
 * THE BAR (its one home is operations/routines-and-proactive.md;
 * this file carries no second statement of it — it is the
 * mechanism the home names): stale data may inform a
 * conversation, labelled stale with its age; stale data may
 * never be the trigger for an automated or state-changing
 * action.
 *
 * A FACT is a JSON object carrying:
 *  - `source`       — who it came from ("plaid", "open-meteo", …)
 *  - `retrieved_at` — epoch millis when it was retrieved
 *  - `kind`         — its data kind (a key of [LIMITS_MS])
 *  - `cached`       — optional; true when the serving copy is a
 *                     cached fallback rather than a live read
 *
 * Provenance joins LD-2, never duplicates it: LD-2's validator
 * already refuses a machine seam that presents no source /
 * retrieved_at. This file consumes stamps (its own [stamp]
 * builds them at the seams LD-2 does not reach) and judges age.
 *
 * The verdict reads DATA only — never a route, a pick or a
 * model id. The bar bites on Automation-route turns exactly as
 * on any other because it is on the data, not the model.
 */
object NovaFreshness {

    // ---------- data kinds & their limits ----------
    //
    // Each limit is a policy datum whose home is that kind's
    // own contract document (LD-1's rule: a freshness limit
    // for one data kind is a datum, not the bar). The values
    // here mirror the documents; VcLd5FreshnessFixture fails
    // if code and documents drift. Grounding per kind is
    // named in INSPECTION-AND-DESIGN.md and in each contract.

    // The weather kinds (weather_current / weather_forecast)
    // were removed with the weather machinery entire —
    // cleanup Class 5, owner order 2026-11-24. No producer
    // can stamp them now.
    const val KIND_CONNECTOR_STATE = "connector_state"
    const val KIND_CONNECTOR_RECORDS = "connector_records"
    const val KIND_WEB_SEARCH = "web_search"
    const val KIND_FEED_ITEM = "feed_item"
    const val KIND_MODEL_CATALOGUE = "model_catalogue"

    const val MIN_MS = 60_000L
    const val HOUR_MS = 60L * MIN_MS
    const val DAY_MS = 24L * HOUR_MS

    val LIMITS_MS: Map<String, Long> = linkedMapOf(
        KIND_CONNECTOR_STATE to 60L * MIN_MS,
        KIND_CONNECTOR_RECORDS to 6L * HOUR_MS,
        KIND_WEB_SEARCH to 6L * HOUR_MS,
        KIND_FEED_ITEM to DAY_MS,
        KIND_MODEL_CATALOGUE to DAY_MS
    )

    // ---------- the fact envelope ----------

    /** Build a fact envelope. [retrievedAt] <= 0 builds an
     *  unstamped fact on purpose (the unknown-age case). */
    fun stamp(source: String, kind: String, retrievedAt: Long, cached: Boolean = false): JSONObject {
        val o = JSONObject()
            .put("source", source)
            .put("kind", kind)
            .put("retrieved_at", retrievedAt)
        if (cached) o.put("cached", true)
        return o
    }

    fun stampNow(source: String, kind: String, cached: Boolean = false): JSONObject =
        stamp(source, kind, System.currentTimeMillis(), cached)

    /**
     * The stamp riding on a record row, or null when the row
     * carries no stamp at all. A row with no stamp is the
     * owner's own record (a goal he dated, a Book task he
     * made) — the bar governs externally-sourced facts, not
     * his own records, and null is how the wiring tells them
     * apart. A row carrying `cached` or `kind` but no
     * `retrieved_at` still returns an envelope here: its age
     * is unknown, and unknown age is stale by definition.
     */
    fun stampOf(row: JSONObject): JSONObject? {
        if (!row.has("retrieved_at") && !row.has("cached") && !row.has("kind")) return null
        return JSONObject()
            .put("source", row.optString("source", ""))
            .put("kind", row.optString("kind", ""))
            .put("retrieved_at", if (row.has("retrieved_at")) row.optLong("retrieved_at", 0L) else 0L)
            .put("cached", row.optBoolean("cached", false))
    }

    // ---------- the verdict ----------

    const val REASON_PAST_LIMIT = "past_limit"
    const val REASON_UNKNOWN_AGE = "unknown_age"
    const val REASON_CACHED = "cached"
    const val REASON_UNKNOWN_KIND = "unknown_kind"

    sealed class Verdict {
        object Fresh : Verdict()
        data class Stale(
            val ageMs: Long?,          // null = age unknown
            val source: String,
            val kind: String,
            val limitMs: Long?,        // null = no limit stands for the kind
            val reason: String
        ) : Verdict()
    }

    fun verdict(fact: JSONObject, nowMs: Long): Verdict {
        val source = fact.optString("source", "")
        val kind = fact.optString("kind", "")
        val retrievedAt = fact.optLong("retrieved_at", 0L)
        if (retrievedAt <= 0L) {
            return Verdict.Stale(null, source, kind, LIMITS_MS[kind], REASON_UNKNOWN_AGE)
        }
        val age = nowMs - retrievedAt
        if (fact.optBoolean("cached", false)) {
            return Verdict.Stale(age.coerceAtLeast(0L), source, kind, LIMITS_MS[kind], REASON_CACHED)
        }
        val limit = LIMITS_MS[kind]
            ?: return Verdict.Stale(age.coerceAtLeast(0L), source, kind, null, REASON_UNKNOWN_KIND)
        return if (age <= limit) Verdict.Fresh
        else Verdict.Stale(age, source, kind, limit, REASON_PAST_LIMIT)
    }

    /** The bar itself, as a question: may this fact trigger an
     *  automated or state-changing action right now? Only a
     *  fresh fact may. */
    fun mayTrigger(fact: JSONObject, nowMs: Long): Boolean =
        verdict(fact, nowMs) is Verdict.Fresh

    /** The first fact in [facts] that may not trigger, judged
     *  in order, or null when every fact may. */
    fun firstBlock(facts: List<JSONObject>, nowMs: Long): Pair<JSONObject, Verdict.Stale>? {
        for (f in facts) {
            val v = verdict(f, nowMs)
            if (v is Verdict.Stale) return f to v
        }
        return null
    }

    // ---------- the conversation road ----------

    /** A short human age: "12 min", "3 h", "2 d". */
    fun ageText(ageMs: Long): String {
        val m = ageMs / MIN_MS
        if (m < 60) return "$m min"
        val h = m / 60
        if (h < 48) return "$h h"
        return "${h / 24} d"
    }

    /** The limit in the words its contract states it in:
     *  sub-two-hour limits are spoken in minutes ("60 min"),
     *  so the label and the datum never drift in form. */
    private fun limitText(limitMs: Long): String = when {
        limitMs % DAY_MS == 0L -> "${limitMs / DAY_MS} d"
        limitMs >= 2 * HOUR_MS && limitMs % HOUR_MS == 0L -> "${limitMs / HOUR_MS} h"
        else -> "${limitMs / MIN_MS} min"
    }

    /**
     * The label a stale fact is quoted under in conversation:
     * "" when the fact is fresh (nothing to label), otherwise
     * the age, the source and the limit, in words she can say
     * verbatim. A stale fact may inform a conversation under
     * this label — that is the whole of its remaining power.
     */
    fun conversationLabel(fact: JSONObject, nowMs: Long): String {
        val v = verdict(fact, nowMs)
        if (v is Verdict.Fresh) return ""
        val s = v as Verdict.Stale
        val from = if (s.source.isNotEmpty()) " from ${s.source}" else ""
        return when (s.reason) {
            REASON_UNKNOWN_AGE -> "age unknown — treated as stale$from"
            REASON_CACHED -> "cached copy — retrieved ${ageText(s.ageMs ?: 0L)} ago$from; a cached copy can answer but cannot start an action"
            REASON_UNKNOWN_KIND -> "stale — retrieved ${ageText(s.ageMs ?: 0L)} ago$from; no freshness limit stands for its kind"
            else -> "stale — retrieved ${ageText(s.ageMs ?: 0L)} ago$from (limit ${limitText(s.limitMs ?: 0L)})"
        }
    }

    // ---------- the STALE-BLOCKED record ----------

    /**
     * The scheduler's new named outcome, beside MISSED, as one
     * JSON object: the action that did not fire, the data it
     * was decided from, its age ("unknown" when no stamp
     * stands) and its limit. A record, never a silent skip.
     */
    fun staleBlockedRecord(action: String, fact: JSONObject, nowMs: Long): JSONObject {
        val v = verdict(fact, nowMs)
        val s = v as? Verdict.Stale
        return JSONObject()
            .put("outcome", "STALE-BLOCKED")
            .put("action", action)
            .put("source", fact.optString("source", ""))
            .put("kind", fact.optString("kind", ""))
            .put("retrieved_at", fact.optLong("retrieved_at", 0L))
            .put("age_ms", if (s?.ageMs != null) s.ageMs else "unknown")
            .put("limit_ms", s?.limitMs ?: JSONObject.NULL)
            .put("reason", s?.reason ?: "")
            .put("ts", nowMs)
    }

    /** The owner notice for one blocked action — age and
     *  source named, in the scheduler's honest form. */
    fun staleBlockedNotice(action: String, fact: JSONObject, nowMs: Long): String {
        val label = conversationLabel(fact, nowMs)
        return "⏸ Stale-blocked: “$action” did not run — the data it was decided from is $label. " +
            "It was not run on stale data in secret — this is the report."
    }
}
