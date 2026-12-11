package com.nova.agent

/**
 * NovaUnreadable — vc132 freeze-scope addition: THE UNREADABLE
 * RULE (owner, 2026-11-21 07:01 EST — "if she can't read it,
 * she says so and asks, never guesses").
 *
 * A message she cannot read gets a plain "I can't read that"
 * and a re-send ask. She never guesses an order out of noise,
 * and an unreadable message is never stored as data: the door
 * in NovaChat.sendInternal fires BEFORE the transcript append,
 * before every other door and before the brain, in the same
 * seat family as the vc111 stop door — the text is not
 * appended, not filed, not remembered, not acted on. Her
 * reply is the only trace, and it names what happened.
 *
 * THE GRAMMAR (mechanical, closed — the judgement cases are
 * the conduct passage's, in her prompt documents: when a
 * message is legible text but its meaning cannot be made
 * out, the same rule governs her answer). A message is
 * unreadable when:
 *  (a) it carries decoding damage — U+FFFD replacement
 *      characters, or control characters beyond whitespace:
 *      the text literally did not survive the trip; or
 *  (b) letters and digits are drowned — under a third of
 *      the meaningful characters (symbol soup: pocket
 *      typing, a mangled paste, a dictation collapse).
 * Misspellings are NOT unreadable: his garbled spellings of
 * real words are letters, and letters are readable — the
 * door never fires on them. Emoji are neutral (category So):
 * an emoji-only message is a reaction, not noise, and never
 * fires this door. Empty text never fires (empty sends are
 * handled by their own roads).
 *
 * Pure: the fixture drives this object directly, in the
 * NovaStopTrigger mould.
 */
object NovaUnreadable {

    /** Her plain reply, verbatim of record. */
    const val REPLY: String =
        "I can't read that — it came through garbled, and I won't guess at it. Could you send it again?"

    fun isUnreadable(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        var readable = 0 // letters + digits (incl. other-number forms)
        var noise = 0 // punctuation / symbol junk that is not emoji
        for (ch in t) {
            if (ch == '\uFFFD') return true
            val type = Character.getType(ch)
            when {
                ch.isWhitespace() -> Unit
                type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() -> return true
                // emoji & pictographs: neutral (OTHER_SYMBOL, and
                // SURROGATE for the paired halves of astral emoji).
                type == Character.OTHER_SYMBOL.toInt() || type == Character.SURROGATE.toInt() -> Unit
                ch.isLetterOrDigit() || type == Character.OTHER_NUMBER.toInt() -> readable++
                else -> noise++
            }
        }
        if (readable == 0 && noise == 0) return false // emoji-only / whitespace-only: a reaction, not noise
        // (b) drowned: readable under a third of the meaningful total.
        return noise > 0 && readable * 2 < noise
    }
}
