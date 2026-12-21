package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/** The source of truth for an addressed turn is its original chat message. */
object NovaGroupReplies {
    val names = linkedMapOf("nova" to "nova", "powers" to "pc", "opencode" to "opencode",
        "codex" to "codex", "hermes" to "hermes", "antigravity" to "antigravity")
    private val mention = Regex("(?<![\\w@])@([A-Za-z][A-Za-z0-9_-]*)")
    fun recipients(text: String) = mention.findAll(text).mapNotNull { names[it.groupValues[1].lowercase()] }.distinct().toList()
    fun task(text: String) = mention.replace(text) {
        if (it.groupValues[1].lowercase() in names) "" else it.value
    }.trimStart { it.isWhitespace() || it == ':' || it == ',' }.trimEnd()
    fun rows(messages: JSONArray): List<JSONObject> = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
        .filter { it.optString("groupSpeakerId").isNotBlank() }
        .distinctBy { it.optString("groupReceipt").ifEmpty { it.optString("id") } }

    data class Record(val id: String, val role: String, val parent: String, val time: Long, val text: String, val complete: Boolean)
    data class Delivery(val chat: String, val key: String, val text: String)

    /** Correlate server messages by parent, never by the last visible chat. */
    fun deliveries(chats: JSONArray, session: String, records: List<Record>): List<Delivery> {
        if (session.isBlank()) return emptyList()
        val requests = mutableListOf<Pair<String,JSONObject>>()
        val delivered = mutableSetOf<String>()
        for (i in 0 until chats.length()) {
            val chat = chats.optJSONObject(i) ?: continue
            val messages = chat.optJSONArray("messages") ?: continue
            for (j in 0 until messages.length()) {
                val m = messages.optJSONObject(j) ?: continue
                if (m.optString("ocGroupSession") == session) requests.add(chat.optString("id") to m)
                if (m.has("groupReceipt")) delivered.add(m.optString("groupReceipt"))
            }
        }
        if (requests.isEmpty()) return emptyList()
        val owners = mutableMapOf<String,Pair<String,JSONObject>>()
        for ((chat,m) in requests) {
            val bound = m.optString("ocGroupParent")
            if (bound.isNotBlank()) owners[bound] = chat to m
        }
        val result = mutableListOf<Delivery>()
        var lastUser = ""
        for (r in records) {
            if (r.role=="user") {
                lastUser=r.id
                if (r.id in owners || r.time<=0L) continue
                val match = requests.filter { (_,m) ->
                    !m.has("ocGroupParent") && task(m.optString("text"))==r.text.trim() &&
                        r.time >= m.optLong("ts") - 2000L
                }.minByOrNull { it.second.optLong("ts") } ?: continue
                match.second.put("ocGroupParent",r.id)
                owners[r.id]=match
            } else if (r.role=="assistant" && r.complete && r.text.isNotBlank()) {
                val owner=owners[r.parent.ifBlank { lastUser }] ?: continue
                val key="oc/$session/${r.id}"
                if (delivered.add(key)) {
                    owner.second.put("ocGroupAnswered",true)
                    result.add(Delivery(owner.first,key,r.text))
                }
            }
        }
        return result
    }
}
