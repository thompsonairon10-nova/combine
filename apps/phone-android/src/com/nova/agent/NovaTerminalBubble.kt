package com.nova.agent

/** Timing for the Powers terminal's live step pill. Uses the chat's hold and
 * gap rules. The view owns scheduling and visibility. */
object NovaTerminalBubble {
    data class State(
        val open: Boolean = false,
        val pending: String = "",
        val shown: String = "",
        val shownSince: Long = 0L,
        val shownIsStep: Boolean = false,
        val pendingIsStep: Boolean = false
    )

    fun begin(s: State): State =
        if (s.open) s else State(open = true, pending = "Thinking")

    fun step(s: State, line: String): State =
        if (line.isBlank()) s else s.copy(open = true, pending = line, pendingIsStep = true)

    fun advance(s: State, now: Long): State {
        if (!s.open) return State()
        val line = NovaUnderLogo.gapLine(s.pending, s.shown, s.open, "Thinking")
        if (line == s.shown) return s
        if (!NovaUnderLogo.swapDue(s.shownSince, now, s.pendingIsStep, s.shownIsStep)) return s
        return s.copy(shown = line, shownSince = now, shownIsStep = s.pendingIsStep)
    }

    fun finish(): State = State()

    fun waitMs(s: State, now: Long): Long? {
        if (!s.open || s.pending.isEmpty() || s.pending == s.shown) return null
        if (s.pendingIsStep && !s.shownIsStep) return null
        return (NovaUnderLogo.MIN_HOLD_MS - (now - s.shownSince)).coerceAtLeast(0L)
    }
}
