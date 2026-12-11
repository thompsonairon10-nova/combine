package com.nova.agent

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan

/**
 * NovaMark — her message markup, rendered (vc88 CHANGE 23(i),
 * owner screenshots 2026-11-18 15:13 EST): her final answers
 * reached the thread with RAW markdown in them — literal
 * "**Short answer…**" asterisks on screen. The root fix is
 * that the FACE renders her markup, here:
 *
 *  - [parse] is the PURE parser (no Android state is touched
 *    by it — the segments are plain data, host-testable like
 *    the NovaLinkify / NovaSteps seams): it splits her text
 *    into [Seg]s carrying bold, link and code structure.
 *    "**bold**" becomes a bold segment; "[label](url)"
 *    becomes a segment whose visible text is the label and
 *    whose link is the url. A marker that does not parse
 *    stays literal text — EXCEPT a stray "**": an unmatched
 *    "**" is DROPPED, never shown, so no asterisk pair can
 *    survive into what he sees.
 *  - [apply] is the thin Android applier over [spanPlan]
 *    (the pure plan both it and the host fixture read): bold
 *    segments wear a StyleSpan, link segments a URLSpan, and
 *    NovaLinkify then linkifies the VISIBLE text's bare URLs,
 *    phone numbers and emails exactly as before (G23) —
 *    NovaMark structures the markup, NovaLinkify keeps its
 *    own job; spans NovaMark already linked are not
 *    re-spanned.
 *
 * CHAT RENDER (owner orders 2026-11-22 09:55 / 10:06 EST):
 *  - LINKS wear NovaTheme.linkInk() — a colour clearly
 *    different from the words around them. (Before this,
 *    the overlay below wore NovaTheme.accent(), which since
 *    vc99 is body ink — links were tappable but invisible
 *    as links.)
 *  - CODE renders in SEMANTIC colours: a `code` span is a
 *    code segment (backticks stripped, contents never
 *    re-parsed, never linkified), and a fenced block
 *    (```lang … ```) is a block code segment carrying its
 *    language. Code segments are tokenized by NovaSyntax
 *    and wear NovaTheme's syntax set (keyword / string /
 *    function / number / type / comment, each its own
 *    colour) in a monospace face; an unknown language stays
 *    plain — never coloured wrong. An inline span carries
 *    no language marker in the text, so it tokenizes as
 *    Kotlin ([INLINE_CODE_LANG] — her code is overwhelmingly
 *    Kotlin; freeze decision, CHAT RENDER 2026-11-22); a
 *    fenced block keeps its declared language, and a fence
 *    tag the tokenizer does not know still stays plain.
 *
 * Applied in NovaMainActivity to HER settled messages
 * (messageView's her branch, through selectableBody) and to
 * the streaming preview in renderChat, so mid-stream markers
 * never show either. His messages are NOT passed through
 * here — his text is literal.
 */
object NovaMark {

    /** The language an inline `code` span tokenizes as: the
     *  span carries no marker of its own, and her code is
     *  overwhelmingly Kotlin (CHAT RENDER freeze decision,
     *  2026-11-22). Fenced blocks are unaffected — they keep
     *  their declared language, unknown tags stay plain. */
    const val INLINE_CODE_LANG = "kotlin"

    /** One visible run of her text: [text] is what he sees,
     *  [bold] renders it bold, [link] (when non-null) makes
     *  the run tappable to that target. [code] marks a code
     *  run (an inline `code` span, or a fenced block when
     *  [block] is set) wearing [lang]'s semantic colours. */
    data class Seg(
        val text: String,
        val bold: Boolean = false,
        val link: String? = null,
        val code: Boolean = false,
        val lang: String? = null,
        val block: Boolean = false
    )

    /**
     * Parse [text] into its visible segments. Fenced blocks
     * are split out first (a ``` fence at a line start, its
     * info string the language; an unterminated fence — her
     * text still streaming — makes the rest one block, so
     * mid-stream code already renders as code); everything
     * between fences goes through [parseRun].
     */
    fun parse(text: String): List<Seg> {
        val out = ArrayList<Seg>()
        var i = 0
        while (i < text.length) {
            val atLineStart = i == 0 || text[i - 1] == '\n'
            if (atLineStart && text.startsWith("```", i)) {
                val nl = text.indexOf('\n', i)
                val info = (if (nl >= 0) text.substring(i + 3, nl) else text.substring(i + 3)).trim()
                val contentStart = if (nl >= 0) nl + 1 else text.length
                var closeStart = -1
                var closeEnd = text.length
                var j = contentStart
                while (j < text.length) {
                    val eol = text.indexOf('\n', j)
                    val lineEnd = if (eol < 0) text.length else eol
                    if (text.substring(j, lineEnd).trimStart().startsWith("```")) {
                        closeStart = j
                        closeEnd = lineEnd
                        break
                    }
                    if (eol < 0) break
                    j = eol + 1
                }
                val content = if (closeStart >= 0) {
                    text.substring(contentStart, closeStart).removeSuffix("\n")
                } else {
                    text.substring(contentStart)
                }
                out.add(Seg(content, code = true, lang = info.ifEmpty { null }, block = true))
                i = if (closeStart >= 0) closeEnd else text.length
            } else {
                var nextFence = text.length
                var j = i
                while (j < text.length) {
                    val eol = text.indexOf('\n', j)
                    if (eol < 0) break
                    val ls = eol + 1
                    if (text.startsWith("```", ls)) { nextFence = ls; break }
                    j = ls
                }
                out.addAll(parseRun(text.substring(i, nextFence), bold = false))
                i = nextFence
            }
        }
        return out
    }

    /** The text he actually sees: every segment's text joined. */
    fun visibleText(text: String): String = parse(text).joinToString("") { it.text }

    // ---------- DEFECT-FIX lane, Track 1 (2026-11-22): pure render seams ----------
    // Added for the delivery fix (TRACK-1-DELIVERY §3.1/§3.2):
    // the render layer needs a fenced block's identity (to front
    // it with a card, or to give it its own actions) and a way to
    // ELIDE a block from the bubble text without touching the
    // stored record. Both seams are pure over [parse]; parse /
    // spanPlan / apply behaviour is byte-unchanged.

    /** The fenced code blocks of [text], in order: the
     *  block segments of [parse] (code = true, block = true),
     *  each carrying its raw source in [Seg.text] (fences
     *  stripped) and its declared language in [Seg.lang]
     *  (null for an untagged fence). Inline `code` spans are
     *  NOT blocks and never appear here. */
    fun codeBlocks(text: String): List<Seg> =
        parse(text).filter { it.code && it.block }

    /**
     * The visible text of [text] with every block segment
     * matching [blockPredicate] ELIDED — the render-layer
     * seam of TRACK-1 §3.1/§3.2: messageView renders the
     * bubble from this string and renders each elided block
     * as its own view (htmlCard / codeBlockView) below it.
     * Non-block segments are never elided, whatever the
     * predicate says. The stored text is untouched; only the
     * rendered string changes. Surrounding newlines that
     * belonged to elided fences collapse to at most one blank
     * line, and the result is trimmed of leading/trailing
     * blank lines, so an elided-only message renders empty
     * (the card below the bubble carries the content).
     */
    fun visibleTextExcluding(text: String, blockPredicate: (Seg) -> Boolean): String {
        val kept = StringBuilder()
        for (seg in parse(text)) {
            if (seg.block && seg.code && blockPredicate(seg)) continue
            kept.append(seg.text)
        }
        return kept.toString()
            .replace(Regex("\n{3,}"), "\n\n")
            .trim('\n')
    }

    /** The [blockIndex]-th fenced block elided (0-based, in
     *  [codeBlocks] order) — the §3.1 single-html-fence form:
     *  elide exactly that one block, keep every other segment.
     *  An out-of-range index elides nothing. */
    fun visibleTextExcluding(text: String, blockIndex: Int): String {
        if (blockIndex < 0) return visibleText(text)
        var seen = -1
        return visibleTextExcluding(text) { seg ->
            seen++
            seen == blockIndex
        }
    }

    private fun parseRun(text: String, bold: Boolean): List<Seg> {
        val out = ArrayList<Seg>()
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) {
                out.add(Seg(plain.toString(), bold))
                plain.setLength(0)
            }
        }
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val close = text.indexOf("**", i + 2)
                    when {
                        // Unmatched "**": dropped, not shown —
                        // a stray pair never survives.
                        close < 0 -> i += 2
                        // An empty pair ("****") carries no
                        // words; both markers are consumed.
                        close == i + 2 -> i += 2
                        else -> {
                            flush()
                            out.addAll(parseRun(text.substring(i + 2, close), bold = true))
                            i = close + 2
                        }
                    }
                }
                text[i] == '`' -> {
                    val close = text.indexOf('`', i + 1)
                    if (close < 0) {
                        // An unmatched backtick is ordinary
                        // text — only "**" has the drop rule.
                        plain.append('`')
                        i += 1
                    } else {
                        flush()
                        // A code span: backticks stripped, no
                        // bold, no link, and its contents are
                        // never re-parsed — it is a code
                        // segment, rendered in the semantic
                        // colours by [apply] (CHAT RENDER).
                        // It carries no language marker, so it
                        // tokenizes as [INLINE_CODE_LANG].
                        out.add(Seg(text.substring(i + 1, close), bold = false, code = true, lang = INLINE_CODE_LANG))
                        i = close + 1
                    }
                }
                text[i] == '[' -> {
                    val mid = text.indexOf("](", i + 1)
                    val close = if (mid >= 0) text.indexOf(')', mid + 2) else -1
                    val label = if (mid >= 0) text.substring(i + 1, mid) else ""
                    val url = if (mid >= 0 && close >= 0) text.substring(mid + 2, close) else ""
                    if (mid >= 0 && close >= 0 && label.isNotEmpty() && url.isNotEmpty() &&
                        url.none { it.isWhitespace() }
                    ) {
                        flush()
                        out.add(Seg(label, bold, url))
                        i = close + 1
                    } else {
                        plain.append('[')
                        i += 1
                    }
                }
                else -> {
                    plain.append(text[i])
                    i += 1
                }
            }
        }
        flush()
        return out
    }

    /** One planned span over the VISIBLE text: [kind] is
     *  "bold", "link" or "code"; [link] carries a link plan's
     *  target; a code plan carries its [lang] and [block]
     *  form, and its NovaSyntax [runs] (offsets relative to
     *  the plan's start). Pure data — the host fixture reads
     *  the same plan [apply] renders. */
    data class Plan(
        val start: Int,
        val end: Int,
        val kind: String,
        val link: String? = null,
        val lang: String? = null,
        val block: Boolean = false,
        val runs: List<NovaSyntax.Run> = emptyList()
    )

    /**
     * The pure span plan over [text]'s visible form: bold
     * segments, link segments (markup links plus NovaLinkify's
     * bare URL / phone / email spans over whatever visible
     * text the markup did not already link — never inside a
     * code segment), and code segments with their semantic
     * runs.
     */
    fun spanPlan(text: String): List<Plan> {
        val plans = ArrayList<Plan>()
        val linked = ArrayList<Pair<Int, Int>>()
        val coded = ArrayList<Pair<Int, Int>>()
        val visible = StringBuilder()
        for (seg in parse(text)) {
            if (seg.text.isEmpty()) continue
            val start = visible.length
            visible.append(seg.text)
            val end = visible.length
            if (seg.bold) plans.add(Plan(start, end, "bold"))
            if (seg.link != null) {
                plans.add(Plan(start, end, "link", link = seg.link))
                linked.add(start to end)
            }
            if (seg.code) {
                plans.add(
                    Plan(
                        start, end, "code", lang = seg.lang, block = seg.block,
                        runs = NovaSyntax.runs(seg.text, seg.lang)
                    )
                )
                coded.add(start to end)
            }
        }
        val visibleText = visible.toString()
        for (span in NovaLinkify.findLinks(visibleText)) {
            if (linked.any { span.start < it.second && it.first < span.end }) continue
            if (coded.any { span.start < it.second && it.first < span.end }) continue
            plans.add(Plan(span.start, span.end, "link", link = span.target))
        }
        return plans.sortedBy { it.start }
    }

    /**
     * The Android form of [spanPlan]: a
     * SpannableStringBuilder over the visible text —
     * StyleSpan over bold plans, URLSpan over link plans,
     * monospace + the theme's syntax colours over code
     * plans. Once every URLSpan is in place, each one also
     * wears the theme's LINK ink (CHAT RENDER: linkInk(),
     * clearly different from the body text; the vc99 overlay
     * wore accent(), which is body ink since vc99).
     */
    fun apply(text: String): SpannableStringBuilder {
        val sb = SpannableStringBuilder(visibleText(text))
        for (plan in spanPlan(text)) {
            when (plan.kind) {
                "bold" -> sb.setSpan(
                    StyleSpan(Typeface.BOLD), plan.start, plan.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                "link" -> sb.setSpan(
                    URLSpan(plan.link), plan.start, plan.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                "code" -> {
                    sb.setSpan(
                        TypefaceSpan("monospace"), plan.start, plan.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    if (plan.block) {
                        sb.setSpan(
                            BackgroundColorSpan(NovaTheme.surfaceAlt()), plan.start, plan.end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                    for (run in plan.runs) {
                        if (run.kind == NovaSyntax.Kind.PLAIN) continue
                        sb.setSpan(
                            ForegroundColorSpan(NovaTheme.syntaxColor(run.kind)),
                            plan.start + run.start, plan.start + run.end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }
        }
        for (span in sb.getSpans(0, sb.length, URLSpan::class.java)) {
            sb.setSpan(
                ForegroundColorSpan(NovaTheme.linkInk()),
                sb.getSpanStart(span), sb.getSpanEnd(span),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return sb
    }
}
