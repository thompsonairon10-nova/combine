package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaWatchdogLog — the watchdog's receipt book (BUILD 69,
 * owner orders 2026-11-24 01:42–02:46 EST).
 *
 * Every self-watch catch and repair, every housekeeping
 * report her maintenance machinery raises, and every
 * forbidden-action stop the watchdog guard makes lands HERE
 * — in her records, in the loaded account's store partition —
 * instead of being posted into his chat. The silencing build
 * moves the record to the log; it never deletes a catch.
 * Chat stays quiet; the evidence stays written.
 *
 * Entry shape (the charter's): when · the fault · what she
 * did · the ids involved — carried as {ts, kind, fault,
 * action, ids, line}, where [line] is the plain receipt line
 * a reading surface shows. Kinds:
 *  - "seed"             the catches of record that predate
 *                       the log (entered once, below);
 *  - "selfwatch-healed" a self-watch fault she repaired;
 *  - "selfwatch-defect" a self-watch fault she named but
 *                       cannot repair from inside the app;
 *  - "housekeeping"     a maintenance-job report (the heal
 *                       engine's repair/defect lines);
 *  - "stop"             a watchdog-guard stop of a forbidden
 *                       action (BUILD 69, NovaWatchdogGuard);
 *  - "fault"            a repeat attempt at a forbidden
 *                       action — itself a logged fault.
 *  - "job-error"        a job stopped on an error mid-work
 *                       (AUTO-RESUME, 2026-11-25): the
 *                       fault is the exact line the try
 *                       settled with — a record surface, so
 *                       exactness stands here; chat carries
 *                       the plain-words report.
 *  - "job-resume"       she picked the job back up on her
 *                       own (the try number rides the line).
 *  - "job-done"         a resumed job finished.
 *  - "job-parked"       a job parked — the bound spent,
 *                       a wall, or his stop — and why.
 *
 * The ring is capped; the oldest entries fall off the end.
 * Deleting an entry (his hand, on the records surface) is a
 * records operation only — it changes nothing about her
 * state or the watchdog itself.
 */
object NovaWatchdogLog {

    const val STORE_KEY: String = "watchdogLog"
    const val CAP: Int = 20

    const val KIND_SEED: String = "seed"
    const val KIND_HEALED: String = "selfwatch-healed"
    const val KIND_DEFECT: String = "selfwatch-defect"
    const val KIND_HOUSEKEEPING: String = "housekeeping"
    const val KIND_STOP: String = "stop"
    const val KIND_FAULT: String = "fault"
    const val KIND_JOB_ERROR: String = "job-error"
    const val KIND_JOB_RESUME: String = "job-resume"
    const val KIND_JOB_DONE: String = "job-done"
    const val KIND_JOB_PARKED: String = "job-parked"

    data class Entry(
        val ts: Long,
        val kind: String,
        val fault: String,
        val action: String,
        val ids: String,
        val line: String
    )

    fun entryToJson(e: Entry): JSONObject = JSONObject()
        .put("ts", e.ts)
        .put("kind", e.kind)
        .put("fault", e.fault)
        .put("action", e.action)
        .put("ids", e.ids)
        .put("line", e.line)

    fun entryFromJson(o: JSONObject): Entry = Entry(
        ts = o.optLong("ts", 0L),
        kind = o.optString("kind", ""),
        fault = o.optString("fault", ""),
        action = o.optString("action", ""),
        ids = o.optString("ids", ""),
        line = o.optString("line", "")
    )

    /** The receipt line for a structured entry: when · fault
     *  · what she did · ids, empty parts skipped. */
    fun composeLine(fault: String, action: String, ids: String): String {
        val parts = listOf(fault, action, ids).filter { it.isNotEmpty() }
        return parts.joinToString(" · ")
    }

    // ---------------- the seed (catches of record) ----------------

    /**
     * The two catches his phone reports brought to the
     * workshop before the log existed (WATCHDOG-LOG.md, the
     * seed of record) — entered once, with their true
     * timestamps, the first time a store's log is created.
     * Both were ANNOUNCED in chat at the time; the second is
     * the post that brought the silencing order.
     */
    fun seedEntries(): List<Entry> = listOf(
        Entry(
            ts = 1795488240000L, // 2026-11-23 21:44 EST
            kind = KIND_SEED,
            fault = "DUPLICATE_THINKING_IN_TURN — 2 thinking tabs in one turn",
            action = "watchdog drained the stale episode; the turn kept the one tab it settled with (announced in chat at the time)",
            ids = "episodes 20261123214314-bl1f, 20261123214430-s6po",
            line = "DUPLICATE_THINKING_IN_TURN — 2 thinking tabs in one turn · watchdog drained the stale episode; the turn kept the one tab it settled with (announced in chat at the time) · episodes 20261123214314-bl1f, 20261123214430-s6po"
        ),
        Entry(
            ts = 1795502100000L, // 2026-11-24 01:35 EST
            kind = KIND_SEED,
            fault = "DUPLICATE_THINKING_IN_TURN — 2 thinking tabs in one turn",
            action = "watchdog drained the stale episode; the turn kept the one tab it settled with (announced in chat at the time — the post that brought the silencing order)",
            ids = "episodes 20261124013437-73gs, 20261124013512-pgmw",
            line = "DUPLICATE_THINKING_IN_TURN — 2 thinking tabs in one turn · watchdog drained the stale episode; the turn kept the one tab it settled with (announced in chat at the time — the post that brought the silencing order) · episodes 20261124013437-73gs, 20261124013512-pgmw"
        )
    )

    // ---------------- the store ring ----------------

    /** The loaded store's log ring, created (and seeded) on
     *  first touch. Null when no store is loaded — a record
     *  raised before load is the caller's journal's business,
     *  never silently dropped here. */
    private fun ring(): JSONArray? {
        if (!NovaStore.isLoaded()) return null
        val root = NovaStore.store()
        val existing = root.optJSONArray(STORE_KEY)
        if (existing != null) return existing
        val arr = JSONArray()
        for (e in seedEntries()) arr.put(entryToJson(e))
        root.put(STORE_KEY, arr)
        return arr
    }

    /** Append one entry. Best-effort by design: the log must
     *  never take the watchdog down with it. Returns true
     *  when the entry landed. */
    @Synchronized
    fun record(
        kind: String,
        fault: String,
        action: String,
        ids: String,
        line: String,
        ts: Long = System.currentTimeMillis()
    ): Boolean {
        return try {
            val arr = ring() ?: return false
            arr.put(entryToJson(Entry(ts, kind, fault, action, ids, line)))
            while (arr.length() > CAP) arr.remove(0)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** A whole-line record (a housekeeping report whose text
     *  already names the fault and the repair in one breath). */
    fun recordLine(kind: String, line: String, ts: Long = System.currentTimeMillis()): Boolean =
        record(kind, fault = line, action = "", ids = "", line = line, ts = ts)

    /** Every entry standing in the log, oldest first. */
    fun entries(): List<Entry> {
        val arr = ring() ?: return emptyList()
        val out = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(entryFromJson(it)) }
        }
        return out
    }

    /** His hand on the records surface: delete one entry by
     *  its index in [entries] order. Deletes only the record. */
    @Synchronized
    fun deleteAt(index: Int): Boolean {
        return try {
            val arr = ring() ?: return false
            if (index < 0 || index >= arr.length()) return false
            arr.remove(index)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }
}
