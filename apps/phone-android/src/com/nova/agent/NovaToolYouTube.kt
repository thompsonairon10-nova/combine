package com.nova.agent

import org.json.JSONObject

/**
 * NovaToolYouTube — vc206 (Section C): the youtube tool over the YouTube door, on the shared kit's discipline (door first, writes gated under "youtube", one 401 re-verify). Video upload is NOT among its operations — YouTube's upload road is a resumable media transfer this tool does not carry, and the description says so by omission rather than promising it.
 */
object NovaToolYouTube {

    val READ_OPS: List<String> = listOf("my_channel", "my_videos", "search", "get_video", "list_comments", "list_subscriptions")
    val WRITE_OPS: List<String> = listOf("post_comment", "rate_video")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    fun capFor(op: String): String? = if (op in WRITE_OPS) "youtube" else null

    const val DESC = "Work the user's connected YouTube. operation is one of: my_channel, my_videos, search (query), get_video (id), list_comments (id = a video id), list_subscriptions. Writes (each governed by the YouTube switch in Settings > Permissions): post_comment (id = a video id + body), rate_video (id + kind: like, dislike or none). Refused plainly when YouTube is not connected."

    private fun strOa(d: String): JSONObject = NovaToolSchema.strOa(d)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    private fun props(oa: Boolean): JSONObject {
        val p = JSONObject()
        p.put("operation", if (oa) strOa("The operation.") else strG())
        p.put("query", if (oa) strOa("Search words, where the operation takes them.") else strG())
        p.put("id", if (oa) strOa("The target's id, where the operation takes one.") else strG())
        p.put("title", if (oa) strOa("A title / name / subject, where the operation takes one.") else strG())
        p.put("body", if (oa) strOa("The main text, where the operation takes one.") else strG())
        p.put("content", if (oa) strOa("File content / extra text, where the operation takes it.") else strG())
        p.put("kind", if (oa) strOa("The operation's kind selector, where it takes one.") else strG())
        p.put("state", if (oa) strOa("A state / second value, where the operation takes one.") else strG())
        return p
    }

    fun toolOaYouTube(): JSONObject = NovaToolSchema.oaTool("youtube", DESC, props(true), listOf("operation"))
    fun toolGYouTube(): JSONObject = NovaToolSchema.gTool("youtube", DESC, props(false), listOf("operation"))

    private fun execute(op: String, args: JSONObject, api: NovaConnectorToolKit.Api): String {
        val base = "https://www.googleapis.com/youtube/v3"
        fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
        return when (op) {
            "my_channel" -> {
                val (code, body) = api.call("GET", "$base/channels?part=snippet,statistics,contentDetails&mine=true", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "my_videos" -> {
                val (c1, b1) = api.call("GET", "$base/channels?part=contentDetails&mine=true", null, emptyMap())
                if (c1 !in 200..299) return NovaConnectorToolKit.httpFailure("YouTube", c1, b1)
                val uploads = try {
                    JSONObject(b1).optJSONArray("items")?.optJSONObject(0)?.optJSONObject("contentDetails")?.optJSONObject("relatedPlaylists")?.optString("uploads", "") ?: ""
                } catch (e: Exception) { "" }
                if (uploads.isEmpty()) return "YouTube named no uploads playlist for this channel."
                val (code, body) = api.call("GET", "$base/playlistItems?part=snippet,contentDetails&playlistId=${enc(uploads)}&maxResults=30", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "search" -> {
                val q = args.optString("query", "").trim()
                if (q.isEmpty()) return "YouTube search not made — a query is required."
                val (code, body) = api.call("GET", "$base/search?part=snippet&type=video&maxResults=20&q=${enc(q)}", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "get_video" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "YouTube read not made — a video id is required."
                val (code, body) = api.call("GET", "$base/videos?part=snippet,statistics&id=${enc(id)}", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "list_comments" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "YouTube read not made — a video id is required."
                val (code, body) = api.call("GET", "$base/commentThreads?part=snippet&videoId=${enc(id)}&maxResults=30", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "list_subscriptions" -> {
                val (code, body) = api.call("GET", "$base/subscriptions?part=snippet&mine=true&maxResults=30", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else NovaConnectorToolKit.cap(body)
            }
            "post_comment" -> {
                val id = args.optString("id", "").trim()
                val text = args.optString("body", "").trim()
                if (id.isEmpty() || text.isEmpty()) return "YouTube comment not made — a video id and the comment text (body) are required."
                val payload = JSONObject()
                    .put("snippet", JSONObject()
                        .put("videoId", id)
                        .put("topLevelComment", JSONObject().put("snippet", JSONObject().put("textOriginal", text))))
                    .toString()
                val (code, body) = api.call("POST", "$base/commentThreads?part=snippet", payload, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else "Comment posted on video $id."
            }
            "rate_video" -> {
                val id = args.optString("id", "").trim()
                val rating = args.optString("kind", "").trim().lowercase()
                if (id.isEmpty() || rating !in listOf("like", "dislike", "none")) return "YouTube rating not made — a video id and kind (like, dislike or none) are required."
                val (code, body) = api.call("POST", "$base/videos/rate?id=${enc(id)}&rating=$rating", "", emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("YouTube", code, body) else "Video $id rated $rating."
            }
            else -> "Unknown youtube operation."
        }
    }

    private val SPEC = NovaConnectorToolKit.ToolSpec(
        id = "youtube", name = "YouTube",
        readOps = READ_OPS, writeOps = WRITE_OPS,
        connected = { NovaSettingsYouTube.doorState() == "CONNECTED" },
        token = { NovaOAuthDoorEngine.liveRecord(NovaSettingsYouTube.SPEC)?.at },
        reverify = { NovaOAuthDoorEngine.verifyBlocking(NovaSettingsYouTube.SPEC).ok },
        execute = { op, args, api -> execute(op, args, api) }
    )

    fun runYouTubeTool(args: JSONObject): String = NovaConnectorToolKit.run(SPEC, args)
}
