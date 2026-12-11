package com.nova.agent

/**
 * NovaStopTrigger — vc111: the PURE (Android-free) matcher for
 * the owner's typed / dictated stop command — the word that
 * halts the running turn.
 *
 * The grammar's law, in the NovaTermTrigger mould: the whole
 * grammar lives in [match]. A matched stop is never stored as
 * a message and never classified — seated at the head of send
 * it calls the turn's stop flag and the turn settles as
 * stopped. A missed paraphrase degrades to a steer, never to
 * silence: an unmatched line falls through the send path
 * byte-identical, exactly as before this door existed, and
 * can still land as steering for the running turn. Job shapes
 * are the cron door's (NovaCronDoor): any line naming a job —
 * "stop the backup job", "stop job X" — is never this door's,
 * however stop-shaped it looks.
 *
 * Matching operates on the message normalised: trimmed,
 * lowercased, internal whitespace collapsed to single spaces,
 * trailing punctuation (. ! …) stripped. Word-boundary
 * discipline throughout — "stop" inside another word
 * ("stopover", "nonstop", "stops") never counts. A line is a
 * STOP COMMAND — the owner's intent to halt the running
 * turn — under exactly these rules:
 *
 *  - EXACT: the whole normalised message is in the exact set
 *    (bare halts and the pinned whole-message shapes:
 *    "stop", "stop this", "stop the turn", "cancel this",
 *    "please stop", …). "stop the …" + a noun matches ONLY
 *    here, as a whole message — "stop the music" is a task,
 *    not a halt.
 *  - PREFIX: the message opens "stop what …" or
 *    "stop this/that/it …" with any continuation
 *    ("stop what you're doing", "stop this action alert").
 *    No other "stop <word> …" opening is a prefix shape.
 *  - CONTAINS (his real phrasing): a message of at most 10
 *    words that carries " stop this " / " stop that " /
 *    " stop it " as a bounded phrase (a phrase at the very
 *    end of the message is bounded by the end), or ends with
 *    " stop" ("i want u to stop this action alert",
 *    "i want you to stop that", "i want you to stop").
 *
 * HARD NEGATIVES — NOT_A_COMMAND even if a rule above would
 * fire, checked before every rule:
 *
 *  - any message naming a job (the cron door's shapes);
 *  - negations: "don't stop", "do not stop", "dont stop",
 *    "never stop";
 *  - errand shapes: a bounded "stop by …" / "stop at …"
 *    ("stop by the store").
 *
 * "cancel" matches ONLY in the exact set: "cancel" with any
 * other object ("cancel my subscription", "cancel the
 * order") is a task, not a halt. A stop word merely inside a
 * longer sentence that matches no rule ("we need to stop
 * climate change") is likewise an ordinary message.
 *
 * Defect-fix lane (owner report 2026-11-22 15:14 EST —
 * defect 7, STOP NOT HONORED): he pasted the build list,
 * told her "That's not for you", and she answered "Got it —
 * I'll fold that into what I'm doing" and KEPT WORKING —
 * the phrase matched no rule here, fell through as an
 * ordinary message, and the running turn was never asked
 * to stop. The grammar therefore gains the owner's other
 * halt shapes, in this file's own discipline (exact set +
 * bounded contains, hard negatives first):
 *
 *  - the NOT-FOR-YOU family: "that's not for you" and its
 *    plain kin as whole messages, plus the bounded phrase
 *    " not for you " under rule 3's word cap;
 *  - the LEAVE / DROP / FORGET family: "leave it", "drop
 *    it", "forget it", "never mind" as whole messages,
 *    plus their bounded phrases under the same cap.
 *
 * Their hard negatives ride with them: "leave it to me"
 * (a delegation, the opposite of a halt) and "drop it
 * off …" (an errand) never fire. A matched halt still
 * says nothing back — the halted turn's own stopped
 * settle line is the only words, per the owner's rule
 * (nothing beyond at most a bare acknowledgement).
 *
 * Pure so the host fixture pins both directions exactly:
 * a stop command preempts; everything else never does.
 */
object NovaStopTrigger {

    enum class Result { STOP, NOT_A_COMMAND }

    /** Rule 1 — the exact whole-message set (normalised form). */
    private val EXACT: Set<String> = setOf(
        "stop",
        "halt",
        "cancel",
        "abort",
        "stop now",
        "stop this",
        "stop that",
        "stop it",
        "stop everything",
        "stop the turn",
        "stop this turn",
        "stop that turn",
        "stop the action",
        "stop this action",
        "cancel this",
        "cancel that",
        "cancel it",
        "cancel the turn",
        "halt this",
        "abort this",
        "stop please",
        "please stop",
        "please stop this",
        "stop stop",
        "stop now please",
        // Defect-fix lane (defect 7, 2026-11-22): the
        // not-for-you family, whole-message forms.
        "that's not for you",
        "that is not for you",
        "that's not for",
        "that is not for",
        "thats not for you",
        "not for you",
        "that wasn't for you",
        "that was not for you",
        "this is not for you",
        // Defect-fix lane (defect 7): the leave / drop /
        // forget family, whole-message forms.
        "leave it",
        "leave that",
        "leave this",
        "leave it alone",
        "drop it",
        "drop that",
        "drop this",
        "forget it",
        "forget that",
        "never mind",
        "nevermind"
    )

    /** Rule 2 — the only "stop <word> …" openings that are
     *  prefix shapes. "now", "everything" and "the" are NOT
     *  here: their bare forms live in [EXACT], and
     *  "stop the …" + a noun is a task unless the whole
     *  message is in [EXACT]. */
    private val PREFIX_OPENINGS: List<String> = listOf(
        "stop what ",
        "stop this ",
        "stop that ",
        "stop it "
    )

    /** Rule 3 — the bounded phrases, written with their
     *  bounding spaces; [match] pads the message with a space
     *  at both ends so a phrase at the very start or end of
     *  the message is bounded exactly as one in the middle. */
    private val CONTAINS_PHRASES: List<String> = listOf(
        " stop this ",
        " stop that ",
        " stop it ",
        // Defect-fix lane (defect 7, 2026-11-22): the
        // not-for-you and leave / drop / forget families
        // as bounded phrases under the same word cap.
        " not for you ",
        " leave it ",
        " drop it ",
        " forget it "
    )

    /** Hard negatives for the defect-7 families, bounded
     *  like rule 3 and checked with the other negatives:
     *  a delegation ("leave it to me" — he is handing the
     *  work TO her) and an errand ("drop it off …") are
     *  tasks, never halts. */
    private val DELEGATION_PHRASES: List<String> = listOf(
        " leave it to ",
        " drop it off "
    )

    /** Hard negative — negations, checked as substrings of
     *  the normalised message (apostrophes normalised first,
     *  so the curly form matches its straight twin). */
    private val NEGATIONS: List<String> = listOf(
        "don't stop",
        "do not stop",
        "dont stop",
        "never stop"
    )

    /** Hard negative — errand shapes, bounded like rule 3. */
    private val ERRAND_PHRASES: List<String> = listOf(
        " stop by ",
        " stop at "
    )

    /** Hard negative — a job named as a whole word, anywhere
     *  (NovaCronDoor.kt:81-95 owns every job shape). */
    private val JOB_WORD = Regex("\\bjob\\b")

    private val WHITESPACE = Regex("\\s+")
    private const val TRAILING_PUNCT = ".!…?"

    fun match(raw: String): Result {
        val t = normalise(raw)
        if (t.isEmpty()) return Result.NOT_A_COMMAND
        // Padded once: start/end of message count as word
        // boundaries for the bounded-phrase checks below.
        val padded = " $t "

        // ---- Hard negatives: they win over every rule. ----
        if (JOB_WORD.containsMatchIn(t)) return Result.NOT_A_COMMAND
        if (NEGATIONS.any { t.contains(it) }) return Result.NOT_A_COMMAND
        if (ERRAND_PHRASES.any { padded.contains(it) }) return Result.NOT_A_COMMAND
        if (DELEGATION_PHRASES.any { padded.contains(it) }) return Result.NOT_A_COMMAND

        // ---- Rule 1: exact whole-message set. ----
        if (t in EXACT) return Result.STOP

        // ---- Rule 2: prefix shapes (pinned openings only). ----
        if (PREFIX_OPENINGS.any { t.startsWith(it) }) return Result.STOP

        // ---- Rule 3: contains shapes, at most 10 words. ----
        if (t.split(' ').size <= 10) {
            if (CONTAINS_PHRASES.any { padded.contains(it) }) return Result.STOP
            if (t.endsWith(" stop")) return Result.STOP
        }

        return Result.NOT_A_COMMAND
    }

    /** The normalisation every rule reads: trim, lowercase,
     *  curly apostrophes straightened (so "don’t stop" meets
     *  its negation), internal whitespace collapsed to single
     *  spaces, trailing punctuation (. ! …) stripped — the
     *  strip re-trims, so "stop !" lands as "stop" too. */
    private fun normalise(raw: String): String {
        var t = raw.trim().lowercase()
            .replace('’', '\'')
            .replace('‘', '\'')
        t = t.replace(WHITESPACE, " ").trim()
        while (t.isNotEmpty() && t.last() in TRAILING_PUNCT) {
            t = t.dropLast(1).trim()
        }
        return t
    }
}
