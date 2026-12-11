package com.nova.agent

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * NovaDueDate — the ONE definition of the due-date field on
 * `goals` / `tasks` records (vc68 Track B, P3: real due dates;
 * owner charter proposal P3 approved 2026-11-17 07:22 EST).
 * vc83 item 3: `ideas` records are dueAt carriers too — same
 * field, same law; the due-date planner (NovaReminderPlanner)
 * reads all three arrays through readDueAt.
 *
 * THE FIELD: `dueAt` on the record's JSONObject — epoch
 * milliseconds at START OF DAY (local timezone) of the due
 * day. The field is OPTIONAL:
 *  - absent            → undated (every pre-vc68 record);
 *  - present, > 0      → dated;
 *  - present, 0 / null / non-numeric → undated. 0 is NEVER a
 *    date (it would read as 1970-01-01); [readDueAt] is the
 *    only sanctioned read and it enforces this, so a legacy
 *    or corrupt 0 can never surface as a real due date.
 *
 * MIGRATION: none is needed and none runs. Existing records
 * simply have no `dueAt` key and read as undated forever
 * until the owner sets a date; saving the store never adds
 * the key to a record nobody dated. Clearing a date REMOVES
 * the key (it does not write 0), so a cleared record is
 * byte-identical in shape to a legacy one.
 *
 * This file is pure (org.json + java.text/java.util only, no
 * Android types) so the host fixture Vc68DueDateFixture can
 * exercise the exact shipped code, following BriefingFixture's
 * pattern. The surfaces (NovaScreens / NovaScreens2) and the
 * briefing door all go through these helpers — no surface
 * reads or writes `dueAt` by hand.
 */
object NovaDueDate {

    /** The store key, named after the tracked records'
     *  existing `fireAt` convention. */
    const val KEY: String = "dueAt"

    /** Read a record's due date: the epoch-ms due day, or null
     *  when the record is undated (key absent, JSON null, or a
     *  non-positive / non-numeric value — never 0-as-a-date). */
    fun readDueAt(o: JSONObject): Long? {
        if (!o.has(KEY) || o.isNull(KEY)) return null
        val v = o.optLong(KEY, 0L)
        return if (v > 0L) v else null
    }

    /** Write a record's due date. A null [dueAtMs] CLEARS the
     *  date by removing the key; a non-positive value is
     *  treated as a clear for the same never-0-as-a-date law.
     *  Positive values are stored verbatim — callers pass
     *  [startOfDay] / [parseDueDateText] output, which is
     *  already day-aligned. */
    fun writeDueAt(o: JSONObject, dueAtMs: Long?) {
        if (dueAtMs == null || dueAtMs <= 0L) o.remove(KEY) else o.put(KEY, dueAtMs)
    }

    /** Start of day (local timezone) containing [ms]. */
    fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /**
     * Parse the editor's plain date entry: exactly
     * `yyyy-MM-dd` (the format [formatDueDateText] writes, and
     * the hint every due-date field shows). Strict — lenient
     * parsing is off, so "2026-13-40" or "next friday" returns
     * null rather than a guessed date. Blank returns null too;
     * callers distinguish blank (clear) from invalid (error)
     * by checking the raw text themselves. Returns start-of-day
     * epoch ms in the local timezone.
     */
    fun parseDueDateText(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            fmt.isLenient = false
            val d = fmt.parse(t) ?: return null
            // Round-trip guard: strict parse + re-format must
            // reproduce the entry, so a partial parse of a
            // longer string can never slip through as a date.
            if (fmt.format(d) != t) null else startOfDay(d.time)
        } catch (e: Exception) {
            null
        }
    }

    /** The editor text for a due date: `yyyy-MM-dd`, or ""
     *  when undated (the field is then simply empty). */
    fun formatDueDateText(dueAtMs: Long?): String =
        if (dueAtMs == null || dueAtMs <= 0L) ""
        else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dueAtMs))

    /** The human display form used beside the editor and in
     *  list subtitles: e.g. "Fri, Nov 20, 2026". */
    fun formatDueDateDisplay(dueAtMs: Long): String =
        SimpleDateFormat("EEE, MMM d, yyyy", Locale.US).format(Date(dueAtMs))
}
