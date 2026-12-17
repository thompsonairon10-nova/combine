package com.nova.agent

/** Hides the terminal's plain-text copy after the structured reply frame
 *  has already shown that assistant message in the Powers conversation. */
class NovaTerminalAssistantEchoSuppressor(
    private val windowMs: Long = 30_000L,
    private val maxLines: Int = 50,
    private val maxSessions: Int = 64,
    private val maxLineLength: Int = 2000
) {
    private data class Pending(val lines: MutableList<String>, val expiresAt: Long)
    private val pending = LinkedHashMap<String, Pending>()

    @Synchronized
    fun remember(session: String, text: String, nowMs: Long) {
        val lines = text.lineSequence().map(::normalize).filter(String::isNotEmpty)
            .take(maxLines.coerceAtLeast(1))
            .map { it.take(maxLineLength.coerceAtLeast(1)) }
            .toMutableList()
        pending.remove(session)
        if (lines.isNotEmpty()) {
            pending[session] = Pending(lines, nowMs + windowMs.coerceAtLeast(1L))
            while (pending.size > maxSessions.coerceAtLeast(1)) {
                pending.remove(pending.keys.first())
            }
        }
    }

    /** Consumes only the matching next mirror line, so unrelated terminal
     *  output is never hidden. */
    @Synchronized
    fun shouldSuppress(session: String, mirrorLine: String, nowMs: Long): Boolean {
        val item = pending[session] ?: return false
        if (item.expiresAt <= nowMs) {
            pending.remove(session)
            return false
        }
        val line = normalize(mirrorLine).take(maxLineLength.coerceAtLeast(1))
        if (line.isEmpty()) return false
        if (item.lines.firstOrNull() != line) {
            // Interleaved step/status lines are pass-through; keep the pending
            // echo so the next plain-text echo can still be suppressed.
            return false
        }
        item.lines.removeAt(0)
        if (item.lines.isEmpty()) pending.remove(session)
        return true
    }

    @Synchronized
    fun clear(session: String) { pending.remove(session) }

    private fun normalize(value: String): String {
        val clean = value.trim().replace(Regex("^(?:(?:Sister|Nova|Powers|Antigravity|Hermes|OpenCode|Codex)\\s+[›>]\\s+|⬢\\s+Nova\\s*)"), "")
        return clean.trim()
    }
}
