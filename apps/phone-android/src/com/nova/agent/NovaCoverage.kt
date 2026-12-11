package com.nova.agent

/**
 * vc135 — WHOLE-MESSAGE COVERAGE (the "chat leakage" fix;
 * owner defect report 2026-11-20 20:56 EST: "She doesn't read
 * the whole message / Or doesn't reply to the whole message").
 *
 * The pure, deterministic half of the pre-send completeness
 * check. The mechanism is mechanical in everything code can
 * guarantee — the gate, the once-latch, the deadline and the
 * soft-fail live in NovaChat's runTurn seam; the parts of this
 * object are the decisions that seam delegates to, kept pure
 * so the host fixture evaluates the shipped logic itself:
 *
 *  - [gateSignals] / [gateFires]: WHEN the one bounded
 *    completion round is spent. Code never judges whether a
 *    draft answers a part — that judgement is semantic, and
 *    the weakest seat in the map must not grade itself for a
 *    code branch (Phase 1 design §2.2). The completion round
 *    is forced to decompose by its instruction instead
 *    ([continuationPrompt]).
 *  - [partEstimate]: a deterministic segment count, used ONLY
 *    for the journal record (chat/coverage) — the first
 *    measurement this defect has ever had. It branches
 *    nothing.
 *  - [settle]: given the standing draft and the continuation's
 *    outcome, the text that settles and the journal tail. A
 *    blank or errored continuation settles the standing draft
 *    — the check can never eat an answer.
 *  - [doorContinues]: the door routes' gated save-and-continue
 *    decision (§4 of the design): a pure save behaves exactly
 *    as before; only a multi-part-shaped message continues to
 *    a brain turn after its opening was saved.
 *
 * This is NOT the removed review pass: it appends nothing to
 * any answer, writes no annotation anywhere in chat, and its
 * only record is the journal line NovaChat writes at the seam.
 */
object NovaCoverage {

    /** A message at or above this length carries the length signal. Phase-2 pin: 120 chars — under it sit his short voice-shaped sends; the owner's screenshot message (~133 chars) clears it. */
    const val LENGTH_SIGNAL_CHARS = 120

    /** Remaining turn time below which the completion round is skipped (the sync leg's own read timeout is 30 s). */
    const val DEADLINE_RESERVE_MS = 30_000L

    private val sentenceMarks = Regex("[.!?…]+")
    private val segmentSplit = Regex("[.!?…\n]+")

    /** Clause joins that mark a second clause in his voice-shaped register (the design's "a second clause/sentence" signal): an em-dash aside, a semicolon, or a coordinating "and"/"but" with spaces around it — a bare "and" inside one noun phrase ("bread and milk") still counts, which is why every consumer requires ≥2 signals, never this one alone. */
    private val clauseMarkers = listOf(" — ", "; ", " and ", " but ")

    private fun hasClauseMarker(text: String): Boolean {
        val lower = text.lowercase()
        return clauseMarkers.any { lower.contains(it) }
    }

    /**
     * The §2.3 gate's signal count for [userText]: length,
     * question marks (≥2), multiple lines, sentence/clause
     * punctuation structure (≥2 mark groups), and the
     * door-remainder flag. Deterministic; reads the message
     * only.
     */
    fun gateSignals(userText: String, doorRemainder: Boolean): Int {
        var n = 0
        if (userText.length >= LENGTH_SIGNAL_CHARS) n++
        if (userText.count { it == '?' } >= 2) n++
        if (userText.contains('\n')) n++
        if (sentenceMarks.findAll(userText).count() >= 2 || hasClauseMarker(userText)) n++
        if (doorRemainder) n++
        return n
    }

    /**
     * Fire when a tool ran mid-turn (the displacement case —
     * the owner's screenshot shape) or when the message is
     * multi-part-shaped (≥2 signals). A short single-part
     * message skips the check entirely: no added latency, no
     * quota spend.
     */
    fun gateFires(userText: String, toolActivity: Boolean, doorRemainder: Boolean): Boolean =
        toolActivity || gateSignals(userText, doorRemainder) >= 2

    /**
     * Deterministic part estimate for the journal record:
     * non-blank segments when the text is split on sentence
     * enders, ellipses and line breaks. Never below 1 for a
     * non-blank message. Journal-only — it branches nothing.
     */
    fun partEstimate(text: String): Int {
        if (text.isBlank()) return 0
        val segments = text.split(segmentSplit).map { it.trim() }.filter { it.isNotEmpty() }
        return maxOf(1, segments.size)
    }

    /**
     * The completion round's instruction — decomposition-forcing,
     * in the lineage of the answering pass's "Answer my last
     * message now, in full, yourself." The model is handed his
     * message verbatim and the draft, and must list the parts
     * as the first move of completing; it is never asked to
     * grade itself for a code branch.
     */
    fun continuationPrompt(userText: String, draft: String): String =
        "Before this answer is sent, check it against his whole message.\n" +
            "His message, whole: \"$userText\"\n" +
            "Your draft answer: \"$draft\"\n" +
            "List every part of his message. If the draft already answers every part, return the draft unchanged, word for word. " +
            "If any part is unanswered, return the complete answer instead: the draft plus the missing parts answered, each as briefly as it deserves. " +
            "A part you cannot answer, name as unanswered and say why — never drop a part silently. Return only the answer."

    /** The settled text + the journal tail for one checked turn. [fromContinuation] marks text that came from the completion round (NovaChat gives it the same generic-talk strip the draft already had; the standing draft itself is never re-stripped). */
    data class Settle(val text: String, val journalTail: String, val fromContinuation: Boolean)

    /**
     * Complete-then-send, bounded and soft-failing:
     *  - an errored continuation settles the standing draft;
     *  - a blank continuation settles the standing draft;
     *  - a continuation equal to the draft means the draft
     *    already covered the message (via=draft);
     *  - anything else IS the answer — the completed text
     *    replaces the draft before the append, byte-for-byte
     *    the model's own words; the mechanism adds nothing.
     */
    fun settle(draft: String, continuation: String?, error: String?): Settle = when {
        error != null -> Settle(draft, "check soft-failed: $error; draft sent", fromContinuation = false)
        continuation.isNullOrBlank() -> Settle(draft, "check soft-failed: blank completion; draft sent", fromContinuation = false)
        continuation.trim() == draft.trim() -> Settle(draft, "answered in full via=draft", fromContinuation = false)
        else -> Settle(continuation, "completed=1 via=continuation", fromContinuation = true)
    }

    /**
     * The door routes' continuation decision (design §4.3): the
     * turn continues after a save only when the message is
     * multi-part-shaped — ≥2 of {a question mark anywhere, ≥2
     * part segments, length at the signal threshold}. A pure
     * "idea: a red bike" scores 0 and behaves exactly as
     * before this build: save + echo, turn ends, no brain
     * round spent.
     */
    fun doorContinues(fullText: String): Boolean {
        var n = 0
        if (fullText.contains('?')) n++
        if (partEstimate(fullText) >= 2) n++
        if (hasClauseMarker(fullText)) n++
        if (fullText.length >= LENGTH_SIGNAL_CHARS) n++
        return n >= 2
    }
}
