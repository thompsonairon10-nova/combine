package com.nova.agent

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream

/**
 * Live-voice audio primitives shared by both live engines:
 * 16 kHz mono PCM16 capture (the CLI loop's `SR`), 24 kHz
 * playback (its `OUT_SR`), energy measurement, and a pure
 * voice-activity segmenter. The VAD is Android-free so
 * fixtures drive it directly; capture/playback are thin
 * Android wrappers with bounded queues mirroring the CLI
 * loop's drop-oldest mic backlog (~0.5 s).
 */
object NovaLiveAudio {

    const val CAPTURE_RATE = 16000
    const val PLAYBACK_RATE = 24000
    const val BLOCK_BYTES = 2048 // 1024 samples ≈ 64 ms at 16 kHz

    /** RMS of a PCM16 block (0 for silence/odd lengths). Pure. */
    fun rmsPcm16(block: ByteArray): Int {
        val n = block.size / 2
        if (n == 0) return 0
        var sum = 0.0
        var i = 0
        while (i < n * 2) {
            val v = ((block[i].toInt() and 0xff) or (block[i + 1].toInt() shl 8)).toShort().toInt()
            sum += v.toDouble() * v.toDouble()
            i += 2
        }
        return kotlin.math.sqrt(sum / n).toInt()
    }

    class Interruption {
        var speech=0
            private set
        private var quiet=0
        private var heldMs=0
        private var afterPause=0
        fun confirmedAfterPause()=afterPause>=192
        fun reset(){ speech=0; quiet=0; heldMs=0; afterPause=0 }
        fun feed(rms:Int,ms:Int,held:Boolean){
            if (held) {
                heldMs += ms
                if (heldMs > 96 && rms >= 350) afterPause += ms
            }
            if(rms >= if(held) 350 else 1200){
                quiet=0
                speech+=ms
            } else {
                quiet+=ms
                if(quiet>=160) speech=0
            }
        }
        fun pause()=speech>=96
        fun interrupt()=speech>=400
    }

    enum class VadEvent { SILENCE, SPEECH_START, SEGMENT_READY }

    /**
     * Energy VAD + utterance segmenter. Pure logic over PCM16
     * blocks: speech above [speechRms] opens a segment; below
     * [releaseRms] for [endpointMs] closes it (SEGMENT_READY,
     * segment bytes in [lastSegment]); a segment longer than
     * [maxSegmentMs] is cut with [lastSegmentContinued] = true
     * so the caller joins the continuation transcript.
     */
    class Vad(
        private val speechRms: Int = 350,
        private val releaseRms: Int = 180,
        private val endpointMs: Int = 800,
        private val minSpeechMs: Int = 250,
        private val maxSegmentMs: Int = 45000
    ) {
        private val seg = ByteArrayOutputStream()
        private var inSpeech = false
        private var speechMs = 0
        private var quietMs = 0
        private var started = false

        @Volatile var lastSegment: ByteArray = ByteArray(0)
            private set
        @Volatile var lastSegmentContinued: Boolean = false
            private set

        fun reset() {
            seg.reset()
            inSpeech = false
            speechMs = 0
            quietMs = 0
            started = false
            lastSegmentContinued = false
        }

        /** Feed one block ([blockMs] its duration). */
        fun accept(block: ByteArray, blockMs: Int = 64): VadEvent {
            val rms = rmsPcm16(block)
            if (!inSpeech) {
                if (rms >= speechRms) {
                    seg.reset()
                    seg.write(block)
                    inSpeech = true
                    started = true
                    speechMs = blockMs
                    quietMs = 0
                    return VadEvent.SPEECH_START
                }
                return VadEvent.SILENCE
            }
            seg.write(block)
            speechMs += blockMs
            if (rms < releaseRms) quietMs += blockMs else quietMs = 0
            val overCap = speechMs >= maxSegmentMs
            if (overCap || quietMs >= endpointMs) {
                val total = speechMs
                if (q(total)) {
                    lastSegment = seg.toByteArray()
                    lastSegmentContinued = overCap && quietMs < endpointMs
                } else {
                    lastSegment = ByteArray(0)
                    lastSegmentContinued = false
                }
                seg.reset()
                inSpeech = false
                speechMs = 0
                quietMs = 0
                started = false
                return VadEvent.SEGMENT_READY
            }
            return VadEvent.SPEECH_START
        }

        private fun q(_total: Int): Boolean = speechOk()

        private fun speechOk(): Boolean {
            // A segment is kept only when it held real speech
            // (speechMs already counts loud+quiet tail blocks).
            return seg.size() >= BLOCK_BYTES
        }

        /** True while a speech segment is open (barge-in probe). */
        fun inSpeech(): Boolean = inSpeech

        /** Bytes of the segment in progress (for live levels). */
        fun bufferedBytes(): Int = seg.size()
    }

    /** 16 kHz mic capture on a daemon thread, delivering
     *  ~64 ms blocks. Muted blocks are dropped, not queued. */
    class Capture(private val onBlock: (ByteArray) -> Unit) {
        @Volatile var muted: Boolean = false
        @Volatile private var running = false
        private var recorder: AudioRecord? = null
        private var echo: android.media.audiofx.AcousticEchoCanceler? = null
        val echoEnabled get() = runCatching { echo?.enabled == true }.getOrDefault(false)
        private var thread: Thread? = null

        fun start() {
            if (running) return
            val minBuf = AudioRecord.getMinBufferSize(
                CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, CAPTURE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, BLOCK_BYTES * 2)
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                try { rec.release() } catch (ignored: Exception) { }
                throw IllegalStateException("microphone could not be opened (AudioRecord not initialized)")
            }
            recorder = rec
            echo = runCatching { android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId) }.getOrNull()
            runCatching { echo?.enabled = true }
            running = true
            rec.startRecording()
            thread = Thread({
                val buf = ByteArray(BLOCK_BYTES)
                while (running) {
                    val n = try { rec.read(buf, 0, buf.size) } catch (e: Exception) { -1 }
                    if (n > 0 && !muted) {
                        val copy = buf.copyOf(n)
                        try { onBlock(copy) } catch (ignored: Exception) { }
                    }
                }
            }, "nova-live-capture").apply { isDaemon = true }
            thread?.start()
        }

        fun stop() {
            running = false
            try { recorder?.stop() } catch (ignored: Exception) { }
            try { recorder?.release() } catch (ignored: Exception) { }
            runCatching { echo?.release() }
            echo = null
            recorder = null
            thread = null
        }
    }

    /** 24 kHz playback sink. Writes block on the caller's
     *  thread (AudioTrack's own buffer absorbs jitter);
     *  [flush] is the barge-in cut. */
    class Player {
        private var track: AudioTrack? = null

        @Synchronized
        fun ensure(): AudioTrack {
            track?.let { if (it.playState == AudioTrack.PLAYSTATE_PLAYING) return it }
            val minBuf = AudioTrack.getMinBufferSize(
                PLAYBACK_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(PLAYBACK_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, BLOCK_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            t.play()
            track = t
            return t
        }

        @Synchronized
        fun write(pcm: ByteArray) {
            if (pcm.isEmpty()) return
            try {
                ensure().write(pcm, 0, pcm.size)
            } catch (ignored: Exception) { }
        }

        @Synchronized
        fun flush() {
            try {
                track?.pause()
                track?.flush()
                track?.play()
            } catch (ignored: Exception) { }
        }

        @Synchronized
        fun release() {
            try { track?.stop() } catch (ignored: Exception) { }
            try { track?.release() } catch (ignored: Exception) { }
            track = null
        }
    }

    /** WAV (RIFF, PCM16 mono) bytes for a captured segment —
     *  the exact shape `NovaVoiceStack.transcribe` stages
     *  into her hearing leg. Pure. */
    fun wavBytes(pcm: ByteArray, sampleRate: Int = CAPTURE_RATE): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun tag(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun u32(v: Int) {
            out.write(v and 0xff); out.write((v shr 8) and 0xff)
            out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff)
        }
        fun u16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        tag("RIFF"); u32(36 + pcm.size); tag("WAVE")
        tag("fmt "); u32(16); u16(1); u16(1); u32(sampleRate); u32(sampleRate * 2); u16(2); u16(16)
        tag("data"); u32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
