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
object NovaPcTerminal {

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("nova_powers", Context.MODE_PRIVATE)

    fun pcHost(ctx: Context): String =
        prefs(ctx).getString("pc_host", "")?.trim().orEmpty()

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
        val host = pcHost(ctx)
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
