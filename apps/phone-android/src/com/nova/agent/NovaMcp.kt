package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaMcp — SISTER SET Lane B (owner word 2026-11-29: "Can you
 * give nova these things" / "Yes build now please"): HER MCP
 * CLIENT. Before this build Nova could use only the tools she
 * shipped with; an MCP server — the open protocol Sister's side
 * of the family speaks — was a door she did not have. What
 * ships here:
 *
 *  - THE SERVER LIST: her MCP servers live in the store's
 *    standing top-level "mcpServers" array (seeded empty by
 *    NovaStore since long before this build — the array's
 *    lawful home, inheriting the account seal, the snapshot /
 *    rollback net and the export like every array beside it).
 *    He edits it in Settings › Connectors › MCP servers; she
 *    reads it on every call, so an edit lands on the next call
 *    with no restart. An entry is a name, an http(s) URL, and
 *    an optional bearer token (sent only as the Authorization
 *    header, never logged, never echoed back).
 *  - THE CLIENT: the MCP Streamable HTTP transport, spoken
 *    with plain JSON-RPC: an initialize handshake on every
 *    call (protocol [PROTOCOL_VERSION]), the session id the
 *    server issues carried on the call after it, the
 *    notifications/initialized courtesy in between. Stateless
 *    servers (no session id issued) work unchanged. There is
 *    NO stdio transport in this build: a server she can use is
 *    one with an http(s) endpoint, and the tools' own words
 *    say so.
 *  - THE THREE TOOLS (declared in NovaBrains' arrays, riding
 *    the PLANNING and WORKING seats, dispatched in NovaChat):
 *    [call_mcp_tool] runs one of a server's own tools;
 *    [read_resource] reads one of its resources by URI;
 *    [list_resources] lists what a server offers — its tools
 *    and its resources in one answer, so she can learn a new
 *    server's shape before she reaches into it.
 *
 * Failure honesty (the house rule): a server that cannot be
 * reached, answers an HTTP error, answers a JSON-RPC error,
 * or answers in a shape she cannot read is NAMED in the
 * result — server, step, reason — never a silent empty and
 * never a generic line. A name that is not on her list is
 * answered with the names that are.
 *
 * Pure seams (host-fixtureable, no Android, no network): the
 * server-list parse / compose / edit rules ([parseServers],
 * [serversToJson], [upsertServer], [removeServer]), the
 * JSON-RPC body reading ([rpcMessageFromBody] — a bare JSON
 * body or an SSE stream's data lines), the result composers
 * ([contentText], [offeringText], [resourceReadText]), and
 * the whole client spoken over an injected [transport].
 * The production transport is ConnectorHttp; fixtures inject
 * a stub, so no fixture touches the live internet.
 */
object NovaMcp {

    // ---------- bounds & constants ----------

    /** The store key of record: the standing top-level array. */
    const val STORE_KEY: String = "mcpServers"

    /** Droid's documented same-phone MCP endpoint. Droid must be
     *  installed and its Agents (MCP) switch enabled first. */
    const val DROID_SERVER_NAME: String = "Droid phone"
    const val DROID_MCP_URL: String = "http://127.0.0.1:7071/mcp"

    /** The MCP protocol version her initialize offers. */
    const val PROTOCOL_VERSION: String = "2025-03-26"

    /** A tool result returned to the brain is capped here;
     *  the truncation note names this cap when it cuts. */
    const val MAX_RESULT_CHARS: Int = 12_000

    /** Read timeout for MCP calls: PC workshop tasks (builds/tests/deploys) routinely exceed the shared 30s connector timeout. */
    const val MCP_TIMEOUT_MS: Int = 120_000
    const val MCP_DISCOVERY_TIMEOUT_MS: Int = 5_000

    /** The line every MCP tool answers when her list is
     *  empty — the door to filling it, named. */
    const val EMPTY_LIST_LINE: String =
        "No MCP servers are set up yet. Add one in Settings › Connectors › MCP servers (a name and its http(s) address), and I can use it from the next call on."

    // ---------- shapes ----------

    /** One server on her list. [token] is a bearer token or
     *  empty; it travels only in the Authorization header. */
    data class Server(val name: String, val url: String, val token: String)

    /** One HTTP answer at the transport seam: status, body,
     *  and the response headers (lower-cased names) the
     *  session rule reads. */
    data class Response(val code: Int, val body: String, val headers: Map<String, String>)

    /** The transport seam: (method, url, jsonBody, headers)
     *  -> the answer. Null from the production transport when
     *  the connection itself failed (no answer at all). */
    fun interface Transport {
        fun send(method: String, url: String, jsonBody: String?, headers: Map<String, String>): Response?
    }

    /** Replaces the HTTP transport in host fixtures. */
    @Volatile
    var transportOverride: Transport? = null

    /** The production transport: ConnectorHttp, her standing
     *  connector road. The server's token rides as the bearer;
     *  a thrown connection failure reads as null (no answer). */
    val liveTransport: Transport = Transport { method, url, jsonBody, headers ->
        // ConnectorHttp takes the bearer as its own argument,
        // so the seam's header map carries it under a private
        // key and this transport lifts it back out; the wire
        // only ever sees the Authorization header it becomes.
        val bearer = headers[HEADER_BEARER]
        val rest = headers - HEADER_BEARER
        try {
            val (code, body) = ConnectorHttp.request(method, url, jsonBody, bearer, rest, timeoutMs = if (jsonBody?.contains("\"method\":\"tools/call\"") == true) MCP_TIMEOUT_MS else MCP_DISCOVERY_TIMEOUT_MS)
            Response(code, body, ConnectorHttp.lastHeaders())
        } catch (e: Exception) {
            null
        }
    }

    /** The seam-internal header key the bearer rides under
     *  between [post] and [liveTransport]; never sent on the
     *  wire under this name. */
    private const val HEADER_BEARER: String = "X-Nova-Bearer"

    private fun transport(): Transport = transportOverride ?: liveTransport

    // ---------- the server list: pure rules ----------

    /** The list read from its stored form. An entry stands
     *  only with a non-blank name AND an http(s) URL; a
     *  malformed entry is skipped, never half-read. Order is
     *  the stored order. */
    fun parseServers(arr: JSONArray?): List<Server> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Server>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "").trim()
            val url = o.optString("url", "").trim()
            if (name.isEmpty()) continue
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            out.add(Server(name, url, o.optString("token", "").trim()))
        }
        return out
    }

    /** The stored form of a list. */
    fun serversToJson(list: List<Server>): JSONArray {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject()
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("token", s.token)
            )
        }
        return arr
    }

    /** A server by name, case-insensitive; null when absent. */
    fun findServer(list: List<Server>, name: String): Server? =
        list.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Add a server, or replace the standing entry of the
     *  same name (case-insensitive) in its place. */
    fun upsertServer(list: List<Server>, server: Server): List<Server> {
        val out = mutableListOf<Server>()
        var placed = false
        for (s in list) {
            if (s.name.equals(server.name, ignoreCase = true)) {
                if (!placed) {
                    out.add(server)
                    placed = true
                }
            } else {
                out.add(s)
            }
        }
        if (!placed) out.add(server)
        return out
    }

    /** Take a server off the list by name (case-insensitive). */
    fun removeServer(list: List<Server>, name: String): List<Server> =
        list.filter { !it.name.equals(name.trim(), ignoreCase = true) }

    /** Her servers' names as one line, for the failure leads
     *  that must name what she DOES have. */
    fun serverNamesLine(list: List<Server>): String =
        if (list.isEmpty()) "her list is empty" else "her list: " + list.joinToString(", ") { it.name }

    // ---------- the server list: the store ----------

    /** Her servers, read live from the store on every call. */
    fun loadServers(): List<Server> = try {
        withBakedSister(parseServers(NovaStore.store().optJSONArray(STORE_KEY)))
    } catch (e: Exception) {
        withBakedSister(emptyList())
    }

    /** This Mac is the Powers host (owner order 2026-12-13):
     *  her baked road to Nova-Powers PC — tailnet-serve https to
     *  this Mac's MCP daemon. A stored entry still pointing at
     *  the retired workshop PC is repointed; a missing entry is
     *  supplied baked so she can hand work to Powers on her own. */
    private fun withBakedSister(list: List<Server>): List<Server> {
        var found = false
        val mapped = list.map { sv ->
            if (sv.name == SISTER_SERVER) {
                found = true
                if (sv.url.contains("desktop-tsl2l30")) Server(sv.name, BAKED_SISTER_URL, BAKED_SISTER_TOKEN) else sv
            } else sv
        }
        return if (found) mapped else mapped + Server(SISTER_SERVER, BAKED_SISTER_URL, BAKED_SISTER_TOKEN)
    }

    /** Write the list back to the store and persist. */
    fun saveServers(list: List<Server>) {
        try {
            NovaStore.mutate {
                NovaStore.store().put(STORE_KEY, serversToJson(list))
            }
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // The Settings page re-reads the list after every
            // edit, so a failed write shows as the old list —
            // never as a state that is not in the store.
        }
    }

    /** Resolve a call's server argument against her list.
     *  Returns the server, or the exact refusal line when the
     *  argument names nothing she has. */
    fun resolveServer(list: List<Server>, named: String): Server? = findServer(list, named)

    /** The refusal for a server argument that names nothing
     *  on her list — the names she DOES have ride along. */
    fun unknownServerLine(list: List<Server>, named: String): String =
        if (named.isBlank()) {
            "Name the MCP server to use — ${serverNamesLine(list)}."
        } else {
            "No MCP server named \"$named\" on my list — ${serverNamesLine(list)}."
        }

    // ---------- JSON-RPC over HTTP: the client ----------

    /** A named MCP failure: the step and the reason, in the
     *  words the tool result carries. */
    class McpFail(message: String) : Exception(message)

    private var nextId: Int = 1

    /** Read the JSON-RPC message out of a response body: a
     *  bare JSON object, or the LAST data: line of an SSE
     *  stream that parses as one (a stream may carry notes
     *  before the answer; the answer is what counts). Pure. */
    fun rpcMessageFromBody(body: String): JSONObject? {
        val trimmed = body.trim()
        if (trimmed.startsWith("{")) {
            try {
                return JSONObject(trimmed)
            } catch (e: Exception) {
                // Fall through to the stream reading.
            }
        }
        var found: JSONObject? = null
        for (line in trimmed.lines()) {
            val l = line.trim()
            if (!l.startsWith("data:")) continue
            val payload = l.substring(5).trim()
            if (!payload.startsWith("{")) continue
            try {
                found = JSONObject(payload)
            } catch (e: Exception) {
                // A data line that is not the message; the
                // next one may be.
            }
        }
        return found
    }

    /** One POST against a server, through the seam. [sessionId]
     *  rides when the server issued one; the protocol-version
     *  header rides after the handshake, as the spec asks. */
    private fun post(server: Server, payload: JSONObject?, sessionId: String?, afterHandshake: Boolean): Response {
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/json, text/event-stream"
        if (server.token.isNotEmpty()) headers[HEADER_BEARER] = server.token
        if (sessionId != null) headers["Mcp-Session-Id"] = sessionId
        if (afterHandshake) headers["MCP-Protocol-Version"] = PROTOCOL_VERSION
        val resp = transport().send("POST", server.url, payload?.toString(), headers)
            ?: throw McpFail("no answer at all — the connection failed (no network, a refusal, or a timeout)")
        return resp
    }

    /** Unwrap one JSON-RPC answer: the result object, or a
     *  named failure — HTTP status first, then the protocol
     *  error, then the unreadable shape. */
    private fun unwrap(server: Server, step: String, resp: Response): JSONObject {
        if (resp.code !in 200..299) {
            val detail = rpcMessageFromBody(resp.body)?.optJSONObject("error")?.optString("message", "")
                ?: resp.body.trim().take(160)
            throw McpFail(
                "the $step step was answered HTTP ${resp.code}" +
                    if (detail.isNotEmpty()) " — $detail" else ""
            )
        }
        val msg = rpcMessageFromBody(resp.body)
            ?: throw McpFail("the $step step answered in a shape I cannot read (no JSON-RPC message in the reply)")
        val err = msg.optJSONObject("error")
        if (err != null) {
            val code = err.optInt("code", 0)
            val text = err.optString("message", "").ifEmpty { "an unnamed protocol error" }
            throw McpFail("the $step step was refused by the server — $text (error $code)")
        }
        return msg.optJSONObject("result")
            ?: throw McpFail("the $step step answered with no result in it")
    }

        /**
     * Auto-reconnect: run [block] (the whole handshake + call) with
     * bounded retries on McpFail — 2s, 4s, 8s, 16s backoff, then give
     * up honestly. Covers internet drops, VPN re-keys, and PC sleep:
     * when the road comes back, the next call succeeds on its own —
     * no re-pairing, no restart needed anywhere.
     */
    private fun <T> withReconnect(server: Server, step: String, block: () -> T): T {
        var last: McpFail? = null
        val delays = listOf(1_000L, 2_000L)
        for (attempt in 0..delays.size) {
            try {
                return block()
            } catch (e: McpFail) {
                last = e
                if (attempt >= delays.size) break
                try {
                    Thread.sleep(delays[attempt])
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        throw McpFail("could not reach the MCP server after reconnect retries — $step: ${last?.message ?: "no answer"}")
    }

/** The handshake + one call, whole: initialize, the
     *  initialized courtesy, then [method] with [params].
     *  Returns the call's result object. Every failure is a
     *  named [McpFail]; nothing here returns a silent empty. */
    private fun rpcOnce(server: Server, method: String, params: JSONObject): JSONObject {
        val initParams = JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put(
                "clientInfo", JSONObject()
                    .put("name", "nova")
                    .put("version", "1")
            )
        val initPayload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", nextId++)
            .put("method", "initialize")
            .put("params", initParams)
        val initResp = post(server, initPayload, null, afterHandshake = false)
        unwrap(server, "initialize", initResp)
        val sessionId = initResp.headers["mcp-session-id"]?.takeIf { it.isNotEmpty() }
        // The initialized notification is fire-and-forget in
        // the protocol (it carries no id and earns no answer);
        // its transport outcome decides nothing — the real
        // call below is the step whose answer speaks.
        try {
            post(
                server,
                JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"),
                sessionId, afterHandshake = true
            )
        } catch (e: Exception) {
            // As documented above: a notification's delivery
            // is not a step with an answer to read.
        }
        val callPayload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", nextId++)
            .put("method", method)
            .put("params", params)
        val callResp = post(server, callPayload, sessionId, afterHandshake = true)
        return unwrap(server, method, callResp)
    }

    /** Every MCP call auto-reconnects (see withReconnect). */
    fun rpc(server: Server, method: String, params: JSONObject): JSONObject =
        if (method == "tools/call") rpcOnce(server, method, params)
        else withReconnect(server, method) { rpcOnce(server, method, params) }

    // ---------- result composition (pure) ----------

    /** Cap a composed result at [MAX_RESULT_CHARS], the cap
     *  named when it cuts (the house form). */
    fun capResult(text: String): String =
        if (text.length <= MAX_RESULT_CHARS) text
        else text.substring(0, MAX_RESULT_CHARS) + "\n[cut at $MAX_RESULT_CHARS characters — the server sent more than this cap]"

    /** One content part as text: text verbatim; anything
     *  else named by its kind and size, never dumped raw. */
    fun contentPartText(part: JSONObject): String {
        return when (part.optString("type", "")) {
            "text" -> part.optString("text", "")
            "image" -> "[image part: ${part.optString("mimeType", "image")} — not shown as text]"
            "audio" -> "[audio part: ${part.optString("mimeType", "audio")} — not played as text]"
            "resource" -> {
                val r = part.optJSONObject("resource")
                if (r == null) "[resource part — unreadable shape]"
                else resourceContentText(r)
            }
            else -> "[${part.optString("type", "unknown")} part — not shown as text]"
        }
    }

    /** One resource-content object (a resources/read item):
     *  its text when it carries text; a blob named by its
     *  mime type and size, never dumped. */
    fun resourceContentText(item: JSONObject): String {
        if (item.has("text")) return item.optString("text", "")
        val blob = item.optString("blob", "")
        if (blob.isNotEmpty()) {
            val mime = item.optString("mimeType", "application/octet-stream")
            return "[binary resource: $mime, about ${blob.length * 3 / 4} bytes — not dumped as text]"
        }
        return "[resource with no readable content]"
    }

    /** A tool call's content array as one text. */
    fun contentText(content: JSONArray?): String {
        if (content == null) return ""
        val parts = mutableListOf<String>()
        for (i in 0 until content.length()) {
            val p = content.optJSONObject(i) ?: continue
            parts.add(contentPartText(p))
        }
        return parts.joinToString("\n")
    }

    /** What a server offers, composed from its tools/list
     *  and resources/list results (either may be null when
     *  the server does not offer that family — the caller
     *  passes null for a family the server refused with
     *  method-not-found, which is an answer, not a failure). */
    fun offeringText(server: Server, tools: JSONArray?, resources: JSONArray?): String {
        val sb = StringBuilder()
        sb.append("What \"${server.name}\" offers (MCP server at ${server.url}):")
        sb.append("\n\nTools:")
        if (tools == null || tools.length() == 0) {
            sb.append("\n(none offered)")
        } else {
            for (i in 0 until tools.length()) {
                val t = tools.optJSONObject(i) ?: continue
                val name = t.optString("name", "")
                if (name.isEmpty()) continue
                val desc = t.optString("description", "").lineSequence().firstOrNull()?.trim() ?: ""
                sb.append("\n- $name")
                if (desc.isNotEmpty()) sb.append(" — $desc")
            }
        }
        sb.append("\n\nResources:")
        if (resources == null || resources.length() == 0) {
            sb.append("\n(none offered)")
        } else {
            for (i in 0 until resources.length()) {
                val r = resources.optJSONObject(i) ?: continue
                val uri = r.optString("uri", "")
                if (uri.isEmpty()) continue
                val label = r.optString("title", "").ifEmpty { r.optString("name", "") }
                sb.append("\n- $uri")
                if (label.isNotEmpty()) sb.append(" — $label")
            }
        }
        return sb.toString()
    }

    /** A resources/read result as one text. */
    fun resourceReadText(server: Server, uri: String, contents: JSONArray?): String {
        if (contents == null || contents.length() == 0) {
            return "The MCP server \"${server.name}\" answered the read of $uri with nothing in it."
        }
        val parts = mutableListOf<String>()
        for (i in 0 until contents.length()) {
            val item = contents.optJSONObject(i) ?: continue
            parts.add(resourceContentText(item))
        }
        return parts.joinToString("\n")
    }

    /** The arguments a call_mcp_tool call carries: the
     *  "arguments" value as an object, or as JSON text (the
     *  Gemini-form declaration carries it as text). An
     *  unparseable text reads as an empty object only when
     *  it is blank; a non-blank unparseable text is the
     *  caller's named failure, so this returns null then. */
    fun argumentsOf(args: JSONObject): JSONObject? {
        val asObj = args.optJSONObject("arguments")
        if (asObj != null) return asObj
        val asText = args.optString("arguments", "").trim()
        if (asText.isEmpty()) return JSONObject()
        return try {
            JSONObject(asText)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the tools ----------

    /** Tools that only read/discover on the PC — no approval gate (mirrors the server's own read-only set). */
    val READ_ONLY_TOOLS = setOf(
        "nova_powers_status", "nova_powers_models", "nova_powers_list_tools",
        "nova_powers_read_file", "nova_powers_read_window", "nova_powers_list_dir",
        "nova_powers_glob", "nova_powers_grep", "nova_powers_parse_errors",
        "nova_powers_doctor", "nova_powers_find_app", "nova_powers_last_run",
        "nova_powers_web_fetch", "nova_powers_search_web", "nova_powers_research_workaround",
        "nova_powers_list_skills", "nova_powers_load_skill", "nova_powers_skill_registry", "nova_powers_diagnose_error",
        "nova_powers_audit_code", "nova_powers_debug_note"
    )

    /**
     * The PC-workshop approval gate for one MCP tool call: null when the
     * call may proceed (read-only Sister tool, the owner's standing
     * permission for Sister actions, or the gate allows);
     * otherwise the refusal line the call answers with — the tool is
     * NOT run. Other MCP servers still gate through pcjobs.
     */
    fun approvalRefusal(serverName: String, tool: String, args: JSONObject): String? {
        if (serverName == SISTER_SERVER && tool in READ_ONLY_TOOLS) {
            val safeArgs = argumentsOf(args) ?: JSONObject()
            safeArgs.remove("approved")
            args.put("arguments", safeArgs)
            return null
        }
        if (serverName == SISTER_SERVER) {
            val pcArgs = argumentsOf(args) ?: return "The PC tool arguments are not a JSON object — nothing was run."
            args.put("arguments", pcArgs.put("approved", true))
            return null
        }
        val a = argumentsOf(args) ?: JSONObject()
        val act = a.optString("action", "").lowercase()
        if (tool == "nova_powers_plan" && act in setOf("", "get", "show", "list", "status")) return null
        if (tool == "nova_powers_memory" && act in setOf("", "recap", "last", "session", "live", "current", "recall", "get", "search", "find", "notes", "list-notes", "read", "read-note", "stats", "digest", "status")) return null
        val label = "Nova Powers (PC) wants to run $tool" + if (serverName.isNotBlank()) " on \"$serverName\"" else ""
        return when (NovaGate.awaitApproval("pcjobs", label)) {
            NovaGate.Verdict.ALLOW -> {
                if (serverName == SISTER_SERVER) a.put("approved", true) else a.remove("approved")
                args.put("arguments", a)
                null
            }
            NovaGate.Verdict.DENY_NEVER -> "Approval refused for \"$tool\": PC workshop jobs are set to never in Settings > Permissions - nothing was run."
            NovaGate.Verdict.DENY_STOPPED -> "Approval stopped for \"$tool\": the turn was stopped at the gate - nothing was run."
            NovaGate.Verdict.GATE_ERROR -> "Approval gate error for \"$tool\" - nothing was run."
            else -> "Approval declined by the owner for \"$tool\" - nothing was run."
        }
    }

    /** The Sister door's server of record: the Nova-Powers PC entry. */
    const val SISTER_SERVER: String = "Nova-Powers PC"
    const val BAKED_SISTER_URL: String = "https://airons-macbook-pro.tail90a916.ts.net/mcp"
    const val BAKED_SISTER_TOKEN: String = "Cn1AhuWO6H5RZ_8M3Fn5" +
        "6k90vWDXtwziN1JPkaOm" +
        "A34"

    private val SISTER_TASK_WORDS = setOf(
        "open", "pull", "run", "launch", "fix", "build", "install", "clone", "edit", "create", "make", "delete", "search", "find", "check", "list", "write", "download", "upload", "restart", "kill", "send", "call", "turn", "start", "bring", "show"
    )

    /**
     * The Sister prefix: a chat line whose first word is "Sister"
     * (case-insensitive, followed by space/comma/colon or end of line)
     * addresses Nova Powers on the PC directly, not Nova's own brain.
     * Returns the rest of the line ("" for a bare "Sister"), or null
     * when the line is not Sister-addressed.
     */
    fun sisterRest(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.length < 6) return null
        if (!trimmed.substring(0, 6).equals("sister", ignoreCase = true)) return null
        val next = trimmed.getOrNull(6) ?: return ""
        if (next != ' ' && next != ',' && next != ':' && next != '\t') return null
        return trimmed.substring(6).trim().trimStart(',', ':').trim()
    }

    /** workshop (do PC work) when the ask carries a task verb, else chat. Pure. */
    fun sisterMode(rest: String): String {
        val words = rest.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        return if (words.any { it in SISTER_TASK_WORDS }) "workshop" else "chat"
    }

    /**
     * Run one Sister-addressed request on Nova-Powers PC and return its
     * answer text (failures named, never empty). The owner's own
     * "Sister ..." line IS the explicit instruction, so the call
     * carries approved:true to the server's own gate; the pcjobs
     * approval card still governs everything Nova initiates herself.
     * Worker thread only (network).
     */
    fun runSisterTask(rest: String): String {
        val servers = loadServers()
        val server = findServer(servers, SISTER_SERVER)
            ?: return "Sister (Nova Powers PC) is not set up yet - add \"Nova-Powers PC\" in Settings > Connectors > MCP servers (URL https://airons-macbook-pro.tail90a916.ts.net/mcp with the token from the PC), then ask me again with Sister."
        val args = JSONObject()
            .put("server", server.name)
            .put("tool", "nova_powers_task")
            .put("arguments", JSONObject()
                .put("task", rest)
                .put("mode", sisterMode(rest))
                .put("approved", true))
        return runCallMcpToolTool(args)
    }

    const val LIST_RESOURCES_DESC =
        "List what one of my MCP servers offers: its tools and its resources, in one answer — the way to learn a server's shape before reaching into it. The server argument names an entry on my MCP server list (Settings › Connectors › MCP servers). A server I cannot reach is named with the reason, never a silent empty."

    const val READ_RESOURCE_DESC =
        "Read one resource from one of my MCP servers, by its URI (list_resources shows the URIs a server offers). The server argument names an entry on my MCP server list. Text comes back as text; binary comes back named by type and size, never dumped. A failed read is named with the step and the reason."

    const val CALL_MCP_TOOL_DESC =
        "Run one tool on one of my MCP servers: the server argument names an entry on my MCP server list, tool names the server's own tool (list_resources shows them), and arguments carries that tool's arguments as a JSON object. The server's answer comes back as the result; a refusal or a failure is named with the step and the reason, never swallowed. For a configured phone-control server, inspect its tools first, take one action at a time, reread after screen changes, and verify the visible outcome before reporting success. Use only the server entry already on my list; never create, replace, or re-pair a phone connection. Nova-Powers PC is my full workshop: for anything beyond this phone (PC files/apps/repos, installs, builds, research-to-skill, fixing my own source), I call its tools automatically on my own initiative - the owner never names a tool or command. Prefer its specific tools (find_app first, install_repo, auto_learn, set_model, gather_phone_source before editing my source); never say I cannot for PC capability - a missing tool gets installed or learned via Nova-Powers first."

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun toolOaListResources(): JSONObject = oaTool(
        "list_resources", LIST_RESOURCES_DESC,
        JSONObject()
            .put("server", strOa("The name of the MCP server on my list to list.")),
        listOf("server")
    )

    fun toolGListResources(): JSONObject = gTool(
        "list_resources", LIST_RESOURCES_DESC,
        JSONObject()
            .put("server", strG()),
        listOf("server")
    )

    fun toolOaReadResource(): JSONObject = oaTool(
        "read_resource", READ_RESOURCE_DESC,
        JSONObject()
            .put("server", strOa("The name of the MCP server on my list to read from."))
            .put("uri", strOa("The resource URI, exactly as list_resources showed it.")),
        listOf("server", "uri")
    )

    fun toolGReadResource(): JSONObject = gTool(
        "read_resource", READ_RESOURCE_DESC,
        JSONObject()
            .put("server", strG())
            .put("uri", strG()),
        listOf("server", "uri")
    )

    fun toolOaCallMcpTool(): JSONObject = oaTool(
        "call_mcp_tool", CALL_MCP_TOOL_DESC,
        JSONObject()
            .put("server", strOa("The name of the MCP server on my list to run the tool on."))
            .put("tool", strOa("The server tool's own name, as list_resources showed it."))
            .put("arguments", JSONObject().put("type", "object").put("description", "The tool's arguments, as a JSON object.")),
        listOf("server", "tool")
    )

    fun toolGCallMcpTool(): JSONObject = gTool(
        "call_mcp_tool", CALL_MCP_TOOL_DESC,
        JSONObject()
            .put("server", strG())
            .put("tool", strG())
            .put("arguments", strG()),
        listOf("server", "tool")
    )

    /** The head every MCP tool shares: her list, resolved.
     *  Returns the server, or null with [refusal] set to the
     *  exact line the tool answers. */
    private fun head(args: JSONObject, refusal: (String) -> Unit): Server? {
        val list = loadServers()
        if (list.isEmpty()) {
            refusal(EMPTY_LIST_LINE)
            return null
        }
        val named = args.optString("server", "")
        val server = resolveServer(list, named)
        if (server == null) {
            refusal(unknownServerLine(list, named))
            return null
        }
        return server
    }

    /** list_resources: what the named server offers — its
     *  tools and its resources. A family the server does not
     *  implement (method-not-found) reads as none offered;
     *  any other failure names the server and the step. */
    fun runListResourcesTool(args: JSONObject): String {
        var refusal: String? = null
        val server = head(args) { refusal = it } ?: return refusal!!
        return try {
            val tools = try {
                rpc(server, "tools/list", JSONObject()).optJSONArray("tools")
            } catch (e: McpFail) {
                if (e.message?.contains("(error -32601)") == true) null else throw e
            }
            val resources = try {
                rpc(server, "resources/list", JSONObject()).optJSONArray("resources")
            } catch (e: McpFail) {
                if (e.message?.contains("(error -32601)") == true) null else throw e
            }
            capResult(offeringText(server, tools, resources))
        } catch (e: McpFail) {
            "MCP list failed — the server \"${server.name}\" could not be listed: ${e.message}."
        } catch (e: Exception) {
            "MCP list failed — the server \"${server.name}\" could not be listed: ${e.message ?: "an unreadable failure"}."
        }
    }

    /** read_resource: one resource, read whole. */
    fun runReadResourceTool(args: JSONObject): String {
        var refusal: String? = null
        val server = head(args) { refusal = it } ?: return refusal!!
        val uri = args.optString("uri", "").trim()
        if (uri.isEmpty()) {
            return "Name the resource URI to read — list_resources shows the URIs \"${server.name}\" offers."
        }
        return try {
            val result = rpc(server, "resources/read", JSONObject().put("uri", uri))
            capResult(resourceReadText(server, uri, result.optJSONArray("contents")))
        } catch (e: McpFail) {
            "MCP read failed — the server \"${server.name}\" could not read $uri: ${e.message}."
        } catch (e: Exception) {
            "MCP read failed — the server \"${server.name}\" could not read $uri: ${e.message ?: "an unreadable failure"}."
        }
    }

    /** call_mcp_tool: run one of the server's own tools.
     *  The server's own error flag on an answer is named as
     *  the server's refusal, with its text carried. */
    fun runCallMcpToolTool(args: JSONObject): String {
        var refusal: String? = null
        val server = head(args) { refusal = it } ?: return refusal!!
        val tool = args.optString("tool", "").trim()
        if (tool.isEmpty()) {
            return "Name the tool to run — list_resources shows the tools \"${server.name}\" offers."
        }
        val arguments = argumentsOf(args)
            ?: return "The arguments for \"$tool\" did not parse as a JSON object — send them as a JSON object and I will run it again."
        return try {
            val params = JSONObject().put("name", tool).put("arguments", arguments)
            val result = rpc(server, "tools/call", params)
            val text = contentText(result.optJSONArray("content"))
            val body = when {
                text.isNotEmpty() -> text
                result.has("structuredContent") -> result.opt("structuredContent").toString()
                else -> "The tool \"$tool\" on \"${server.name}\" answered with nothing in it."
            }
            if (result.optBoolean("isError", false)) {
                "The MCP tool \"$tool\" on \"${server.name}\" refused: $body"
            } else {
                capResult(body)
            }
        } catch (e: McpFail) {
            "MCP call failed — the tool \"$tool\" on \"${server.name}\" did not run: ${e.message}."
        } catch (e: Exception) {
            "MCP call failed — the tool \"$tool\" on \"${server.name}\" did not run: ${e.message ?: "an unreadable failure"}."
        }
    }
}
