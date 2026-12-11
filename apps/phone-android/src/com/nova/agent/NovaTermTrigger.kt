package com.nova.agent

/**
 * NovaTermTrigger — vc104 Scope B: the PURE (Android-free)
 * matcher for chat's explicit terminal trigger, `/term`.
 *
 * The design of record (INSPECTION-AND-DESIGN.md §Scope B ◆):
 * a chat line runs in the terminal ONLY when it carries this
 * unmistakable marker. The matcher is the whole grammar:
 *
 *  - the trimmed line is exactly "/term" (case-insensitive)
 *    → [Kind.HOW_TO]: she answers with a one-line how-to note
 *    and nothing runs;
 *  - the trimmed line starts with "/term " or "/term:"
 *    (case-insensitive) → [Kind.RUN]: the remainder after the
 *    marker is the command, verbatim, multi-line preserved
 *    (only the separator whitespace between the marker and
 *    the command's first word is stripped — the command's
 *    own internal spacing and line breaks ride untouched);
 *    a marker followed by only whitespace is [Kind.HOW_TO],
 *    never a blank run;
 *  - everything else → [Kind.NOT_A_COMMAND]: the line falls
 *    through the send path byte-identical, exactly as before
 *    this door existed. An unmarked line, however
 *    command-like ("ls -la", "turn bluetooth off"), NEVER
 *    executes through this door, and the slash-family
 *    neighbours ("/model", "/key", "/compress", "/systems",
 *    "/terminal …") and the prefix routes ("idea: …") are
 *    not claimed here.
 *
 * Pure so the host fixture pins both directions exactly:
 * marked executes; unmarked never does.
 */
object NovaTermTrigger {

    enum class Kind { NOT_A_COMMAND, HOW_TO, RUN }

    /** One match result: [command] is the RUN payload
     *  (verbatim remainder, multi-line preserved) and is
     *  empty for every other kind. */
    data class Match(val kind: Kind, val command: String = "")

    private const val MARKER = "/term"
    private const val MARKER_LEN = 6 // "/term " and "/term:" are both 6 chars

    fun match(raw: String): Match {
        val trimmed = raw.trim()
        if (trimmed.equals(MARKER, ignoreCase = true)) {
            return Match(Kind.HOW_TO)
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("/term ") && !lower.startsWith("/term:")) {
            return Match(Kind.NOT_A_COMMAND)
        }
        val remainder = trimmed.substring(MARKER_LEN)
        if (remainder.isBlank()) {
            return Match(Kind.HOW_TO)
        }
        // Verbatim from the command's first word on: internal
        // spacing and every line break are preserved exactly;
        // only the separator whitespace after the marker goes.
        val command = remainder.trimStart(' ', '\t', '\r', '\n')
        return Match(Kind.RUN, command)
    }
}
