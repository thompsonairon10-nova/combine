package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaChatEdit — vc128: she can change what's inside her chat.
 *
 * The pure seams of the chat edit: target resolution, the line
 * diff, eligibility, the sealed outcome and its result text,
 * the Edited-marker / history render model, and the tool's two
 * declaration forms. The store mutation itself lives in
 * NovaChat.editMessageText (beside setReaction, the in-place
 * mutation precedent), because messages(), the save doors and
 * onTranscriptChanged live there; everything that can be pure
 * lives here, in the house pattern of NovaChatSummaries /
 * NovaChatExport, so the host fixture drives the whole
 * mechanism without a store.
 *
 * The law the seams carry (design §2.2 / §4): an edit is an
 * in-place replacement of ONE message's whole text, on his
 * instruction; his messages only when he tells her to; never a
 * silent self-edit (a self-correction is announced in the same
 * turn and recorded as such); two matches means she asks, she
 * never picks; notes, compacted text and converted summaries
 * are not editable; an edit is not a deletion (a blank
 * replacement is refused). The original text is never
 * destroyed: every edit appends its prevText to the message's
 * own edits array, which is the edit's index of record.
 */
object NovaChatEdit {

    /** The tool's name (NovaBrains.ALL_TOOL_NAMES' 26th entry). */
    const val TOOL_NAME = "edit_chat_message"

    /** The stored diff's line cap (design §3.1): past it the
     *  array ends with one explicit truncation line while the
     *  adds/dels counts stay exact. */
    const val DIFF_CAP = 400

    // ---------- targeting ----------

    /**
     * One edit target — exactly one targeting mode per call
     * (design §4). [ByPosition.position] is one of last_nova |
     * last_user | last | nth_from_end, with [ByPosition.n] the
     * 1-based count back for nth_from_end.
     */
    sealed class Target {
        data class ById(val messageId: String) : Target()
        data class ByQuote(val quote: String) : Target()
        data class ByPosition(val position: String, val n: Int = 0) : Target()
        object Unspecified : Target()
    }

    /** One ambiguous candidate: its 0-based [index] in the
     *  chat's messages array (its chat position is index + 1),
     *  its kind, and the first ~60 characters of its text. */
    data class Candidate(val index: Int, val messageId: String, val kind: String, val excerpt: String)

    /** The pure resolution of a [Target] against a chat's
     *  stored messages array (design §4 / §4.1). */
    sealed class Resolution {
        data class Found(val index: Int, val message: JSONObject) : Resolution()
        data class Ambiguous(val candidates: List<Candidate>) : Resolution()
        data class NotFound(val tried: String) : Resolution()
    }

    private fun isBubble(kind: String): Boolean = kind == "user" || kind == "nova"

    /** A one-line excerpt: whitespace flattened, capped. */
    fun excerptOf(text: String, limit: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= limit) flat else flat.substring(0, limit).trimEnd() + "…"
    }

    private fun candidateAt(messages: JSONArray, index: Int): Candidate {
        val m = messages.optJSONObject(index)
        return Candidate(
            index,
            m?.optString("id", "") ?: "",
            m?.optString("kind", "") ?: "",
            excerptOf(m?.optString("text", "") ?: "", 60)
        )
    }

    /**
     * Resolve [target] against [messages] (design §4). Quote
     * runs two passes — exact case-sensitive first, then
     * case-insensitive only when the first pass found nothing —
     * and a pass succeeds only with exactly one candidate.
     * No fuzzy matching, no closest guess, ever.
     */
    fun resolveTarget(messages: JSONArray, target: Target): Resolution {
        return when (target) {
            is Target.ById -> {
                if (target.messageId.isEmpty()) {
                    Resolution.NotFound("an empty message_id")
                } else {
                    var found = -1
                    for (i in 0 until messages.length()) {
                        if (messages.optJSONObject(i)?.optString("id", "") == target.messageId) {
                            found = i
                            break
                        }
                    }
                    if (found >= 0) {
                        Resolution.Found(found, messages.getJSONObject(found))
                    } else {
                        Resolution.NotFound("message_id \"${target.messageId}\"")
                    }
                }
            }
            is Target.ByQuote -> {
                if (target.quote.isEmpty()) {
                    Resolution.NotFound("an empty quote")
                } else {
                    val exact = mutableListOf<Int>()
                    for (i in 0 until messages.length()) {
                        val t = messages.optJSONObject(i)?.optString("text", "") ?: ""
                        if (t.contains(target.quote)) exact.add(i)
                    }
                    when {
                        exact.size == 1 ->
                            Resolution.Found(exact[0], messages.getJSONObject(exact[0]))
                        exact.size > 1 ->
                            Resolution.Ambiguous(exact.map { candidateAt(messages, it) })
                        else -> {
                            val q = target.quote.lowercase()
                            val loose = mutableListOf<Int>()
                            for (i in 0 until messages.length()) {
                                val t = messages.optJSONObject(i)?.optString("text", "") ?: ""
                                if (t.lowercase().contains(q)) loose.add(i)
                            }
                            when {
                                loose.size == 1 ->
                                    Resolution.Found(loose[0], messages.getJSONObject(loose[0]))
                                loose.size > 1 ->
                                    Resolution.Ambiguous(loose.map { candidateAt(messages, it) })
                                else ->
                                    Resolution.NotFound("the quote \"${excerptOf(target.quote, 60)}\"")
                            }
                        }
                    }
                }
            }
            is Target.ByPosition -> {
                when (target.position) {
                    "last_nova", "last_user" -> {
                        val kind = if (target.position == "last_nova") "nova" else "user"
                        var found = -1
                        for (i in messages.length() - 1 downTo 0) {
                            if (messages.optJSONObject(i)?.optString("kind", "") == kind) {
                                found = i
                                break
                            }
                        }
                        if (found >= 0) {
                            Resolution.Found(found, messages.getJSONObject(found))
                        } else {
                            Resolution.NotFound("position ${target.position} (this chat has no $kind message)")
                        }
                    }
                    "last", "nth_from_end" -> {
                        val bubbles = mutableListOf<Int>()
                        for (i in 0 until messages.length()) {
                            val k = messages.optJSONObject(i)?.optString("kind", "") ?: ""
                            if (isBubble(k)) bubbles.add(i)
                        }
                        val n = if (target.position == "last") 1 else target.n
                        if (n >= 1 && n <= bubbles.size) {
                            val idx = bubbles[bubbles.size - n]
                            Resolution.Found(idx, messages.getJSONObject(idx))
                        } else {
                            Resolution.NotFound(
                                "position ${target.position}" +
                                    (if (target.position == "nth_from_end") " with n=${target.n}" else "") +
                                    " (this chat has ${bubbles.size} message(s) it could mean)"
                            )
                        }
                    }
                    else -> Resolution.NotFound("position \"${target.position}\"")
                }
            }
            Target.Unspecified ->
                Resolution.NotFound("no target — no message_id, quote or position was given")
        }
    }

    /** Build the [Target] a tool call's arguments name:
     *  message_id wins, then quote, then position. */
    fun targetFromArgs(args: JSONObject): Target {
        val id = args.optString("message_id", "")
        if (id.isNotEmpty()) return Target.ById(id)
        val quote = args.optString("quote", "")
        if (quote.isNotEmpty()) return Target.ByQuote(quote)
        val position = args.optString("position", "")
        if (position.isNotEmpty()) return Target.ByPosition(position, args.optInt("n", 0))
        return Target.Unspecified
    }

    /**
     * The step's target label (design §3.4): the resolved
     * message named by chat position + its first words; an
     * unresolved target is named by what was asked for, so the
     * step tells the truth either way.
     */
    fun targetLabel(messages: JSONArray, target: Target): String {
        return when (val r = resolveTarget(messages, target)) {
            is Resolution.Found -> {
                val text = r.message.optString("text", "")
                "chat message ${r.index + 1} — \"${excerptOf(text, 40)}\""
            }
            is Resolution.Ambiguous ->
                "the message matching \"${(target as? Target.ByQuote)?.quote?.let { excerptOf(it, 40) } ?: "that target"}\" (more than one match)"
            is Resolution.NotFound -> when (target) {
                is Target.ById -> "message ${target.messageId}"
                is Target.ByQuote -> "the message containing \"${excerptOf(target.quote, 40)}\""
                is Target.ByPosition ->
                    if (target.position == "nth_from_end") {
                        "the message ${target.n} back from the end"
                    } else {
                        "the ${target.position.replace('_', ' ')} message"
                    }
                Target.Unspecified -> "a message in this chat"
            }
        }
    }

    // ---------- eligibility (design §4.3) ----------

    /**
     * Why [message] cannot be edited to [newText], or null
     * when the edit may proceed. Pure: the note / voice-note /
     * unanswered-card refusals read the message; the blank /
     * identical / options-markup refusals read the pair.
     */
    fun ineligibility(message: JSONObject, newText: String): String? {
        val kind = message.optString("kind", "")
        if (!isBubble(kind)) {
            return "that is a note, not a chat message — notes carry records (steps, cards, compacted briefs and converted summaries) and cannot be edited."
        }
        if (message.optString("voiceNoteId", "").isNotEmpty()) {
            return "that message is a voice-note label, not a transcript — editing it would falsify what the record says happened."
        }
        val opts = message.optJSONArray("options")
        if (kind == "nova" && opts != null && opts.length() > 0 && !message.has("chosenOption")) {
            return "that message carries an options card that has not been answered yet — editing its text would orphan the live card. Its text can be edited after an option is chosen."
        }
        if (newText.isBlank()) {
            return "the replacement text is blank — an edit is not a deletion, so a message is never emptied."
        }
        if (newText == message.optString("text", "")) {
            return "the replacement is identical to the current text — nothing would change."
        }
        if (kind == "nova" && newText.contains("[[options:")) {
            return "the replacement carries [[options: markup — option cards are created when a message is first sent, never edited in."
        }
        return null
    }

    // ---------- the line diff (design §3.1) ----------

    /** One computed diff: its display [lines] (prefixed
     *  "+ " / "- " / "  ", capped at [DIFF_CAP]) and its exact
     *  [adds] / [dels] counts, which are never truncated. */
    data class Diff(val lines: List<String>, val adds: Int, val dels: Int)

    /**
     * An LCS line diff of [oldText] -> [newText], pure. Lines
     * are prefixed exactly as Step.toJson's "diff" array and
     * NovaStepsView.editorRows already speak. Past the cap the
     * stored lines end with one explicit truncation line; the
     * counts stay exact. A text pair too large for the LCS
     * table falls back to a replace-all diff (every old line a
     * deletion, every new line an addition) — still a true
     * diff with exact counts, never a guess.
     */
    fun lineDiff(oldText: String, newText: String): Diff {
        val oldLines = oldText.split("\n")
        val newLines = newText.split("\n")
        val lines = ArrayList<String>()
        var adds = 0
        var dels = 0
        if (oldLines.size.toLong() * newLines.size.toLong() > 1_000_000L) {
            for (l in oldLines) {
                lines.add("- $l")
                dels++
            }
            for (l in newLines) {
                lines.add("+ $l")
                adds++
            }
        } else {
            val n = oldLines.size
            val m = newLines.size
            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    dp[i][j] = if (oldLines[i] == newLines[j]) {
                        dp[i + 1][j + 1] + 1
                    } else {
                        maxOf(dp[i + 1][j], dp[i][j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < n && j < m) {
                when {
                    oldLines[i] == newLines[j] -> {
                        lines.add("  " + oldLines[i])
                        i++
                        j++
                    }
                    dp[i + 1][j] >= dp[i][j + 1] -> {
                        lines.add("- " + oldLines[i])
                        dels++
                        i++
                    }
                    else -> {
                        lines.add("+ " + newLines[j])
                        adds++
                        j++
                    }
                }
            }
            while (i < n) {
                lines.add("- " + oldLines[i])
                dels++
                i++
            }
            while (j < m) {
                lines.add("+ " + newLines[j])
                adds++
                j++
            }
        }
        val capped = if (lines.size > DIFF_CAP) {
            val kept = ArrayList(lines.subList(0, DIFF_CAP - 1))
            kept.add("… ${lines.size - (DIFF_CAP - 1)} more changed lines")
            kept
        } else {
            lines
        }
        return Diff(capped, adds, dels)
    }

    // ---------- the outcome (design §2.3 / §7 E11) ----------

    /**
     * The sealed result of NovaChat.editMessageText. Only
     * [Edited] may ever be reported as an edit that landed —
     * it is produced solely after the mutation is saved and
     * the stored text is re-read and matches (E11c).
     */
    sealed class EditOutcome {
        data class Edited(
            val messageId: String,
            val kind: String,
            val position: Int,
            val adds: Int,
            val dels: Int,
            val diffLines: List<String>,
            val newText: String
        ) : EditOutcome()

        data class Refused(val reason: String) : EditOutcome()
        data class Ambiguous(val candidates: List<Candidate>) : EditOutcome()
        data class NotFound(val tried: String) : EditOutcome()
        data class Failed(val reason: String) : EditOutcome()
    }

    /**
     * THE outcome -> tool-result mapping (design §2.4): the
     * one site where an edit's success is worded, derived from
     * the sealed outcome only (E11b) — no other code path may
     * claim an edit landed.
     */
    fun resultTextFor(outcome: EditOutcome): String = when (outcome) {
        is EditOutcome.Edited ->
            "I edited that message in place (chat message ${outcome.position}, +${outcome.adds} −${outcome.dels}). " +
                "The original is preserved on the message's record. It now reads: \"${excerptOf(outcome.newText, 120)}\""
        is EditOutcome.Refused ->
            "Not edited: ${outcome.reason}"
        is EditOutcome.Ambiguous -> {
            val sb = StringBuilder(
                "Not edited: that target matches ${outcome.candidates.size} messages, so none was picked. " +
                    "Ask the owner which one he means before editing:"
            )
            for (c in outcome.candidates) {
                sb.append("\n- chat message ${c.index + 1} (${c.kind}): \"${c.excerpt}\"")
            }
            sb.toString()
        }
        is EditOutcome.NotFound ->
            "Not edited: no message matched ${outcome.tried}. A message can be unreachable because it was " +
                "compacted into a brief, the chat was converted to a summary, or it was deleted. " +
                "Ask the owner for the exact words from the message."
        is EditOutcome.Failed ->
            "The edit did not land: ${outcome.reason} Do not tell the owner it changed — check the message first."
    }

    /** The short honest reason a refused / ambiguous / failed
     *  edit settles its step with (design §3.4). */
    fun stepFailTextFor(outcome: EditOutcome): String = when (outcome) {
        is EditOutcome.Refused -> outcome.reason
        is EditOutcome.Ambiguous -> "That could be more than one message, so none of them was edited."
        is EditOutcome.NotFound -> "No message matched ${outcome.tried}."
        is EditOutcome.Failed -> outcome.reason
        is EditOutcome.Edited -> ""
    }

    // ---------- the render model (design §3.3 / E12) ----------

    /**
     * The bubble's Edited marker text for [m], or null when
     * the message carries no edits (or is not a bubble kind) —
     * the render-model fact messageView renders, in the
     * isBubbleKind / showsMessageActions precedent.
     */
    fun editedMarker(m: JSONObject): String? {
        if (!isBubble(m.optString("kind", ""))) return null
        val edits = m.optJSONArray("edits") ?: return null
        if (edits.length() == 0) return null
        return "Edited"
    }

    /** One line of the history sheet's render model. */
    sealed class HistoryLine {
        data class Current(val text: String) : HistoryLine()
        data class Edit(
            val by: String,
            val ts: Long,
            val adds: Int,
            val dels: Int,
            val toolCallId: String
        ) : HistoryLine()

        data class Diff(val line: String) : HistoryLine()
        data class Original(val text: String) : HistoryLine()
    }

    /**
     * The history sheet's lines for [m]: the current text
     * first, then each edit newest-first (its header, then its
     * diff lines), and the original text at the foot — the
     * folded-by-default record the charter names. Empty when
     * the message was never edited.
     */
    fun historyLines(m: JSONObject): List<HistoryLine> {
        val edits = m.optJSONArray("edits") ?: return emptyList()
        if (edits.length() == 0) return emptyList()
        val out = ArrayList<HistoryLine>()
        out.add(HistoryLine.Current(m.optString("text", "")))
        for (i in edits.length() - 1 downTo 0) {
            val e = edits.optJSONObject(i) ?: continue
            out.add(
                HistoryLine.Edit(
                    e.optString("by", "owner"),
                    e.optLong("ts", 0L),
                    e.optInt("adds", 0),
                    e.optInt("dels", 0),
                    e.optString("toolCallId", "")
                )
            )
            val diff = e.optJSONArray("diff")
            if (diff != null) {
                for (k in 0 until diff.length()) {
                    out.add(HistoryLine.Diff(diff.optString(k)))
                }
            }
        }
        val first = edits.optJSONObject(0)
        out.add(HistoryLine.Original(first?.optString("prevText", "") ?: ""))
        return out
    }

    // ---------- the tool declarations (design §2.2) ----------

    const val EDIT_DESC =
        "Edit a message already in this chat, in place: its whole text is replaced by new_text and the original stays preserved on the message's record. Use only on the owner's instruction; edit his messages only when he tells you to, and never edit your own message silently — announce a self-correction in the same reply and set self_correction. Target with exactly one of message_id, quote (a verbatim piece of the text), or position: last_nova, last_user, last, or nth_from_end with n. If a quote matches two messages, nothing is edited — ask him which one. Notes, compacted text and converted summaries cannot be edited. An edit is not a deletion: blank new_text is refused."

    fun toolOaEditChatMessage(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", TOOL_NAME)
                .put("description", EDIT_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("message_id", JSONObject().put("type", "string").put("description", "The exact stored id of the message to edit."))
                                .put("quote", JSONObject().put("type", "string").put("description", "A verbatim piece of the target message's text."))
                                .put("position", JSONObject().put("type", "string").put("enum", JSONArray().put("last_nova").put("last_user").put("last").put("nth_from_end")).put("description", "Which message, by its place in the chat."))
                                .put("n", JSONObject().put("type", "integer").put("description", "For position nth_from_end: 1 is the last message."))
                                .put("new_text", JSONObject().put("type", "string").put("description", "The whole replacement text."))
                                .put("chat_id", JSONObject().put("type", "string").put("description", "The chat to edit in; absent means the current chat."))
                                .put("self_correction", JSONObject().put("type", "boolean").put("description", "True only when you are correcting your own message on your own initiative."))
                        )
                        .put("required", JSONArray().put("new_text"))
                )
        )

    fun toolGEditChatMessage(): JSONObject = JSONObject()
        .put("name", TOOL_NAME)
        .put("description", EDIT_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("message_id", JSONObject().put("type", "STRING"))
                        .put("quote", JSONObject().put("type", "STRING"))
                        .put("position", JSONObject().put("type", "STRING").put("enum", JSONArray().put("last_nova").put("last_user").put("last").put("nth_from_end")))
                        .put("n", JSONObject().put("type", "INTEGER"))
                        .put("new_text", JSONObject().put("type", "STRING"))
                        .put("chat_id", JSONObject().put("type", "STRING"))
                        .put("self_correction", JSONObject().put("type", "BOOLEAN"))
                )
                .put("required", JSONArray().put("new_text"))
        )
}
