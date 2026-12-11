package com.nova.agent

import org.json.JSONObject

/**
 * NovaToolLinkedIn — vc206 (Section C): the linkedin tool over the LinkedIn door, on the shared kit's discipline (door first, writes gated under "linkedin", one 401 re-verify). LinkedIn's member API is narrow by LinkedIn's own rules: profile reads and feed posting are its roads; the description promises no more.
 */
object NovaToolLinkedIn {

    val READ_OPS: List<String> = listOf("me")
    val WRITE_OPS: List<String> = listOf("create_post", "delete_post")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    fun capFor(op: String): String? = if (op in WRITE_OPS) "linkedin" else null

    const val DESC = "Work the user's connected LinkedIn. operation is one of: me (his profile, as LinkedIn names it). Writes (each governed by the LinkedIn switch in Settings > Permissions): create_post (body = the post text, posted to his feed as him), delete_post (id = the post's URN, from create_post's answer). LinkedIn's member API offers no post listing — there is no read-posts operation, and none is promised. Refused plainly when LinkedIn is not connected."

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

    fun toolOaLinkedIn(): JSONObject = NovaToolSchema.oaTool("linkedin", DESC, props(true), listOf("operation"))
    fun toolGLinkedIn(): JSONObject = NovaToolSchema.gTool("linkedin", DESC, props(false), listOf("operation"))

    private fun execute(op: String, args: JSONObject, api: NovaConnectorToolKit.Api): String {
        fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
        val restHeaders = mapOf("LinkedIn-Version" to "202406", "X-Restli-Protocol-Version" to "2.0.0")
        return when (op) {
            "me" -> {
                val (code, body) = api.call("GET", "https://api.linkedin.com/v2/userinfo", null, emptyMap())
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("LinkedIn", code, body) else NovaConnectorToolKit.cap(body)
            }
            "create_post" -> {
                val text = args.optString("body", "").trim()
                if (text.isEmpty()) return "LinkedIn post not made — the text (body) is required."
                val (c1, b1) = api.call("GET", "https://api.linkedin.com/v2/userinfo", null, emptyMap())
                if (c1 !in 200..299) return NovaConnectorToolKit.httpFailure("LinkedIn", c1, b1)
                val sub = try { JSONObject(b1).optString("sub", "") } catch (e: Exception) { "" }
                if (sub.isEmpty()) return "LinkedIn could not name the account — the post did not land."
                val payload = JSONObject()
                    .put("author", "urn:li:person:$sub")
                    .put("commentary", text)
                    .put("visibility", "PUBLIC")
                    .put("distribution", JSONObject().put("feedDistribution", "MAIN_FEED").put("targetEntities", org.json.JSONArray()).put("thirdPartyDistributionChannels", org.json.JSONArray()))
                    .put("lifecycleState", "PUBLISHED")
                    .put("isReshareDisabledByAuthor", false)
                    .toString()
                val (code, body) = api.call("POST", "https://api.linkedin.com/rest/posts", payload, restHeaders)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("LinkedIn", code, body)
                else {
                    // LinkedIn answers 201 with an empty body and
                    // the post's URN in a response header this
                    // transport does not surface; a body "id" is
                    // used when present, and the line stays
                    // honest when it is not.
                    val loc = try { JSONObject(body).optString("id", "") } catch (e: Exception) { "" }
                    if (loc.isNotEmpty()) "Posted to LinkedIn (post $loc)." else "Posted to LinkedIn."
                }
            }
            "delete_post" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "LinkedIn delete not made — the post URN (id) is required."
                val (code, body) = api.call("DELETE", "https://api.linkedin.com/rest/posts/${enc(id)}", null, restHeaders)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("LinkedIn", code, body) else "Post $id deleted."
            }
            else -> "Unknown linkedin operation."
        }
    }

    private val SPEC = NovaConnectorToolKit.ToolSpec(
        id = "linkedin", name = "LinkedIn",
        readOps = READ_OPS, writeOps = WRITE_OPS,
        connected = { NovaSettingsLinkedIn.doorState() == "CONNECTED" },
        token = { NovaOAuthDoorEngine.liveRecord(NovaSettingsLinkedIn.SPEC)?.at },
        reverify = { NovaOAuthDoorEngine.verifyBlocking(NovaSettingsLinkedIn.SPEC).ok },
        execute = { op, args, api -> execute(op, args, api) }
    )

    fun runLinkedInTool(args: JSONObject): String = NovaConnectorToolKit.run(SPEC, args)
}
