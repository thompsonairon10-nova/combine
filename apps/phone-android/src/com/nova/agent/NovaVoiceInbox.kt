package com.nova.agent

import java.io.File
import org.json.JSONArray

/** Track delivered rows by ID. Compaction can renumber every surviving row. */
internal class NovaVoiceInbox(initial: JSONArray) {
    private val seen = HashSet<String>()
    init {
        for (i in 0 until initial.length()) initial.optJSONObject(i)?.let {
            if (it.optString("kind") == "nova") seen.add(it.optString("id"))
        }
    }

    data class Reply(val id: String, val text: String)
    fun latestOwner(rows: JSONArray): String {
        for (i in rows.length()-1 downTo 0) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optString("kind") == "user") return row.optString("id")
        }
        return ""
    }

    fun next(rows: JSONArray, owner: String): Reply? {
        if (owner.isBlank()) return null
        var eligible = false
        var first: Reply? = null
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id")
            if (row.optString("kind") == "user") {
                eligible = id == owner
                first = null
            }
            if (!eligible || id.isBlank() || id in seen || row.optString("kind") != "nova" ||
                row.optString("voiceOwnerId") != owner || row.has("liveApprovalId")) continue
            val text = row.optString("text").trim()
            if (text.isNotEmpty() && first == null) first = Reply(id, text)
        }
        return first
    }

    fun delivered(reply: Reply) { seen.add(reply.id) }
}

/** Keep the original private clip until both attempts finish. Never upload audio. */
internal object NovaClipRetry {
    fun transcribe(wav: File, active: () -> Boolean, read: (File) -> String?): String? {
        repeat(2) {
            if (!active() || Thread.currentThread().isInterrupted) return null
            val words = try { read(wav) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            } catch (_: Exception) { null }
            if (!active()) return null
            if (!words.isNullOrBlank()) return words
        }
        return null
    }
}

/** A new recording supersedes the previous recording, even in the same chat. */
internal class NovaDictationLease {
    class Ticket(val chat: String)
    @Volatile private var ticket: Ticket? = null
    fun begin(chat: String): Ticket = Ticket(chat).also { ticket = it }
    fun current() = ticket
    fun accepts(t: Ticket?, chat: String) =
        t != null && ticket === t && chat.isNotBlank() && t.chat == chat
    fun cancel() { ticket = null }
}
