package com.nova.agent

/**
 * ASSIST FACE (owner order 2026-11-21 20:37 EST): the pure half
 * of Nova's assistant-call intake — the screen reader and the
 * composer. Pure: the fixture drives this object directly, in
 * the NovaUnreadable mould; the Android-shaped walking of an
 * AssistStructure into [Node] lives in NovaAssistIntake, and
 * the framework callbacks live in NovaVoiceSessionService.
 *
 * The honesty shape, by design:
 *  - the read is BOUNDED (nodes walked, characters kept, line
 *    length) — she takes a reading of the screen, not the
 *    screen's whole world;
 *  - what she composes is exactly what the owner SEES in the
 *    chat — the send body carries the read text whole, and the
 *    empty roads compose one plain note and keep nothing else;
 *  - an unreadable screen is said plainly, never guessed at
 *    (the unreadable rule's form, NovaUnreadable).
 */
object NovaAssistRead {

    /** Nodes of the screen tree walked, at most. */
    const val MAX_NODES: Int = 400

    /** Characters of screen text kept, at most. */
    const val MAX_CHARS: Int = 6_000

    /** Characters per screen line, at most. */
    const val MAX_LINE_CHARS: Int = 300

    /** The pure screen tree: one node's own words and its
     *  children, in display order. [text] wins over
     *  [contentDescription] when both stand (a labelled control
     *  reads by its label only when it carries no text). */
    class Node(
        val text: String?,
        val contentDescription: String?,
        val children: List<Node> = emptyList()
    )

    /** Why a screen handed her nothing she could read. */
    enum class EmptyReason {
        /** The system sent no screen context because the
         *  "Use screen and app data" switch is off for her. */
        SWITCH_OFF,

        /** A screen was offered and carried no readable text. */
        GAVE_NOTHING,

        /** The structure read itself failed. */
        FAILED
    }

    /** One reading of one screen. [readable] is the whole
     *  verdict the door needs: at least one line was read. */
    data class Reading(
        val appPackage: String,
        val lines: List<String>,
        val text: String,
        val readable: Boolean
    )

    private fun clean(raw: String?): String {
        if (raw == null) return ""
        val flat = raw.replace(Regex("\\s+"), " ").trim()
        return if (flat.length > MAX_LINE_CHARS) flat.substring(0, MAX_LINE_CHARS) else flat
    }

    /**
     * Read [root] (the foreground app's screen tree, or null
     * when none was handed over) into bounded lines. [extras]
     * are the assist content's own words (clip text, a web
     * link), folded in behind the structure's lines under the
     * same bounds. Consecutive duplicate lines collapse — a
     * screen that repeats a label down its rows reads once.
     */
    fun read(root: Node?, appPackage: String, extras: List<String>): Reading {
        val lines = ArrayList<String>()
        var chars = 0
        var walked = 0

        fun offer(line: String) {
            if (line.isEmpty()) return
            if (lines.isNotEmpty() && lines[lines.size - 1] == line) return
            if (chars + line.length > MAX_CHARS) return
            lines.add(line)
            chars += line.length
        }

        // Iterative pre-order walk (an explicit stack: a hostile
        // or pathological tree can be deep, and the walk must
        // never take the session down with it). Children push
        // in reverse so display order is kept.
        if (root != null) {
            val stack = ArrayList<Node>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                if (walked >= MAX_NODES) break
                val node = stack.removeAt(stack.size - 1)
                walked++
                offer(clean(node.text).ifEmpty { clean(node.contentDescription) })
                for (i in node.children.indices.reversed()) {
                    stack.add(node.children[i])
                }
            }
        }
        for (extra in extras) offer(clean(extra))

        val text = lines.joinToString("\n")
        return Reading(appPackage, lines, text, lines.isNotEmpty())
    }

    /** The visible send body for a readable screen: it names
     *  the app she was called from and shows the whole read.
     *  [screenshotDropped] adds the plain line that a screenshot
     *  was handed over but was too large to keep — she never
     *  silently holds less than she says she holds. */
    fun composeSendText(appLabel: String, reading: Reading, screenshotDropped: Boolean): String {
        val body = "[Called up as your assistant from $appLabel]\n\n" +
            "What's on that screen:\n" + reading.text
        return if (screenshotDropped) {
            body + "\n\n(The screenshot from that screen was too large to keep, so it isn't attached.)"
        } else {
            body
        }
    }

    /** The attachment name a kept screenshot rides under. */
    fun screenshotName(appLabel: String): String = "Screenshot — $appLabel"

    /** The one plain note for a screen she could not read —
     *  posted in the chat, and the only thing kept from such a
     *  call. [appLabel] blank names no app (none was handed
     *  over with the call). */
    fun composeEmptyNote(reason: EmptyReason, appLabel: String): String {
        return when (reason) {
            EmptyReason.SWITCH_OFF ->
                "You called me up as your assistant, but I couldn't read that screen — " +
                    "screen sharing is off for me in the assistant settings, so nothing " +
                    "from it reached me, and nothing was kept."
            EmptyReason.GAVE_NOTHING ->
                if (appLabel.isNotBlank()) {
                    "You called me up from $appLabel, but I couldn't read anything on " +
                        "that screen — it handed me no text. Nothing from it was kept."
                } else {
                    "You called me up as your assistant, but I couldn't read anything " +
                        "on that screen — no text came with the call. Nothing from it was kept."
                }
            EmptyReason.FAILED ->
                if (appLabel.isNotBlank()) {
                    "You called me up from $appLabel, but reading that screen failed " +
                        "before any text reached me. Nothing from it was kept."
                } else {
                    "You called me up as your assistant, but reading that screen failed " +
                        "before any text reached me. Nothing from it was kept."
                }
        }
    }
}
