package com.nova.agent

import org.json.JSONArray
import java.util.Locale

/**
 * NovaVoice — vc88 CHANGE 29 (owner order 2026-11-18 15:52
 * EST): the voice-features seam — INTERRUPT, ADJUSTABLE
 * SPEED and CONVERSATIONAL STYLE MEMORY, the three
 * behaviours the consolidated persona text of record
 * (NovaPersona.PERSONA_TEXT, Change 30) already promises:
 * "He can interrupt her while she's speaking — she stops
 * and listens." / "Her speaking speed is adjustable and
 * remembered. She remembers his preferred conversational
 * style."
 *
 * This file is a PURE seam plus one live hook — it owns NO
 * speech engine itself. (vc90 Change 3a: the tree's one
 * speech engine lived inside NovaCall, the in-chat voice
 * call, and was REMOVED with the call entire. vc92 Lane F,
 * audit P-10: a standalone engine shipped again — the
 * phone's own text-to-speech, in its own file; build 93
 * deleted that engine entire (ElevenLabs served from her
 * Linux is the only voice now). The seams below are the
 * remembered-settings
 * arithmetic and the interrupt registry: the stored
 * speed is read through [rateFor] by the speaking road,
 * and the interrupt entry answers its documented false.
 * BUILD 93 CLEANUP: the registry's only registrar was the
 * platform engine (deleted with it) — NO engine registers
 * here now, by design: her one voice (ElevenLabs, served
 * from her Linux) plays through NovaVoiceStack's rendered
 * player, and every stop caller already pairs
 * [stopSpeaking] with NovaVoiceStack.stopPlayback(), which
 * is the stop that actually silences her. The registry
 * stands unregistered and honest, not dead weight posing
 * as a live seam.) What lives here:
 *
 *  - SPEED: the settings key ([SPEED_KEY] in NovaStore
 *    settings, default [DEFAULT_SPEED]), the clamp
 *    ([clampRate], [MIN_SPEED]..[MAX_SPEED]) and the step
 *    ([speedStep], ±[SPEED_STEP]) — one pure arithmetic the
 *    chat door and the Voice settings page share, so every
 *    surface moves the same number the same way. [rateFor]
 *    is the rate a speech engine applies through
 *    tts.setSpeechRate at speak time; since vc92 the
 *    ElevenLabs road consumes it at every speak, clamped
 *    into the ElevenLabs speed dial (NovaElevenLabs.speedFor).
 *  - INTERRUPT: the stop-speaking ENTRY ([stopSpeaking]).
 *    Nothing registers here since build 93 (see above) —
 *    the entry answers its honest false, and the paired
 *    NovaVoiceStack.stopPlayback() does the silencing.
 *    any surface that can reach the owner mid-speech — the
 *    composer's mic button is the wired one — stops her
 *    through this entry without knowing which engine is
 *    speaking. With nothing registered, [stopSpeaking] is
 *    an honest false: nothing is speaking, nothing stops.
 *    [isSpeaking] reads the registered probe the same way.
 *  - STYLE: his preferred conversational style as a
 *    dedicated record in the SAME memories[] store his
 *    other memories live in — reserved id [STYLE_ID], text
 *    carrying [STYLE_LABEL] — so the owner memory surface
 *    (NovaSettings2.renderMemories, which renders
 *    memories[] generically by id) shows, edits and deletes
 *    it exactly like any other memory, by construction.
 *    The record is seeded EMPTY: absent until he sets it —
 *    no style is ever fabricated for him. [styleText]
 *    reads it back out; [styleLine] is the one instruction
 *    line NovaContext.systemPrompt injects when it is
 *    non-empty.
 *
 * ACOUSTIC BOUND (named plainly, not faked): true acoustic
 * barge-in — her hearing him over her own voice through
 * the mic while TTS plays — depends on the device's echo
 * handling, and the shipped recognizer path does not run
 * concurrently with her TTS on this stack (the call cycles
 * LISTENING → THINKING → SPEAKING; the recognizer is never
 * live during SPEAKING). What Change 29 wires is
 * tap-to-interrupt (the call surface) and
 * mic-press-to-interrupt (this entry). No listening state
 * is claimed during speech.
 */
object NovaVoice {

    // ---------- speaking speed ----------

    /** NovaStore settings key holding the speaking rate. */
    const val SPEED_KEY: String = "voiceSpeed"

    /** The default rate: normal pace. */
    const val DEFAULT_SPEED: Double = 1.0

    /** The slowest she may be set to speak. */
    const val MIN_SPEED: Double = 0.5

    /** The fastest she may be set to speak. */
    const val MAX_SPEED: Double = 2.0

    /** One faster/slower step, in rate units. */
    const val SPEED_STEP: Double = 0.25

    /** Any stored / spoken rate brought inside the sane
     *  band; a non-number (NaN from a hand-edited store)
     *  falls back to the default rather than reaching the
     *  engine. */
    fun clampRate(raw: Double): Double = when {
        raw.isNaN() -> DEFAULT_SPEED
        raw < MIN_SPEED -> MIN_SPEED
        raw > MAX_SPEED -> MAX_SPEED
        else -> raw
    }

    /** The rate handed to tts.setSpeechRate at speak time:
     *  the stored value, clamped, as a Float. */
    fun rateFor(stored: Double): Float = clampRate(stored).toFloat()

    /** One step from [current] in [dir] (+1 faster, -1
     *  slower, 0 = no move), clamped at both ends of the
     *  band — stepping at the limit stays at the limit. */
    fun speedStep(current: Double, dir: Int): Double {
        val d = when {
            dir > 0 -> 1
            dir < 0 -> -1
            else -> 0
        }
        return clampRate(clampRate(current) + d * SPEED_STEP)
    }

    /** The plain-words label for a rate: "1×", "1.25×",
     *  "0.5×", "2×" — no trailing-zero noise. */
    fun speedLabel(rate: Double): String {
        val r = clampRate(rate)
        var s = String.format(Locale.US, "%.2f", r)
        if (s.contains(".")) s = s.trimEnd('0').trimEnd('.')
        return s + "×"
    }

    /**
     * His spoken speed words → a step direction, or null
     * when the words are not a speed command. Pure, narrow
     * like the persona door's seam: the WHOLE message (after
     * case / punctuation / polite-"please" normalisation)
     * must be one of the named phrases — a speed word inside
     * a sentence ("speak faster about the report") maps to
     * null, so ordinary conversation is never swallowed.
     * Returns +1 (faster), -1 (slower) or 0 (a pure query —
     * "speaking speed" / "what is your speaking speed" —
     * which the door answers with the current rate and
     * changes nothing).
     */
    fun speedDirection(spoken: String): Int? {
        var s = spoken.lowercase().trim().trimEnd('.', '!', '?', ',').trim()
        s = s.replace(Regex("\\s+"), " ")
        if (s.endsWith(" please")) s = s.removeSuffix(" please").trim()
        if (s.startsWith("please ")) s = s.removePrefix("please ").trim()
        return when (s) {
            "speak faster", "talk faster",
            "speak a bit faster", "talk a bit faster",
            "speed up", "speed up your voice",
            "speak quicker", "talk quicker" -> 1
            "speak slower", "talk slower",
            "speak a bit slower", "talk a bit slower",
            "slow down", "slow down your voice",
            "speak more slowly", "talk more slowly" -> -1
            "speaking speed",
            "what is your speaking speed", "what's your speaking speed",
            "your speaking speed",
            "how fast are you speaking", "how fast do you speak" -> 0
            else -> null
        }
    }

    // ---------- interrupt (barge-in, tap / mic-press leg) ----------

    /** The live speaker's stopper, registered by a speech
     *  engine while it speaks and cleared when it ends.
     *  Null since build 93: no engine registers here (the
     *  platform engine that did was deleted with it). Kept
     *  so [stopSpeaking] keeps its honest-false contract. */
    @Volatile
    var stopper: (() -> Boolean)? = null

    /** The live speaker's speaking-state probe, registered
     *  and cleared beside [stopper]. */
    @Volatile
    var speakingProbe: (() -> Boolean)? = null

    /** True only while the registered speaker is actually
     *  mid-utterance. No probe registered -> false: she is
     *  never claimed to be speaking when nothing can be. */
    fun isSpeaking(): Boolean = try {
        speakingProbe?.invoke() ?: false
    } catch (e: Exception) {
        false
    }

    /**
     * THE stop-speaking entry: stop the current utterance
     * NOW (the registered stopper runs tts.stop() and
     * clears the speaking state on the engine side) and
     * hand the floor back to listening. Returns true only
     * when speech was actually stopped — false when nothing
     * was speaking, so a caller can fall through to its
     * ordinary behaviour (the composer's mic tap goes on to
     * dictation, exactly as before).
     */
    fun stopSpeaking(): Boolean = try {
        stopper?.invoke() ?: false
    } catch (e: Exception) {
        false
    }

    // ---------- conversational style memory ----------

    /** The reserved memories[] id of the style record. */
    const val STYLE_ID: String = "conv-style"

    /** The label the style record's text carries, so it is
     *  recognisable in the owner memory surface (and so
     *  [styleText] can strip it back off). */
    const val STYLE_LABEL: String = "Conversational style: "

    /** The record text for a style he stated. */
    fun styleRecordText(style: String): String = STYLE_LABEL + style.trim()

    /**
     * His style out of a memories[] array: the text of the
     * [STYLE_ID] record, label stripped, or "" when the
     * record is absent or blank — absent until set, never
     * fabricated. A record he edited by hand in the memory
     * surface (label reworded or removed) still reads: its
     * whole text is his style then.
     */
    fun styleText(memories: JSONArray?): String {
        if (memories == null) return ""
        for (i in 0 until memories.length()) {
            val m = memories.optJSONObject(i) ?: continue
            if (m.optString("id", "") != STYLE_ID) continue
            val raw = m.optString("text", "").trim()
            return if (raw.startsWith(STYLE_LABEL)) {
                raw.removePrefix(STYLE_LABEL).trim()
            } else {
                raw
            }
        }
        return ""
    }

    /** The one instruction line the prompt carries when a
     *  style is stored. */
    fun styleLine(style: String): String =
        "His preferred conversational style: " + style.trim() + " — speak in it."

    /**
     * His spoken style-setting words → the style he stated,
     * or null when the words do not set a style. Narrow like
     * the other doors: the message must OPEN with one of the
     * named shapes ("my conversational style is …",
     * "my conversational style: …", "remember my style: …",
     * "remember my style is …") and carry a non-empty style
     * after it. Anything else — including a bare mention of
     * style inside a sentence — maps to null and falls
     * through untouched.
     */
    fun styleFrom(spoken: String): String? {
        val t = spoken.trim()
        val low = t.lowercase()
        val prefixes = listOf(
            "my conversational style is ",
            "my conversational style: ",
            "remember my style: ",
            "remember my style is "
        )
        for (p in prefixes) {
            if (low.startsWith(p)) {
                val style = t.substring(p.length).trim().trimEnd('.', ' ').trim()
                return if (style.isEmpty()) null else style
            }
        }
        return null
    }

    /**
     * vc140 (A4): his standing speech-rule words → the rule
     * he stated (his whole sentence, trimmed), or null.
     * Narrow like the other doors: the message must OPEN
     * with one of the named speech shapes and carry a
     * non-empty body after it. Speech-anchored on purpose —
     * the classification being fixed is rules about how
     * she TALKS ("never say …", "don't use the phrase …",
     * "stop saying …"); a one-off instruction that happens
     * to start "never send …" is not a standing speech
     * rule and maps to null, falling through untouched.
     * The door in NovaChat.localRoute files a hit to
     * memories[] — a standing rule is a memory, never a
     * goal (the owner's on-device phrase ban landed in
     * goals[] three times before this door existed).
     */
    fun ruleFrom(spoken: String): String? {
        val t = spoken.trim()
        val low = t.lowercase()
        val prefixes = listOf(
            "never say ",
            "never use the phrase ",
            "never use the word ",
            "never call ",
            "don't say ",
            "do not say ",
            "don't use the phrase ",
            "do not use the phrase ",
            "don't use the word ",
            "do not use the word ",
            "don't call ",
            "do not call ",
            "stop saying "
        )
        for (p in prefixes) {
            if (low.startsWith(p)) {
                return if (t.substring(p.length).trim().isEmpty()) null else t
            }
        }
        return null
    }
}
