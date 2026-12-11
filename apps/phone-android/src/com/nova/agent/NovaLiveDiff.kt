package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaLiveDiff — her live in-chat diffs (CHAT RENDER lane,
 * owner orders 2026-11-22 09:57–10:06 EST): when she edits
 * code or files during a job, the diff shows INSIDE her chat
 * bubble, in the conversation flow — never a separate screen,
 * panel or pop-up — and it shows LIVE as she makes the
 * changes: the diff lines land one by one at READING PACE
 * (~2 seconds a line) while the job runs. While a diff
 * streams, the top step line reads "Correcting the diff"
 * (the step coupling below). The streamed diff IS the
 * record: at the turn's settle the same stream is consumed
 * into the settled message's `liveDiffs` rider, and nothing
 * appends a second, finished-diff summary.
 *
 * The core is pure (host-testable): [diffOf] computes the
 * line diff, [Stream] is the stream state machine — which
 * lines are visible is a pure function of the clock — and
 * the record is plain JSON. The shell (the turn registry,
 * the step emit) is thin and pinned by source in the lane
 * fixture.
 *
 * Producer entry point: [offerEdit] — any edit site that
 * holds an (old, new) pair for a file calls it; the stream
 * begins in that breath. (The shell / builder call sites
 * adopt it at this lane's freeze rebase — named in the
 * lane's FENCE-RECORD, F-3.)
 */
object NovaLiveDiff {

    /** Reading pace: one diff line lands every 2 seconds. */
    const val LINE_MS: Long = 2000L

    /** The step line's words while a diff streams — short,
     *  to the point, nothing appended (owner, 2026-11-22
     *  10:01–10:03 EST). */
    const val STEP_DOING: String = "Correcting the diff"

    enum class LineKind { ADD, DEL, CONTEXT }

    data class Line(val kind: LineKind, val text: String)

    // ---------------- the pure diff ----------------

    /**
     * The line diff between [oldText] and [newText]: an LCS
     * alignment — lines only in the old text are DEL, lines
     * only in the new are ADD, shared lines CONTEXT. Above
     * the LCS table cap the honest fallback is a whole-file
     * replacement (every old line DEL, every new line ADD) —
     * never a wrong alignment.
     */
    fun diffOf(oldText: String, newText: String): List<Line> {
        val oldLines = oldText.split("\n")
        val newLines = newText.split("\n")
        if (oldLines.size * newLines.size > 250_000) {
            val out = ArrayList<Line>(oldLines.size + newLines.size)
            for (l in oldLines) out.add(Line(LineKind.DEL, l))
            for (l in newLines) out.add(Line(LineKind.ADD, l))
            return out
        }
        val dp = Array(oldLines.size + 1) { IntArray(newLines.size + 1) }
        for (i in oldLines.size - 1 downTo 0) {
            for (j in newLines.size - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1
                else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val out = ArrayList<Line>()
        var i = 0
        var j = 0
        while (i < oldLines.size && j < newLines.size) {
            when {
                oldLines[i] == newLines[j] -> { out.add(Line(LineKind.CONTEXT, oldLines[i])); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { out.add(Line(LineKind.DEL, oldLines[i])); i++ }
                else -> { out.add(Line(LineKind.ADD, newLines[j])); j++ }
            }
        }
        while (i < oldLines.size) { out.add(Line(LineKind.DEL, oldLines[i])); i++ }
        while (j < newLines.size) { out.add(Line(LineKind.ADD, newLines[j])); j++ }
        return out
    }

    /** The language tag for a path's extension ("" = unknown). */
    fun langForPath(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "kt", "kts" -> "kotlin"
        "java" -> "java"
        "py" -> "python"
        "js", "jsx" -> "javascript"
        "ts", "tsx" -> "typescript"
        "json" -> "json"
        "sh", "bash" -> "bash"
        else -> ""
    }

    // ---------------- the stream state machine ----------------

    /**
     * One diff streaming into her bubble. Line 0 is visible
     * from [startedAtMs]; line k from startedAtMs + k ×
     * [LINE_MS]. All queries are pure functions of the clock,
     * so the renderer and the fixture read the same truth.
     */
    class Stream(
        val path: String,
        val lang: String,
        val lines: List<Line>,
        val startedAtMs: Long
    ) {
        fun visibleCount(nowMs: Long): Int {
            if (lines.isEmpty()) return 0
            if (nowMs <= startedAtMs) return 1
            val k = ((nowMs - startedAtMs) / LINE_MS).toInt() + 1
            return minOf(k, lines.size)
        }

        fun visibleLines(nowMs: Long): List<Line> = lines.subList(0, visibleCount(nowMs))

        fun isDone(nowMs: Long): Boolean = visibleCount(nowMs) >= lines.size

        /** The record form — what the settled message carries. */
        fun toJson(): JSONObject {
            val arr = JSONArray()
            for (l in lines) {
                arr.put(JSONObject().put("k", l.kind.name.lowercase()).put("t", l.text))
            }
            return JSONObject()
                .put("path", path)
                .put("lang", lang)
                .put("lines", arr)
        }
    }

    /** A stream read back from its record: fully visible. */
    fun fromJson(o: JSONObject): Stream {
        val arr = o.optJSONArray("lines") ?: JSONArray()
        val lines = ArrayList<Line>(arr.length())
        for (i in 0 until arr.length()) {
            val lo = arr.optJSONObject(i) ?: continue
            val kind = when (lo.optString("k")) {
                "add" -> LineKind.ADD
                "del" -> LineKind.DEL
                else -> LineKind.CONTEXT
            }
            lines.add(Line(kind, lo.optString("t")))
        }
        return Stream(o.optString("path"), o.optString("lang"), lines, 0L)
    }

    // ---------------- the per-job registry + step coupling ----------------

    /**
     * One job's diff state (multi-job lane): its streams in
     * the order they began, its currently streaming diff,
     * and the step the live stream holds open. Keyed by
     * owner — a job's turnId — so two jobs editing at the
     * same time never interleave their diffs into one
     * registry, and one job's settle can never take a
     * sibling's streams into its own record.
     */
    private class OwnerStreams {
        val streams = ArrayList<Stream>()
        @Volatile var active: Stream? = null
        var openStep: NovaSteps.Step? = null
    }

    private val byOwner = java.util.concurrent.ConcurrentHashMap<String, OwnerStreams>()

    /**
     * The owner a call belongs to: the calling thread's
     * current owner (NovaSteps' attribution — a turn's
     * thread carries its turnId), else the face's active
     * job for reader calls on threads with no turn scope
     * (the renderer), else "idle" — the shipped owner of
     * all outside-a-turn work, so single-job and headless
     * behaviour is unchanged.
     */
    private fun ownerKey(): String {
        val cur = try { NovaSteps.currentOwnerKey() } catch (e: Exception) { "idle" }
        if (cur.isNotEmpty() && cur != "idle") return cur
        val face = try { NovaSteps.activeOwnerKey } catch (e: Exception) { null }
        return if (!face.isNullOrEmpty()) face else "idle"
    }

    private fun stateFor(key: String): OwnerStreams =
        byOwner.computeIfAbsent(key) { OwnerStreams() }

    /** The currently streaming diff of the resolved owner's
     *  job, or null at rest. */
    val active: Stream?
        get() = stateFor(ownerKey()).active

    /** This job's streams so far, in order (the renderer
     *  paints landed streams whole and the active one at
     *  reading pace). */
    fun turnStreamsSnapshot(): List<Stream> = turnStreamsSnapshot(ownerKey())

    /** [ownerKey]'s streams so far, in order. */
    fun turnStreamsSnapshot(ownerKey: String): List<Stream> {
        val st = byOwner[ownerKey] ?: return emptyList()
        return synchronized(st.streams) { ArrayList(st.streams) }
    }

    /**
     * Begin a diff stream for one edit: compute the diff,
     * register it on this job, and open the step whose
     * doing phrase — "Correcting the diff" — the top line
     * reads for exactly as long as the stream runs.
     */
    fun begin(path: String, oldText: String, newText: String, nowMs: Long = System.currentTimeMillis()): Stream {
        val st = stateFor(ownerKey())
        val stream = Stream(path, langForPath(path), diffOf(oldText, newText), nowMs)
        synchronized(st.streams) { st.streams.add(stream) }
        st.active = stream
        if (st.openStep == null) {
            st.openStep = try {
                NovaSteps.emit(
                    "edit", "edit", STEP_DOING, detail = path,
                    tell = "I'm correcting that now — watch the change land in my answer as I make it.",
                    doing = STEP_DOING
                )
            } catch (e: Exception) { null }
        }
        return stream
    }

    /** The producer entry point: an edit site that holds an
     *  (old, new) pair offers it here and the diff streams. */
    fun offerEdit(path: String, oldText: String, newText: String) {
        if (oldText == newText) return
        begin(path, oldText, newText)
    }

    /** The renderer calls this when the active stream's last
     *  line has landed: the stream closes, the step settles. */
    fun onStreamLanded() {
        val st = stateFor(ownerKey())
        st.active = null
        closeStep(st)
    }

    private fun closeStep(st: OwnerStreams) {
        val s = st.openStep ?: return
        st.openStep = null
        try { s.done() } catch (e: Exception) { }
    }

    /**
     * The turn's settle consume (NovaChat's settle seam):
     * every stream begun this turn, as the settled message's
     * `liveDiffs` rider — the streamed diff IS the record.
     * The Cabinet build (owner display ruling, 2026-11-24):
     * the rider is RECORD ONLY — the settled face no longer
     * renders it (the diff leaves the chat when the job
     * finishes; the finished answer stands in plain words),
     * and a later ask pulls the diff from this record.
     * Clears the registry and any open step in the same
     * breath. Null when no diff ran.
     */
    fun consumeForSettle(): JSONArray? {
        val key = ownerKey()
        val st = byOwner[key] ?: return null
        val snapshot: List<Stream>
        synchronized(st.streams) {
            snapshot = ArrayList(st.streams)
            st.streams.clear()
        }
        st.active = null
        closeStep(st)
        byOwner.remove(key, st)
        if (snapshot.isEmpty()) return null
        val arr = JSONArray()
        for (s in snapshot) arr.put(s.toJson())
        return arr
    }
}
