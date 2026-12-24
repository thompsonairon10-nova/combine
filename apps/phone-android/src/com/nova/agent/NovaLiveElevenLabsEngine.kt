package com.nova.agent

import android.util.Base64
import org.json.JSONObject

/**
 * ElevenLabs Conversational-AI live engine — Mode 1 of the
 * phone live loop, byte-faithful to the Mac CLI loop
 * (`cli/mac-voice-gemini-live.py`):
 *  - signed URL minted server-side (the mint lambda wires the
 *    existing `nova_powers_elevenlabs` MCP tool; the API key
 *    never leaves the Mac),
 *  - `conversation_initiation_client_data` on connect,
 *  - mic blocks out as `user_audio_chunk` (base64 PCM16),
 *  - `audio` events in → playback; `user_interrupted` →
 *    flush + interruption callback; transcripts → callbacks.
 *
 * Implements the existing [NovaRealtimeClient.Engine] seam, so
 * NovaLiveService's states, transcript landing, mute, and
 * hang-up all apply unchanged. `createOffer` performs the
 * real connect and throws with a named reason on failure —
 * the service then falls back to the Nova engine honestly.
 */
object ElevenLabsEvents {

    sealed class Ev {
        data class Audio(val pcm: ByteArray) : Ev()
        data class UserTranscript(val text: String, val isFinal: Boolean) : Ev()
        data class AgentResponse(val text: String) : Ev()
        object Interrupted : Ev()
        object PingHandled : Ev()
        data class Other(val type: String) : Ev()
    }

    /** Map one server text frame to an engine event. Pure —
     *  the fixture drives it with CLI-shaped frames. */
    fun map(raw: String): Ev {
        val ev = try { JSONObject(raw) } catch (e: Exception) { return Ev.Other("") }
        val t = ev.optString("type", "")
        return when (t) {
            "audio" -> {
                val ae = ev.optJSONObject("audio_event")
                val b64 = ae?.optString("audio_base_64", "")
                    ?: ev.optJSONObject("audio")?.optString("audio_base_64", "")
                    ?: ev.optString("audio", "")
                val pcm = try {
                    if (b64.isNullOrEmpty()) ByteArray(0) else Base64.decode(b64, Base64.DEFAULT)
                } catch (e: Exception) { ByteArray(0) }
                Ev.Audio(pcm)
            }
            "user_transcript" -> {
                val inner = ev.optJSONObject("user_transcript_event")
                val text = inner?.optString("transcript", "") ?: ev.optString("transcript", "")
                Ev.UserTranscript(text, true)
            }
            "agent_response" -> {
                val inner = ev.optJSONObject("agent_response_event")
                val text = inner?.optString("response", "") ?: ev.optString("response", "")
                Ev.AgentResponse(text)
            }
            "user_interrupted" -> Ev.Interrupted
            "ping" -> Ev.PingHandled
            else -> Ev.Other(t)
        }
    }

    /** The initiation payload — identical shape to the CLI. */
    fun initiationJson(): String = JSONObject()
        .put("type", "conversation_initiation_client_data")
        .put("source_info", JSONObject().put("source", "js_sdk").put("version", "1.42.0"))
        .toString()

    /** One outgoing mic chunk envelope (identical to CLI). */
    fun userAudioChunkJson(pcm: ByteArray): String = JSONObject()
        .put("user_audio_chunk", Base64.encodeToString(pcm, Base64.NO_WRAP))
        .toString()
}

class ElevenLabsEngine(
    private val mintSignedUrl: () -> String?
) : NovaRealtimeClient.Engine {

    override var onOwnerTranscript: ((String, Boolean) -> Unit)? = null
    override var onNovaTranscript: ((String, Boolean) -> Unit)? = null
    override var onInterrupted: (() -> Unit)? = null
    override var onDropped: (() -> Unit)? = null
    override var onError: ((String) -> Unit)? = null

    private var client: NovaLiveWss.Client? = null
    private var capture: NovaLiveAudio.Capture? = null
    private val player = NovaLiveAudio.Player()
    @Volatile private var closed = false
    @Volatile private var micEnabled = true
    private var pendingAgentText = StringBuilder()

    override fun createOffer(): String {
        val url = mintSignedUrl()
            ?: throw IllegalStateException(
                "could not mint an ElevenLabs signed URL (PC unreachable or ElevenLabs key/agent not configured)"
            )
        val c = NovaLiveWss.Client(url, subprotocol = "convai")
        c.onText = { text -> handleServerText(text) }
        c.onClose = { reason ->
            if (!closed) {
                try { onDropped?.invoke() } catch (ignored: Exception) { }
                try { onError?.invoke("ElevenLabs connection closed: $reason") } catch (ignored: Exception) { }
            }
        }
        c.connect(30000)
        client = c
        if (!c.sendText(ElevenLabsEvents.initiationJson())) {
            throw IllegalStateException("ElevenLabs connection closed during initiation")
        }
        val cap = NovaLiveAudio.Capture { block ->
            if (micEnabled && !closed) {
                c.sendText(ElevenLabsEvents.userAudioChunkJson(block))
            }
        }
        capture = cap
        cap.start()
        return "elevenlabs-wss"
    }

    override fun setRemoteAnswer(sdp: String) {
        // Local handshake already completed in createOffer; the
        // SDP seam value is informational for this engine.
    }

    override fun setMicEnabled(enabled: Boolean) {
        micEnabled = enabled
        capture?.muted = !enabled
    }

    override fun sendDataChannel(text: String) {
        // No data-channel semantics in the ConvAI protocol v1;
        // truncations ride audio flushes instead.
        try { client?.sendText(text) } catch (ignored: Exception) { }
    }

    override fun truncateResponse() {
        player.flush()
        pendingAgentText.setLength(0)
    }

    override fun close() {
        closed = true
        try { capture?.stop() } catch (ignored: Exception) { }
        capture = null
        try { player.release() } catch (ignored: Exception) { }
        try { client?.close() } catch (ignored: Exception) { }
        client = null
    }

    private fun handleServerText(raw: String) {
        when (val ev = ElevenLabsEvents.map(raw)) {
            is ElevenLabsEvents.Ev.Audio -> {
                if (ev.pcm.isNotEmpty()) player.write(ev.pcm)
            }
            is ElevenLabsEvents.Ev.UserTranscript -> {
                // A new owner turn closes the previous agent line.
                if (pendingAgentText.isNotEmpty()) {
                    try { onNovaTranscript?.invoke(pendingAgentText.toString(), true) } catch (ignored: Exception) { }
                    pendingAgentText.setLength(0)
                }
                if (ev.text.isNotBlank()) {
                    try { onOwnerTranscript?.invoke(ev.text, ev.isFinal) } catch (ignored: Exception) { }
                }
            }
            is ElevenLabsEvents.Ev.AgentResponse -> {
                if (ev.text.isNotEmpty()) {
                    pendingAgentText.append(ev.text)
                    try { onNovaTranscript?.invoke(pendingAgentText.toString(), false) } catch (ignored: Exception) { }
                }
            }
            is ElevenLabsEvents.Ev.Interrupted -> {
                player.flush()
                pendingAgentText.setLength(0)
                try { onInterrupted?.invoke() } catch (ignored: Exception) { }
            }
            is ElevenLabsEvents.Ev.PingHandled -> {
                // Transport-level ping frame handling lives in the
                // wss client (frame opcode 0x9); a JSON ping event
                // (some deployments) gets a pong reply.
                val id = try { JSONObject(raw).optJSONObject("ping_event")?.optString("event_id", "") ?: "" } catch (e: Exception) { "" }
                if (id.isNotEmpty()) {
                    try { client?.sendText(JSONObject().put("type", "pong").put("event_id", id).toString()) } catch (ignored: Exception) { }
                }
            }
            is ElevenLabsEvents.Ev.Other -> { /* initiation metadata/discarded events */ }
        }
    }
}
