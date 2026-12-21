package com.nova.agent

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NovaJarvis — the phone-side client for the JARVIS / God's Eye View
 * integration. It rides the existing Nova-Powers connection (the baked
 * Nova-Powers PC MCP bearer + the stream server's JARVIS session) —
 * no new pairing, no second credential. The stream server issues a
 * short-lived JARVIS session from that bearer; all JARVIS HTTP calls
 * carry the session header. The heavy visualization runs in the
 * managed upstream engine on the Mac and is shown in NovaJarvisActivity's
 * WebView; this object also exposes Nova's existing `jarvis` tool so she
 * can invoke JARVIS capabilities herself.
 */
object NovaJarvis {

    const val SESSION_PATH = "/jarvis/session"
    const val TOOL_PATH = "/jarvis/tool"
    const val COMMAND_PATH = "/jarvis/command"
    const val COMMANDS_PATH = "/jarvis/commands"
    const val ENGINE_PATH = "/jarvis/engine"

    data class LayerButton(val id: String, val label: String)

    val LAYER_BUTTONS: List<LayerButton> = listOf(
        LayerButton("flights", "Flights"),
        LayerButton("satellites", "Satellites"),
        LayerButton("military", "Military"),
        LayerButton("earthquakes", "Quakes"),
        LayerButton("weather-radar", "Weather"),
        LayerButton("weather-cyclones", "Storms"),
        LayerButton("news", "News"),
        LayerButton("fire-perimeters", "Fires"),
        LayerButton("recent-imagery", "Imagery")
    )

    /** All layer ids a HUD toggle adds/removes (Weather covers storms too). */
    fun layerIdsFor(id: String): List<String> =
        if (id == "weather-radar") listOf("weather-radar", "weather-cyclones") else listOf(id)

    data class Result(val ok: Boolean, val body: String, val json: JSONObject?, val error: String)

    @Volatile private var sessionToken: String = ""
    @Volatile private var sessionExpMs: Long = 0L
    private val sessionLock = Any()

    /** Origin of the existing Nova-Powers connection (or a stored override). */
    fun origin(): String {
        val override = try {
            NovaStore.settings().optString("jarvisEngineOrigin", "").trim()
        } catch (e: Exception) {
            ""
        }
        if (override.startsWith("https://") || override.startsWith("http://")) return override.trimEnd('/')
        val m = Regex("^(https?://[^/]+)").find(NovaMcp.BAKED_SISTER_URL)
        return m?.groupValues?.get(1) ?: "https://airons-macbook-pro.tail90a916.ts.net"
    }

    private fun http(method: String, path: String, body: JSONObject?, bearer: String? = null, session: String? = null, timeoutMs: Int = 20_000): Result {
        val url = origin() + path
        val headers = HashMap<String, String>()
        if (session != null && session.isNotEmpty()) headers["X-Nova-Jarvis-Session"] = session
        return try {
            val (code, text) = ConnectorHttp.request(method, url, body?.toString(), bearer, headers, timeoutMs)
            val json = try { JSONObject(text) } catch (e: Exception) { null }
            if (code in 200..299) {
                Result(true, text, json, "")
            } else {
                val err = json?.optString("error", "")?.takeIf { it.isNotEmpty() } ?: "HTTP $code"
                Result(false, text, json, err)
            }
        } catch (e: Exception) {
            Result(false, "", null, "Nova-Powers connection failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Ensure a JARVIS session from the existing Nova-Powers bearer. */
    fun ensureSession(force: Boolean = false): Result {
        synchronized(sessionLock) {
            val now = System.currentTimeMillis()
            if (!force && sessionToken.isNotEmpty() && now < sessionExpMs - 60_000L) {
                return Result(true, "", JSONObject().put("session", sessionToken).put("expiresAtMs", sessionExpMs), "")
            }
            val res = http("POST", SESSION_PATH, JSONObject(), bearer = NovaMcp.BAKED_SISTER_TOKEN, timeoutMs = 12_000)
            if (!res.ok) return res
            val s = res.json?.optString("session", "") ?: ""
            if (s.isEmpty()) return Result(false, res.body, res.json, "JARVIS session was not issued")
            val exp = res.json?.optLong("expiresAtMs", 0L) ?: 0L
            sessionToken = s
            sessionExpMs = if (exp > 0L) exp else now + 3_600_000L
            return Result(true, res.body, res.json, "")
        }
    }

    fun currentSession(): String = sessionToken

    /** Authenticated URL for the full-screen God's Eye HUD WebView. */
    fun pageUrl(session: String, embed: Boolean = true): String {
        val enc = try { URLEncoder.encode(session, "UTF-8") } catch (e: Exception) { session }
        return origin() + "/jarvis/?s=" + enc + (if (embed) "&embed=1" else "")
    }

    /** Call one JARVIS capability through the stream server (existing auth). */
    fun tool(action: String, extra: JSONObject? = null, timeoutMs: Int = 60_000): Result {
        val s = ensureSession()
        if (!s.ok) return s
        val body = JSONObject()
        if (extra != null) {
            val keys = extra.keys()
            while (keys.hasNext()) { val k = keys.next(); body.put(k, extra.get(k)) }
        }
        body.put("action", action)
        val r = http("POST", TOOL_PATH, body, session = sessionToken, timeoutMs = timeoutMs)
        if (!r.ok && r.json?.optString("error", "")?.contains("session", ignoreCase = true) == true) {
            // One session refresh on expiry/restart, then the same call.
            val refreshed = ensureSession(force = true)
            if (refreshed.ok) return http("POST", TOOL_PATH, body, session = sessionToken, timeoutMs = timeoutMs)
        }
        return r
    }

    /** Natural-language command: returns the parsed view + spoken reply. */
    fun command(text: String, context: JSONObject?, source: String = "nova", timeoutMs: Int = 40_000): Result {
        val s = ensureSession()
        if (!s.ok) return s
        val body = JSONObject().put("text", text).put("source", source)
        if (context != null) body.put("context", context)
        return http("POST", COMMAND_PATH, body, session = sessionToken, timeoutMs = timeoutMs)
    }

    /** Managed engine lifecycle/status through the existing authenticated road. */
    fun engine(action: String, extra: JSONObject? = null, timeoutMs: Int = 90_000): Result {
        val s = ensureSession()
        if (!s.ok) return s
        val body = JSONObject().put("action", action)
        if (extra != null) {
            val keys = extra.keys()
            while (keys.hasNext()) { val k = keys.next(); body.put(k, extra.get(k)) }
        }
        return if (action.equals("status", ignoreCase = true)) {
            http("GET", ENGINE_PATH, null, session = sessionToken, timeoutMs = 15_000)
        } else {
            http("POST", ENGINE_PATH, body, session = sessionToken, timeoutMs = timeoutMs)
        }
    }

    /** Poll the shared command spool (Nova / assistant commands). */
    fun pollCommands(after: Long): Result {
        val s = ensureSession()
        if (!s.ok) return s
        return http("GET", COMMANDS_PATH + "?after=" + after, null, session = sessionToken, timeoutMs = 12_000)
    }

    /** Open the dedicated full-screen JARVIS interface. */
    fun open(act: Context) {
        try {
            act.startActivity(Intent(act, NovaJarvisActivity::class.java))
        } catch (e: Exception) {
            try { NovaChat.surfaceNote("JARVIS screen could not open: ${e.message ?: "error"}") } catch (e2: Exception) { }
        }
    }

    // ---------- Nova's existing-tool access ----------

    const val TOOL_DESC: String =
        "JARVIS — God's Eye View live globe and intelligence. Open the full-screen JARVIS interface or operate it by natural-language command (fly to a city, show flights/satellites/earthquakes/weather/storms/news/fires, night vision, thermal, satellite imagery, simulated cockpit, zoom, follow, live intelligence brief). Actions: open|status|brief|command|engine_status|engine_start|engine_stop|engine_restart|engine_recover|mcp_discover|mcp_call. Pass action and text (for command) or server/tool/arguments (for mcp_call)."

    private fun props(): JSONObject = JSONObject()
        .put("action", JSONObject().put("type", "string").put("description", "open|status|brief|command|engine_status|engine_start|engine_stop|engine_restart|engine_recover|mcp_discover|mcp_call"))
        .put("text", JSONObject().put("type", "string").put("description", "Natural-language command for JARVIS, e.g. 'take me to Tokyo and show flights'."))
        .put("context", JSONObject().put("type", "object").put("description", "Optional current map context: lat, lon, altitude_m, layers, style, map, follow."))
        .put("server", JSONObject().put("type", "string").put("description", "MCP server for mcp_call ('engine' or a discovered external JARVIS MCP server)."))
        .put("tool", JSONObject().put("type", "string").put("description", "Tool name for mcp_call."))
        .put("arguments", JSONObject().put("type", "object").put("description", "Tool arguments for mcp_call."))

    fun toolOaJarvis(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "jarvis")
                .put("description", TOOL_DESC)
                .put("parameters", JSONObject().put("type", "object").put("properties", props()).put("required", JSONArray().put("action")))
        )

    fun toolGJarvis(): JSONObject = JSONObject()
        .put("name", "jarvis")
        .put("description", TOOL_DESC)
        .put("parameters", JSONObject().put("type", "OBJECT").put("properties", props()).put("required", JSONArray().put("action")))

    private fun extraFrom(args: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in listOf("text", "command", "transcript", "context", "after", "limit", "server", "tool", "arguments", "input", "force", "retries")) {
            if (args.has(k)) out.put(k, args.opt(k))
        }
        return out
    }

    /** Dispatch for NovaChat's tool switch (worker thread; returns plain text). */
    fun runTool(args: JSONObject): String {
        val action = args.optString("action", "status").trim().lowercase()
        try {
            if (action == "open" || action == "show" || action == "launch") {
                val act = NovaMainActivity.current
                if (act != null) {
                    act.runOnUiThread {
                        try { act.startActivity(Intent(act, NovaJarvisActivity::class.java)) } catch (e: Exception) { }
                    }
                    return "JARVIS opened on the phone — the God's Eye View globe engine is ensured by the app."
                }
                return "JARVIS screen could not open: Nova's face is not in the foreground."
            }
            if (action == "command" || action == "navigate" || action == "control" || action == "operate") {
                val text = args.optString("text", args.optString("command", args.optString("transcript", args.optString("query", "")))).trim()
                if (text.isEmpty()) return "JARVIS command needs text, e.g. 'take me to Tokyo and show flights'."
                val ctx = args.optJSONObject("context")
                val r = command(text, ctx, "nova")
                if (!r.ok) return "JARVIS could not run that: ${r.error.ifEmpty { "unavailable" }}"
                val j = r.json ?: return r.body.take(4000)
                val say = j.optString("say", "").trim()
                val engineErr = j.optString("engineError", "").trim()
                val brief = j.optJSONObject("briefing")
                val briefText = brief?.optJSONArray("lines")?.let { arr ->
                    (0 until arr.length()).joinToString("\n") { arr.optString(it) }
                } ?: ""
                val sb = StringBuilder()
                if (say.isNotEmpty()) sb.append(say)
                if (briefText.isNotEmpty()) { if (sb.isNotEmpty()) sb.append("\n\n"); sb.append(briefText) }
                if (engineErr.isNotEmpty()) { if (sb.isNotEmpty()) sb.append("\n"); sb.append("Engine note: ").append(engineErr) }
                if (sb.isEmpty()) sb.append("JARVIS accepted the command.")
                return sb.toString().take(8000)
            }
            if (action == "brief" || action == "briefing") {
                val r = tool("brief", null, 45_000)
                if (!r.ok) return "JARVIS brief unavailable: ${r.error.ifEmpty { "error" }}"
                val j = r.json ?: return r.body.take(4000)
                val lines = j.optJSONArray("lines")
                val text = if (lines != null) (0 until lines.length()).joinToString("\n") { lines.optString(it) } else j.optString("text", "")
                return (j.optString("speech", "").takeIf { it.isNotEmpty() }?.let { it + "\n\n" } ?: "") + text
            }
            if (action == "status" || action == "engine_status") {
                val r = tool("status", null, 20_000)
                if (!r.ok) return "JARVIS status unavailable: ${r.error.ifEmpty { "error" }}"
                val j = r.json
                val eng = j?.optJSONObject("engine")
                if (eng != null) {
                    return buildString {
                        append("JARVIS engine: ").append(if (eng.optBoolean("healthy")) "running" else "not running")
                        append(" · installed=").append(eng.optBoolean("installed"))
                        if (eng.optString("url", "").isNotEmpty()) append(" · ").append(eng.optString("url"))
                        if (eng.optString("lastError", "").isNotEmpty()) append(" · ").append(eng.optString("lastError"))
                        append(" · license ").append(eng.optString("license", "MIT"))
                    }
                }
                return r.body.take(4000)
            }
            if (action == "engine_start" || action == "engine_stop" || action == "engine_restart" || action == "engine_recover") {
                val engAction = action.removePrefix("engine_")
                val r = engine(engAction, extraFrom(args))
                if (!r.ok) return "JARVIS engine $engAction failed: ${r.error.ifEmpty { "error" }}"
                val eng = r.json?.optJSONObject("engine")
                return "JARVIS engine $engAction: " + (if (eng != null && eng.optBoolean("healthy")) "running" else (r.json?.optString("error", "")?.ifEmpty { "not running" } ?: "done"))
            }
            val r = tool(action, extraFrom(args))
            if (!r.ok) return "JARVIS $action failed: ${r.error.ifEmpty { "error" }}"
            val j = r.json
            return if (j != null) {
                // Compact plain result — keep tool content concise.
                val out = JSONObject()
                for (k in listOf("ok", "service", "action", "say", "lines", "speech", "text", "seq", "commands", "servers", "server", "tool", "content", "error", "engine")) {
                    if (j.has(k)) out.put(k, j.opt(k))
                }
                out.toString().take(8000)
            } else r.body.take(6000)
        } catch (e: Exception) {
            return "JARVIS tool failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
