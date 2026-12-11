package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaInHandCabinet — a pulled file is a HELD file, at a
 * cabinet address (the in-hand charter, landed with the
 * Cabinet build; it strengthens the repeat-lookup rule of
 * build 69, whose chat-scoped half is NovaInHand).
 *
 * Build 69's rule stops a re-ask inside one chat from
 * re-searching what she already pulled. This registry is
 * the same discipline made durable: when she pulls a file
 * (a search result, a read, a shown page — whatever road
 * brought it in), the pull is registered HERE, in the
 * store, with its FINGERPRINT — size, SHA-256, date — at a
 * cabinet address (store:inHandFiles/<id>). The registry
 * is store-level, not chat-level, so "in hand" survives
 * across chats: a file pulled on Monday is still held on
 * Tuesday, in a new conversation, without a new search.
 *
 * The discipline on re-need:
 *  - Same fingerprint → the held copy IS the file. Hand
 *    it back; zero searches. ([resolve] = HELD_SAME.)
 *  - Changed fingerprint → the one honest reason to
 *    re-read: re-pull, and the change itself is noted on
 *    the entry ([noteChange] appends to its change log —
 *    a changed source is a fact worth keeping).
 *  - The held path no longer stands → MISSING; the entry
 *    is not silently dropped, it resolves as missing so
 *    the re-pull is a decision, not an accident.
 *  - Never registered → UNKNOWN; the ordinary roads run.
 *
 * Registration rides the tool-result capture seam in
 * NovaChat (beside build 69's chat-scoped note): every
 * search-class pull is registered with the fingerprint of
 * the result she actually holds. Pure over the store
 * root; the fixture drives it directly.
 */
object NovaInHandCabinet {

    const val REGISTRY_KEY: String = "inHandFiles"
    const val CHANGE_CAP: Int = 20

    data class Fingerprint(val size: Long, val sha256: String, val dateMs: Long)

    /** SHA-256 over the raw bytes (a held file may be
     *  binary; the fingerprint must be over what the file
     *  IS, never over a text decoding of it). */
    private fun sha256Bytes(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02x", b.toInt() and 0xff))
        return sb.toString()
    }

    /** The fingerprint of held bytes: size + SHA-256 +
     *  the date they were pulled. */
    fun fingerprintOf(bytes: ByteArray, dateMs: Long): Fingerprint =
        Fingerprint(bytes.size.toLong(), sha256Bytes(bytes), dateMs)

    /** The fingerprint of a file on disk, or null when it
     *  does not stand to be read. vc212 amendment §OOM:
     *  the digest streams in 64 KB chunks — the
     *  pre-amendment road held the whole held file in
     *  memory to fingerprint it, so fingerprinting a
     *  payload-class file attempted a whole-body
     *  allocation. Same fingerprint, streamed. */
    fun fingerprintOfFile(f: File): Fingerprint? {
        if (!f.isFile) return null
        return try {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            var size = 0L
            f.inputStream().use { ins ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    size += n
                }
            }
            val sb = StringBuilder()
            for (b in md.digest()) sb.append(String.format("%02x", b.toInt() and 0xff))
            Fingerprint(size, sb.toString(), f.lastModified())
        } catch (e: Exception) {
            null
        }
    }

    fun entries(root: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = root.optJSONArray(REGISTRY_KEY) ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** The entry holding [label] (the pull's own name —
     *  the label build 69's rule already computes), or the
     *  entry at [path] when the label is blank. Newest
     *  registration wins. */
    fun entry(root: JSONObject, label: String, path: String = ""): JSONObject? {
        val all = entries(root)
        if (label.isNotEmpty()) {
            return all.lastOrNull { it.optString("label", "") == label }
        }
        if (path.isNotEmpty()) {
            return all.lastOrNull { it.optString("path", "") == path }
        }
        return null
    }

    /**
     * Register a pull: the file she now holds, its
     * fingerprint, and where it was pulled from. An entry
     * for the same label + path is updated in place (its
     * change log kept); a new pull gets a new cabinet
     * address. Returns the entry's id — its cabinet
     * address is store:inHandFiles/<id>.
     */
    fun registerPull(
        root: JSONObject, label: String, path: String,
        fp: Fingerprint, chatId: String, now: Long
    ): String {
        val arr = root.optJSONArray(REGISTRY_KEY) ?: JSONArray().also { root.put(REGISTRY_KEY, it) }
        val existing = entry(root, label, path)
        if (existing != null && existing.optString("path", "") == path) {
            existing.put("size", fp.size)
            existing.put("sha256", fp.sha256)
            existing.put("date", fp.dateMs)
            existing.put("changed", now)
            if (chatId.isNotEmpty()) existing.put("chatId", chatId)
            return existing.optString("id", "")
        }
        val id = novaNewId()
        arr.put(
            JSONObject()
                .put("id", id)
                .put("label", label)
                .put("path", path)
                .put("size", fp.size)
                .put("sha256", fp.sha256)
                .put("date", fp.dateMs)
                .put("ts", now)
                .put("changed", now)
                .put("chatId", chatId)
                .put("changes", JSONArray())
        )
        return id
    }

    enum class Resolution { HELD_SAME, CHANGED, MISSING, UNKNOWN }

    /**
     * Decide a re-need against the registry: [current] is
     * the fingerprint of the source as it stands NOW (a
     * stat + hash — cheap, never a search), or null when
     * the source no longer stands.
     */
    fun resolve(root: JSONObject, label: String, path: String, current: Fingerprint?): Resolution {
        val e = entry(root, label, path) ?: return Resolution.UNKNOWN
        if (current == null) return Resolution.MISSING
        return if (current.sha256 == e.optString("sha256", "") &&
            current.size == e.optLong("size", -1L)
        ) {
            Resolution.HELD_SAME
        } else {
            Resolution.CHANGED
        }
    }

    /**
     * Note a change on the entry and take the new
     * fingerprint as the held one: called on the re-pull
     * that a CHANGED resolution orders. The change itself
     * — from what, to what, when — stands on the entry.
     */
    fun noteChange(root: JSONObject, label: String, path: String, current: Fingerprint, now: Long): Boolean {
        val e = entry(root, label, path) ?: return false
        val changes = e.optJSONArray("changes") ?: JSONArray().also { e.put("changes", it) }
        changes.put(
            JSONObject()
                .put("ts", now)
                .put("fromSha", e.optString("sha256", ""))
                .put("toSha", current.sha256)
                .put("fromSize", e.optLong("size", 0L))
                .put("toSize", current.size)
        )
        while (changes.length() > CHANGE_CAP) changes.remove(0)
        e.put("size", current.size)
        e.put("sha256", current.sha256)
        e.put("date", current.dateMs)
        e.put("changed", now)
        return true
    }

    /** Drop a held file by his hand (the cabinet door):
     *  the entry leaves the registry; the next need runs
     *  the ordinary roads again. */
    fun drop(root: JSONObject, id: String): Boolean {
        val arr = root.optJSONArray(REGISTRY_KEY) ?: return false
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "") == id) {
                arr.remove(i)
                return true
            }
        }
        return false
    }
}
