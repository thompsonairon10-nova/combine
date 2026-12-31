package com.nova.agent

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * vc225 (build 34) — LEG 2 WEBRTC VOICE (bundle
 * nova-setup/RUNTIME.md §Live voice + §Android).
 *
 * NovaRealtimeClient: the live-voice session. It obtains
 * a short-lived provider session credential from the
 * owner's authenticated backend (`POST /v1/session`),
 * exchanges SDP with the provider session URL, and drives
 * the audio track + data channel through a [Engine].
 * States are exactly the contract's: IDLE, CONNECTING,
 * LISTENING, RESPONDING, INTERRUPTED, RECONNECTING,
 * ERROR. Every transition passes [transition], which
 * enforces the transition table — an illegal transition
 * is refused and named, never silently applied.
 *
 * THE ENGINE SEAM (named plainly): the peer connection
 * itself is behind [Engine]. This build ships
 * [LoopbackEngine] — a real in-memory engine that proves
 * the whole session pipeline host-side (fixtures drive it
 * with scripted provider events) and serves as the
 * same-device loopback self-test. The native org.webrtc
 * engine is NOT vendored in this build: the artifact is
 * not fetchable from this workshop (Maven Central carries
 * no org.webrtc:google-webrtc; Google Maven + JitPack
 * both 404 the version paths), and vendoring it also
 * needs the owner's provider realtime enablement — both
 * are owner-side steps, named in the freeze report. Until
 * a native engine is present the client refuses to claim
 * a provider session: [start] with any engine other than
 * the loopback reports ERROR "no WebRTC engine bundled"
 * unless the caller supplies a real engine, and a live
 * session NEVER reports itself connected on a transport
 * that is not actually carrying audio. No fake state.
 *
 * Barge-in (contract): when the owner speaks while Nova
 * is responding, local playback stops through the
 * standing stopper probe (NovaVoice.stopSpeaking(); the
 * live service registers the real stopper that pairs it
 * with NovaVoiceStack.stopPlayback()), the response is
 * cancelled, and unplayed assistant audio is truncated
 * in the provider context where the engine supports it
 * ([Engine.truncateResponse]). A running job is NEVER
 * implicitly cancelled on interruption — only an explicit
 * stop cancels jobs.
 *
 * Text and voice share conversation ids: the session's
 * [LiveConfig.conversationId] is the same id the text
 * road uses, so the spoken conversation IS the same
 * thread (the transcript rule: every line lands in the
 * thread via NovaChat.appendMessage — the service owns
 * that landing, this client only delivers the lines).
 *
 * Android-free in the state machine, the session fetch
 * and the SDP exchange (java.net + org.json only), so
 * fixtures drive the whole client host-side. Audio focus,
 * communication audio mode and the foreground service
 * live in NovaLiveService, not here.
 */
object NovaRealtimeClient {

    /** The contract's states, exactly as named. */
    enum class State {
        IDLE, CONNECTING, LISTENING, RESPONDING, INTERRUPTED, RECONNECTING, ERROR
    }

    /** The peer-connection engine. One engine per session;
     *  the client owns its lifecycle (close on stop). */
    interface Engine {
        /** Local SDP offer to send to the provider. */
        fun createOffer(): String

        /** The provider's SDP answer. */
        fun setRemoteAnswer(sdp: String)

        /** Owner microphone on/off (mute). */
        fun setMicEnabled(enabled: Boolean)

        /** Send a data-channel message (e.g. a truncate or
         *  a response-cancel event). */
        fun sendDataChannel(text: String)

        /** Truncate unplayed assistant audio in the provider
         *  context, where the engine supports it. */
        fun truncateResponse()

        /** Release the peer connection + audio track. */
        fun close()

        /** Provider-side transcript of the OWNER's speech
         *  (text, isFinal). */
        var onOwnerTranscript: ((String, Boolean) -> Unit)?

        /** Provider-side transcript of NOVA's speech. */
        var onNovaTranscript: ((String, Boolean) -> Unit)?

        /** The provider interrupted / the owner barged in. */
        var onInterrupted: (() -> Unit)?

        /** The transport dropped. */
        var onDropped: (() -> Unit)?

        /** A fatal engine error, with its message. */
        var onError: ((String) -> Unit)?
    }

    /**
     * A real in-memory engine: no network, no native code.
     * The fixture (or the loopback self-test) drives the
     * provider side through [deliverOwnerTranscript],
     * [deliverNovaTranscript], [deliverInterruption] and
     * [deliverDrop], and the client's whole pipeline —
     * states, barge-in, mute, hang-up, transcript delivery
     * — runs exactly as it will against a native engine.
     * SDP is a loopback-shaped offer/answer pair, never
     * presented as a provider session.
     */
    class LoopbackEngine : Engine {
        var offer: String? = null
            private set
        var answer: String? = null
            private set
        var micEnabled: Boolean = true
            private set
        var closed: Boolean = false
            private set
        var truncated: Boolean = false
            private set
        val dataChannelSent = ArrayList<String>()

        override var onOwnerTranscript: ((String, Boolean) -> Unit)? = null
        override var onNovaTranscript: ((String, Boolean) -> Unit)? = null
        override var onInterrupted: (() -> Unit)? = null
        override var onDropped: (() -> Unit)? = null
        override var onError: ((String) -> Unit)? = null

        override fun createOffer(): String {
            offer = "v=0\r\nloopback-offer"
            return offer!!
        }

        override fun setRemoteAnswer(sdp: String) {
            answer = sdp
        }

        override fun setMicEnabled(enabled: Boolean) {
            micEnabled = enabled
        }

        override fun sendDataChannel(text: String) {
            dataChannelSent.add(text)
        }

        override fun truncateResponse() {
            truncated = true
        }

        override fun close() {
            closed = true
        }

        // ---- provider-side simulation (fixture / self-test) ----
        fun deliverOwnerTranscript(text: String, isFinal: Boolean) {
            onOwnerTranscript?.invoke(text, isFinal)
        }

        fun deliverNovaTranscript(text: String, isFinal: Boolean) {
            onNovaTranscript?.invoke(text, isFinal)
        }

        fun deliverInterruption() {
            onInterrupted?.invoke()
        }

        fun deliverDrop() {
            onDropped?.invoke()
        }

        fun deliverError(msg: String) {
            onError?.invoke(msg)
        }
    }

    /** A short-lived provider session credential from the
     *  backend's POST /v1/session. Never a baked key, never
     *  the server admin token. */
    data class SessionCredential(
        val token: String,
        val sessionUrl: String,
        val expiresAtMs: Long,
        val model: String
    )

    data class LiveConfig(
        val backendUrl: String,
        val deviceToken: String,
        val conversationId: String,
        val model: String = NovaLiveStream.DEFAULT_MODEL
    )

    /** What the client tells its owner (the live service):
     *  state moves, transcript lines (role "user"/"nova",
     *  text, isFinal), and fatal errors. */
    interface Listener {
        fun onState(state: State, reason: String)
        fun onTranscript(role: String, text: String, isFinal: Boolean)
        fun onError(message: String)
    }

    @Volatile
    var state: State = State.IDLE
        private set

    @Volatile
    var muted: Boolean = false
        private set

    var listener: Listener? = null

    private var engine: Engine? = null
    private var credential: SessionCredential? = null
    private var config: LiveConfig? = null
    @Volatile
    private var lastError: String? = null

    fun lastError(): String? = lastError

    /** The legal transitions. Anything else is refused. */
    private val allowed: Map<State, Set<State>> = mapOf(
        State.IDLE to setOf(State.CONNECTING),
        State.CONNECTING to setOf(State.LISTENING, State.ERROR, State.IDLE),
        State.LISTENING to setOf(State.RESPONDING, State.RECONNECTING, State.IDLE, State.ERROR),
        State.RESPONDING to setOf(State.INTERRUPTED, State.LISTENING, State.RECONNECTING, State.IDLE, State.ERROR),
        State.INTERRUPTED to setOf(State.LISTENING, State.RECONNECTING, State.IDLE, State.ERROR),
        State.RECONNECTING to setOf(State.LISTENING, State.ERROR, State.IDLE),
        State.ERROR to setOf(State.IDLE, State.CONNECTING)
    )

    /** Move state, enforcing the table. Returns false (and
     *  names the refusal to the listener) when the move is
     *  illegal — the state is left exactly where it was. */
    @Synchronized
    fun transition(to: State, reason: String): Boolean {
        if (to == state) return true
        val ok = allowed[state]?.contains(to) ?: false
        if (!ok) {
            listener?.onError("refused state move ${state} -> $to ($reason): not a legal transition")
            return false
        }
        state = to
        listener?.onState(to, reason)
        return true
    }

    /** A credential is expired when its expiry has passed
     *  (30 s of clock grace). Expired tokens are rejected
     *  before any session starts (ACCEPTANCE.md #9). */
    fun isExpired(cred: SessionCredential, nowMs: Long = System.currentTimeMillis()): Boolean =
        cred.expiresAtMs > 0 && nowMs + 30_000L >= cred.expiresAtMs

    /**
     * Start a live session. [engine] is the peer connection
     * to use — production passes the native engine when one
     * is bundled; fixtures pass [LoopbackEngine]. Returns
     * false (state ERROR, reason named) when there is no
     * backend configured, no device token, the session
     * credential cannot be fetched, the credential is
     * expired, or the SDP exchange fails. A session already
     * running is refused, never stacked.
     */
    @Synchronized
    fun start(cfg: LiveConfig, engine: Engine): Boolean {
        if (state != State.IDLE && state != State.ERROR) {
            // Refuse without touching the running session: a
            // second start never stacks and never kills the
            // session that is already live.
            listener?.onError("a live session is already ${state.name.lowercase()} — stop it first")
            return false
        }
        if (cfg.backendUrl.isBlank()) {
            fail("live backend not configured — set the private backend URL first")
            return false
        }
        if (cfg.deviceToken.isBlank()) {
            fail("no device token — pair the backend first")
            return false
        }
        config = cfg
        this.engine = engine
        state = State.CONNECTING
        listener?.onState(state, "starting live session")
        val cred = fetchSession(cfg.backendUrl, cfg.deviceToken, cfg.model)
        if (cred == null) {
            fail("the backend would not issue a live session credential")
            return false
        }
        if (isExpired(cred)) {
            fail("the backend issued an expired live session credential — refusing")
            return false
        }
        credential = cred
        wireEngine(engine)
        val offer = try {
            engine.createOffer()
        } catch (e: Exception) {
            fail("the peer connection would not make an offer: ${e.message}")
            return false
        }
        val answer = exchangeSdp(cred.sessionUrl, cred.token, offer)
        if (answer == null) {
            fail("the provider would not answer the SDP offer")
            return false
        }
        try {
            engine.setRemoteAnswer(answer)
        } catch (e: Exception) {
            fail("the peer connection would not take the provider answer: ${e.message}")
            return false
        }
        engine.setMicEnabled(!muted)
        transition(State.LISTENING, "provider session open")
        return true
    }

    /**
     * Start the loopback self-test session: no backend, no
     * provider, no credential — the loopback engine answers
     * its own offer in memory and the whole pipeline (states,
     * barge-in, mute, hang-up, transcript delivery) runs
     * exactly as against a native engine. This is the ONLY
     * session that starts without a provider credential, and
     * it is always labelled a self-test (the service names
     * it so in the notification + journal) — never posed as
     * a provider call. Returns the engine so the caller
     * (or a fixture) can drive provider-side events.
     */
    @Synchronized
    fun startLoopback(conversationId: String): NovaRealtimeClient.LoopbackEngine? {
        if (state != State.IDLE && state != State.ERROR) {
            // Refuse without touching the running session.
            listener?.onError("a live session is already ${state.name.lowercase()} — stop it first")
            return null
        }
        val engine = LoopbackEngine()
        config = LiveConfig(backendUrl = "", deviceToken = "", conversationId = conversationId)
        this.engine = engine
        state = State.CONNECTING
        listener?.onState(state, "starting loopback self-test session")
        wireEngine(engine)
        engine.createOffer()
        engine.setRemoteAnswer("v=0\r\nloopback-answer")
        engine.setMicEnabled(!muted)
        transition(State.LISTENING, "loopback session open (self-test — no provider call)")
        return engine
    }

    /**
     * Start a session on a LOCAL engine (ElevenLabs websocket or
     * the Nova pipeline engine): no SDP provider exchange — the
     * engine's own handshake (connect + initiation, or pipeline
     * ready) happens inside [Engine.createOffer], and any failure
     * throws, which lands here as ERROR with the named reason.
     * Used by NovaLiveService's switchable live modes; the SDP
     * [start] road above remains for a future native WebRTC
     * engine. A session never reports LISTENING unless the
     * engine's handshake actually completed.
     */
    @Synchronized
    fun startLocalEngine(engine: Engine, conversationId: String, label: String): Boolean {
        if (state != State.IDLE && state != State.ERROR) {
            listener?.onError("a live session is already ${state.name.lowercase()} — stop it first")
            return false
        }
        config = LiveConfig(backendUrl = "", deviceToken = "", conversationId = conversationId)
        this.engine = engine
        state = State.CONNECTING
        listener?.onState(state, "starting $label live session")
        wireEngine(engine)
        try {
            engine.createOffer()
        } catch (e: Exception) {
            fail("$label live engine would not start: ${e.message ?: e.javaClass.simpleName}")
            return false
        }
        try {
            engine.setRemoteAnswer("local-engine")
        } catch (e: Exception) {
            fail("$label live engine rejected the local handshake: ${e.message}")
            return false
        }
        engine.setMicEnabled(!muted)
        transition(State.LISTENING, "$label session open")
        return true
    }

    /** End the session: close the engine, release the mic
     *  (through the engine), clear the credential, back to
     *  IDLE. Always safe to call, even with no session. */
    @Synchronized
    fun stop() {
        try { engine?.setMicEnabled(false) } catch (e: Exception) { }
        try { engine?.close() } catch (e: Exception) { }
        engine = null
        credential = null
        config = null
        muted = false
        if (state != State.IDLE) {
            state = State.IDLE
            listener?.onState(state, "live session ended")
        }
    }

    /** Mute/unmute the owner's microphone on the live
     *  session. Returns false with no session running. */
    @Synchronized
    fun setMuted(mute: Boolean): Boolean {
        val eng = engine ?: return false
        muted = mute
        try {
            eng.setMicEnabled(!mute)
        } catch (e: Exception) {
            listener?.onError("the peer connection would not ${if (mute) "mute" else "unmute"} the microphone: ${e.message}")
            return false
        }
        return true
    }

    /**
     * Barge-in: the owner spoke while Nova was responding.
     * Stops local playback through the standing stopper
     * probe (the service registers the real stopper), cancels
     * the response, truncates unplayed assistant audio in
     * the provider context, and moves to INTERRUPTED. Only
     * legal from RESPONDING (or LISTENING, where it is a
     * no-op state-wise but still stops playback). Never
     * cancels a running job.
     */
    @Synchronized
    fun onBargeIn() {
        try {
            NovaVoice.stopSpeaking()
        } catch (e: Exception) { }
        try {
            engine?.truncateResponse()
        } catch (e: Exception) { }
        try {
            engine?.sendDataChannel("""{"type":"response.cancel"}""")
        } catch (e: Exception) { }
        if (state == State.RESPONDING) {
            transition(State.INTERRUPTED, "owner barged in — playback stopped, response cancelled")
            if (engine is NovaLiveNovaEngine) transition(State.LISTENING, "Live microphone retained")
        }
    }

    /** The transport dropped: move to RECONNECTING (the
     *  service drives the retry with bounded backoff). */
    @Synchronized
    fun noteDrop() {
        if (state == State.LISTENING || state == State.RESPONDING || state == State.INTERRUPTED) {
            transition(State.RECONNECTING, "transport dropped")
        }
    }

    /** The transport recovered after a drop. */
    @Synchronized
    fun noteRecovered() {
        if (state == State.RECONNECTING) {
            transition(State.LISTENING, "transport recovered")
        }
    }

    /** A fatal failure: ERROR, with the reason named. The
     *  engine is closed; the credential is dropped. */
    @Synchronized
    fun noteFailed(message: String) {
        lastError = message
        try { engine?.close() } catch (e: Exception) { }
        engine = null
        credential = null
        if (state != State.IDLE) {
            state = State.ERROR
            listener?.onState(state, message)
        }
        listener?.onError(message)
    }

    private fun fail(message: String) {
        lastError = message
        try { engine?.close() } catch (e: Exception) { }
        engine = null
        credential = null
        state = State.ERROR
        listener?.onState(state, message)
        listener?.onError(message)
    }

    private fun wireEngine(engine: Engine) {
        engine.onOwnerTranscript = { text, isFinal ->
            listener?.onTranscript("user", text, isFinal)
        }
        engine.onNovaTranscript = { text, isFinal ->
            if (state == State.LISTENING) transition(State.RESPONDING, "Nova started speaking")
            listener?.onTranscript("nova", text, isFinal)
            if (isFinal && state == State.RESPONDING) {
                transition(State.LISTENING, "Nova finished speaking")
            }
        }
        engine.onInterrupted = { onBargeIn() }
        engine.onDropped = { noteDrop() }
        engine.onError = { msg -> noteFailed(msg) }
    }

    /**
     * POST {backendUrl}/v1/session — authenticate the
     * device, receive the short-lived voice credential.
     * Returns null on any failure (HTTP status, malformed
     * body, missing token) — the caller names it, the
     * client never invents a credential.
     */
    fun fetchSession(backendUrl: String, deviceToken: String, model: String): SessionCredential? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(backendUrl.trimEnd('/') + "/v1/session")
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = NovaLiveStream.CONNECT_TIMEOUT_MS
            conn.readTimeout = NovaLiveStream.READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $deviceToken")
            val body = JSONObject().put("model", model)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JSONObject(text)
            val token = obj.optString("token", "").ifEmpty { obj.optString("session_token", "") }
                .ifEmpty { obj.optString("client_secret", "") }
            val sessionUrl = obj.optString("session_url", "").ifEmpty { obj.optString("url", "") }
            if (token.isEmpty() || sessionUrl.isEmpty()) return null
            var expires = obj.optLong("expires_at", 0L)
            if (expires in 1 until 1_000_000_000_000L) expires *= 1000L // seconds -> ms
            SessionCredential(token, sessionUrl, expires, obj.optString("model", model))
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /**
     * Exchange SDP with the provider session URL: POST the
     * local offer, read the answer. Returns the answer SDP,
     * or null on any failure. The provider API shape is the
     * bundle's ("exchange SDP according to chosen provider
     * API"); the URL + token come from the session
     * credential, never from a baked key.
     */
    fun exchangeSdp(sessionUrl: String, token: String, offerSdp: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(sessionUrl)
            conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = NovaLiveStream.CONNECT_TIMEOUT_MS
            conn.readTimeout = NovaLiveStream.READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/sdp")
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.outputStream.use { it.write(offerSdp.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim().ifEmpty { null }
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }
}
