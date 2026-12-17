package com.nova.agent

/**
 * Suppresses recent echoes of messages the phone already painted locally.
 * Entries stay briefly so repeated mirror frames for the same send are hidden.
 * State is in-memory, per session, bounded, and cleared with that session.
 */
class NovaTerminalEchoSuppressor(
    private val windowMs: Long = 30_000L,
    private val maxEntriesPerSession: Int = 100,
    private val maxSessions: Int = 64,
    private val maxTextLength: Int = 2000
) {
    private val recent = LinkedHashMap<String, LinkedHashMap<String, Long>>()

    @Synchronized
    fun remember(session: String, text: String, nowMs: Long) {
        val key = keyOf(text)
        if (key.isEmpty()) return
        purgeExpired(nowMs)
        // Re-insert the session and key so recently touched state is newest.
        val entries = recent.remove(session) ?: linkedMapOf()
        recent[session] = entries
        entries.entries.removeAll { it.value <= nowMs }
        entries.remove(key)
        entries[key] = nowMs + windowMs.coerceAtLeast(1L)
        while (entries.size > maxEntriesPerSession.coerceAtLeast(1)) {
            entries.remove(entries.keys.first())
        }
        while (recent.size > maxSessions.coerceAtLeast(1)) {
            recent.remove(recent.keys.first())
        }
    }

    @Synchronized
    fun shouldSuppress(session: String, text: String, nowMs: Long): Boolean {
        val key = keyOf(text)
        if (key.isEmpty()) return false
        val entries = recent[session] ?: return false
        entries.entries.removeAll { it.value <= nowMs }
        if (entries.isEmpty()) { recent.remove(session); return false }
        return (entries[key] ?: 0L) > nowMs
    }

    @Synchronized
    fun forget(session: String, text: String) {
        val key = keyOf(text)
        val entries = recent[session] ?: return
        entries.remove(key)
        if (entries.isEmpty()) recent.remove(session)
    }

    @Synchronized
    fun clear(session: String) {
        recent.remove(session)
    }

    private fun purgeExpired(nowMs: Long) {
        val it = recent.entries.iterator()
        while (it.hasNext()) {
            val entries = it.next().value
            entries.entries.removeAll { it.value <= nowMs }
            if (entries.isEmpty()) it.remove()
        }
    }

    private fun keyOf(text: String): String =
        text.replace("\r\n", "\n").trim().take(maxTextLength.coerceAtLeast(1))
}
