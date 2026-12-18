package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.ArrayDeque

/** Per-account append-only record of activity observed inside Nova. */
object NovaActivityLedger {
    private fun file(): File? = NovaPackets.loadedStoreDir()?.let { File(it, "activity.jsonl") }

    @Synchronized fun record(kind: String, detail: JSONObject) {
        try {
            val target = file() ?: return
            val event = JSONObject().put("ts", System.currentTimeMillis()).put("kind", kind).put("detail", detail)
            target.appendText(event.toString() + "\n", Charsets.UTF_8)
        } catch (_: Exception) { }
    }

    fun recordTool(name: String, argsJson: String, outcome: String) {
        val args = try { JSONObject(argsJson) } catch (_: Exception) { JSONObject() }
        val safe = JSONObject()
        for (key in listOf("action", "operation", "op", "query", "url", "repo", "repository", "path", "file", "message_id", "draft_id")) {
            if (args.has(key)) safe.put(key, args.optString(key).take(300))
        }
        val redacted = outcome.take(500)
            .replace(Regex("(?i)(password|api[_ -]?key|secret|token)\\s*[:=]\\s*[^\\s,;]+"), "$1=[redacted]")
        val category = when (name) {
            "nova_tabs", "browser_job", "web_fetch", "web_search" -> "tab"
            "contacts", "messenger", "sms", "email_list", "email_read", "email_search", "email_send", "email_reply" -> "person"
            "apps", "phone_hands", "self_view", "shell" -> "app"
            else -> "tool"
        }
        record(category, JSONObject().put("name", name).put("args", safe)
            .put("outcome", redacted))
    }

    @Synchronized fun recent(limit: Int = 80): JSONArray {
        val lines = try { file()?.useLines { sequence ->
            val tail = ArrayDeque<String>()
            for (line in sequence) {
                if (tail.size == limit) tail.removeFirst()
                tail.addLast(line)
            }
            tail.toList()
        } ?: emptyList() }
            catch (_: Exception) { emptyList<String>() }
        val out = JSONArray()
        for (line in lines) try { out.put(JSONObject(line)) } catch (_: Exception) { }
        return out
    }
}
