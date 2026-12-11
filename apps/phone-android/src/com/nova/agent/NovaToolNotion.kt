package com.nova.agent

import org.json.JSONObject

/**
 * NovaToolNotion — vc206 (Section C): the notion tool over the Notion door, on the shared kit's discipline (door first, writes gated under "notion"). Every call carries the Notion-Version header the API requires. The integration reaches only what he shared with it in Notion — an unshared page answers as not found, and that answer is reported as Notion's.
 */
object NovaToolNotion {

    val READ_OPS: List<String> = listOf("search", "get_page", "get_database", "query_database")
    val WRITE_OPS: List<String> = listOf("create_page", "append_blocks", "archive_page")
    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    fun capFor(op: String): String? = if (op in WRITE_OPS) "notion" else null

    const val DESC = "Work the user's connected Notion workspace — only the pages and databases he shared with the integration. operation is one of: search (query), get_page (id), get_database (id), query_database (id). Writes (each governed by the Notion switch in Settings > Permissions): create_page (kind = the parent page id, or state = a database id to create the page in; title + body as the page's first text), append_blocks (id = a page or block id + body, one block per line), archive_page (id). Refused plainly when Notion is not connected."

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

    fun toolOaNotion(): JSONObject = NovaToolSchema.oaTool("notion", DESC, props(true), listOf("operation"))
    fun toolGNotion(): JSONObject = NovaToolSchema.gTool("notion", DESC, props(false), listOf("operation"))

    private fun execute(op: String, args: JSONObject, api: NovaConnectorToolKit.Api): String {
        val base = NovaSettingsNotion.API_BASE
        fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
        val headers = NovaSettingsNotion.apiHeaders()
        fun textBlocks(text: String): org.json.JSONArray {
            val arr = org.json.JSONArray()
            for (line in text.lines()) {
                if (line.isBlank()) continue
                arr.put(JSONObject()
                    .put("object", "block")
                    .put("type", "paragraph")
                    .put("paragraph", JSONObject().put("rich_text", org.json.JSONArray().put(
                        JSONObject().put("type", "text").put("text", JSONObject().put("content", line.take(2000)))
                    ))))
            }
            return arr
        }
        return when (op) {
            "search" -> {
                val payload = JSONObject().put("query", args.optString("query", "")).put("page_size", 20).toString()
                val (code, body) = api.call("POST", "$base/search", payload, headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else NovaConnectorToolKit.cap(body)
            }
            "get_page" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "Notion read not made — a page id is required."
                val (code, body) = api.call("GET", "$base/pages/${enc(id)}", null, headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else NovaConnectorToolKit.cap(body)
            }
            "get_database" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "Notion read not made — a database id is required."
                val (code, body) = api.call("GET", "$base/databases/${enc(id)}", null, headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else NovaConnectorToolKit.cap(body)
            }
            "query_database" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "Notion query not made — a database id is required."
                val (code, body) = api.call("POST", "$base/databases/${enc(id)}/query", JSONObject().put("page_size", 30).toString(), headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else NovaConnectorToolKit.cap(body)
            }
            "create_page" -> {
                val title = args.optString("title", "").trim()
                if (title.isEmpty()) return "Notion create not made — a title is required."
                val parentPage = args.optString("kind", "").trim()
                val parentDb = args.optString("state", "").trim()
                val payload = JSONObject()
                when {
                    parentDb.isNotEmpty() -> {
                        payload.put("parent", JSONObject().put("database_id", parentDb))
                        payload.put("properties", JSONObject().put("title", org.json.JSONArray().put(
                            JSONObject().put("text", JSONObject().put("content", title))
                        )))
                    }
                    parentPage.isNotEmpty() -> {
                        payload.put("parent", JSONObject().put("page_id", parentPage))
                        payload.put("properties", JSONObject().put("title", org.json.JSONArray().put(
                            JSONObject().put("text", JSONObject().put("content", title))
                        )))
                    }
                    else -> return "Notion create not made — a parent is required: kind = a page id, or state = a database id."
                }
                val text = args.optString("body", "")
                if (text.isNotBlank()) payload.put("children", textBlocks(text))
                val (code, body) = api.call("POST", "$base/pages", payload.toString(), headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body)
                else {
                    val newId = try { JSONObject(body).optString("id", "") } catch (e: Exception) { "" }
                    "Page '$title' created${if (newId.isNotEmpty()) " ($newId)" else ""}."
                }
            }
            "append_blocks" -> {
                val id = args.optString("id", "").trim()
                val text = args.optString("body", "")
                if (id.isEmpty() || text.isBlank()) return "Notion append not made — a page/block id and the text (body) are required."
                val payload = JSONObject().put("children", textBlocks(text)).toString()
                val (code, body) = api.call("PATCH", "$base/blocks/${enc(id)}/children", payload, headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else "Appended to $id."
            }
            "archive_page" -> {
                val id = args.optString("id", "").trim()
                if (id.isEmpty()) return "Notion archive not made — a page id is required."
                val (code, body) = api.call("PATCH", "$base/pages/${enc(id)}", JSONObject().put("archived", true).toString(), headers)
                if (code !in 200..299) NovaConnectorToolKit.httpFailure("Notion", code, body) else "Page $id archived."
            }
            else -> "Unknown notion operation."
        }
    }

    private val SPEC = NovaConnectorToolKit.ToolSpec(
        id = "notion", name = "Notion",
        readOps = READ_OPS, writeOps = WRITE_OPS,
        connected = { NovaSettingsNotion.doorState() == "CONNECTED" },
        token = { NovaSettingsNotion.liveToken() },
        reverify = { NovaSettingsNotion.verifyBlocking().ok },
        execute = { op, args, api -> execute(op, args, api) }
    )

    fun runNotionTool(args: JSONObject): String = NovaConnectorToolKit.run(SPEC, args)
}
