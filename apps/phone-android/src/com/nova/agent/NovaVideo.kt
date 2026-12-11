package com.nova.agent

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The video-read fetch leg (INV-362/490): YouTube timedtext +
 * oEmbed, the same legs the shipped NovaVideo door used. Wired
 * into NovaAutoRun.videoReader by the face. Honest by
 * construction: no captions on the video means an error answer
 * saying so — a transcript is never invented.
 */
object NovaVideo {

    private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Nova")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val declared = conn.contentLengthLong
            if (declared > MAX_RESPONSE_BYTES) throw java.io.IOException("response exceeds the 8 MB limit")
            val bytes = java.io.ByteArrayOutputStream(
                if (declared in 0..MAX_RESPONSE_BYTES.toLong()) declared.toInt() else 8192
            )
            stream?.use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    if (bytes.size() + n > MAX_RESPONSE_BYTES) {
                        throw java.io.IOException("response exceeds the 8 MB limit")
                    }
                    bytes.write(chunk, 0, n)
                }
            }
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            return bytes.toByteArray().toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    /** The reader contract: request {videoId, url} → {status:"done", title, transcript…} | {status:"error", answer}. */
    fun read(req: JSONObject): JSONObject {
        val id = req.optString("videoId", "")
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
            return JSONObject().put("status", "error")
                .put("answer", "That does not look like a video I can read — give me a YouTube link.")
        }
        // Reconstruct the canonical watch URL from the validated ID. The
        // request's URL field is untrusted and must not steer the oEmbed fetch.
        val canonicalWatchUrl = "https://www.youtube.com/watch?v=$id"
        // Title leg (oEmbed): a failure here is not fatal — the
        // transcript is the substance — but it is journalled.
        var title = ""
        var author = ""
        try {
            val oe = JSONObject(httpGet("https://www.youtube.com/oembed?url=${URLEncoder.encode(canonicalWatchUrl, "UTF-8")}&format=json"))
            title = oe.optString("title", "")
            author = oe.optString("author_name", "")
        } catch (e: Exception) {
            NovaJournal.write("automation", "video", "oEmbed title leg failed for $id: ${e.message}")
        }
        // Caption track list: prefer a manual English track, then
        // any English track, then the first track there is.
        val listXml = try {
            httpGet("https://www.youtube.com/api/timedtext?v=$id&type=list")
        } catch (e: Exception) {
            return JSONObject().put("status", "error")
                .put("answer", "I could not reach YouTube's caption service for that video (${e.message}). Nothing was read.")
        }
        val tracks = Regex("""<track[^>]*>""").findAll(listXml).map { it.value }.toList()
        if (tracks.isEmpty()) {
            return JSONObject().put("status", "error").put("title", title)
                .put("answer", "That video has no captions I can read${if (title.isNotEmpty()) " (\"$title\")" else ""} — without captions there is no transcript to read, and I will not invent one.")
        }
        fun attr(tag: String, name: String): String =
            Regex("""$name="([^"]*)"""").find(tag)?.groupValues?.get(1) ?: ""
        val chosen = tracks.firstOrNull { attr(it, "lang_code").startsWith("en") && attr(it, "kind") != "asr" }
            ?: tracks.firstOrNull { attr(it, "lang_code").startsWith("en") }
            ?: tracks.first()
        val lang = attr(chosen, "lang_code")
        val kind = attr(chosen, "kind")
        val name = attr(chosen, "name")
        val capUrl = StringBuilder("https://www.youtube.com/api/timedtext?v=$id&lang=${URLEncoder.encode(lang, "UTF-8")}&fmt=json3")
        if (kind.isNotEmpty()) capUrl.append("&kind=${URLEncoder.encode(kind, "UTF-8")}")
        if (name.isNotEmpty()) capUrl.append("&name=${URLEncoder.encode(name, "UTF-8")}")
        val capJson = try {
            httpGet(capUrl.toString())
        } catch (e: Exception) {
            return JSONObject().put("status", "error").put("title", title)
                .put("answer", "The caption track for that video would not load (${e.message}). Nothing was read.")
        }
        val transcript = StringBuilder()
        try {
            val events = JSONObject(capJson).optJSONArray("events")
            if (events != null) {
                for (i in 0 until events.length()) {
                    val ev = events.optJSONObject(i) ?: continue
                    val segs = ev.optJSONArray("segs") ?: continue
                    val line = StringBuilder()
                    for (j in 0 until segs.length()) {
                        line.append(segs.optJSONObject(j)?.optString("utf8", "") ?: "")
                    }
                    val t = line.toString().trim()
                    if (t.isNotEmpty()) {
                        if (transcript.isNotEmpty()) transcript.append('\n')
                        transcript.append(t)
                    }
                }
            }
        } catch (e: Exception) {
            return JSONObject().put("status", "error").put("title", title)
                .put("answer", "The captions for that video came back in a shape I could not read. Nothing was read.")
        }
        if (transcript.isEmpty()) {
            return JSONObject().put("status", "error").put("title", title)
                .put("answer", "That video's caption track is empty — there is no transcript to read, and I will not invent one.")
        }
        val full = transcript.toString()
        val capped = if (full.length > 20_000) full.substring(0, 20_000) + "\n[transcript truncated at 20,000 characters]" else full
        return JSONObject().put("status", "done")
            .put("title", title).put("author", author)
            .put("lang", lang).put("autoGenerated", kind == "asr")
            .put("transcript", capped)
            .put("chars", full.length)
    }
}
