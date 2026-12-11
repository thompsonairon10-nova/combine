package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaMemoryPrune — memory build 52 (owner order 2026-11-22
 * 18:43 EST: her chat store "saves so much… that's not
 * good"): the one home for the store's dead-weight pruning,
 * designed in the lane's INVESTIG-MEMORYLAW.md §3.2/§3.3.
 *
 * Two hoards, both duplicates of something she keeps:
 *
 *  1. STEPS beside EPISODES. A settled working turn stores
 *     its step record TWICE: `steps` (steps only) and
 *     `episodes` (the same steps, same serialisation,
 *     interleaved with the Thinking episodes). Every reader
 *     of the stored keys prefers `episodes`; `steps` is
 *     reached only when `episodes` is absent. On a message
 *     carrying both, `steps` is a strict subset no reader
 *     needs — dropped. Steps-only messages (the one-off note
 *     doors) keep `steps`: it is their only record.
 *
 *  2. ATTACHMENT TEXT on the message. A stored attachment
 *     record carries up to NovaAttach.TEXT_STORE_CAP chars
 *     of extracted text per file — a THIRD copy: the turn
 *     reads the in-memory object, later turns never re-read
 *     the stored text (history carries message text only),
 *     and the durable copy already lives in the attachments
 *     store, re-readable whole via NovaAttach.readStoredText.
 *     A store-backed record (one carrying an `id`) loses its
 *     `text` on the message; `textTotal` (the true length)
 *     is kept so the receipt facts survive. A record with NO
 *     id has no other copy — its text is kept whole. The
 *     lossless-law guard is the id check, nothing else.
 *
 * The one-time migration ([runOnce]) applies both rules to
 * an existing store at load, guarded by a root flag, and
 * journals what it reclaimed. It is lossless by the law's
 * own definition: what she keeps (the episodes, the file,
 * its facts, its re-readable text) is all still there; what
 * goes is a duplicate hoard. Pure JSONObject-in/out in the
 * NovaComposerDraft idiom, so the host fixture drives every
 * seam; nothing here ever throws into a caller.
 */
object NovaMemoryPrune {

    /** Root flag: the migration has run on this store. */
    const val PRUNE_FLAG = "memoryLawPruneV1"

    data class Report(
        val messagesTouched: Int,
        val stepsDropped: Int,
        val attachmentTextsPruned: Int,
        val bytesReclaimed: Long
    )

    // ---------- steps / episodes dedup ----------

    /** True when [msg] carries a non-empty `episodes` array
     *  AND a `steps` key — the duplicate shape. */
    fun hasDuplicateSteps(msg: JSONObject): Boolean {
        val eps = msg.optJSONArray("episodes") ?: return false
        return eps.length() > 0 && msg.has("steps")
    }

    /** Drop the duplicate `steps` key from [msg] when its
     *  `episodes` superset stands. Returns true when a key
     *  was removed. Steps-only messages are untouched. */
    fun stripDuplicateSteps(msg: JSONObject): Boolean {
        if (!hasDuplicateSteps(msg)) return false
        msg.remove("steps")
        return true
    }

    // ---------- attachment text prune ----------

    /** A pruned DEEP COPY of an attachment [record] (the
     *  caller's object is never mutated — the live turn's
     *  copy keeps its text for this turn's prompt). For the
     *  record and each `files[]` entry: a store-backed entry
     *  (non-empty `id`) with a `text` loses the text and
     *  keeps/gains `textTotal`; an id-less entry keeps its
     *  text whole — it is the only copy. */
    fun pruneAttachmentRecord(record: JSONObject): JSONObject {
        val copy = JSONObject(record.toString())
        pruneEntryInPlace(copy)
        val files = copy.optJSONArray("files")
        if (files != null) {
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                pruneEntryInPlace(f)
            }
        }
        return copy
    }

    private fun pruneEntryInPlace(entry: JSONObject) {
        val id = entry.optString("id", "")
        if (id.isEmpty()) return
        val text = entry.optString("text", "")
        if (text.isEmpty()) return
        if (!entry.has("textTotal")) entry.put("textTotal", text.length)
        entry.remove("text")
    }

    /** True when [record] (or any of its `files[]`) carries
     *  a prunable text — the migration's touch test. */
    fun hasPrunableAttachmentText(record: JSONObject): Boolean {
        fun entryHas(e: JSONObject): Boolean =
            e.optString("id", "").isNotEmpty() && e.optString("text", "").isNotEmpty()
        if (entryHas(record)) return true
        val files = record.optJSONArray("files") ?: return false
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            if (entryHas(f)) return true
        }
        return false
    }

    // ---------- the one-time migration ----------

    /**
     * Apply both pruning rules to every stored message of
     * [root]'s chats, once, guarded by [PRUNE_FLAG].
     * Idempotent: a second run finds the flag and returns an
     * empty report without touching a message. Never throws.
     */
    fun runOnce(root: JSONObject): Report {
        try {
            if (root.optBoolean(PRUNE_FLAG, false)) return Report(0, 0, 0, 0)
            var touched = 0
            var stepsDropped = 0
            var textsPruned = 0
            var reclaimed = 0L
            val chats = root.optJSONArray("chats")
            if (chats != null) {
                for (ci in 0 until chats.length()) {
                    val chat = chats.optJSONObject(ci) ?: continue
                    val msgs = chat.optJSONArray("messages") ?: continue
                    for (mi in 0 until msgs.length()) {
                        val msg = msgs.optJSONObject(mi) ?: continue
                        var msgTouched = false
                        if (hasDuplicateSteps(msg)) {
                            val before = msg.optJSONArray("steps")?.toString()?.length ?: 0
                            if (stripDuplicateSteps(msg)) {
                                stepsDropped++
                                reclaimed += before.toLong()
                                msgTouched = true
                            }
                        }
                        val att = msg.optJSONObject("attachment")
                        if (att != null && hasPrunableAttachmentText(att)) {
                            val beforeLen = att.toString().length
                            val pruned = pruneAttachmentRecord(att)
                            msg.put("attachment", pruned)
                            reclaimed += (beforeLen - pruned.toString().length).toLong()
                            textsPruned++
                            msgTouched = true
                        }
                        if (msgTouched) touched++
                    }
                }
            }
            root.put(PRUNE_FLAG, true)
            if (touched > 0) {
                try {
                    NovaJournal.write(
                        "store", "memory-prune",
                        "Memory build 52 prune: $touched stored message(s) slimmed — $stepsDropped duplicate step record(s) dropped (the episodes superset stands), $textsPruned attachment record(s) lost their duplicate text (the attachments store keeps the whole text, re-readable by id); ~$reclaimed characters reclaimed. Nothing she keeps was removed."
                    )
                } catch (ignored: Exception) { }
            }
            return Report(touched, stepsDropped, textsPruned, reclaimed)
        } catch (e: Exception) {
            return Report(0, 0, 0, 0)
        }
    }

    // ---------- the MEMORY.md line scrub (pure) ----------

    /**
     * The mdDoc scrub for memory deletion (INVESTIG-MEMORYLAW
     * §2.2): explicit-door memories also live as dated lines
     * in the MEMORY.md document, `- yyyy-MM-dd HH:mm — text`
     * (NovaScreens2.routeFactToMemoryDoc). A date deletion
     * drops exactly that day's lines; a delete-all clears the
     * dated lines. Lines that are not dated memory lines
     * (anything he or she wrote into the document by hand)
     * are NOT memory records and stand untouched either way.
     */
    fun scrubMemoryDocLines(body: String, dayKey: String?): String {
        if (body.isEmpty()) return body
        val kept = ArrayList<String>()
        for (line in body.split("\n")) {
            if (isDatedMemoryLine(line) && (dayKey == null || line.startsWith("- $dayKey"))) {
                continue
            }
            kept.add(line)
        }
        return kept.joinToString("\n")
    }

    private val DATED_LINE = Regex("""^- \d{4}-\d{2}-\d{2} \d{2}:\d{2} — """)

    fun isDatedMemoryLine(line: String): Boolean = DATED_LINE.containsMatchIn(line)
}
