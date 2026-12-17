package com.nova.agent

import org.json.JSONArray

/**
 * The source-display law (commit 2b33681, "Keep source and
 * diffs out of chat unless requested"): source code and diffs
 * stay OUT of the chat face unless the owner explicitly asks
 * for them, and the ask is per-turn — a reply's saved record
 * carries whether ITS turn asked (NovaChat stamps
 * `sourceRequested` / `diffsRequested` at the append door), so
 * a later render never inherits permission from a different
 * message.
 *
 * This object is the one seam the render path reads for that
 * law. Its text functions restore exactly the behaviour the
 * call sites carried before the law was named: the settled
 * bubble shows her words with fenced blocks elided (the
 * blocks render as their own code cards under the bubble
 * only when the turn asked), a carried HTML page keeps the
 * engine's lead/outro treatment, and streaming text passes
 * through the engine's streaming guard so raw HTML source
 * never spills mid-stream.
 */
object NovaCodeDisplayPolicy {

    // ---------- the ask: did HIS words request it? ----------

    /** The display verbs of an explicit ask. The list is kept
     *  tight on purpose: a missed ask falls back to the law's
     *  default (source stays out), while a loose match would
     *  put code on the face he never asked to see. */
    private const val DISPLAY_VERBS =
        "(?:show|see|send|give|print|post|share|display|paste)"

    private val CODE_REQUEST = Regex(
        "(?i)\\b$DISPLAY_VERBS\\b[^.?!\\n]{0,40}?\\b(?:source\\s+code|code|source)\\b"
    )

    private val DIFF_REQUEST = Regex(
        "(?i)\\b$DISPLAY_VERBS\\b[^.?!\\n]{0,40}?\\bdiffs?\\b" +
            "|\\bwhat(?:'s| is| was) the diff\\b"
    )

    /** True when [userText] explicitly asks to see code or
     *  source ("show me the code", "send me the source", …). */
    fun explicitlyRequestsCode(userText: String): Boolean =
        CODE_REQUEST.containsMatchIn(userText)

    /** True when [userText] explicitly asks to see a diff
     *  ("show the diff", "what's the diff", …). */
    fun explicitlyRequestsDiff(userText: String): Boolean =
        DIFF_REQUEST.containsMatchIn(userText)

    /** True when the LATEST user message in [messages] asked
     *  for a diff — the live list model's `showDiffs` read: a
     *  live diff renders only for the turn whose owner asked. */
    fun latestUserAskedForDiff(messages: JSONArray): Boolean {
        for (i in messages.length() - 1 downTo 0) {
            val m = messages.optJSONObject(i) ?: continue
            if (m.optString("kind") == "user") {
                return explicitlyRequestsDiff(m.optString("text"))
            }
        }
        return false
    }

    // ---------- the text seams ----------

    private val ACTION_THOUGHT_BLOCK = Regex("(?is)<\\s*action_thought\\b[^>]*>.*?</\\s*action_thought\\s*>|<\\s*action_thought\\b[^>]*>.*$")
    private val PRIVATE_THOUGHT_BLOCK = Regex("(?is)<\\s*private_thought\\b[^>]*>.*?</\\s*private_thought\\s*>|<\\s*private_thought\\b[^>]*>.*$")
    private val THOUGHT_TAG = Regex("(?is)</?\\s*(?:action_thought|private_thought)\\b[^>]*>")

    private fun partialThoughtTagTail(text: String): Int {
        val lt = text.lastIndexOf('<')
        if (lt < 0 || text.length - lt > 32) return -1
        val tail = text.substring(lt)
        if (tail.contains('>')) return -1
        val candidate = tail.removePrefix("<").trimStart().removePrefix("/").trimStart().lowercase()
        if (candidate.isEmpty()) return -1
        return if ("action_thought".startsWith(candidate) || "private_thought".startsWith(candidate)) lt else -1
    }

    /** Remove action/private thought tags and their bodies from text.
     *  [streaming] also hides a dangling partial tag at the tail. */
    fun stripThoughtTags(text: String, streaming: Boolean = false): String {
        var out = text
        var changed = false
        if (ACTION_THOUGHT_BLOCK.containsMatchIn(out)) { out = ACTION_THOUGHT_BLOCK.replace(out, ""); changed = true }
        if (PRIVATE_THOUGHT_BLOCK.containsMatchIn(out)) { out = PRIVATE_THOUGHT_BLOCK.replace(out, ""); changed = true }
        if (THOUGHT_TAG.containsMatchIn(out)) { out = THOUGHT_TAG.replace(out, ""); changed = true }
        if (streaming) {
            val cut = partialThoughtTagTail(out)
            if (cut >= 0) { out = out.substring(0, cut); changed = true }
        }
        if (!changed) return text
        return out.replace(Regex("\\n{3,}"), "\\n\\n").trim()
    }

    /** The streaming face of a text still arriving: thought tags and
     *  HTML/code blocks never spill into chat; HTML waits for the preview. */
    fun streamingText(text: String): String {
        val cleaned = stripThoughtTags(text, streaming = true)
        val htmlHandled = NovaHtmlEngine.streamingDisplayText(cleaned)
        val out = NovaMark.visibleTextExcluding(htmlHandled) { true }
        if (out.isBlank() && (NovaMark.codeBlocks(cleaned).isNotEmpty() || NovaHtmlEngine.hasPage(cleaned) || htmlHandled.isNotBlank())) {
            return if (NovaHtmlEngine.hasPage(cleaned) || NovaHtmlEngine.streamingDisplayText(cleaned).contains("Building your preview")) "Building your preview…" else "Preparing content…"
        }
        return out
    }

    /** A settled reply's fenced source blocks, split out in order. */
    fun sourceSegments(text: String): List<NovaMark.Seg> =
        NovaMark.codeBlocks(text)

    /** The settled bubble's visible text: thought tags, code (block and
     *  inline), and raw HTML are elided; preview cards render separately. */
    fun visibleText(text: String): String {
        val cleaned = stripThoughtTags(text)
        val noCode = NovaMark.visibleTextExcluding(cleaned) { true }
        if (NovaHtmlEngine.hasPage(cleaned)) return NovaHtmlEngine.visibleText(noCode)
        return noCode
    }
}
