package com.nova.agent

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger

/**
 * NovaJarvisVoice — JARVIS's own ElevenLabs voice selection, preview and
 * streaming speech. The voice id lives under its OWN settings key
 * ([KEY]) so Nova's standing voice ([NovaElevenLabs.VOICE_ID_KEY]) is
 * never changed here. Credentials are reused securely through Nova's
 * existing ElevenLabs road (the baked key + her Linux voice job); no key
 * is read, shown, stored or logged here and no credits are ever bought.
 */
object NovaJarvisVoice {

    /** Settings key of the JARVIS-only voice id. */
    const val KEY = "jarvisVoiceId"

    const val SAMPLE_TEXT =
        "JARVIS online. God's Eye View engine ready. Live public feeds connected."

    private val generation = AtomicInteger(0)

    @Volatile
    var speaking: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    /** The JARVIS voice id: its own stored pick, else Nova's current voice. */
    fun voiceId(): String {
        val stored = try {
            NovaStore.settings().optString(KEY, "").trim()
        } catch (e: Exception) {
            ""
        }
        return if (validId(stored)) stored else NovaElevenLabs.voiceId()
    }

    fun validId(id: String): Boolean =
        id.isNotEmpty() && id.length <= 64 && Regex("[A-Za-z0-9_-]+").matches(id)

    /** Pick JARVIS's voice (never touches Nova's own voice). */
    fun setVoiceId(id: String): Boolean {
        val clean = id.trim()
        if (!validId(clean)) return false
        return try {
            NovaStore.settings().put(KEY, clean)
            NovaStore.saveNow()
            NovaJournal.logAction("JARVIS ElevenLabs voice selected (JARVIS settings only)", "done")
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Clear the JARVIS override so JARVIS follows Nova's current voice. */
    fun useNovaVoice(): Boolean = try {
        NovaStore.settings().remove(KEY)
        NovaStore.saveNow()
        true
    } catch (e: Exception) {
        false
    }

    /** Plain name for a voice id (premade shelf name, Nova's voice, or the id). */
    fun voiceName(id: String): String {
        NovaElevenLabs.freeVoiceName(id)?.let { return it }
        if (id == NovaElevenLabs.voiceId()) {
            NovaElevenLabs.freeVoiceName(id)?.let { return "$it (Nova's voice)" }
            return "Same as Nova's current voice"
        }
        return "Voice " + id.take(6) + "…"
    }

    /** True when JARVIS is following Nova's current voice (no override). */
    fun followsNova(): Boolean {
        val stored = try { NovaStore.settings().optString(KEY, "").trim() } catch (e: Exception) { "" }
        return !validId(stored)
    }

    /** Preview [voiceId] through the one existing ElevenLabs road. */
    fun preview(ctx: Context, voiceId: String): Boolean {
        lastError = null
        val served = try {
            NovaVoiceStack.speakInVoice(ctx, SAMPLE_TEXT, voiceId)
        } catch (e: Exception) {
            null
        }
        if (served == null) {
            lastError = NovaElevenLabs.lastError ?: "JARVIS voice could not serve just now"
            return false
        }
        return true
    }

    /**
     * Streaming speech: chunk by chunk through the existing ElevenLabs
     * road, so audio starts as soon as the first chunk is ready and a stop
     * interrupts both the playing chunk and every later one. Not chunked
     * into one growing buffer — each sentence is synthesized then played.
     */
    fun speakStreaming(ctx: Context, text: String, onChunk: ((String) -> Unit)? = null, onDone: ((Boolean, String?) -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) { onDone?.invoke(true, null); return }
        val voice = voiceId()
        val gen = generation.incrementAndGet()
        speaking = true
        lastError = null
        Thread {
            var ok = true
            var err: String? = null
            try {
                val chunks = NovaElevenLabs.sentenceChunks(clean)
                for (chunk in chunks) {
                    if (generation.get() != gen) break
                    try { onChunk?.invoke(chunk) } catch (e: Exception) { }
                    val served = try {
                        NovaVoiceStack.speakInVoice(ctx, chunk, voice)
                    } catch (e: Exception) {
                        null
                    }
                    if (served == null) {
                        if (generation.get() != gen) break
                        ok = false
                        err = NovaElevenLabs.lastError ?: "JARVIS voice could not serve just now"
                        lastError = err
                        break
                    }
                }
            } finally {
                if (generation.get() == gen) speaking = false
                try { onDone?.invoke(ok, err) } catch (e: Exception) { }
            }
        }.start()
    }

    /** Interrupt JARVIS speech immediately (the current chunk and all later ones). */
    fun stop() {
        generation.incrementAndGet()
        speaking = false
        try { NovaVoiceStack.stopPlayback() } catch (e: Exception) { }
    }
}
