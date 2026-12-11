package com.nova.agent

import org.json.JSONObject

/**
 * NovaComposerDraft — defect-fix lane, Track 4 §3 step 3
 * (2026-11-22): the PURE decisions behind per-chat composer
 * draft survival. Android-free — no android.* import, no
 * NovaStore reference — so every decision is fixture-pinnable
 * host-side (VcDefectChatBarFixture) exactly like NovaInsets /
 * NovaLayoutState, whose objects likewise never touch the
 * store themselves.
 *
 * The defect it closes (Track 4 §1.3): the composer's text
 * lived ONLY in the EditText view — no id, no saved state, no
 * store write — so any activity recreation (config change,
 * app-lock gate, theme flip, process death) lost the draft
 * unconditionally, and an in-process chat switch left the old
 * chat's text sitting unkeyed in the new chat's composer, one
 * Send away from the wrong conversation.
 *
 * Storage shape (Track 4 §3, of record): in the per-account
 * NovaStore root, ONE object under [STORE_KEY]:
 *   { <chatId>: {"text":…, "sel":…, "reply":…, "ts":…} }
 * The (de)serialisation + prune + read/write/clear helpers
 * below operate on that JSONObject VALUE only — pure data in,
 * pure data out. The store-backed wrappers (NovaStore.store()
 * + mutate + saveNow) live on the NovaChat side, named in the
 * lane's IMPL-45-DRAFT-ICONS note — ONE home for the pure
 * decisions (here), ONE home for the store touch (NovaChat).
 */
object NovaComposerDraft {

    /** The NovaStore root key the drafts object lives under. */
    const val STORE_KEY = "composerDrafts"

    /** Prune law (Track 4 §3): at most this many chats keep a draft. */
    const val MAX_CHATS = 50

    /** Prune law (Track 4 §3): a draft older than 30 days is dropped. */
    const val MAX_AGE_MS: Long = 30L * 24L * 60L * 60L * 1000L

    /**
     * One chat's draft, as pure data: the field [text], the
     * cursor selection [sel] (an offset into [text], clamped
     * at restore by [clampSelection]), the reply-in-progress
     * quote [reply] ("" when none — mirrors
     * NovaChat.pendingReplyQuote), and the capture time [ts]
     * in epoch milliseconds (drives the prune law).
     */
    data class Entry(
        val text: String,
        val sel: Int,
        val reply: String,
        val ts: Long
    )

    /** The storage key for a chat: the chat id itself, trimmed.
     *  An empty id keys nothing (""), and no helper below ever
     *  reads or writes under "". */
    fun key(chatId: String): String = chatId.trim()

    /**
     * Restore is allowed ONLY when the saved draft's chat is
     * the now-active chat — keyed equality, never proximity.
     * This is the guard that closes the wrong-chat leak: a
     * draft captured under chat A can never be restored into
     * chat B's composer, and an empty saved/active id restores
     * nothing.
     */
    fun shouldRestore(savedChatId: String, activeChatId: String): Boolean {
        val s = key(savedChatId)
        val a = key(activeChatId)
        return s.isNotEmpty() && s == a
    }

    /** A selection offset clamped into [0, textLength] — a
     *  stored cursor can outlive an edited/shortened text, and
     *  restore must land inside the text it actually has. */
    fun clampSelection(sel: Int, textLength: Int): Int =
        sel.coerceIn(0, maxOf(0, textLength))

    // The model chip's door decision (modelChipDoor) stood
    // here until the Cabinet build: REMOVED ENTIRE by the
    // owner's order (2026-11-24) — the draft guard latched
    // (its focus condition could never clear from the tap
    // that was guarded), and no draft-dependent state may
    // exist on the chip road. The chip tap now navigates
    // directly (NovaMainActivity), busy aside. The draft
    // store itself below is untouched — drafts still save
    // and restore exactly as before.

    /**
     * The prune law over a drafts map: drop empty drafts (an
     * empty text IS a deletion — the send-clear and the
     * TextWatcher's empty record agree on this), drop drafts
     * older than [MAX_AGE_MS] at [nowMs], and cap the map at
     * [MAX_CHATS] chats keeping the NEWEST by capture time.
     * A future-dated ts (clock skew) is never aged out. The
     * result is a new map; the input is not mutated.
     */
    fun prune(drafts: Map<String, Entry>, nowMs: Long): Map<String, Entry> {
        val kept = drafts.entries
            .filter { (k, e) -> k.isNotEmpty() && e.text.isNotEmpty() }
            .filter { (_, e) -> e.ts > nowMs || nowMs - e.ts <= MAX_AGE_MS }
            .sortedByDescending { it.value.ts }
            .take(MAX_CHATS)
        val out = LinkedHashMap<String, Entry>()
        for ((k, e) in kept) out[k] = e
        return out
    }

    // ---------- (de)serialisation: Entry <-> JSONObject ----------

    /** One entry as its stored JSON object (Track 4 §3 shape:
     *  text / sel / reply / ts — no other keys). */
    fun entryToJson(e: Entry): JSONObject {
        val o = JSONObject()
        o.put("text", e.text)
        o.put("sel", e.sel)
        o.put("reply", e.reply)
        o.put("ts", e.ts)
        return o
    }

    /** The inverse of [entryToJson]; null for a missing or
     *  malformed object (a corrupt entry reads as NO draft,
     *  never as a half-restored one). The selection is clamped
     *  against the text it arrives with. */
    fun entryFromJson(o: JSONObject?): Entry? {
        if (o == null) return null
        val text = o.optString("text", "")
        if (text.isEmpty() && !o.has("text")) return null
        return Entry(
            text = text,
            sel = clampSelection(o.optInt("sel", 0), text.length),
            reply = o.optString("reply", ""),
            ts = o.optLong("ts", 0L)
        )
    }

    /** A whole drafts map as the stored "composerDrafts" object. */
    fun draftsToJson(drafts: Map<String, Entry>): JSONObject {
        val o = JSONObject()
        for ((k, e) in drafts) {
            if (k.isEmpty() || e.text.isEmpty()) continue
            o.put(k, entryToJson(e))
        }
        return o
    }

    /** The inverse of [draftsToJson]; malformed per-chat values
     *  are skipped, never fatal. */
    fun draftsFromJson(o: JSONObject?): Map<String, Entry> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Entry>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val e = entryFromJson(o.optJSONObject(k)) ?: continue
            out[k] = e
        }
        return out
    }

    // ---------- helpers over the stored JSONObject value ----------

    /** The draft stored for [chatId] in a "composerDrafts"
     *  object, or null — restore still requires
     *  [shouldRestore] at the call site. */
    fun readEntry(draftsObj: JSONObject?, chatId: String): Entry? {
        val k = key(chatId)
        if (draftsObj == null || k.isEmpty()) return null
        return entryFromJson(draftsObj.optJSONObject(k))
    }

    /**
     * A NEW "composerDrafts" object with [entry] recorded under
     * [chatId] and the prune law applied at [nowMs]. An entry
     * with empty text REMOVES that chat's draft instead — this
     * is the send-clear: after it, nothing resurrectable
     * remains for that chat. The input object is not mutated.
     */
    fun putEntry(draftsObj: JSONObject?, chatId: String, entry: Entry, nowMs: Long): JSONObject {
        val k = key(chatId)
        val map = LinkedHashMap(draftsFromJson(draftsObj))
        if (k.isNotEmpty()) {
            if (entry.text.isEmpty()) map.remove(k) else map[k] = entry
        }
        return draftsToJson(prune(map, nowMs))
    }

    /** A NEW "composerDrafts" object with [chatId]'s draft
     *  removed and the prune law applied at [nowMs]. */
    fun clearEntry(draftsObj: JSONObject?, chatId: String, nowMs: Long): JSONObject {
        val k = key(chatId)
        val map = LinkedHashMap(draftsFromJson(draftsObj))
        if (k.isNotEmpty()) map.remove(k)
        return draftsToJson(prune(map, nowMs))
    }

    /** The prune law applied directly to a stored object. */
    fun pruneJson(draftsObj: JSONObject?, nowMs: Long): JSONObject =
        draftsToJson(prune(draftsFromJson(draftsObj), nowMs))
}
