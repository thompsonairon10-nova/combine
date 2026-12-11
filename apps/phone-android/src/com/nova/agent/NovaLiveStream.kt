package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.min
import kotlin.random.Random

/**
 * vc225 (build 34) — LEG 1 TEXT STREAMING (bundle
 * nova-setup/RUNTIME.md §Backend interface + §Live voice,
 * deployment order step 3: text streaming FIRST).
 *
 * The streaming client for the private backend's
 * `POST /v1/chat` (SSE: `transcript.delta` /
 * `response.delta` / `tool.started` / `tool.output` /
 * `approval.required` / `job.progress` / `job.finished` /
 * `error`) and its resumable `GET /v1/events?after=`
 * stream. The backend is the owner's private host with
 * TLS + per-device auth (CREDENTIAL-CHECKLIST.md B2/B3);
 * its URL lives in settings under [BACKEND_URL_KEY] and
 * is EMPTY until he configures it — with no backend
 * configured the client refuses cleanly and the existing
 * text chat (NovaChat.sendInternal, the standing
 * request/response road) is untouched and stays usable,
 * exactly as the bundle orders ("Keep existing text chat
 * usable during failures").
 *
 * Rules the client keeps, from the bundle:
 *  - Deduplicate events by event id — a reconnect never
 *    lands the same message twice (ACCEPTANCE.md #2).
 *  - Reconnect with bounded exponential backoff + jitter,
 *    resuming from the last seen sequence via /v1/events.
 *  - Tool results carry real exit status + evidence;
 *    nothing is reported as success from model text alone
 *    (the stream lands deltas; the registry judges them).
 *  - No provider credential in the APK for this leg: the
 *    device authenticates with its per-device token (the
 *    same Keystore-backed token road as the call runtime's
 *    scoped session tokens); the provider key stays
 *    server-side.
 *
 * Android-free by design (java.net + org.json only, no
 * android.* import, no NovaStore reference inside the
 * client path) so the whole client is fixture-provable
 * host-side against a loopback HTTP server
 * (TextStreamFixture). The store touch is only
 * [backendUrl] (the settings read) and [landStreamedText]
 * (the appendMessage landing funnel).
 */
object NovaLiveStream {

    /** The settings key for the private backend's base URL
     *  (e.g. "https://nova.example.com" — no trailing slash).
     *  Empty = not configured = streaming is dormant. */
    const val BACKEND_URL_KEY = "liveBackendUrl"

    /** The model the backend routes a streamed chat to when
     *  the caller names none — the owner's standing chain
     *  head; the backend may fall back down the chain. */
    const val DEFAULT_MODEL = "meta/muse-ember"

    const val MAX_RECONNECTS = 5
    const val BACKOFF_BASE_MS = 500L
    const val BACKOFF_CAP_MS = 30_000L
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 60_000

    /** One event off the backend's envelope (RUNTIME.md):
     *  event_id, sequence, conversation_id, job_id,
     *  timestamp, type, payload. */
    data class LiveEvent(
        val eventId: String,
        val sequence: Long,
        val conversationId: String,
        val jobId: String?,
        val type: String,
        val payload: JSONObject
    )

    /** What a stream run produced. [complete] is false when
     *  the stream ended on an error — [text] then holds the
     *  partial text that DID arrive, and the caller lands
     *  that partial text honestly (never a whole answer the
     *  backend never sent). */
    data class StreamResult(
        val text: String,
        val complete: Boolean,
        val eventsSeen: Int,
        val duplicatesDropped: Int,
        val reconnects: Int,
        val error: String?
    )

    data class StreamConfig(
        val backendUrl: String,
        val deviceToken: String,
        val conversationId: String,
        val model: String = DEFAULT_MODEL
    )

    /** The configured backend URL, or "" when the owner has
     *  not configured one (streaming dormant). */
    fun backendUrl(): String = try {
        NovaStore.settings().optString(BACKEND_URL_KEY, "")
    } catch (e: Exception) {
        ""
    }

    /** Bounded exponential backoff with jitter, in ms:
     *  BASE * 2^attempt, capped, plus up to 25% jitter.
     *  [rng] is injectable so fixtures can pin exact values
     *  with a seeded Random; production passes Random.Default.
     *  Attempt 0 waits ~500 ms; attempt 5 waits ~16 s; the
     *  cap holds at 30 s + jitter, never more. */
    fun backoffMs(attempt: Int, rng: Random = Random.Default): Long {
        if (attempt < 0) return 0L
        val exp = min(attempt, 10)
        val base = BACKOFF_BASE_MS shl exp
        val capped = min(base, BACKOFF_CAP_MS)
        val jitter = if (capped > 0) rng.nextLong(0, capped / 4 + 1) else 0L
        return capped + jitter
    }

    /** Parse one SSE `data:` line into its event JSON, or
     *  null for a blank line, a comment/heartbeat, the
     *  "[DONE]" terminator, or a malformed line (skipped,
     *  never fatal — a bad line is not a bad stream). */
    fun parseSseLine(line: String): JSONObject? {
        val t = line.trim()
        if (t.isEmpty() || t.startsWith(":")) return null
        if (!t.startsWith("data:")) return null
        val data = t.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return null
        return try {
            JSONObject(data)
        } catch (e: Exception) {
            null
        }
    }

    /** Validate one event object into a [LiveEvent], or null
     *  when the envelope is malformed (missing type, or a
     *  non-object payload). Unknown types are NOT dropped
     *  here — they ride through so the caller can name them;
     *  only a broken envelope is refused. */
    fun parseEvent(obj: JSONObject): LiveEvent? {
        val type = obj.optString("type", "")
        if (type.isEmpty()) return null
        val payload = obj.optJSONObject("payload") ?: JSONObject()
        return LiveEvent(
            eventId = obj.optString("event_id", ""),
            sequence = obj.optLong("sequence", -1L),
            conversationId = obj.optString("conversation_id", ""),
            jobId = obj.optString("job_id", "").ifEmpty { null },
            type = type,
            payload = payload
        )
    }

    /** The accumulator: folds delta events into one text,
     *  deduplicating by event id. A duplicate is counted
     *  and dropped — it never appends twice, which is what
     *  makes a reconnect safe (ACCEPTANCE.md #2). */
    class Accumulator {
        private val seenIds = HashSet<String>()
        private val text = StringBuilder()
        var eventsSeen: Int = 0
            private set
        var duplicatesDropped: Int = 0
            private set
        var lastSequence: Long = -1L
            private set

        /** Feed one event. Returns true when it carried new
         *  text (or a new non-delta event); false when it was
         *  a duplicate by event id. */
        fun accept(event: LiveEvent): Boolean {
            eventsSeen++
            if (event.eventId.isNotEmpty() && !seenIds.add(event.eventId)) {
                duplicatesDropped++
                return false
            }
            if (event.sequence >= 0 && event.sequence > lastSequence) {
                lastSequence = event.sequence
            }
            when (event.type) {
                "transcript.delta", "response.delta" -> {
                    val delta = event.payload.optString("delta", "")
                    val fallback = if (delta.isEmpty()) event.payload.optString("text", "") else ""
                    text.append(delta).append(fallback)
                }
                // Every other event type (tool.*, approval.*,
                // job.*, error) carries no chat text — it is
                // counted and passed to the caller, never
                // folded into the answer.
                else -> Unit
            }
            return true
        }

        fun text(): String = text.toString()
    }

    /**
     * Stream one chat turn from the backend. Deltas arrive
     * through [onDelta] with the full accumulated text so
     * far; every event (including tool/approval/job events)
     * arrives through [onEvent]. The caller owns landing —
     * see [landStreamedText].
     *
     * Refusals (no network effect, no fake stream):
     *  - blank backend URL → error "live backend not
     *    configured" (the dormant state);
     *  - blank device token → error "no device token".
     * On a mid-stream drop the client reconnects (up to
     * [MAX_RECONNECTS]) and resumes from [Accumulator]
     * .lastSequence via GET /v1/events?after= ; a resume
     * that itself fails returns the partial text with
     * complete=false and the error named — the caller lands
     * the partial text, never a whole answer.
     */
    fun streamChat(
        config: StreamConfig,
        message: String,
        onDelta: (String) -> Unit,
        onEvent: (LiveEvent) -> Unit
    ): StreamResult {
        val acc = Accumulator()
        if (config.backendUrl.isBlank()) {
            return StreamResult("", false, 0, 0, 0, "live backend not configured — set the private backend URL first")
        }
        if (config.deviceToken.isBlank()) {
            return StreamResult("", false, 0, 0, 0, "no device token — pair the backend first")
        }
        var reconnects = 0
        var lastError: String? = null
        // First attempt: POST /v1/chat. Later attempts (after
        // a drop): GET /v1/events?after=lastSequence.
        var first = true
        while (true) {
            val err = if (first) {
                first = false
                runChatPost(config, message, acc, onDelta, onEvent)
            } else {
                runEventsGet(config, acc, onDelta, onEvent)
            }
            if (err == null) {
                return StreamResult(acc.text(), true, acc.eventsSeen, acc.duplicatesDropped, reconnects, null)
            }
            lastError = err
            if (reconnects >= MAX_RECONNECTS) break
            try {
                Thread.sleep(backoffMs(reconnects))
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            reconnects++
        }
        return StreamResult(acc.text(), false, acc.eventsSeen, acc.duplicatesDropped, reconnects, lastError)
    }

    /** POST /v1/chat, SSE in. Returns null on a clean
     *  stream end, or the error that cut it. */
    private fun runChatPost(
        config: StreamConfig,
        message: String,
        acc: Accumulator,
        onDelta: (String) -> Unit,
        onEvent: (LiveEvent) -> Unit
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(config.backendUrl.trimEnd('/') + "/v1/chat")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            conn.setRequestProperty("Authorization", "Bearer " + config.deviceToken)
            val body = JSONObject()
                .put("conversation_id", config.conversationId)
                .put("message", message)
                .put("model", config.model)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code != 200) {
                return "backend refused the stream (HTTP $code)"
            }
            readSse(conn, acc, onDelta, onEvent)
        } catch (e: Exception) {
            "stream cut: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /** GET /v1/events?after=sequence, SSE in (the resume
     *  road). Returns null on a clean end, or the error. */
    private fun runEventsGet(
        config: StreamConfig,
        acc: Accumulator,
        onDelta: (String) -> Unit,
        onEvent: (LiveEvent) -> Unit
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(
                config.backendUrl.trimEnd('/') + "/v1/events?after=" + acc.lastSequence +
                    "&conversation_id=" + java.net.URLEncoder.encode(config.conversationId, "UTF-8")
            )
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("Accept", "text/event-stream")
            conn.setRequestProperty("Authorization", "Bearer " + config.deviceToken)
            val code = conn.responseCode
            if (code != 200) {
                return "backend refused the resume (HTTP $code)"
            }
            readSse(conn, acc, onDelta, onEvent)
        } catch (e: Exception) {
            "resume cut: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /** Read SSE lines off an open connection into [acc].
     *  Returns null ONLY on a clean end ([DONE] seen).
     *  A close without [DONE] is a CUT, even when events
     *  arrived — the caller reconnects and resumes via
     *  /v1/events, and dedupe by event id keeps the resume
     *  from doubling anything. An empty answer never poses
     *  as a finished one. */
    private fun readSse(
        conn: HttpURLConnection,
        acc: Accumulator,
        onDelta: (String) -> Unit,
        onEvent: (LiveEvent) -> Unit
    ): String? {
        return try {
            val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
            var line: String?
            var done = false
            while (reader.readLine().also { line = it } != null) {
                val raw = line ?: break
                if (raw.trim() == "data: [DONE]") {
                    done = true
                    break
                }
                val obj = parseSseLine(raw) ?: continue
                val event = parseEvent(obj) ?: continue
                if (event.type == "error") {
                    return "backend error event: " + event.payload.optString("message", event.payload.toString())
                }
                val fresh = acc.accept(event)
                onEvent(event)
                if (fresh && (event.type == "transcript.delta" || event.type == "response.delta")) {
                    onDelta(acc.text())
                }
            }
            if (done) null else "stream closed before [DONE] — resuming"
        } catch (e: Exception) {
            "stream cut: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Land streamed text in the thread through the ONE
     * funnel (NovaChat.appendMessage). First call ([msg]
     * null) appends the message and returns it; later calls
     * update that same message's text in place under
     * NovaStore.mutate — the thread holds ONE message for
     * the whole stream, never one per delta (ACCEPTANCE.md
     * #2: no duplicated messages). The message carries the
     * extra {"stream":"live"} so the thread can tell a
     * streamed answer from a typed one.
     */
    fun landStreamedText(chatId: String?, msg: JSONObject?, text: String): JSONObject {
        if (msg == null) {
            val extra = JSONObject().put("stream", "live")
            return NovaChat.appendMessage("nova", text, extra, chatId)
        }
        NovaStore.mutate {
            msg.put("text", text)
        }
        NovaStore.saveSoon()
        NovaChat.onTranscriptChanged?.invoke()
        return msg
    }
}
