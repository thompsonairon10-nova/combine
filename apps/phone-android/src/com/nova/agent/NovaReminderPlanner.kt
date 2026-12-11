package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaReminderPlanner — the pure planner behind vc83 item 3
 * ("she reminds him across … goals, ideas"): it computes
 * which reminders SHOULD exist for dated records,
 * idempotently, so it can run at every face open without
 * ever duplicating.
 *
 * DETERMINISTIC IDS are the whole trick (novaNewId()
 * randomness is exactly what a planner must not use): a
 * due-date reminder's id is "due-" + the record's id. A
 * plan is skipped when a reminder row with that id exists
 * in ANY status — including "cancelled": his no stands, the
 * planner never resurrects what he cancelled; and a fired
 * plan is never re-planned for the same due date.
 *
 * FIRE TIME (owner-movable constant, vc83 fence): due dates
 * fire at 09:00 local on the due day ([DUE_FIRE_OFFSET_MS]
 * past start-of-day — a dueAt fired verbatim would ping at
 * midnight). A plan whose fire time is already past is
 * COUNTED as skipped-past, never silently dropped and never
 * backdated into existence.
 *
 * Calendar reminders are NOT planned here: her own
 * calendar's pings are per-event and occurrence-rolling
 * (NovaCalendarDoor.syncPing, id "cal-<eventId>") — one
 * mechanism, no double-pings.
 *
 * vc129 (the Book): the planner gains a THIRD source —
 * book tasks, flattened by the wiring door into
 * [planBookDueReminders]' input shape (see its doc). One
 * extension rides the book leg only: a task's optional
 * `timeMin` REPLACES the 09:00 offset for that task.
 * Goals and ideas keep the offset, unchanged.
 *
 * NO WINDOW: nothing in this planner consults the
 * proactive window (the 06:30–21:30 decide window
 * governs her initiative only). A reminder he dated
 * fires when it is due, window or not; that is the
 * reminder law, verified here by the absence of any
 * window check on this path.
 *
 * Pure (org.json + java.util only): the wiring door
 * (NovaChat.syncPlannedReminders) reads the stores, runs
 * this, and creates what it returns through the shipped
 * creation path — alarm + wake + record discipline are
 * inherited, not re-implemented.
 */
object NovaReminderPlanner {

    /** 09:00 local past start-of-day, in milliseconds. */
    const val DUE_FIRE_OFFSET_MS: Long = 9L * 60L * 60L * 1000L

    /** One planned reminder: everything the creation path
     *  needs, nothing it doesn't. */
    data class Planned(
        val id: String,
        val text: String,
        val fireAt: Long,
        val source: String,
        val sourceRef: String
    )

    /** The outcome of one planning pass: what to create,
     *  and the honest counts of what was skipped and why. */
    data class PlanResult(
        val create: List<Planned>,
        val skippedExisting: Int,
        val skippedPast: Int,
        /** LD-5: rows not planned because the externally-sourced
         *  stamp they carry may not trigger (NovaFreshness) —
         *  counted and named, never silently dropped. */
        val skippedStale: Int = 0
    )

    /** Ids of reminder rows that BLOCK re-planning:
     *  EVERY row, whatever its status — a cancelled plan
     *  stays cancelled (his no stands) and a fired plan is
     *  never re-planned for the same due date. (vc88 Change
     *  6: the rows are reminders[] rows — the tracked array
     *  this read is removed with the tasks layer.) */
    private fun blockingIds(existing: JSONArray?): Set<String> {
        val out = HashSet<String>()
        if (existing == null) return out
        for (i in 0 until existing.length()) {
            val o = existing.optJSONObject(i) ?: continue
            if (o.optString("type") != "reminder") continue
            val id = o.optString("id")
            if (id.isNotEmpty()) out.add(id)
        }
        return out
    }

    /** Mutable accumulator for one planning pass, so the
     *  goal/idea legs and the book leg share ONE blocked
     *  set and ONE pair of skip counters. */
    private class Acc {
        val create = mutableListOf<Planned>()
        var skippedExisting = 0
        var skippedPast = 0
        var skippedStale = 0
        fun result(): PlanResult =
            PlanResult(create.toList(), skippedExisting, skippedPast, skippedStale)
    }

    /** LD-5 — the stale bar at the planning seam: a row that
     *  carries an externally-sourced stamp (NovaFreshness
     *  .stampOf non-null) may be planned only while the stamp
     *  may still trigger. A row with NO stamp is the owner's
     *  own record and is never judged here. */
    private fun staleBarred(o: JSONObject, nowMs: Long): Boolean {
        val stamp = NovaFreshness.stampOf(o) ?: return false
        return !NovaFreshness.mayTrigger(stamp, nowMs)
    }

    /** The goal/idea legs, exactly as shipped: fire at
     *  dueAt + [DUE_FIRE_OFFSET_MS], text "<Goal|Idea> due
     *  today: <text>", sourceRef = the record's own id. */
    private fun planGoalIdeaInto(
        acc: Acc, blocked: Set<String>, source: String,
        arr: JSONArray?, nowMs: Long
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("done", false)) continue
            val due = NovaDueDate.readDueAt(o) ?: continue
            val recId = o.optString("id")
            if (recId.isEmpty()) continue
            if (staleBarred(o, nowMs)) {
                acc.skippedStale++
                continue
            }
            val id = "due-$recId"
            if (id in blocked) {
                acc.skippedExisting++
                continue
            }
            val fireAt = due + DUE_FIRE_OFFSET_MS
            if (fireAt <= nowMs) {
                acc.skippedPast++
                continue
            }
            val label = when (source) {
                "goal" -> "Goal due"
                else -> "Idea due"
            }
            acc.create.add(
                Planned(
                    id = id,
                    text = "$label today: ${o.optString("text")}",
                    fireAt = fireAt,
                    source = source,
                    sourceRef = recId
                )
            )
        }
    }

    /** A book task's optional `timeMin` (minutes past
     *  start of the due day), or null when the key is
     *  absent / JSON-null / non-numeric — the absent case
     *  is what falls back to the 09:00 offset, and a real
     *  0 (midnight) is honoured as a time, never confused
     *  with absence. */
    private fun readTimeMin(o: JSONObject): Long? {
        if (!o.has("timeMin") || o.isNull("timeMin")) return null
        val v = o.opt("timeMin") as? Number ?: return null
        return v.toLong()
    }

    /**
     * The BOOK leg (vc129 §7.2), separately callable so
     * its fixtures pin it alone.
     *
     * INPUT SHAPE — [bookTasks] is a JSONArray of FLATTENED
     * open book tasks (the wiring door flattens
     * NovaBook.allOpenTasks over the book arrays into
     * exactly this shape; the planner never reads the book
     * store itself and stays pure):
     *  - `id`        — the task's id (String, required;
     *                  the plan's id is "due-" + this).
     *  - `text`      — the reminder text, PRE-SHAPED by the
     *                  flattener as "Book: <task text> —
     *                  <customer name>"; carried verbatim.
     *  - `dueAt`     — start-of-day epoch ms, read through
     *                  NovaDueDate.readDueAt (absent/0 =
     *                  undated, never planned).
     *  - `done`      — true plans nothing (the flattener
     *                  already excludes done tasks; the
     *                  check stands here too, as it does
     *                  for goals/ideas).
     *  - `timeMin`   — OPTIONAL minutes past start of day.
     *                  When present it REPLACES
     *                  [DUE_FIRE_OFFSET_MS] for this task:
     *                  fire = dueAt + timeMin * 60_000.
     *  - `sourceRef` — "<customerId>/<taskId>", carried
     *                  verbatim onto the plan. When absent,
     *                  built from a `customerId` field +
     *                  "/" + `id`; when neither rides, the
     *                  task id alone.
     *
     * Discipline is inherited whole: deterministic
     * "due-<taskId>" ids, a blocked (incl. cancelled) id
     * counts skipped-existing and is never re-planned, a
     * fire time at or before [nowMs] counts skipped-past.
     */
    fun planBookDueReminders(
        bookTasks: JSONArray?,
        existing: JSONArray?, nowMs: Long
    ): PlanResult {
        val acc = Acc()
        planBookInto(acc, blockingIds(existing), bookTasks, nowMs)
        return acc.result()
    }

    private fun planBookInto(
        acc: Acc, blocked: Set<String>,
        bookTasks: JSONArray?, nowMs: Long
    ) {
        if (bookTasks == null) return
        for (i in 0 until bookTasks.length()) {
            val o = bookTasks.optJSONObject(i) ?: continue
            if (o.optBoolean("done", false)) continue
            val due = NovaDueDate.readDueAt(o) ?: continue
            val taskId = o.optString("id")
            if (taskId.isEmpty()) continue
            if (staleBarred(o, nowMs)) {
                acc.skippedStale++
                continue
            }
            val id = "due-$taskId"
            if (id in blocked) {
                acc.skippedExisting++
                continue
            }
            val timeMin = readTimeMin(o)
            val fireAt = if (timeMin != null) {
                due + timeMin * 60_000L
            } else {
                due + DUE_FIRE_OFFSET_MS
            }
            if (fireAt <= nowMs) {
                acc.skippedPast++
                continue
            }
            val ref = o.optString("sourceRef").trim().ifEmpty {
                val customerId = o.optString("customerId").trim()
                if (customerId.isNotEmpty()) "$customerId/$taskId" else taskId
            }
            acc.create.add(
                Planned(
                    id = id,
                    text = o.optString("text"),
                    fireAt = fireAt,
                    source = "book",
                    sourceRef = ref
                )
            )
        }
    }

    /**
     * Plan due-date reminders for [goals] and [ideas]
     * records carrying a real dueAt (NovaDueDate's
     * sanctioned read — absent/0 = undated, never planned).
     * Done records plan nothing. Ideas ride the same field
     * law (vc83 gives ideas the dueAt field + editor).
     * (vc88 Change 6: the tasks source is gone with the
     * tasks layer — goals and ideas keep their due dates.)
     */
    fun planDueReminders(
        goals: JSONArray?, ideas: JSONArray?,
        existing: JSONArray?, nowMs: Long
    ): PlanResult = planDueReminders(goals, ideas, null, existing, nowMs)

    /**
     * vc129: the full pass — goals + ideas + the book leg
     * ([planBookDueReminders]' input shape) over ONE
     * blocked set, so a plan created by any leg blocks
     * every leg in the same pass and the skip counts are
     * the pass's totals. The 4-arg form above is this with
     * no book tasks; its behaviour is unchanged.
     */
    fun planDueReminders(
        goals: JSONArray?, ideas: JSONArray?,
        bookTasks: JSONArray?,
        existing: JSONArray?, nowMs: Long
    ): PlanResult {
        val blocked = blockingIds(existing)
        val acc = Acc()
        planGoalIdeaInto(acc, blocked, "goal", goals, nowMs)
        planGoalIdeaInto(acc, blocked, "idea", ideas, nowMs)
        planBookInto(acc, blocked, bookTasks, nowMs)
        return acc.result()
    }
}
