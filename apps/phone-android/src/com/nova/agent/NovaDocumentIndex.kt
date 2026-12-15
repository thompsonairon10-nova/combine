package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Searchable compiled document records with original Markdown as fallback. */
object NovaDocumentIndex {
    @Volatile private var cached: JSONObject? = null

    private fun index(ctx: Context): JSONObject? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: try {
                JSONObject(ctx.assets.open("document-index.json").bufferedReader().use { it.readText() })
                    .also { cached = it }
            } catch (_: Exception) { null }
        }
    }

    private fun entry(ctx: Context, path: String): JSONObject? {
        val docs = index(ctx)?.optJSONArray("documents") ?: return null
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            if (doc.optString("path") == path) return doc
        }
        return null
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    /** Bundled skills use the compiled record when it matches the authored asset.
     * A changed or unindexed asset remains readable as Markdown. */
    fun readAsset(ctx: Context, assetPath: String): String? {
        if (assetPath == "document-index.json" || assetPath == "document-text.zip") return null
        val original = try { ctx.assets.open(assetPath).use { it.readBytes() } } catch (_: Exception) { return null }
        val doc = entry(ctx, "project/assets/$assetPath")
            ?: entry(ctx, "apps/phone-android/assets/$assetPath")
        val expected = doc?.let { NovaGeneratedDocumentCatalog.hashFor(it.optString("path")) ?: it.optString("sha256") }
        if (doc != null && doc.optBoolean("embedded") && expected == sha256(original))
            return NovaGeneratedDocumentCatalog.textFor(doc.optString("path")) ?: doc.optString("text")
        return original.toString(Charsets.UTF_8)
    }

    /** Read a compiled document or its packaged original Markdown. */
    fun read(ctx: Context, path: String): String? {
        if (path.startsWith("/") || path.split('/').contains("..")) return null
        val doc = entry(ctx, path)
        if (doc?.optBoolean("embedded") == true && doc.has("text")) return NovaGeneratedDocumentCatalog.textFor(doc.optString("path")) ?: doc.optString("text")
        return try {
            ZipInputStream(ctx.assets.open("document-text.zip")).use { zip ->
                var item = zip.nextEntry
                while (item != null) {
                    if (item.name == path) return zip.readBytes().toString(Charsets.UTF_8)
                    item = zip.nextEntry
                }
                null
            }
        } catch (_: Exception) { null }
    }

    fun search(ctx: Context, query: String): List<String> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        val docs = index(ctx)?.optJSONArray("documents") ?: return emptyList()
        val results = mutableListOf<String>()
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            val hay = doc.optString("path") + " " + doc.optJSONArray("headings").toString()
            if (words.all { hay.lowercase().contains(it) }) results.add(doc.optString("path"))
        }
        return results
    }
}
