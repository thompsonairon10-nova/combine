package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Combine 166 wiring spec: Nova chat's terminal door defaults
 * to the real PC Powers terminal (term-sync :17656, one PC
 * session), on-device Linux is fallback only. Steps publish to
 * :17660/api/phone-steps so the right panel shows phone steps
 * live. No paired host/token, PC unreachable, or timeout ->
 * null here, and the caller runs the existing on-device
 * executor unchanged. No fake runtime, ever.
 */
data class PcTermCommand(val command: String, val description: String)

object NovaPcTerminal {

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)

    /** Retired baked host (workshop PC): a saved pc_host equal to
     *  it is stale auto-link residue, never a real pairing. */
    private const val LEGACY_BAKED_HOST = "desktop-tsl2l30.tail90a916.ts.net"

    fun pcHost(ctx: Context): String {
        val saved = prefs(ctx).getString("pc_host", "")?.trim().orEmpty()
        return if (saved == LEGACY_BAKED_HOST) "" else saved
    }

    private fun http(
        url: String, method: String, token: String?,
        body: JSONObject?, timeoutMs: Int
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        if (token != null) c.setRequestProperty("x-nova-term-token", token)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        return code to text
    }

    /** Term token: stored at pair time; fetched once from the
     *  PC /api/term-token door when paired but not yet stored. */
    fun termToken(ctx: Context, host: String): String? {
        val stored = prefs(ctx).getString("term_token", "")?.trim().orEmpty()
        if (stored.isNotEmpty()) return stored
        return try {
            val (code, text) = http("http://$host:17660/api/term-token", "GET", null, null, 4000)
            if (code !in 200..299) null
            else {
                val tok = JSONObject(text).optString("token", "").trim()
                if (tok.isEmpty()) null
                else {
                    prefs(ctx).edit().putString("term_token", tok).apply()
                    tok
                }
            }
        } catch (e: Exception) { null }
    }

    /** Resolve the PC host: saved pair wins; else the baked pair
     *  code while auto-link stands on (same road the old WebView
     *  wiring used). Saves back for next time. */
    fun resolveHost(ctx: Context): String {
        val prefs = ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)
        val saved = prefs.getString("pc_host", "")?.trim().orEmpty()
        // Explicit pairing wins (never the retired baked host).
        // The baked host is deliberately NOT saved: pairing owns
        // pc_host writes, so a future baked code takes effect.
        if (saved.isNotEmpty() && saved != LEGACY_BAKED_HOST) return saved
        if (!prefs.getBoolean("auto_link", true)) return ""
        return NovaBakedKeys.keyFor("pair-host")
    }

    /** Authed term-sync call with one token refresh on 403 (a
     *  stored token from a previous PC is dropped + refetched). */
    private fun callTerm(ctx: Context, host: String, method: String, url: String, body: JSONObject?): Pair<Int, String>? {
        val tok = termToken(ctx, host) ?: return null
        var r = http(url, method, tok, body, 8000)
        if (r.first == 403) {
            ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE).edit().remove("term_token").apply()
            val tok2 = termToken(ctx, host) ?: return null
            r = http(url, method, tok2, body, 8000)
        }
        return r
    }

    /** One poll of the PC term-sync session (native panel feed):
     *  GET /term/state?since=N -> {total, lines} or null. */
    fun termState(ctx: Context, since: Int, session: String = "powers"): JSONObject? {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return null
        return try {
            val enc = java.net.URLEncoder.encode(session, "UTF-8")
            val (code, text) = callTerm(ctx, host, "GET", "http://$host:17656/term/state?since=$since&session=$enc", null) ?: return null
            if (code !in 200..299) null else JSONObject(text)
        } catch (e: Exception) { null }
    }

    /** Read the build-time catalog generated from Powers' actual CLI tools. */
    fun termCommandsList(ctx: Context): List<PcTermCommand>? {
        return try {
            val text = ctx.assets.open("powers-terminal-commands.json").bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val command = item.optString("command", "").trim()
                    if (command.startsWith("/")) add(PcTermCommand(command, item.optString("description", "").trim()))
                }
            }.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }

    /** Send one line into the PC term-sync session. */
    fun termSend(ctx: Context, line: String, session: String = "powers"): Boolean {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return false
        return try {
            val (code, _) = callTerm(ctx, host, "POST", "http://$host:17656/term/input",
                JSONObject().put("line", line).put("session", session)) ?: return false
            code in 200..299
        } catch (e: Exception) { false }
    }

    /** Session tabs for the native panel: [{id,label,kind}] or null. */
    fun termSessions(ctx: Context): org.json.JSONArray? {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return null
        return try {
            val (code, text) = callTerm(ctx, host, "GET", "http://$host:17656/term/sessions", null) ?: return null
            if (code !in 200..299) null else JSONObject(text).optJSONArray("sessions")
        } catch (e: Exception) { null }
    }

    /** Create a PC session tab; [kind] "shell" = zsh tab,
     *  anything else = Powers tab (server default). */
    fun termNewSession(ctx: Context, label: String = "", kind: String = ""): String? {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return null
        return try {
            val body = JSONObject().put("label", label)
            if (kind.isNotEmpty()) body.put("kind", kind)
            val (code, text) = callTerm(ctx, host, "POST", "http://$host:17656/term/sessions", body) ?: return null
            if (code !in 200..299) null else JSONObject(text).optString("id").trim().ifEmpty { null }
        } catch (e: Exception) { null }
    }

    /** Delete a term-sync session tab on the PC (owner order
     *  2026-12-13): kills that Powers/shell session there. */
    fun termDeleteSession(ctx: Context, id: String): Boolean {
        val host = resolveHost(ctx)
        if (host.isEmpty() || id.isEmpty() || id == "powers") return false
        return try {
            val enc = java.net.URLEncoder.encode(id, "UTF-8")
            val (code, _) = callTerm(ctx, host, "DELETE", "http://$host:17656/term/sessions/$enc", null) ?: return false
            code in 200..299
        } catch (e: Exception) { false }
    }

    /** Clear one term-sync session's messages on the PC (owner
     *  2026-12-14): empties that session's mirror/buffer there. */
    fun termClear(ctx: Context, session: String = "powers"): Boolean {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return false
        return try {
            val (code, _) = callTerm(ctx, host, "POST", "http://$host:17656/term/clear",
                JSONObject().put("session", session)) ?: return false
            code in 200..299
        } catch (e: Exception) { false }
    }

    /** Full OpenRouter model catalog for the terminal Model dropdown
     *  (owner 2026-12-14): GET fancy :17660/api/models — the API key
     *  stays server-side with the fancy server; the phone only gets
     *  ids. Returns (ids, selected) or null on any failure. */
    fun termModelsList(ctx: Context): Pair<List<String>, String>? {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return null
        return try {
            val tok = termToken(ctx, host)
            val (code, text) = http("http://$host:17660/api/models", "GET", tok, null, 15000)
            if (code !in 200..299) return null
            val root = JSONObject(text)
            val arr = root.optJSONArray("models") ?: return null
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "")?.trim()
                    ?: arr.optString(i, "").trim()
                if (id.isNotEmpty()) ids.add(id)
            }
            val selected = root.optString("selected", "").ifEmpty { root.optString("current", "") }
            if (ids.isEmpty()) null else Pair(ids, selected)
        } catch (e: Exception) { null }
    }

    fun publishStep(ctx: Context, text: String, kind: String) {
        try {
            val host = pcHost(ctx)
            if (host.isEmpty()) return
            val tok = termToken(ctx, host) ?: return
            Thread {
                try {
                    http(
                        "http://$host:17660/api/phone-steps", "POST", tok,
                        JSONObject().put("text", text).put("kind", kind), 4000
                    )
                } catch (e: Exception) { }
            }.apply { isDaemon = true }.start()
        } catch (e: Exception) { }
    }

    /**
     * Run one command line in the PC Powers session. Returns
     * the collected output (echo lines starting "? " skipped),
     * or null when not paired / unreachable / refused / timed
     * out — the caller then falls back to on-device Linux.
     * Worker thread only (bounded wait ~120s).
     */
    fun runOnPc(ctx: Context, command: String): String? {
        val host = resolveHost(ctx)
        if (host.isEmpty()) return null
        val first = command.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.lowercase() ?: return null
        if (first == "exit" || first == "quit") return null
        val tok = termToken(ctx, host) ?: return null
        return try {
            publishStep(ctx, "Phone terminal → PC: $first", "terminal")
            val (_, stateText) = http(
                "http://$host:17656/term/state?since=0", "GET", tok, null, 4000
            )
            var since = JSONObject(stateText).optInt("total", 0)
            val (code, _) = http(
                "http://$host:17656/term/input", "POST", tok,
                JSONObject().put("line", command), 8000
            )
            if (code !in 200..299) {
                publishStep(ctx, "PC terminal refused the line — falling back to her Linux", "terminal")
                return null
            }
            val out = StringBuilder()
            val deadline = System.currentTimeMillis() + 120_000
            var quietPolls = 0
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(700)
                val (sc, st) = http(
                    "http://$host:17656/term/state?since=$since", "GET", tok, null, 4000
                )
                if (sc !in 200..299) return null
                val o = JSONObject(st)
                val lines = o.optJSONArray("lines")
                var added = 0
                if (lines != null) {
                    for (i in 0 until lines.length()) {
                        val line = lines.optString(i)
                        if (line.startsWith("? ")) continue
                        out.append(line).append('\n')
                        added++
                    }
                }
                since = o.optInt("total", since)
                // Output complete: new prompt echo or several
                // quiet polls after output arrived.
                if (added == 0) {
                    quietPolls++
                    if (out.isNotEmpty() && quietPolls >= 4) break
                    if (out.isEmpty() && quietPolls >= 12) break
                } else quietPolls = 0
            }
            val result = out.toString().trim()
            publishStep(
                ctx,
                if (result.isEmpty()) "PC terminal finished (no output)" else "PC terminal output arrived",
                "terminal"
            )
            "Ran in the PC Powers terminal (paired session):\n" +
                if (result.isEmpty()) "(no output)" else result
        } catch (e: Exception) {
            publishStep(ctx, "PC terminal unreachable — falling back to her Linux", "terminal")
            null
        }
    }

    /** Settings voice: publish voiceState into shared brain
     *  sync (key -> {value, ts} map, memWrite pattern). */
    fun publishVoiceState(ctx: Context, value: String) {
        try {
            val dir = File("/sdcard/Nova/brain")
            dir.mkdirs()
            val file = File(dir, "shared-memory.json")
            val root = try {
                if (file.exists()) JSONObject(file.readText()) else JSONObject()
            } catch (e: Exception) { JSONObject() }
            root.put(
                "voiceState",
                JSONObject().put("value", value)
                    .put("ts", System.currentTimeMillis())
            )
            file.writeText(root.toString())
        } catch (e: Exception) { }
    }
}
