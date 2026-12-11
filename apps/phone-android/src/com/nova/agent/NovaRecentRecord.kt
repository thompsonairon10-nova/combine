package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaRecentRecord — vc211 §C (owner order, 2026-11-30:
 * "she should remember everything — never forgetting
 * what she did or say").
 *
 * The records themselves already file at birth, by the
 * cabinet's structural law: every chat session stands as
 * a node in the cabinet's ONE index the moment it exists
 * (NovaCabinetHome.buildIndex enumerates the chats store
 * under its "chats" section), and her action journal is
 * the cabinet's JOURNEY section — a view over the live
 * NovaJournal rings, so a record is filed the moment it
 * is written, with no save step that could be forgotten.
 * What was missing was the READ: nothing handed those
 * records to a NEW chat, so a fresh chat opened blank
 * (the owner's defect report of 2026-11-27).
 *
 * This core is that read: a bounded digest of her recent
 * cross-session record — the last exchanges of her recent
 * chats (his words and hers, as the conversation record
 * carries them) and her recent deeds from the actions
 * ring — composed pure from the store's own arrays and
 * appended by NovaContext.assemblePrompt. The active
 * chat is excluded: its words already ride the
 * conversation itself.
 *
 * THE MEMORY LAW IS UNTOUCHED: this is a digest of HER
 * words and HER deeds — records, which auto-file under
 * the cabinet law. What she saves as personal memory of
 * the owner still waits for his word, exactly as before;
 * nothing here writes a memory.
 *
 * Bounds (named, and counted in the permanent budget's
 * re-derivation, RP-211-1): at most [MAX_SESSIONS]
 * sessions, at most [MAX_DEEDS] deeds, per-part caps
 * below, and the whole block never exceeds [DIGEST_CAP].
 * Overflow is named, never silently dropped.
 */
object NovaRecentRecord {

    /** Whole-digest cap, chars — the hard bound. */
    const val DIGEST_CAP: Int = 1_800

    /** Sessions named in the digest. */
    const val MAX_SESSIONS: Int = 3

    /** Deeds (actions-ring entries) named in the digest. */
    const val MAX_DEEDS: Int = 6

    /** His last words per session, chars. */
    const val ASK_CAP: Int = 120

    /** Her last words per session, chars. */
    const val ANSWER_CAP: Int = 220

    /** One deed line, chars. */
    const val DEED_CAP: Int = 110

    private fun stamp(ts: Long): String {
        if (ts <= 0L) return ""
        return SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(ts))
    }

    private fun oneLine(text: String, cap: Int): String {
        val flat = text.replace('\n', ' ').trim()
        return if (flat.length <= cap) flat else flat.take(cap - 1) + "…"
    }

    /** One past session's digest facts, or null when the
     *  chat carries no words worth handing over. */
    private data class SessionLine(
        val title: String, val lastTs: Long, val line: String
    )

    private fun sessionLine(chat: JSONObject): SessionLine? {
        val msgs = chat.optJSONArray("messages") ?: return null
        var lastTs = chat.optLong("ts", 0L)
        var lastAsk = ""
        var lastAnswer = ""
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val ts = m.optLong("ts", 0L)
            if (ts > lastTs) lastTs = ts
            when (m.optString("kind", "")) {
                "user" -> if (m.optString("text", "").isNotBlank()) lastAsk = m.optString("text", "")
                "nova" -> if (m.optString("text", "").isNotBlank()) lastAnswer = m.optString("text", "")
            }
        }
        if (lastAsk.isEmpty() && lastAnswer.isEmpty()) return null
        val title = chat.optString("title", "").ifEmpty { "A chat" }
        val sb = StringBuilder()
        sb.append("- ").append(title)
        val whenStamp = stamp(lastTs)
        if (whenStamp.isNotEmpty()) sb.append(" (").append(whenStamp).append(")")
        sb.append(":")
        if (lastAsk.isNotEmpty()) sb.append(" he said \u201C").append(oneLine(lastAsk, ASK_CAP)).append("\u201D")
        if (lastAnswer.isNotEmpty()) {
            if (lastAsk.isNotEmpty()) sb.append(" —")
            sb.append(" you said \u201C").append(oneLine(lastAnswer, ANSWER_CAP)).append("\u201D")
        }
        return SessionLine(title, lastTs, sb.toString())
    }

    /**
     * The digest: [chats] and [actions] are the store's own
     * arrays; [activeChatId] is the chat being assembled
     * for (excluded — its words ride the conversation).
     * Returns "" when no record stands, so a first-ever
     * chat's prompt carries no empty claim.
     */
    fun digest(chats: JSONArray?, actions: JSONArray?, activeChatId: String, now: Long): String {
        val sessions = mutableListOf<SessionLine>()
        if (chats != null) {
            for (i in 0 until chats.length()) {
                val c = chats.optJSONObject(i) ?: continue
                if (activeChatId.isNotEmpty() && c.optString("id", "") == activeChatId) continue
                val line = sessionLine(c) ?: continue
                sessions.add(line)
            }
        }
        sessions.sortByDescending { it.lastTs }
        val deeds = mutableListOf<String>()
        if (actions != null) {
            var i = actions.length() - 1
            while (i >= 0 && deeds.size < MAX_DEEDS) {
                val a = actions.optJSONObject(i)
                if (a != null) {
                    val text = a.optString("text", "")
                    if (text.isNotBlank()) {
                        val status = a.optString("status", "")
                        deeds.add("- " + oneLine(if (status.isEmpty()) text else "$text ($status)", DEED_CAP))
                    }
                }
                i--
            }
        }
        if (sessions.isEmpty() && deeds.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append(
            "Your recent record — what you did and said in your recent chats " +
                "(your cabinet's records; this chat is not included). A fresh chat " +
                "opens knowing these; answer \u201Cwhat did we do\u201D from them:"
        )
        var named = 0
        for (s in sessions) {
            if (named >= MAX_SESSIONS) break
            if (sb.length + s.line.length + 1 > DIGEST_CAP) break
            sb.append("\n").append(s.line)
            named++
        }
        if (deeds.isNotEmpty()) {
            val head = "\nWhat you did lately:"
            if (sb.length + head.length <= DIGEST_CAP) {
                sb.append(head)
                for (d in deeds) {
                    if (sb.length + d.length + 1 > DIGEST_CAP) break
                    sb.append("\n").append(d)
                }
            }
        }
        if (sessions.size > named) {
            val tail = "\n(…and ${sessions.size - named} earlier chat(s) stand whole in your cabinet.)"
            if (sb.length + tail.length <= DIGEST_CAP) sb.append(tail)
        }
        return sb.toString()
    }
}
