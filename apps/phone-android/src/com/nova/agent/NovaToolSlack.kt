package com.nova.agent

import org.json.JSONObject

/**
 * NovaToolSlack — vc206 (Section C): the slack tool over the Slack door, on the shared kit's discipline (door first, writes gated under "slack"). Slack answers HTTP 200 with ok:false for its own refusals (a missing scope, a channel it cannot see) — the body's ok is judged on every call, and a refusal is reported as Slack's, never as success.
 */
object NovaToolSlack {

    val READ_OPS: List<String> = listOf("channels_list", "history", "search", "users_list")
    val WRITE_OPS: List<String> = listOf("post_message", "reply", "react")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    fun capFor(op: String): String? = if (op in WRITE_OPS) "slack" else null

    const val DESC = "Work the user's connected Slack workspace. operation is one of: channels_list, history (id = a channel id), search (query), users_list. Writes (each governed by the Slack switch in Settings > Permissions): post_message (id = a channel id + body), reply (id = a channel id + kind = the thread's ts + body), react (id = a channel id + content = the message's ts + kind = an emoji name without colons). What the token's scopes allow is what lands; a scope refusal is Slack's answer, reported plainly. Refused plainly when Slack is not connected."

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

    fun toolOaSlack(): JSONObject = NovaToolSchema.oaTool("slack", DESC, props(true), listOf("operation"))
    fun toolGSlack(): JSONObject = NovaToolSchema.gTool("slack", DESC, props(false), listOf("operation"))

    private fun execute(op: String, args: JSONObject, api: NovaConnectorToolKit.Api): String {
        val base = "https://slack.com/api"
        fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
        fun judge(code: Int, body: String, okLine: (JSONObject) -> String): String {
            if (code !in 200..299) return NovaConnectorToolKit.httpFailure("Slack", code, body)
            val root = try { JSONObject(body) } catch (e: Exception) { return "Slack answered, but the response could not be read." }
            if (!root.optBoolean("ok", false)) {
                val err = root.optString("error", "").trim()
                return if (err.isNotEmpty()) "Slack refused: $err" else "Slack refused the call."
            }
            return okLine(root)
        }
        return when (op) {
            "channels_list" -> {
                val (code, body) = api.call("GET", "$base/conversations.list?types=public_channel,private_channel&limit=100", null, emptyMap())
                judge(code, body) { NovaConnectorToolKit.cap(it.toString()) }
            }
            "history" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "Slack read not made — a channel id is required."
                val (code, body) = api.call("GET", "$base/conversations.history?channel=${enc(id)}&limit=30", null, emptyMap())
                judge(code, body) { NovaConnectorToolKit.cap(it.toString()) }
            }
            "search" -> {
                val q = args.optString("query", "").trim()
                if (q.isEmpty()) return "Slack search not made — a query is required."
                val (code, body) = api.call("GET", "$base/search.messages?query=${enc(q)}&count=20", null, emptyMap())
                judge(code, body) { NovaConnectorToolKit.cap(it.toString()) }
            }
            "users_list" -> {
                val (code, body) = api.call("GET", "$base/users.list?limit=100", null, emptyMap())
                judge(code, body) { NovaConnectorToolKit.cap(it.toString()) }
            }
            "post_message", "reply" -> {
                val id = args.optString("id", "").trim()
                val text = args.optString("body", "").trim()
                if (id.isEmpty() || text.isEmpty()) return "Slack post not made — a channel id and the text (body) are required."
                val payload = JSONObject().put("channel", id).put("text", text)
                if (op == "reply") {
                    val ts = args.optString("kind", "").trim()
                    if (ts.isEmpty()) return "Slack reply not made — the thread's ts (kind) is required."
                    payload.put("thread_ts", ts)
                }
                val (code, body) = api.call("POST", "$base/chat.postMessage", payload.toString(), emptyMap())
                judge(code, body) { "Posted to channel $id (ts ${it.optString("ts", "")})." }
            }
            "react" -> {
                val id = args.optString("id", "").trim()
                val ts = args.optString("content", "").trim()
                val emoji = args.optString("kind", "").trim().trim(':')
                if (id.isEmpty() || ts.isEmpty() || emoji.isEmpty()) return "Slack reaction not made — a channel id, the message ts (content) and an emoji name (kind) are required."
                val payload = JSONObject().put("channel", id).put("timestamp", ts).put("name", emoji)
                val (code, body) = api.call("POST", "$base/reactions.add", payload.toString(), emptyMap())
                judge(code, body) { "Reacted :$emoji: on the message." }
            }
            else -> "Unknown slack operation."
        }
    }

    private val SPEC = NovaConnectorToolKit.ToolSpec(
        id = "slack", name = "Slack",
        readOps = READ_OPS, writeOps = WRITE_OPS,
        connected = { NovaSettingsSlack.doorState() == "CONNECTED" },
        token = { NovaSettingsSlack.liveToken() },
        reverify = { NovaSettingsSlack.verifyBlocking().ok },
        execute = { op, args, api -> execute(op, args, api) }
    )

    fun runSlackTool(args: JSONObject): String = NovaConnectorToolKit.run(SPEC, args)
}
