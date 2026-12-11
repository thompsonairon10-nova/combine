package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaImport — vc92 Lane H (P-24, owner "fix everything"
 * 2026-11-19): the pure seam behind Settings › Memory's
 * Import memory / Import chats and the Data controls export.
 *
 * The export format of record is HER OWN: the whole-store
 * JSON NovaStore.exportStateJson() produces (the recovery
 * export, §1.8). An import file is that JSON. Only two slices
 * are ever merged — "memories" (Import memory) and "chats"
 * (Import chats) — into the CURRENTLY LOADED store, which is
 * by construction the current account's sealed partition
 * (NovaStore loads one account's file at a time; there is no
 * cross-account handle here at all). Nothing else in the file
 * is read for merging: settings, keys and credentials in an
 * export are NEVER imported.
 *
 * Cross-account refusal: an export may carry the marker the
 * Data controls export stamps ("exportedFromAccount"). When
 * it names a DIFFERENT account than the one signed in, the
 * import refuses by name. An unstamped file (an older export)
 * imports into the current partition only — it can never
 * reach another account's partition from here.
 *
 * Everything here is plain functions over JSON — no Android
 * types — so the host fixture drives parse / validate /
 * merge-count directly. The page (NovaSettingsMemory) owns
 * the snapshot-before-import, the file pick and the save.
 */
object NovaImport {

    /** The outcome of validating one export text. [error] is
     *  the exact named refusal ("" when the file is usable). */
    data class Parsed(val root: JSONObject?, val error: String)

    fun parseExport(text: String): Parsed {
        val t = text.trim()
        if (t.isEmpty()) return Parsed(null, "The file is empty — nothing to import.")
        val root = try {
            JSONObject(t)
        } catch (e: Exception) {
            return Parsed(null, "The file is not a Nova export — it does not parse as JSON (${e.message}). Nothing was imported.")
        }
        if (!root.has("memories") && !root.has("chats")) {
            return Parsed(null, "The file is not a Nova export — it carries neither a memories list nor a chats list. Nothing was imported.")
        }
        return Parsed(root, "")
    }

    /** The cross-account guard, pure: "" = may proceed;
     *  otherwise the exact refusal. [currentAccountId] is the
     *  signed-in account's id; a file stamped for another
     *  account refuses. */
    fun accountGuard(root: JSONObject, currentAccountId: String): String {
        val from = root.optString("exportedFromAccount", "")
        if (from.isNotEmpty() && currentAccountId.isNotEmpty() && from != currentAccountId) {
            return "This export was made from a different account — imports land only in the signed-in account's own partition, so nothing was imported."
        }
        return ""
    }

    /** Stamp an export body with its source account (the Data
     *  controls export door). Returns the stamped JSON text. */
    fun stampExport(exportJson: String, accountId: String): String {
        return try {
            val o = JSONObject(exportJson)
            if (accountId.isNotEmpty()) o.put("exportedFromAccount", accountId)
            o.toString()
        } catch (e: Exception) {
            exportJson
        }
    }

    data class MergeResult(val added: Int, val skipped: Int)

    /** Merge imported memories into [current] (mutated).
     *  A memory is a duplicate — skipped — when its id already
     *  exists or its exact text already exists. Imported rows
     *  keep their id/text/ts shape ({id, text, ts}) plus, when
     *  the export carries them, their vc108 `standing` and
     *  `pinned` fields and their vc116 cabinet labels (`l0`,
     *  `l1`, `lsrc`). Rows with no text are skipped, never
     *  stored blank. */
    fun mergeMemories(current: JSONArray, imported: JSONArray): MergeResult {
        val ids = HashSet<String>()
        val texts = HashSet<String>()
        for (i in 0 until current.length()) {
            val m = current.optJSONObject(i) ?: continue
            if (m.optString("id", "").isNotEmpty()) ids.add(m.optString("id", ""))
            if (m.optString("text", "").isNotEmpty()) texts.add(m.optString("text", ""))
        }
        var added = 0
        var skipped = 0
        for (i in 0 until imported.length()) {
            val m = imported.optJSONObject(i)
            val text = m?.optString("text", "") ?: ""
            val id = m?.optString("id", "") ?: ""
            if (m == null || text.isEmpty() || (id.isNotEmpty() && ids.contains(id)) || texts.contains(text)) {
                skipped++
                continue
            }
            val row = JSONObject()
                .put("id", if (id.isNotEmpty()) id else "imported-$i-${text.hashCode()}")
                .put("text", text)
                .put("ts", if (m.optLong("ts", 0) > 0) m.optLong("ts", 0) else System.currentTimeMillis())
            if (m.optLong("updated", 0) > 0) row.put("updated", m.optLong("updated", 0))
            // vc108 W1: the demotion flag and the owner's pin
            // ride the export/import round-trip — an imported
            // demoted memory stays demoted (on file, retrievable)
            // and a pinned memory stays pinned; absent fields
            // (older exports) keep the standing/unpinned default.
            if (m.has("standing")) row.put("standing", m.optBoolean("standing", true))
            if (m.has("pinned")) row.put("pinned", m.optBoolean("pinned", false))
            // vc116: the cabinet labels ride the round-trip on
            // the same terms — an imported record keeps the
            // labels its export carried (staleness is judged
            // against the text at read time, by the stamp), so
            // export → import no longer strips the cabinet.
            if (m.has("l0") && !m.isNull("l0")) row.put("l0", m.optString("l0", ""))
            if (m.has("l1") && !m.isNull("l1")) row.put("l1", m.optString("l1", ""))
            if (m.has("lsrc") && !m.isNull("lsrc")) row.put("lsrc", m.optString("lsrc", ""))
            current.put(row)
            ids.add(row.optString("id", ""))
            texts.add(text)
            added++
        }
        return MergeResult(added, skipped)
    }

    /** Merge imported chats into [current] (mutated). A chat
     *  is a duplicate — skipped — when its id already exists.
     *  A chat whose id collides is never overwritten: the
     *  current account's own chats win, always. Rows without a
     *  messages array are skipped. */
    fun mergeChats(current: JSONArray, imported: JSONArray): MergeResult {
        val ids = HashSet<String>()
        for (i in 0 until current.length()) {
            val c = current.optJSONObject(i) ?: continue
            if (c.optString("id", "").isNotEmpty()) ids.add(c.optString("id", ""))
        }
        var added = 0
        var skipped = 0
        for (i in 0 until imported.length()) {
            val c = imported.optJSONObject(i)
            val id = c?.optString("id", "") ?: ""
            if (c == null || id.isEmpty() || ids.contains(id) || c.optJSONArray("messages") == null) {
                skipped++
                continue
            }
            val copy = JSONObject(c.toString())
            // vc216 §STEPS-INFORMATION (§3.3.2): the restore
            // road routes every her-words message's stored
            // text through splitOptions before the put — an
            // imported thread re-enters split, never raw.
            try {
                val msgs = copy.optJSONArray("messages")
                if (msgs != null) {
                    for (j in 0 until msgs.length()) {
                        val m = msgs.optJSONObject(j) ?: continue
                        if (!NovaChat.isHerWordsKind(m.optString("kind", ""))) continue
                        val (splitText, splitOpts) = NovaChat.splitOptions(m.optString("text", ""))
                        m.put("text", splitText)
                        if (splitOpts.isNotEmpty() && !m.has("options")) {
                            m.put("options", JSONArray(splitOpts))
                        }
                    }
                }
            } catch (e: Exception) { }
            current.put(copy)
            ids.add(id)
            added++
        }
        return MergeResult(added, skipped)
    }

    /** The exact one-line import report the page shows. */
    fun reportLine(kind: String, r: MergeResult): String =
        "Imported ${r.added} $kind; ${r.skipped} skipped (already here, or not a valid $kind row). A snapshot was taken before the import — Settings › Rollback can undo it."

    // ---------- LD-2: the quarantine scans (pure) ----------

    /**
     * The rows of an imported memories list that are
     * MALFORMED — not a JSON object, or carrying no text —
     * as raw JSON texts, in file order. These are exactly
     * the rows [mergeMemories] would skip as invalid, minus
     * the duplicates: a duplicate is a valid record already
     * here and is never quarantined. The import door holds
     * these at the quarantine seam before the merge, so a
     * malformed row is set aside with its reason instead of
     * vanishing into the skip count.
     */
    fun invalidMemoryRows(imported: JSONArray): List<String> {
        val out = mutableListOf<String>()
        for (i in 0 until imported.length()) {
            val raw = try { imported.get(i)?.toString() ?: "" } catch (e: Exception) { "" }
            val m = imported.optJSONObject(i)
            if (m == null || m.optString("text", "").isEmpty()) out.add(raw)
        }
        return out
    }

    /**
     * The rows of an imported chats list that are MALFORMED
     * — not a JSON object, carrying no id, or carrying no
     * messages array — as raw JSON texts, in file order.
     * Same discipline as [invalidMemoryRows]: duplicates
     * (an id already here) are valid records, never held.
     */
    fun invalidChatRows(imported: JSONArray): List<String> {
        val out = mutableListOf<String>()
        for (i in 0 until imported.length()) {
            val raw = try { imported.get(i)?.toString() ?: "" } catch (e: Exception) { "" }
            val c = imported.optJSONObject(i)
            if (c == null || c.optString("id", "").isEmpty() || c.optJSONArray("messages") == null) {
                out.add(raw)
            }
        }
        return out
    }

    /** The quarantine reason an import file's parse refusal
     *  maps to (LD-2): a file that does not parse, or parses
     *  carrying neither list its door names. */
    fun quarantineReasonForParseError(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return NovaQuarantine.REASON_UNPARSEABLE
        val parses = try { JSONObject(t); true } catch (e: Exception) { false }
        return if (parses) NovaQuarantine.REASON_MISSING_FIELD else NovaQuarantine.REASON_UNPARSEABLE
    }
}
