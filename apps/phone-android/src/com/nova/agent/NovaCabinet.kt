package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaCabinet — vc116 (the cabinet): the tiered-label core for
 * memories and goals. A record may carry two labels beside its
 * `text`: `l0`, a one-line label (at most [L0_CAP] chars), and
 * `l1`, an overview (at most [L1_CAP] chars, stored only for
 * records too long for their text to serve as its own overview).
 * `lsrc` stamps the labels with the SHA-256 of the text they
 * describe, so a label whose text has since changed is known
 * stale and is never served — the full text wins, always.
 *
 * The law, in one place:
 *  - Short records need no stored label: at or under
 *    [LONG_TEXT_CHARS] the L0 is derived at read time from the
 *    text itself (exact, never stale, no model call).
 *  - Stored labels cost no permanent budget: the budget counts
 *    the assembled prompt, and a stored-but-not-riding label is
 *    not in it. Standing records ride exactly as before (full
 *    text, no labels) — this file changes nothing there.
 *  - A demoted record keeps its L0 in the prompt through
 *    [demotedRide]: one capped block naming demoted memories
 *    and goals by label, newest first, the rest counted — so
 *    she knows what she holds on file without a search having
 *    to hit it first. L1 never rides per-item.
 *
 * Pure over JSON, like the budget it serves: no Android types,
 * no store access, so the host fixture drives it directly.
 */
object NovaCabinet {

    /** L0 label cap, chars (the snapshot one-liner cap). */
    const val L0_CAP: Int = 120

    /** L1 overview cap, chars. */
    const val L1_CAP: Int = 600

    /** At or under this many chars a record's L0 is derived at
     *  read time and nothing is stored; above it a model-written
     *  label may be stamped by [stampLabels]. */
    const val LONG_TEXT_CHARS: Int = 240

    /** Whole-block cap for the demoted on-file ride, chars —
     *  the shelf block's discipline, copied: a capped block
     *  that names the most recent and counts the rest. */
    const val DEMOTED_RIDE_CAP: Int = 2000

    /** The L0 derived from [text] itself: its first line,
     *  trimmed and capped, when that line is non-blank; the
     *  text's own head otherwise. Exact and never stale — this
     *  is the fallback every read path serves when no valid
     *  stored label exists. */
    fun derivedL0(text: String): String {
        if (text.isEmpty()) return ""
        val nl = text.indexOf('\n')
        val first = if (nl >= 0) text.substring(0, nl) else text
        val trimmed = first.trim()
        return if (trimmed.isNotEmpty()) trimmed.take(L0_CAP) else text.take(L0_CAP)
    }

    /** The record's stored L0, served only when its `lsrc`
     *  stamp still matches the record's current text; null
     *  when there is no label or the label is stale (the text
     *  was edited after labelling — the text wins). */
    fun storedL0(rec: JSONObject): String? {
        if (!rec.has("l0") || rec.isNull("l0")) return null
        if (!rec.has("lsrc") || rec.isNull("lsrc")) return null
        val l0 = rec.optString("l0", "")
        if (l0.isEmpty()) return null
        val text = rec.optString("text", "")
        return if (rec.optString("lsrc", "") == NovaSkills.sha256Hex(text)) l0 else null
    }

    /** The L0 to show for a record: its stored label when
     *  valid, the derived label otherwise. */
    fun l0Of(rec: JSONObject): String =
        storedL0(rec) ?: derivedL0(rec.optString("text", ""))

    /** True when the record carries an `l0` that can no longer
     *  be trusted: it has a label but no stamp, or its stamp
     *  does not match the current text. A record with no label
     *  at all is unlabelled, not stale. */
    fun labelStale(rec: JSONObject): Boolean {
        if (!rec.has("l0") || rec.isNull("l0")) return false
        if (!rec.has("lsrc") || rec.isNull("lsrc")) return true
        val text = rec.optString("text", "")
        return rec.optString("lsrc", "") != NovaSkills.sha256Hex(text)
    }

    /**
     * Stamp a record with model-written labels, caps applied
     * here so no caller can store an oversized label. The
     * storage rule is the cabinet's shape, enforced in this
     * one place: `l0` + `lsrc` are stored only when the text
     * exceeds [LONG_TEXT_CHARS] (shorter records derive), and
     * `l1` only when the text exceeds [L1_CAP] (a shorter
     * record's text is its own overview). Whenever a label
     * may not be stored, its keys are removed, so a re-stamp
     * of a shortened record leaves no orphan label behind.
     */
    fun stampLabels(rec: JSONObject, l0: String, l1: String?) {
        val text = rec.optString("text", "")
        if (text.length <= LONG_TEXT_CHARS) {
            rec.remove("l0")
            rec.remove("l1")
            rec.remove("lsrc")
            return
        }
        rec.put("l0", l0.take(L0_CAP))
        rec.put("lsrc", NovaSkills.sha256Hex(text))
        if (text.length > L1_CAP && l1 != null) {
            rec.put("l1", l1.take(L1_CAP))
        } else {
            rec.remove("l1")
        }
    }

    /**
     * The demoted on-file ride for one assembly: [text] is the
     * whole block ("" when nothing is demoted), [namedIds] the
     * records actually named in it, [namedLabelChars] each
     * named record's retained cost in the budget's own
     * accounting (its L0 length + the 3-char line prefix), and
     * [overflow] how many demoted records the cap left
     * unnamed (counted in the block, never dropped silently).
     */
    data class Ride(
        val text: String,
        val namedIds: Set<String>,
        val namedLabelChars: Map<String, Int>,
        val overflow: Int
    )

    /**
     * Render the demoted ride over the store's arrays: demoted
     * memories (the conversational-style record excluded — a
     * setting, not a memory) and demoted undone goals, newest
     * `ts` first (ties keep collection order, memories before
     * goals), one "— <l0>" line each under a one-line header.
     * The whole block is held at or under [DEMOTED_RIDE_CAP]:
     * a line that does not fit — with room kept for the
     * overflow line that then has to follow it — is not added,
     * and every record left unnamed is counted in that line.
     */
    fun demotedRide(memories: JSONArray?, goals: JSONArray?): Ride {
        val demoted = ArrayList<JSONObject>()
        if (memories != null) {
            for (i in 0 until memories.length()) {
                val rec = memories.optJSONObject(i) ?: continue
                if (rec.optString("id", "") == NovaVoice.STYLE_ID) continue
                if (rec.optBoolean("standing", true)) continue
                if (rec.optString("text", "").isEmpty()) continue
                demoted.add(rec)
            }
        }
        if (goals != null) {
            for (i in 0 until goals.length()) {
                val rec = goals.optJSONObject(i) ?: continue
                if (rec.optBoolean("done", false)) continue
                if (rec.optBoolean("standing", true)) continue
                if (rec.optString("text", "").isEmpty()) continue
                demoted.add(rec)
            }
        }
        if (demoted.isEmpty()) return Ride("", emptySet(), emptyMap(), 0)
        // Newest first; the index term keeps the sort stable,
        // so equal stamps keep collection order.
        val ordered = demoted.withIndex()
            .sortedWith(compareByDescending<IndexedValue<JSONObject>> { it.value.optLong("ts", 0) }.thenBy { it.index })
            .map { it.value }
        val header = "\n\nFiled away (demoted from standing memory — still on file; search finds them and asking pulls one back):"
        val sb = StringBuilder(header)
        val namedIds = LinkedHashSet<String>()
        val namedLabelChars = LinkedHashMap<String, Int>()
        var rendered = 0
        for (rec in ordered) {
            val l0 = l0Of(rec)
            val line = "\n— " + l0
            val remainingAfter = ordered.size - rendered - 1
            val overflowLine = if (remainingAfter > 0) "\n…and $remainingAfter more on file" else ""
            if (sb.length + line.length + overflowLine.length > DEMOTED_RIDE_CAP) break
            sb.append(line)
            val id = rec.optString("id", "")
            namedIds.add(id)
            namedLabelChars[id] = l0.length + 3
            rendered++
        }
        val overflow = ordered.size - rendered
        if (overflow > 0) {
            sb.append("\n…and ").append(overflow).append(" more on file")
        }
        return Ride(sb.toString(), namedIds, namedLabelChars, overflow)
    }
}
