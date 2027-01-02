package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Nova-brain live engine — Mode 2 of the phone live loop.
 * The same engine seam as the ElevenLabs mode, a different
 * brain: mic → VAD segments → her existing hearing leg
 * (`NovaVoiceStack.transcribe`, on-device Whisper) → a real
 * Nova chat turn (`NovaChat.sendUser`, full memory + tools)
 * → her existing TTS road (`NovaVoiceStack.speak`, sentence
 * chunked). Barge-in: energy in the mic while she speaks
 * stops playback through the standing stop pair and cancels
 * the rest of the reply — a running chat job is never
 * cancelled by interruption.
 *
 * The turn pipeline is a pure core ([Pipeline]) over injected
 * lambdas so fixtures drive it host-side; the Android engine
 * wires the real roads.
 */
object NovaLivePipeline {

    /**
     * One spoken turn: segment WAV in, reply spoken.
     * Returns true when a reply was produced and spoken.
     * Blank transcript = no speech, no turn, no error.
     * Hear failure = false with [lastError] naming it —
     * never a fabricated reply.
     */
    class Pipeline(
        private val transcribe: (File) -> String?,
        private val askNova: (String) -> String?,
        private val speak: (String) -> Boolean,
        private val stopSpeaking: () -> Unit
    ) {
        @Volatile var lastError: String? = null
            private set
        @Volatile var cancelled: Boolean = false
            private set

        fun beginRecognition() { cancelled = false }

        fun cancel() {
            cancelled = true
            try { stopSpeaking() } catch (ignored: Exception) { }
        }

        /**
         * Handle one VAD segment. [onUserLine] fires with the
         * final transcript; [onNovaLine] fires per spoken
         * sentence (interim) and once more final with the full
         * reply. [bargeIn] is polled between sentences: when
         * it fires, remaining sentences are dropped.
         */
        fun handleSegment(
            wav: File,
            onUserLine: (String) -> Unit,
            onNovaLine: (String, Boolean) -> Unit,
            bargeIn: () -> Boolean
        ): Boolean {
            cancelled = false
            lastError = null
            val transcript = NovaClipRetry.transcribe(wav, { !cancelled && !bargeIn() }, transcribe)
            if (transcript.isNullOrBlank()) {
                lastError = "no speech heard in that segment"
                return false
            }
            return handleText(transcript, onUserLine, onNovaLine, bargeIn)
        }

        fun handleText(transcript: String, onUserLine: (String) -> Unit,
                       onNovaLine: (String, Boolean) -> Unit, bargeIn: () -> Boolean): Boolean {
            if (cancelled || bargeIn()) return false
            lastError = null
            val text = transcript.trim()
            try { onUserLine(text) } catch (ignored: Exception) { }
            val reply = try { askNova(text) } catch (e: Exception) { null }
            if (reply.isNullOrBlank()) {
                lastError = "Nova did not answer that turn"
                return false
            }
            val sentences = NovaElevenLabs.sentenceChunks(reply)
            val shown = StringBuilder()
            var spoken = false
            for (sentence in sentences) {
                if (cancelled || bargeIn()) {
                    try { stopSpeaking() } catch (ignored: Exception) { }
                    break
                }
                if (shown.isNotEmpty()) shown.append(' ')
                shown.append(sentence)
                try { onNovaLine(shown.toString(), false) } catch (ignored: Exception) { }
                val ok = try { speak(sentence) } catch (e: Exception) { false }
                if (ok) spoken = true
            }
            if (cancelled) return spoken
            try { onNovaLine(reply, true) } catch (ignored: Exception) { }
            return spoken
        }
    }
}

class NovaLiveNovaEngine(private val ctx: Context) : NovaRealtimeClient.Engine {

    override var onOwnerTranscript: ((String, Boolean) -> Unit)? = null
    override var onNovaTranscript: ((String, Boolean) -> Unit)? = null
    override var onInterrupted: (() -> Unit)? = null
    override var onDropped: (() -> Unit)? = null
    override var onError: ((String) -> Unit)? = null

    private val vad = NovaLiveAudio.Vad()
    private val pipeline = NovaLivePipeline.Pipeline(
        transcribe = { wav -> NovaVoiceStack.transcribe(ctx, wav) },
        askNova = { text -> askNovaTurn(text) },
        speak = { sentence -> NovaVoiceStack.speak(ctx, sentence) != null },
        stopSpeaking = { try { NovaVoiceStack.stopPlayback() } catch (ignored: Exception) { } }
    )
    private var capture: NovaLiveAudio.Capture? = null
    @Volatile private var closed = false
    @Volatile private var micEnabled = true
    private val interrupt = NovaLiveAudio.Interruption()
    private var overlap = false
    private var cut = false
    private var queued: Pair<ByteArray, Boolean>? = null

    private var segmentFile: File? = null
    private var worker: Thread? = null
    @Volatile private var turnBusy = false

    private val sessionChat = NovaChat.activeChat().optString("id")
    private var androidEar: NovaAndroidEar? = null

    private fun startAndroidEar() {
        val ear = NovaAndroidEar(ctx,
            { !closed && micEnabled && !turnBusy },
            receive@{ text ->
                if (closed || !micEnabled) return@receive
                pipeline.beginRecognition()
                turnBusy = true
                worker = Thread({
                    try {
                        pipeline.handleText(text, { onOwnerTranscript?.invoke(it,true) },
                            { line, final -> onNovaTranscript?.invoke(line,final) },
                            { closed || pipeline.cancelled })
                    } finally {
                        turnBusy = false
                        if (!closed && micEnabled) androidEar?.listen(350)
                    }
                }, "nova-android-voice").apply { start() }
            }, { reason -> onError?.invoke(reason) })
        check(ear.available()) { "Neither local Whisper nor Android speech recognition is available" }
        androidEar = ear
        ear.listen()
    }

    override fun createOffer(): String {
        val earReady = try {
            val rec = NovaVoiceStack.record(ctx)
            rec.hearReady
        } catch (e: Exception) { false }
        if (!earReady) {
            startAndroidEar()
            return "nova-android-speech"
        }
        closed = false
        vad.reset()
        val cap = NovaLiveAudio.Capture { block -> onMicBlock(block) }
        capture = cap
        cap.muted = !micEnabled
        try { cap.start() } catch (_: Exception) {
            runCatching { cap.stop() }
            capture = null
            startAndroidEar()
            return "nova-android-speech"
        }
        return "nova-local-pipeline"
    }

    override fun setRemoteAnswer(sdp: String) {
        // Local handshake completed in createOffer.
    }

    override fun setMicEnabled(enabled: Boolean) {
        micEnabled = enabled
        if (enabled) androidEar?.listen() else androidEar?.pause()
        capture?.muted = !enabled
        if (!enabled) { NovaVoiceStack.holdLive(false); synchronized(this) { queued = null } }
    }

    override fun sendDataChannel(text: String) {
        // No data-channel semantics in the local pipeline.
    }

    override fun truncateResponse() {
        pipeline.cancel()
    }

    override fun close() {
        closed = true
        androidEar?.pause()
        try { pipeline.cancel() } catch (ignored: Exception) { }
        try { capture?.stop() } catch (ignored: Exception) { }
        capture = null
    }

    private fun onMicBlock(block: ByteArray) {
        if (closed || !micEnabled) return
        val held = NovaVoiceStack.liveHeld()
        val playing = held || NovaVoiceStack.livePlaying()
        val rms = NovaLiveAudio.rmsPcm16(block)
        val aec = capture?.echoEnabled == true
        if (!vad.inSpeech()) {
            if (playing && !aec && rms < 1800) return
            overlap = playing
        }
        val ms = (block.size / 32).coerceAtLeast(1)
        if (overlap && !cut) {
            interrupt.feed(rms, ms, held)
            if (!held && interrupt.pause()) NovaVoiceStack.holdLive(true)
            if (interrupt.interrupt() && (aec || interrupt.confirmedAfterPause())) {
                cut = true
                onInterrupted?.invoke() ?: pipeline.cancel()
            }
        }
        if (vad.accept(block, ms) == NovaLiveAudio.VadEvent.SEGMENT_READY) {
            val pcm = vad.lastSegment
            val take = !overlap || cut
            if (!cut) NovaVoiceStack.holdLive(false)
            interrupt.reset()
            overlap = false
            cut = false
            if (take && pcm.isNotEmpty()) dispatchSegment(pcm, vad.lastSegmentContinued)
        }
    }

    @Synchronized private fun dispatchSegment(pcm: ByteArray, continued: Boolean) {
        if (closed || !micEnabled) return
        if (turnBusy) {
            queued = pcm to continued
            return
        }
        val dir = ctx.cacheDir ?: return
        turnBusy = true
        val file = File(dir, "nova-live-segment-${System.currentTimeMillis()}.wav")
        try {
            file.writeBytes(NovaLiveAudio.wavBytes(pcm))
        } catch (e: Exception) {
            turnBusy = false
            try { onError?.invoke("could not stage the recording: ${e.message}") } catch (ignored: Exception) { }
            return
        }
        segmentFile = file
        worker = Thread({
            try {
                val prefix = if (continued) "" else ""
                val ok = pipeline.handleSegment(
                    file,
                    onUserLine = { text ->
                        try { onOwnerTranscript?.invoke(text, true) } catch (ignored: Exception) { }
                    },
                    onNovaLine = { text, isFinal ->
                        try { onNovaTranscript?.invoke(text, isFinal) } catch (ignored: Exception) { }
                    },
                    bargeIn = { closed || pipeline.cancelled }
                )
                if (!ok && pipeline.lastError != null && pipeline.lastError != "no speech heard in that segment") {
                    try { onError?.invoke(pipeline.lastError!!) } catch (ignored: Exception) { }
                }
                try { if (continued) { /* continuation segments join by transcript order in the thread */ } } catch (ignored: Exception) { }
            } finally {
                try { file.delete() } catch (ignored: Exception) { }
                synchronized(this@NovaLiveNovaEngine) {
                    turnBusy = false
                    val next = queued
                    queued = null
                    if (next != null) dispatchSegment(next.first, next.second)
                }
            }
        }, "nova-live-turn").apply { isDaemon = true }
        worker?.start()
    }

    /**
     * One real Nova turn: send the transcript through the
     * standing chat road, then watch the thread for her new
     * reply by immutable message ID, waiting
     * until it settles. Returns the full reply text, or null
     * on timeout (named by the caller, never fabricated).
     */
    private fun askNovaTurn(text: String): String? {
        val chat = sessionChat
        if (closed || NovaChat.activeChat().optString("id") != chat) return null
        val inbox = NovaVoiceInbox(NovaChat.messages())
        val owner = try { NovaChat.sendTrackedVoice(text, chat) } catch (_: Exception) { return null }
        if (owner.isBlank()) return null
        var last: NovaVoiceInbox.Reply? = null
        var stablePolls = 0
        val deadline = System.currentTimeMillis() + 180_000L
        while (System.currentTimeMillis() < deadline && !closed && !pipeline.cancelled) {
            try { Thread.sleep(500) } catch (_: InterruptedException) { return null }
            if (closed || pipeline.cancelled || NovaChat.activeChat().optString("id") != chat) return null
            val rows = NovaChat.messages()
            if (inbox.latestOwner(rows) != owner) return null
            val now = inbox.next(rows, owner)
            stablePolls = if (now != null && now == last) stablePolls + 1 else 0
            if (now != null && stablePolls >= 3) return now.text
            last = now
        }
        return null
    }
}
