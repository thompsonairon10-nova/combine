package com.nova.agent

import org.json.JSONArray
import java.io.File
import java.util.Calendar

/**
 * NovaErrorJournal — the READ path over NovaLog's in-app error
 * journal (vc97 Items 1 + 5, owner order 2026-11-19 12:07/12:09
 * EST). NovaLog writes; this reads. Dir-based throughout — the
 * [storeDir] argument is the loaded store file's parent directory
 * (NovaStore's `dir` convention), and the journal lives at
 * <storeDir>/archive/journal/summary.json, the collapsed summary
 * NovaLog maintains at write time. Summaries are what she reads
 * and searches first: small enough to keep in-app for good, while
 * the raw detail beside them is the part that rolls and ages out.
 *
 * Every function is total: a missing or unreadable summary reads
 * as no failures, never as an exception — this path is consulted
 * from failure reporting itself, which must not fail.
 *
 * Counting truth, named: counts are the summary's own — an
 * entry's count is its LIFETIME total, and [countToday] sums the
 * counts of entries whose lastSeen falls today. That is the
 * journal's truth at summary granularity (per-day buckets would
 * need the raw log, which is exactly what summarization prunes);
 * the eviction aggregate __folded__ keeps its folded totals in
 * [summary] and in the unscoped totals, but is never a "top
 * failure" and never answers a per-where count.
 */
object NovaErrorJournal {

    /** The eviction aggregate's key (NovaLog's fold target). */
    const val FOLDED_KEY = "__folded__"

    /** One collapsed failure, exactly as summary.json carries it:
     *  [sample] is the FIRST full line ever seen for the key
     *  (never overwritten), [newest] the latest full line. */
    data class Entry(
        val key: String,
        val where: String,
        val sample: String,
        val newest: String,
        val count: Long,
        val firstSeen: Long,
        val lastSeen: Long
    )

    /** The journal directory for one store directory. */
    fun journalDir(storeDir: File): File = File(File(storeDir, "archive"), "journal")

    /** The parsed summary entries for [storeDir], in file order
     *  (oldest key first; __folded__ sits where its first fold
     *  landed). Empty when no journal exists yet. */
    fun summary(storeDir: File): List<Entry> {
        return try {
            val f = File(journalDir(storeDir), "summary.json")
            if (!f.isFile) return emptyList()
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        key = o.optString("key", ""),
                        where = o.optString("where", ""),
                        sample = o.optString("sample", ""),
                        newest = o.optString("newest", ""),
                        count = o.optLong("count", 0L),
                        firstSeen = o.optLong("firstSeen", 0L),
                        lastSeen = o.optLong("lastSeen", 0L)
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Lifetime occurrences of failures at [where] (the
     *  __folded__ aggregate never answers for a real where). */
    fun countFor(storeDir: File, where: String): Long =
        summary(storeDir).sumOf { if (it.where == where && it.key != FOLDED_KEY) it.count else 0L }

    /** Failures logged today: the counts of entries last seen
     *  since local midnight, optionally scoped to one [where].
     *  Unscoped, the __folded__ aggregate's folded totals are
     *  included when it was last folded into today — folded
     *  failures are still failures she logged. */
    fun countToday(storeDir: File, where: String? = null): Long {
        val start = startOfToday()
        return summary(storeDir).sumOf {
            when {
                it.lastSeen < start -> 0L
                where == null -> it.count
                it.where == where && it.key != FOLDED_KEY -> it.count
                else -> 0L
            }
        }
    }

    /** The [n] most repeated real failures: count descending,
     *  most recently seen first on ties. __folded__ is an
     *  aggregate, never a top failure. */
    fun topFailures(storeDir: File, n: Int): List<Entry> {
        if (n <= 0) return emptyList()
        return summary(storeDir)
            .filter { it.key != FOLDED_KEY }
            .sortedWith(compareByDescending<Entry> { it.count }.thenByDescending { it.lastSeen })
            .take(n)
    }

    /**
     * One plain line for owner-visible failure reporting, e.g.
     * "12 failures logged today; most repeated: NovaChat ×5".
     * Empty when the journal holds nothing — a caller composing
     * a report adds the line only when there is one.
     */
    fun summaryLine(storeDir: File): String {
        val entries = summary(storeDir)
        if (entries.isEmpty()) return ""
        val today = countToday(storeDir)
        val noun = if (today == 1L) "failure" else "failures"
        val sb = StringBuilder("$today $noun logged today")
        val top = topFailures(storeDir, 1).firstOrNull()
        if (top != null) {
            sb.append("; most repeated: ").append(top.where).append(" ×").append(top.count)
        }
        return sb.toString()
    }

    /** Bound for the raw-detail follow-up read (vc108 G4):
     *  the read_text 16 KB mould. */
    const val DETAIL_CAP: Int = 16_384

    /**
     * The G4 second step for a summary hit: the bounded RAW
     * journal detail behind one summary entry [key], read from
     * the raw lines beside summary.json (raw.log first, then
     * the rolled raw-archive-<ts>.log segments, newest segment
     * first). Raw lines are NovaLog's shape —
     * "<ts>\t<where>\t<full line>" — and a line belongs to
     * [key] when its recomputed key (where | exception class |
     * digit-normalized message, NovaLog.keyOf's exact rule)
     * equals it. Returns the matching raw lines joined, capped
     * at [DETAIL_CAP] chars with the cut named; null when the
     * key matches nothing (an unknown key reads as nothing,
     * never as an error). This is a follow-up read behind a
     * stage-2 hit — search itself still reads only summaries.
     */
    fun detail(storeDir: File, key: String): String? {
        if (key.isEmpty()) return null
        val dir = journalDir(storeDir)
        if (!dir.isDirectory) return null
        val files = mutableListOf<File>()
        File(dir, "raw.log").takeIf { it.isFile }?.let { files.add(it) }
        dir.listFiles { f -> f.name.startsWith("raw-archive-") && f.name.endsWith(".log") }
            ?.sortedByDescending { it.name }
            ?.let { files.addAll(it) }
        val matched = mutableListOf<String>()
        for (f in files) {
            val lines = try {
                f.readLines(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            for (line in lines) {
                val parts = line.split("\t", limit = 3)
                if (parts.size < 3) continue
                if (keyOf(parts[1], parts[2]) == key) matched.add(line)
            }
        }
        if (matched.isEmpty()) return null
        val body = matched.joinToString("\n")
        if (body.length <= DETAIL_CAP) return body
        return body.take(DETAIL_CAP) +
            "\n… (journal detail capped at $DETAIL_CAP chars — ${matched.size} raw line(s) match this key on file.)"
    }

    /** NovaLog.keyOf, mirrored: where | exception class |
     *  message with digits collapsed to '#'. The class is the
     *  full line's head before the first ": " (the whole line
     *  when it carries no message). */
    private fun keyOf(where: String, fullLine: String): String {
        val sep = fullLine.indexOf(": ")
        val cls = if (sep > 0) fullLine.substring(0, sep) else fullLine
        val msg = if (sep > 0) fullLine.substring(sep + 2) else ""
        val norm = StringBuilder(msg.length)
        for (c in msg) norm.append(if (c in '0'..'9') '#' else c)
        return "$where|$cls|$norm"
    }

    /** Local midnight at the start of today. */
    private fun startOfToday(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
