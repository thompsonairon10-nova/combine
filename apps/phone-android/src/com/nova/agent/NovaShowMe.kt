package com.nova.agent

/**
 * NovaShowMe — BUILD 67 (charter INTERACTIVE-HTML-AND-WEBAPP-LINKS
 * items (a)–(c); owner's words 2026-11-23 23:48–23:52 EST).
 *
 * The show-me surface's pure seams:
 *  - [cueIn] — his standing cue family: "show me", "let me
 *    see", "let me see it", "can I see", "show it" and their
 *    plain kin. When a cue fires, the turn's prompt carries
 *    [SHOW_ME_PROMPT]: she SHOWS the thing — raises its card
 *    in the chat (NovaHtmlCard's derived card over her html
 *    block) — instead of describing it or pasting code.
 *  - The same prompt line carries her standing default,
 *    cue or no cue in spirit: anything she MAKES is shown
 *    first (a page as its live card, a diagram as a drawn
 *    page, a document as a readable page), and only then
 *    talked about.
 *
 * Pure: no Android, no store — the fixture drives the exact
 * shipped cue set.
 *
 * ENGINE (nova-html-engine lane, 2026-11-25): the card this
 * prompt promises is rendered by NovaHtmlEngine — the
 * extraction no longer requires exactly one fence, the
 * page's state persists across re-renders, and a failed
 * page degrades to one plain line. The prompt's second
 * paragraph states the page's state contract
 * (__novaRestore / novaState.set).
 */
object NovaShowMe {

    /** His cue phrases, lowercased — matched as substrings
     *  of his folded text, the plain family of "show me" /
     *    "let me see it". Deliberately narrow: an ordinary
     *  "show" inside other talk ("show up", "showed me the
     *  error" is his report, not a cue to render) — the
     *  phrases below are the ones that ask to SEE a thing. */
    private val CUES: List<String> = listOf(
        "show me", "let me see", "can i see", "may i see",
        "show it", "show that", "let me look", "i want to see",
        "want to see it", "see it live", "show us"
    )

    /** True when [text] carries one of his show-me cues. */
    fun cueIn(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        return CUES.any { t.contains(it) }
    }

    /**
     * The prompt line a cue firing adds to the turn's
     * system text (and the standing default it states):
     * showing first is her default for anything she makes —
     * a page she writes rides her reply as an html block and
     * the chat raises it as a live, working card; a diagram
     * is a DRAWN page (an html block carrying drawn SVG),
     * never mermaid source or a code paste; a document is a
     * readable page in her words. When he asks to see a
     * thing, the answer SHOWS it.
     */
    const val SHOW_ME_PROMPT: String =
        "\n\nShowing, not telling: when he asks to see something (\"show me\", \"let me see it\" and their kin), SHOW it — do not describe it, do not paste code, do not give a file path. Anything you make is shown first: a page or app you write rides your reply as one html block (a fenced block tagged html holding the whole page), and the chat raises it as a live, working card he can use and enlarge; a diagram is a drawn page — an html block carrying drawn SVG with plain labels — never diagram source text; a document is a readable page in your words. Write the thing itself, in the block, and let the card be the showing." +
        "\n\nThe card is a live page, run by the html engine: it renders and works right in the chat, and it can keep its own state. When the page has state (a count, a pick, typed words), paint it from a state object: define window.__novaRestore = function(state) { ... } to draw from the saved state, and call novaState.set(key, value) whenever the state changes — what he taps is still there when the chat re-renders. One page per showing: the first html block in your reply is the one that renders (or make the whole reply the page itself); other blocks ride as ordinary code cards, so keep the page to one block."
}
