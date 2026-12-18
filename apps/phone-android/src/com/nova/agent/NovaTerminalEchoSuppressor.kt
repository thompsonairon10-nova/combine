package com.nova.agent

/**
 * Suppresses recent echoes of messages the phone already painted locally.
 * Entries stay briefly so repeated mirror frames for the same send are hidden.
 * State is in-memory, per session, bounded, and cleared with that session.
 */
class NovaTerminalEchoSuppressor(
    private val windowMs: Long = 30_000L,
    private val maxEntriesPerSession: Int = 100,
    private val maxSessions: Int = 100
) {
    private val recent = mutableMapOf<String, LinkedHashMap<String, Long>>()

    @Synchronized
    fun remember(session: String, text: String, nowMs: Long) {
        val key = keyOf(text)
        if (key.isEmpty()) return
        if (session !in recent) {
            while (recent.size >= maxSessions.coerceAtLeast(1)) {
                recent.remove(recent.keys.first())
            }
        }
        val entries = recent.getOrPut(session) { linkedMapOf() }
        entries.entries.removeAll { it.value <= nowMs }
        entries[key] = nowMs + windowMs.coerceAtLeast(1L)
        while (entries.size > maxEntriesPerSession.coerceAtLeast(1)) {
            entries.remove(entries.keys.first())
        }
    }

    @Synchronized
    fun shouldSuppress(session: String, text: String, nowMs: Long): Boolean {
        val key = keyOf(text)
        if (key.isEmpty()) return false
        val entries = recent[session] ?: return false
        entries.entries.removeAll { it.value <= nowMs }
        return (entries[key] ?: 0L) > nowMs
    }

    @Synchronized
    fun forget(session: String, text: String) {
        val key = keyOf(text)
        recent[session]?.remove(key)
    }

    @Synchronized
    fun clear(session: String) {
        recent.remove(session)
    }

    private fun keyOf(text: String): String = text.replace("\r\n", "\n").trim()
}
