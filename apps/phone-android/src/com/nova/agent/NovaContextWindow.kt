package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaContextWindow — the context ceiling of record (owner
 * orders 2026-11-16 05:28 EST fence F-AF §4, adjusted 05:30 EST
 * fence F-AG): the app-side context ceiling is 1,100,000 tokens.
 *
 * The rule, exactly as ordered:
 *  - effective window = min(1_100_000, what the active brain
 *    offers). Where the picked brain offers the ceiling, she
 *    uses all of it; she never truncates below what the brain
 *    offers.
 *  - Trimming touches only what is SENT on a turn. The stored
 *    transcript is never cut — her memory machinery (the store,
 *    the journal, the memory surfaces) carries what scrolls out
 *    of the window, and the trim reports how much scrolled out
 *    so callers can say so honestly.
 *  - Honest edge: the on-device local brain's real window is
 *    far smaller than the ceiling and is NOT stated by any
 *    constant in this tree (the local engines receive the
 *    system prompt + the current turn and manage their own
 *    window internally). When the offered window is unknown
 *    (0), selection applies NO app-side trim and says so — the
 *    brain's own window governs, as-is.
 *
 * This object is pure (org.json + kotlin only) so the host
 * fixture proves the selection and the trim end to end. The
 * chat loop's seam — replacing NovaChat.historyMessages' fixed
 * last-21-messages cut with [trimToWindow] over
 * [selectWindow] for the active model's catalogued ctx — is
 * listed in work/close-selfheal.md for the coordinator.
 */
object NovaContextWindow {

    /** The app-side context ceiling: 1,100,000 tokens (F-AG). */
    const val CONTEXT_CEILING_TOKENS: Long = 1_100_000L

    /** Offered-window value meaning "the brain states no window"
     *  (a catalog entry with no ctx). */
    const val UNKNOWN_WINDOW: Long = 0L

    data class Selection(
        /** Tokens the app may send this turn; 0 = no app-side
         *  trim (the brain's own window governs). */
        val effectiveTokens: Long,
        /** What the brain offered; 0 = unstated. */
        val brainOfferedTokens: Long,
        /** Plain words naming the window truth for this pick. */
        val note: String
    )

    /**
     * Pick the effective window for one turn.
     * [brainOfferedTokens] is the active model's catalogued
     * context length (NovaBrains ModelEntry.ctx; 0 = unstated).
     * (vc212: the localBrain variant leaves with the local
     * brain — every brain is a cloud model now, and an
     * unstated window takes the one unstated form.)
     */
    fun selectWindow(brainOfferedTokens: Long): Selection {
        if (brainOfferedTokens <= 0L) {
            return Selection(
                effectiveTokens = UNKNOWN_WINDOW,
                brainOfferedTokens = brainOfferedTokens,
                note = "This brain's catalogue states no context window, so no app-side " +
                    "trim is applied — the provider's own limit governs, and nothing " +
                    "is cut below an offer that was never stated."
            )
        }
        val eff = minOf(CONTEXT_CEILING_TOKENS, brainOfferedTokens)
        val note = when {
            brainOfferedTokens >= CONTEXT_CEILING_TOKENS ->
                "This brain offers $brainOfferedTokens tokens, at or over the app ceiling — " +
                    "the full 1,100,000-token ceiling applies."
            else ->
                "This brain offers $brainOfferedTokens tokens, under the 1,100,000-token " +
                    "app ceiling — the full offered window is used, nothing is cut below it."
        }
        return Selection(eff, brainOfferedTokens, note)
    }

    /**
     * Token estimate for selection/trim accounting: the standard
     * ~4-chars-per-token heuristic. It is an ESTIMATE for window
     * budgeting only — never presented as a provider's count.
     */
    fun estimateTokens(text: String): Long = (text.length + 3L) / 4L

    /**
     * vc131: the header readout's percentage — the compressor's
     * carried-history anchor as a share of the effective window
     * her machinery plans against ([NovaChat.autoCompactWindow]:
     * the stated window where one exists, capped at the ceiling;
     * the 1,100,000 working ceiling where none is stated).
     * Floor, clamped to 0–100: the display never
     * overstates the carried share. A non-positive window is
     * read as the working ceiling, matching autoCompactWindow's
     * substitute, so the seam is total.
     */
    fun tokenUsagePercent(anchorTokens: Long, windowTokens: Long): Int {
        val window = if (windowTokens > 0L) windowTokens else CONTEXT_CEILING_TOKENS
        if (anchorTokens <= 0L) return 0
        val pct = anchorTokens * 100L / window
        return pct.coerceIn(0L, 100L).toInt()
    }

    /** vc131: the readout's exact text form — the words and the
     *  integer percentage, nothing else (no model name, no
     *  counts). The one formatter the header sets its text from. */
    fun tokenUsageText(percent: Int): String =
        "Token usage ${percent.coerceIn(0, 100)}%"

    fun estimateMessages(messages: JSONArray): Long {
        var total = 0L
        for (i in 0 until messages.length()) {
            val m = messages.optJSONObject(i) ?: continue
            total += estimateTokens(m.optString("content", "")) + 4L // per-message framing
        }
        return total
    }

    data class TrimResult(
        /** The messages to send, oldest-first, a NEW array — the
         *  caller's stored history is never mutated. */
        val messages: JSONArray,
        /** How many older messages scrolled out of the window
         *  (they remain in the stored transcript / memory). */
        val droppedCount: Int,
        /** Estimated tokens of [messages]. */
        val estimatedTokens: Long
    )

    /**
     * Trim [messages] (oldest-first {role, content} entries, the
     * loop's canonical shape) to [effectiveTokens]: keep the
     * NEWEST messages that fit, always keep at least the newest
     * one whole (a single oversized message is sent whole — the
     * brain, not the app, is the authority on its own limit).
     * effectiveTokens <= 0 means no app-side trim (see class doc).
     */
    fun trimToWindow(messages: JSONArray, effectiveTokens: Long): TrimResult {
        if (effectiveTokens <= 0L || messages.length() == 0) {
            return TrimResult(messages, 0, estimateMessages(messages))
        }
        var used = 0L
        var keepFrom = messages.length()
        for (i in messages.length() - 1 downTo 0) {
            val m = messages.optJSONObject(i)
            val cost = if (m == null) 0L else estimateTokens(m.optString("content", "")) + 4L
            if (keepFrom < messages.length() && used + cost > effectiveTokens) break
            used += cost
            keepFrom = i
        }
        if (keepFrom == 0) return TrimResult(messages, 0, used)
        val out = JSONArray()
        for (i in keepFrom until messages.length()) out.put(messages.opt(i))
        return TrimResult(out, keepFrom, used)
    }

    /** One plain sentence naming the ceiling truth, for chat
     *  answers about her own limits (F-AF §4's honesty edge). */
    fun ceilingSentence(brainOfferedTokens: Long): String {
        val sel = selectWindow(brainOfferedTokens)
        return "My app-side context ceiling is 1,100,000 tokens. " + sel.note
    }
}
