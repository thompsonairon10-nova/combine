package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaInHandFiles — vc211 §B (owner order, 2026-11-30):
 * the in-hand discipline for the files HE gives her in
 * chat (the IN-HAND charter of 2026-11-24, applied to the
 * attach intake road).
 *
 * What already stood: NovaAttach's receipt stores every
 * picked file whole in the attachments store with a
 * streaming SHA-256, and reads its text at intake. What
 * was missing — the owner's defect report of 2026-11-30
 * (and 2026-11-27 before it): the stored chat message
 * keeps the receipt's facts but its text is pruned by
 * design (NovaMemoryPrune — the durable copy is the
 * store's), and NOTHING re-read it on later turns, so a
 * file given earlier in the chat had to be sent again.
 *
 * This core closes that, on the standing machinery:
 *  - REGISTRATION: every stored receipt is registered in
 *    the cabinet's in-hand registry (NovaInHandCabinet)
 *    at intake — label, registry path, fingerprint (size /
 *    SHA-256 / date) — so the held file carries a cabinet
 *    address (store:inHandFiles/<id>) and survives across
 *    chats; re-needing it is a fingerprint check, never a
 *    blind re-ask. The registration glue lives in
 *    NovaAttach.loadPicked, the one receipt funnel.
 *  - THE RIDE: on every turn, the active chat's held
 *    files are re-handed in the prompt (NovaContext):
 *    their registry facts, and — for text-readable files —
 *    their words, re-read from the held store through the
 *    caller's seam and bounded by the caps below. Binary
 *    files are named honestly by kind: their bytes stand
 *    whole in the held store; they are not text she can
 *    quote.
 *
 * Pure: JSON in, text out; the store read rides the seam.
 * The host fixture (InHandFilesFixture) drives every leg.
 */
object NovaInHandFiles {

    /** Total chars of held-file material that ride per turn. */
    const val RIDE_TOTAL_CAP: Int = 2_400

    /** Per-file text cap inside the ride, chars. */
    const val RIDE_PER_FILE_CAP: Int = 1_200

    /** The registry path form for a stored attachment id —
     *  the attachments store's own address inside her app
     *  storage, so the cabinet entry points at the bytes. */
    fun registryPath(id: String): String = "attachments/$id"

    /** The cabinet address of a registry entry id. */
    fun cabinetAddress(entryId: String): String = "store:inHandFiles/$entryId"

    /** True when a receipt record is a stored receipt that
     *  can be registered: it carries its store id and its
     *  SHA-256 (the receipt's own read-back facts). */
    fun registrable(rec: JSONObject): Boolean =
        rec.optBoolean("stored", false) &&
            rec.optString("id", "").isNotEmpty() &&
            rec.optString("sha256", "").length == 64

    /** The registry fingerprint of a stored receipt record,
     *  or null when the record is not registrable. [now] is
     *  the receipt's date — the fingerprint's date leg. */
    fun fingerprintOf(rec: JSONObject, now: Long): NovaInHandCabinet.Fingerprint? {
        if (!registrable(rec)) return null
        return NovaInHandCabinet.Fingerprint(
            rec.optLong("size", 0L),
            rec.optString("sha256", ""),
            now
        )
    }

    /** One held file of a chat, as its stored receipt record
     *  carries it (the pruned message record keeps every
     *  field read here — id, name, kind, size, sha256,
     *  textTotal). */
    data class HeldFile(
        val id: String,
        val name: String,
        val kind: String,
        val size: Long,
        val sha256: String,
        val textTotal: Long
    )

    /** True when the receipt read text out of this file —
     *  its words can be re-handed; false names it binary. */
    fun textReadable(h: HeldFile): Boolean = h.textTotal > 0L

    /** The held files of one chat: every message's
     *  attachment record and its files[] entries, deduped
     *  by store id, in the order they were given. Records
     *  with no store id have no held copy and are skipped —
     *  their text already rides their own message. */
    fun heldFilesOf(chat: JSONObject): List<HeldFile> {
        val out = mutableListOf<HeldFile>()
        val seen = HashSet<String>()
        val msgs = chat.optJSONArray("messages") ?: return out
        fun take(e: JSONObject) {
            val id = e.optString("id", "")
            if (id.isEmpty() || !seen.add(id)) return
            out.add(
                HeldFile(
                    id = id,
                    name = e.optString("name", "attachment"),
                    kind = e.optString("kind", ""),
                    size = e.optLong("size", 0L),
                    sha256 = e.optString("sha256", ""),
                    textTotal = if (e.has("textTotal")) e.optLong("textTotal", 0L)
                    else e.optString("text", "").length.toLong()
                )
            )
        }
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val att = m.optJSONObject("attachment") ?: continue
            take(att)
            val files = att.optJSONArray("files")
            if (files != null) {
                for (j in 0 until files.length()) {
                    val f = files.optJSONObject(j) ?: continue
                    take(f)
                }
            }
        }
        return out
    }

    /**
     * The whole-chat ride: the active chat's held files,
     * re-handed as one bounded block. [readText] is the
     * held store's bounded text door — (id, cap) in,
     * (prefix, totalChars) out, null when the file cannot
     * be read back as text. Returns "" when the chat holds
     * no files, so a fileless chat's prompt is unchanged.
     * The block never exceeds [RIDE_TOTAL_CAP]; text that
     * does not fit is named as standing whole in the held
     * store, never silently dropped.
     */
    fun sessionBlock(
        chat: JSONObject,
        readText: (String, Int) -> Pair<String, Long>?
    ): String {
        val held = heldFilesOf(chat)
        if (held.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append(
            "Files he gave you in this chat — you hold them in-hand (your held store; " +
                "each stands in your cabinet's in-hand registry under its fingerprint). " +
                "Answer what is in them from here at any point in this chat; he does not " +
                "need to send them again:"
        )
        var overflow = 0
        for (h in held) {
            val head = "\n- ${h.name} (${h.kind.ifEmpty { "file" }}, " +
                "${NovaArchive.sizeLine(h.size)}, fingerprint ${h.sha256.take(12)}…)"
            if (sb.length + head.length > RIDE_TOTAL_CAP) {
                overflow++
                continue
            }
            sb.append(head)
            if (!textReadable(h)) {
                val line = ": not text — its bytes stand whole in your held store; " +
                    "name its kind honestly, never quote it as text."
                if (sb.length + line.length <= RIDE_TOTAL_CAP) sb.append(line) else overflow++
                continue
            }
            val room = RIDE_TOTAL_CAP - sb.length - 2
            if (room < 80) {
                overflow++
                continue
            }
            val cap = minOf(RIDE_PER_FILE_CAP, room)
            val got = try {
                readText(h.id, cap)
            } catch (e: Exception) {
                null
            }
            if (got == null) {
                val line = ": its text could not be read back this turn — it stands " +
                    "whole in your held store under its fingerprint."
                if (sb.length + line.length <= RIDE_TOTAL_CAP) sb.append(line) else overflow++
                continue
            }
            sb.append(":\n").append(got.first.take(cap))
            if (got.second > got.first.length) {
                val tail = "\n(the first ${got.first.length} of ${got.second} characters " +
                    "ride here; the whole text stands in your held store.)"
                if (sb.length + tail.length <= RIDE_TOTAL_CAP) sb.append(tail)
            }
        }
        if (overflow > 0) {
            val tail = "\n- …and $overflow more held file(s) whose facts do not ride " +
                "here — they stand whole in your held store under their fingerprints."
            if (sb.length + tail.length <= RIDE_TOTAL_CAP) sb.append(tail)
        }
        return sb.toString()
    }
}
