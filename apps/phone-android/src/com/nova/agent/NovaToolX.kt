package com.nova.agent

import org.json.JSONObject

/**
 * NovaToolX — vc206 (Section C): the x tool over the X door, on the shared kit's discipline (door first, writes gated under "x", one 401 re-verify). X's own plan limits answer as X's refusals, plainly.
 */
object NovaToolX {

    val READ_OPS: List<String> = listOf("me", "timeline", "my_tweets", "search", "get_tweet")
    val WRITE_OPS: List<String> = listOf("post", "reply", "delete_tweet", "like", "unlike", "follow")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    fun capFor(op: String): String? = if (op in WRITE_OPS) "x" else null

    const val DESC = "Work the user's connected X account. operation is one of: me, timeline (his home timeline), my_tweets, search (query), get_tweet (id). Writes (each governed by the X switch in Settings > Permissions): post (body), reply (id + body), delete_tweet (id), like (id), unlike (id), follow (kind = a username). Refused plainly when X is not connected."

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

    fun toolOaX(): JSONObject = NovaToolSchema.oaTool("x", DESC, props(true), listOf("operation"))
    fun toolGX(): JSONObject = NovaToolSchema.gTool("x", DESC, props(false), listOf("operation"))

    private fun execute(op: String, args: JSONObject, api: NovaConnectorToolKit.Api): String {
        val base = "https://api.twitter.com/2"
        fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
        fun myId(): String {
            val (code, body) = api.call("GET", "$base/users/me", null, emptyMap())
            if (code !in 200..299) return ""
            return try { JSONObject(body).optJSONObject("data")?.optString("id", "") ?: "" } catch (e: Exception) { "" }
        }
        return when (op) {
            "me" -> {
                val (code, body) = api.call("GET", "$base/users/me?user.fields=public_metrics,description", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else NovaConnectorToolKit.cap(body)
            }
            "timeline", "my_tweets" -> {
                val me = myId()
                if (me.isEmpty()) return "X could not name the account — the read did not land."
                val path = if (op == "timeline") "timelines/reverse_chronological" else "tweets"
                val (code, body) = api.call("GET", "$base/users/$me/$path?max_results=30&tweet.fields=created_at,public_metrics", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else NovaConnectorToolKit.cap(body)
            }
            "search" -> {
                val q = args.optString("query", "").trim()
                if (q.isEmpty()) return "X search not made — a query is required."
                val (code, body) = api.call("GET", "$base/tweets/search/recent?max_results=30&tweet.fields=created_at,public_metrics&query=${enc(q)}", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else NovaConnectorToolKit.cap(body)
            }
            "get_tweet" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "X read not made — a tweet id is required."
                val (code, body) = api.call("GET", "$base/tweets/${enc(id)}?tweet.fields=created_at,public_metrics,author_id", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else NovaConnectorToolKit.cap(body)
            }
            "post", "reply" -> {
                val text = args.optString("body", "").trim()
                if (text.isEmpty()) return "X post not made — the text (body) is required."
                val payload = JSONObject().put("text", text)
                if (op == "reply") {
                    val id = args.optString("id", "").trim()
                    if (id.isEmpty()) return "X reply not made — the tweet id being answered is required."
                    payload.put("reply", JSONObject().put("in_reply_to_tweet_id", id))
                }
                val (code, body) = api.call("POST", "$base/tweets", payload.toString(), emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body)
                else {
                    val newId = try { JSONObject(body).optJSONObject("data")?.optString("id", "") ?: "" } catch (e: Exception) { "" }
                    if (op == "reply") "Replied (tweet $newId)." else "Posted (tweet $newId)."
                }
            }
            "delete_tweet" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "X delete not made — a tweet id is required."
                val (code, body) = api.call("DELETE", "$base/tweets/${enc(id)}", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else "Tweet $id deleted."
            }
            "like", "unlike" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "X $op not made — a tweet id is required."
                val me = myId()
                if (me.isEmpty()) return "X could not name the account — the $op did not land."
                val (code, body) = if (op == "like") {
                    api.call("POST", "$base/users/$me/likes", JSONObject().put("tweet_id", id).toString(), emptyMap())
                } else {
                    api.call("DELETE", "$base/users/$me/likes/${enc(id)}", null, emptyMap())
                }
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else "Tweet $id ${if (op == "like") "liked" else "unliked"}."
            }
            "follow" -> {
                val uname = args.optString("kind", "").trim().removePrefix("@")
                if (uname.isEmpty()) return "X follow not made — a username (kind) is required."
                val me = myId()
                if (me.isEmpty()) return "X could not name the account — the follow did not land."
                val (c1, b1) = api.call("GET", "$base/users/by/username/${enc(uname)}", null, emptyMap())
                if (c1 !in 200..299) return NovaConnectorToolKit.httpFailure("X", c1, b1)
                val target = try { JSONObject(b1).optJSONObject("data")?.optString("id", "") ?: "" } catch (e: Exception) { "" }
                if (target.isEmpty()) return "X named no account for @$uname."
                val (code, body) = api.call("POST", "$base/users/$me/following", JSONObject().put("target_user_id", target).toString(), emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("X", code, body) else "Following @$uname."
            }
            else -> "Unknown x operation."
        }
    }

    private val SPEC = NovaConnectorToolKit.ToolSpec(
        id = "x", name = "X",
        readOps = READ_OPS, writeOps = WRITE_OPS,
        connected = { NovaSettingsX.doorState() == "CONNECTED" },
        token = { NovaOAuthDoorEngine.liveRecord(NovaSettingsX.SPEC)?.at },
        reverify = { NovaOAuthDoorEngine.verifyBlocking(NovaSettingsX.SPEC).ok },
        execute = { op, args, api -> execute(op, args, api) }
    )

    fun runXTool(args: JSONObject): String = NovaConnectorToolKit.run(SPEC, args)
}
