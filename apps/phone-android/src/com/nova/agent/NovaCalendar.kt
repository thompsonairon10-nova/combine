package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * NovaCalendar — the pure core of Nova's OWN built-in
 * calendar (vc83, ASSISTANT DUTIES item 2; owner order
 * 2026-11-18: "Nova has her own built-in calendar and it
 * will not be a tab — it will be her knowledge").
 *
 * THE STORE: one top-level array, [KEY] ("novaCalendar"),
 * in the signed-in account's store partition — it inherits
 * the account seal, the snapshot/rollback net and the
 * export for free (NovaStore.ensureTopLevelDefaults seeds
 * the array; NovaCalendarDoor owns every mutation).
 *
 * THE ENGINE VERDICT (fence record, vc83 Track B): the
 * candidate engine — the former mail inbox's API-managed
 * calendar — is REJECTED as the engine: it is server-hosted
 * (dead offline), owned by and deleted with an email inbox,
 * outside the account seal, and it has NO reminder
 * primitive (its docs tell the consumer to schedule
 * reminders locally from start_at). TAKE THE KNOW: the
 * field vocabulary and disciplines below are its good
 * ideas, rebuilt on-device — status vocabulary
 * (confirmed/tentative/cancelled; cancelled stays readable
 * but leaves the agenda and never pings), the agenda vs
 * stored-list distinction, wall-clock + IANA zone on the
 * record with instants derived, deterministic local ids
 * (the local analogue of its idempotent-create client_id),
 * and reminders scheduled LOCALLY from the event's start
 * through the shipped reminder machinery.
 *
 * THE RECORD (all times epoch-ms; field law follows
 * NovaDueDate — 0 is NEVER a date, absent optional keys
 * stay absent, no migration ever runs):
 *   id          novaNewId() — never a CalendarContract
 *               number, never a server UUID
 *   title       required, non-blank
 *   startAt     required, > 0 — the start instant in tz
 *   endAt       required, > startAt (all-day: start of the
 *               day AFTER the last day — exclusive end)
 *   allDay      optional; absent = timed
 *   tz          IANA zone captured at creation
 *   location    optional, absent when empty
 *   notes       optional, absent when empty
 *   status      "confirmed" | "tentative" | "cancelled"
 *   recurrence  optional; the NovaNaturalTime RRULE-lite
 *               shape {freq, interval, byDay} — no second
 *               recurrence dialect
 *   remindLeadMin optional; absent = [DEFAULT_LEAD_MIN]
 *               (all-day events ping at 09:00 local on the
 *               day instead); -1 = no ping; >= 0 = minutes
 *               before the occurrence start
 *   source      "chat" | "tool" — provenance
 *   ts          created-at; updatedAt — last edit
 *
 * This file is pure (org.json + java.util/java.text only,
 * no Android types) so the host fixture NovaCalendarFixture
 * exercises the exact shipped code (the NovaDueDate
 * precedent). Recurrence expansion walks
 * NovaNaturalTime.nextFire — the one recurrence engine.
 */
object NovaCalendar {

    /** The store array key. */
    const val KEY: String = "novaCalendar"

    /** Default reminder lead for a timed event, minutes. */
    const val DEFAULT_LEAD_MIN: Int = 30

    /** Agenda window cap (days) — mirrors the evaluated
     *  engine's documented 366-day discipline. */
    const val MAX_WINDOW_DAYS: Int = 366

    /** Hard cap on expanded occurrences per agenda read. */
    const val MAX_OCCURRENCES: Int = 400

    /** Digest bounds (the NovaContext.notifDigest mould). */
    const val DIGEST_DAYS: Int = 14
    const val DIGEST_MAX_ITEMS: Int = 8
    const val DIGEST_CAP: Int = 1200

    // ---------- record law ----------

    fun readStartAt(o: JSONObject): Long {
        val v = o.optLong("startAt", 0L)
        return if (v > 0L) v else 0L
    }

    fun readEndAt(o: JSONObject): Long {
        val v = o.optLong("endAt", 0L)
        return if (v > 0L) v else 0L
    }

    fun isCancelled(o: JSONObject): Boolean = o.optString("status", "confirmed") == "cancelled"

    fun isAllDay(o: JSONObject): Boolean = o.optBoolean("allDay", false)

    /**
     * Validate a candidate record; returns a plain error
     * string, or null when the record is sound. The ONE
     * validation every write passes (door and tool alike) —
     * call sites never re-check by hand.
     */
    fun validationError(o: JSONObject): String? {
        if (o.optString("title", "").isBlank()) return "the event needs a title"
        val s = readStartAt(o)
        if (s <= 0L) return "the event needs a real start time"
        val e = readEndAt(o)
        if (e <= s) return "the event must end after it starts"
        val st = o.optString("status", "confirmed")
        if (st != "confirmed" && st != "tentative" && st != "cancelled") return "unknown event status: $st"
        return null
    }

    // ---------- occurrence expansion ----------

    /**
     * The occurrence start times of [event] inside
     * [fromMs, toMs), ascending. A non-recurring event
     * contributes its startAt when inside the window. A
     * recurring series walks NovaNaturalTime.nextFire from
     * its start; expansion is bounded by [MAX_OCCURRENCES]
     * and the window itself (callers keep windows within
     * [MAX_WINDOW_DAYS]).
     */
    fun occurrenceStarts(event: JSONObject, fromMs: Long, toMs: Long): List<Long> {
        val start = readStartAt(event)
        if (start <= 0L) return emptyList()
        val rec = event.optJSONObject("recurrence")
        if (rec == null) {
            return if (start >= fromMs && start < toMs) listOf(start) else emptyList()
        }
        val out = mutableListOf<Long>()
        var cur: Long? = start
        var guard = 0
        while (cur != null && cur < toMs && guard < MAX_OCCURRENCES + 1) {
            if (cur >= fromMs) out.add(cur)
            cur = NovaNaturalTime.nextFire(rec, start, cur)
            guard++
        }
        return out
    }

    /** One occurrence of [event] at [occurrenceStart]: the
     *  record's fields with start/end shifted by the same
     *  delta (duration preserved). */
    fun occurrenceAt(event: JSONObject, occurrenceStart: Long): JSONObject {
        val delta = occurrenceStart - readStartAt(event)
        val o = JSONObject(event.toString())
        o.put("startAt", occurrenceStart)
        o.put("endAt", readEndAt(event) + delta)
        return o
    }

    // ---------- reads: agenda vs stored list ----------

    /**
     * THE AGENDA READ (take-the-know): windowed, start-
     * ordered, cancelled excluded, recurring series expanded
     * into occurrences. This is what "what's on" means.
     */
    fun agenda(events: JSONArray?, fromMs: Long, toMs: Long): List<JSONObject> {
        if (events == null) return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            if (isCancelled(e)) continue
            for (s in occurrenceStarts(e, fromMs, toMs)) {
                out.add(occurrenceAt(e, s))
                if (out.size >= MAX_OCCURRENCES) break
            }
            if (out.size >= MAX_OCCURRENCES) break
        }
        out.sortBy { readStartAt(it) }
        return out
    }

    /** THE STORED LIST (take-the-know): everything created,
     *  cancelled included, most-recently-created first —
     *  the delete-by-number / sync read. */
    fun storedList(events: JSONArray?): List<JSONObject> {
        if (events == null) return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            out.add(e)
        }
        out.sortByDescending { it.optLong("ts", 0L) }
        return out
    }

    // ---------- reminder pings ----------

    /**
     * The reminder instant for ONE occurrence of [event],
     * or null when this occurrence gets no ping: the event
     * is cancelled, or remindLeadMin == -1. All-day events
     * ping at 09:00 local on the occurrence day; timed
     * events ping [lead] minutes before the start (lead =
     * remindLeadMin, or [DEFAULT_LEAD_MIN] when absent).
     */
    fun pingFor(event: JSONObject, occurrenceStartMs: Long): Long? {
        if (isCancelled(event)) return null
        if (event.has("remindLeadMin") && event.optInt("remindLeadMin", 0) == -1) return null
        if (isAllDay(event)) {
            val c = Calendar.getInstance()
            c.timeInMillis = occurrenceStartMs
            c.set(Calendar.HOUR_OF_DAY, 9)
            c.set(Calendar.MINUTE, 0)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
        val lead = if (event.has("remindLeadMin")) event.optInt("remindLeadMin", DEFAULT_LEAD_MIN) else DEFAULT_LEAD_MIN
        if (lead < 0) return null
        return occurrenceStartMs - lead.toLong() * 60_000L
    }

    /**
     * The next schedulable ping for [event] at [nowMs]:
     * (occurrenceStart, pingMs) for the first occurrence
     * whose ping is still in the future, or null when there
     * is none (cancelled, no-ping, or every occurrence's
     * ping already past). An occurrence whose ping is past
     * but whose start is still ahead is NOT returned — the
     * door states that case honestly instead of faking a
     * reminder (the bridge refuses past times by design).
     */
    fun nextPing(event: JSONObject, nowMs: Long): Pair<Long, Long>? {
        if (isCancelled(event)) return null
        val horizon = nowMs + MAX_WINDOW_DAYS.toLong() * 86_400_000L
        val starts = occurrenceStarts(event, readStartAt(event).coerceAtLeast(0L), horizon)
        for (s in starts) {
            val p = pingFor(event, s) ?: continue
            if (p > nowMs) return s to p
        }
        return null
    }

    // ---------- the card payload ----------

    private fun dayString(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** Human "when" for one occurrence: "Tue, Nov 18 at
     *  2:00 PM", or "Tue, Nov 18 (all day)". */
    fun whenText(event: JSONObject): String {
        val s = readStartAt(event)
        return if (isAllDay(event)) {
            SimpleDateFormat("EEE, MMM d", Locale.US).format(Date(s)) + " (all day)"
        } else {
            SimpleDateFormat("EEE, MMM d 'at' h:mm a", Locale.US).format(Date(s))
        }
    }

    /**
     * The calendar CARD payload (a snapshot at ask time —
     * it does not live-update; asking again re-renders from
     * the store). [view] is "month", "week" or "agenda".
     * Dates are yyyy-MM-dd local strings so this pure core
     * builds the whole payload with no Android types. The
     * `events` list is numbered — `n` is the number the
     * delete door resolves.
     */
    fun cardPayload(view: String, anchorMs: Long, events: JSONArray?, nowMs: Long): JSONObject {
        val out = JSONObject()
        out.put("v", 1)
        out.put("view", view)
        val anchorDay = startOfDay(anchorMs)
        out.put("anchor", dayString(anchorDay))
        val cal = Calendar.getInstance()
        cal.timeInMillis = anchorDay
        when (view) {
            "week" -> {
                cal.set(Calendar.DAY_OF_WEEK, cal.firstDayOfWeek)
                val weekStart = cal.timeInMillis
                out.put("title", "Week of " + SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(weekStart)))
                out.put("weeks", JSONArray().put(weekRow(weekStart, anchorDay, events, nowMs)))
                out.put("events", eventLines(agenda(events, weekStart, weekStart + 7L * 86_400_000L)))
            }
            "agenda" -> {
                out.put("title", SimpleDateFormat("EEE, MMM d, yyyy", Locale.US).format(Date(anchorDay)))
                out.put("weeks", JSONArray())
                out.put("events", eventLines(agenda(events, anchorDay, anchorDay + 86_400_000L)))
            }
            else -> { // "month"
                cal.set(Calendar.DAY_OF_MONTH, 1)
                val monthStart = cal.timeInMillis
                out.put("title", SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(monthStart)))
                cal.set(Calendar.DAY_OF_WEEK, cal.firstDayOfWeek)
                val gridStart = cal.timeInMillis
                if (gridStart > monthStart) cal.add(Calendar.WEEK_OF_YEAR, -1)
                val rows = JSONArray()
                // A3-2: advance by calendar days, not fixed
                // milliseconds — civil days are not 86 400 000 ms
                // long across DST transitions.
                val rowCursor = Calendar.getInstance()
                rowCursor.timeInMillis = cal.timeInMillis
                // A month grid is 6 rows at most; stop early
                // once a row starts entirely past the month.
                val monthEnd = (Calendar.getInstance().apply {
                    timeInMillis = monthStart
                    add(Calendar.MONTH, 1)
                }).timeInMillis
                var r = 0
                while (r < 6) {
                    if (r > 0 && rowCursor.timeInMillis >= monthEnd) break
                    rows.put(weekRow(rowCursor.timeInMillis, monthStart, events, nowMs))
                    rowCursor.add(Calendar.DAY_OF_MONTH, 7)
                    r++
                }
                out.put("weeks", rows)
                out.put("events", eventLines(agenda(events, monthStart, monthEnd)))
            }
        }
        // A3-1: rotate the Mon-first header so index 0 is the
        // same firstDayOfWeek the grids above start from
        // (cal is the Calendar those grids were built with).
        val monFirst = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
        val monFirstDays = listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
        )
        val startIdx = monFirstDays.indexOf(cal.firstDayOfWeek).coerceAtLeast(0)
        val rotatedWeekdays = monFirst.drop(startIdx) + monFirst.take(startIdx)
        out.put("weekdays", JSONArray(rotatedWeekdays))
        return out
    }

    /** One week row of day cells starting at [weekStartMs]
     *  (a firstDayOfWeek-aligned day start). [monthAnchorMs]
     *  decides inMonth (its month); for week views the
     *  anchor's own week is passed so every cell is in. */
    private fun weekRow(weekStartMs: Long, monthAnchorMs: Long, events: JSONArray?, nowMs: Long): JSONArray {
        val row = JSONArray()
        val monthCal = Calendar.getInstance()
        monthCal.timeInMillis = monthAnchorMs
        val anchorMonth = monthCal.get(Calendar.MONTH)
        val anchorYear = monthCal.get(Calendar.YEAR)
        val todayStr = dayString(nowMs)
        // A3-2: walk the week with a midnight-aligned calendar
        // cursor (Calendar.add), not fixed-millisecond steps,
        // so DST transition weeks keep consecutive dates and
        // midnight-aligned day windows.
        val cursor = Calendar.getInstance()
        cursor.timeInMillis = startOfDay(weekStartMs)
        for (d in 0 until 7) {
            val dayMs = cursor.timeInMillis
            val c = Calendar.getInstance()
            c.timeInMillis = dayMs
            val cell = JSONObject()
            cell.put("date", dayString(dayMs))
            cell.put("dayStart", dayMs)
            cell.put("day", c.get(Calendar.DAY_OF_MONTH))
            cell.put("inMonth", c.get(Calendar.MONTH) == anchorMonth && c.get(Calendar.YEAR) == anchorYear)
            cell.put("today", dayString(dayMs) == todayStr)
            val dayEndCal = Calendar.getInstance()
            dayEndCal.timeInMillis = dayMs
            dayEndCal.add(Calendar.DAY_OF_MONTH, 1)
            val dayEvents = agenda(events, dayMs, dayEndCal.timeInMillis)
            cell.put("count", dayEvents.size)
            val ids = JSONArray()
            for (e in dayEvents) ids.put(e.optString("id"))
            cell.put("ids", ids)
            row.put(cell)
            cursor.add(Calendar.DAY_OF_MONTH, 1)
        }
        return row
    }

    /** The numbered event lines under a card's grid. */
    private fun eventLines(list: List<JSONObject>): JSONArray {
        val out = JSONArray()
        for ((i, e) in list.withIndex()) {
            val line = JSONObject()
            line.put("n", i + 1)
            line.put("id", e.optString("id"))
            line.put("title", e.optString("title"))
            line.put("when", whenText(e))
            line.put("allDay", isAllDay(e))
            out.put(line)
        }
        return out
    }

    // ---------- her standing knowledge ----------

    /**
     * The bounded calendar digest folded into her system
     * prompt (the NovaContext.notifDigest mould): the next
     * [DIGEST_DAYS] days, at most [DIGEST_MAX_ITEMS] lines,
     * whole block capped at [DIGEST_CAP] chars, overflow
     * counted never dropped silently. Returns "" when
     * nothing is on, so the prompt carries no empty claim.
     */
    fun upcomingDigest(events: JSONArray?, nowMs: Long): String {
        val from = startOfDay(nowMs)
        val list = agenda(events, from, from + DIGEST_DAYS.toLong() * 86_400_000L)
        if (list.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append(list.size).append(if (list.size == 1) " event" else " events")
            .append(" in the next ").append(DIGEST_DAYS).append(" days:")
        val shown = list.take(DIGEST_MAX_ITEMS)
        for (e in shown) {
            sb.append("\n- ").append(e.optString("title")).append(" — ").append(whenText(e))
            val loc = e.optString("location", "")
            if (loc.isNotEmpty()) sb.append(" at ").append(loc)
        }
        val rest = list.size - shown.size
        if (rest > 0) sb.append("\n- plus ").append(rest).append(" more")
        val s = sb.toString()
        return if (s.length > DIGEST_CAP) s.substring(0, DIGEST_CAP) + "…" else s
    }
}
