package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/** Local chat relay preferences. Explicit notification searches remain available. */
internal object NovaChatAlerts {
    private const val KEY = "chatAlertTopics"
    private val request = Regex("""^(stop notifying me|notify me|only notify me|alert me) (about|for|from|when) (.{1,100})$""", RegexOption.IGNORE_CASE)

    fun command(input: String): String? {
        val t = input.trim().trimEnd('.', '!')
        val clear = t.lowercase() in setOf("stop all chat notifications", "stop all notifications", "stop notifying me", "turn off chat notifications")
        val list = t.equals("list chat notifications", true)
        val match = request.matchEntire(t)
        if (!clear && !list && match == null) return null
        return NovaStore.mutate {
            val settings = NovaStore.settings()
            val old = settings.optJSONObject(KEY) ?: JSONObject()
            if (list) return@mutate old.keys().asSequence().toList().joinToString(", ").ifBlank { "Chat alerts are off." }
            val verb = match?.groupValues?.get(1)?.lowercase()
            val rules = if (clear || verb == "only notify me") JSONObject() else JSONObject(old.toString())
            val term = match?.groupValues?.get(3)?.trim()?.lowercase().orEmpty()
            if (!clear && term.isBlank()) return@mutate "Name an app, sender or phrase."
            if (verb == "stop notifying me") rules.remove(term)
            else if (!clear) rules.put(term, System.currentTimeMillis())
            settings.put(KEY, rules)
            if (!NovaStore.saveNowVerified()) {
                settings.put(KEY, old)
                "I couldn't save that alert preference."
            } else if (rules.length() == 0) "Chat alerts are off."
            else "Chat alerts enabled for " + rules.keys().asSequence().toList().joinToString(", ")
        }
    }

    fun allowed(records: JSONArray): JSONArray {
        val result = JSONArray()
        val rules = NovaStore.settings().optJSONObject(KEY) ?: return result
        val filters = rules.keys().asSequence().filter { it.isNotBlank() }.map {
            Regex("""(?<![\p{L}\p{N}])""" + Regex.escape(it) + """(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE) to rules.optLong(it, Long.MAX_VALUE)
        }.toList()
        if (filters.isEmpty()) return result
        for (i in 0 until records.length()) {
            val rec = records.optJSONObject(i) ?: continue
            if (!NovaNotificationListener.isRelayPending(rec)) continue
            if (filters.any { (pattern, since) ->
                rec.optLong("capturedAt") >= since && listOf("app", "pkg", "title", "text").any {
                    pattern.containsMatchIn(rec.optString(it))
                }
            }) result.put(rec)
        }
        return result
    }
}

/** Graphify node-link graph in private storage. The vault owns the only note body. */
internal object NovaFoldGraph {
    @Synchronized fun save(dir: java.io.File, chat: String, key: String, note: java.io.File): Boolean {
        val file = java.io.File(dir, "chat-memory/graphify-out/graph.json")
        file.parentFile?.mkdirs()
        val graph = if (file.exists()) JSONObject(file.readText()) else JSONObject()
            .put("directed", true).put("multigraph", false).put("graph", JSONObject())
            .put("nodes", JSONArray()).put("links", JSONArray())
        val nodes = graph.getJSONArray("nodes")
        val links = graph.getJSONArray("links")
        val source = "chat-" + NovaSkills.sha256Hex(chat)
        val path = note.relativeTo(dir).path
        fun node(id: String, label: String, location: String) {
            if ((0 until nodes.length()).none { nodes.getJSONObject(it).getString("id") == id })
                nodes.put(JSONObject().put("id", id).put("label", label).put("file_type", "document").put("source_file", location))
        }
        node(source, "Conversation", "")
        node(key, "Conversation summary", path)
        if ((0 until links.length()).none { links.getJSONObject(it).getString("target") == key })
            links.put(JSONObject().put("source", source).put("target", key).put("relation", "summarized_by").put("confidence", "EXTRACTED"))
        val tmp = java.io.File(file.parentFile, "graph.json.tmp")
        val bytes = graph.toString().toByteArray()
        tmp.outputStream().use { it.write(bytes); it.fd.sync() }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return file.readBytes().contentEquals(bytes) && note.isFile
    }
}
