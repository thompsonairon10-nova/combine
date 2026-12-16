package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Temporary file preview. This does not execute code or change the live file.
 * Functional execution uses the separately authorized Linux/workshop tools. */
object NovaSandbox {
    const val DESCRIPTION = "Preview standalone text in a temporary file. Supply content, optional format=json or text, and optional contains (array of required strings). Checks JSON parsing and required text. Does not execute code or modify live files. Use the authorized shell or workshop for functional tests."
    fun run(args: JSONObject, cache: File): String {
        val content = args.optString("content", "")
        if (content.toByteArray(Charsets.UTF_8).size > 1024 * 1024 || !args.has("content"))
            return "Preview failed — provide text under 1 MiB."
        val format = args.optString("format", "text")
        if (format !in setOf("text", "json")) return "Preview failed — format must be text or json."
        val dir = try { File.createTempFile("nova-preview-", ".dir", cache) } catch (_: Exception) {
            return "Preview failed — temporary storage is unavailable."
        }
        if (!dir.delete() || !dir.mkdir()) return "Preview failed — temporary workspace could not be created."
        val file = File(dir, "candidate")
        return try {
            file.writeText(content, Charsets.UTF_8)
            val actual = file.readText(Charsets.UTF_8)
            if (actual != content) return "Preview failed — read-back differs."
            if (format == "json") {
                val tokens = org.json.JSONTokener(actual)
                val value = tokens.nextValue()
                if (tokens.nextClean() != 0.toChar()) return "Preview failed — unexpected content after JSON."
                if (value !is JSONObject && value !is JSONArray) return "Preview failed — expected a JSON object or array."
            }
            val checks = args.optJSONArray("contains")
            if (checks != null) for (i in 0 until checks.length()) {
                val expected = checks.optString(i, "")
                if (expected.isEmpty() || !actual.contains(expected)) return "Preview failed — a required text check did not pass."
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(actual.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            "Temporary preview passed ($format, SHA-256 $hash). Live files unchanged. Code was not executed."
        } catch (_: Exception) {
            "Preview failed — the candidate could not be written or parsed."
        } finally {
            file.delete()
            dir.delete()
        }
    }
}
