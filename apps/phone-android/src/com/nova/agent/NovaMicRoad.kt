package com.nova.agent

/**
 * NovaMicRoad — the mic road's decision seam (BUILD 69,
 * owner device report 2026-11-24 06:50 EST: "My mic still
 * dont work" — a build-closed defect, never a setup task
 * for him).
 *
 * The road, end to end: the PERMISSION door (Android's
 * RECORD_AUDIO grant, checked by the app herself — she
 * asks for it from her own face instead of waiting for a
 * failed tap to discover it), the INPUT ROUTE (the
 * chat-bar dictation door hears through NovaVoiceStack —
 * her Whisper ear in her Linux — and transcribes through
 * NovaVoiceStack.transcribe), and the HEARING ENGINE
 * naming (the road reports itself honestly, in her own
 * words, wherever it reports — the G1/G2 honesty
 * discipline of the voice lane).
 *
 * BUILD 93 VOICE STRIP: Whisper is the ONLY ear. The
 * phone's recognizer stand-in and the built-in sherpa ear
 * are cut, and the voice-input Settings door that existed
 * to fix the stub-only recognizer problem is cut with
 * them — there is no stub problem left to door to.
 * pickEar collapses to Whisper-or-none, and NONE is a
 * real outcome, named never papered over.
 *
 * Pure: the fixture drives the ask decision and the state
 * lines; the Android legs (the actual ask, the actual
 * hearing) are the activity's.
 */
object NovaMicRoad {

    const val PERMISSION: String = "android.permission.RECORD_AUDIO"

    /** The store key of the proactive-ask flag: she asks
     *  from her own face at most once until the grant lands
     *  (the tap road keeps its own ask after that). */
    const val ASKED_KEY: String = "micPermAsked"

    /** Should the app herself ask for the mic grant now?
     *  Only when it is missing and she has not already
     *  asked from her face — no nag loop, ever. */
    fun shouldAsk(granted: Boolean, askedBefore: Boolean): Boolean =
        !granted && !askedBefore

    // ---------- BUILD 93 STRIP: the selection, Whisper-or-none ----------

    /** The ears that can serve a surface, in the road's
     *  own names. After the strip there are exactly two:
     *  her Whisper ear, or NONE (her Linux hearing not
     *  ready) — named, never papered over. */
    enum class Ear { WHISPER, NONE }

    /**
     * THE SELECTION, evaluated fresh per use by each
     *  surface, as the standing roads evaluate theirs:
     *  her Whisper ear when the stack record says
     *  hearReady; otherwise NONE. Pure.
     */
    fun pickEar(hearReady: Boolean): Ear = when {
        hearReady -> Ear.WHISPER
        else -> Ear.NONE
    }

    /** The road's state in plain words — what she says
     *  about her own hearing when it is asked or when a
     *  door needs the fact. Whisper is the only ear: live
     *  when it is ready, and the cannot-hear case names
     *  the true wall (her Linux hearing not set up). */
    fun stateLine(granted: Boolean, earReady: Boolean): String = when {
        !granted ->
            "The microphone permission is not granted yet, so I cannot hear you. I can ask Android for it right here — one tap on Allow and the mic is live."
        earReady ->
            "My hearing is live: your words reach my own ear (Whisper, in my Linux) and are transcribed there."
        else ->
            "I cannot hear you right now: my own ear — Whisper, in my Linux — is not set up yet, and there is no other ear to hear through. Typing still reaches me."
    }

    /** The talk-back call's missing-grant line — spoken
     *  plainly once instead of the call cycling in silence
     *  against a recorder Android will not open. Kept as
     *  the road's standing blocked-line pattern (the
     *  dictation road names its walls in this style). */
    fun callBlockedLine(): String =
        "I can't hear you on this call — the microphone permission isn't granted, so Android won't open the mic. " +
            "Grant it once (I'll ask for it on the chat face) and call me again."
}
