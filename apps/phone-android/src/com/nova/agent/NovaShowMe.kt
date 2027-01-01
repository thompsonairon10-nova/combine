package com.nova.agent

/**
 * NovaShowMe — BUILD 67 (charter INTERACTIVE-HTML-AND-WEBAPP-LINKS
 * items (a)–(c); owner's words 2026-11-23 23:48–23:52 EST).
 *
 * The show-me surface's pure seams:
 *  - [cueIn] — his standing cue family: "show me", "let me
 *    see", "let me see it", "can I see", "show it" and their
 *    plain kin. When a cue fires, the turn's prompt carries
 *    [SHOW_ME_PROMPT]: she SHOWS the thing — offers her html
 *    block as a page preview (NovaHtmlPreview, opened from
 *    the message's Open preview action) — instead of
 *    describing it or pasting code.
 *  - The same prompt line carries her standing default:
 *    anything she MAKES is shown first (a page as a live
 *    preview, a diagram as a drawn page, a document as a
 *    readable page), and only then talked about. The chat layer also
 *    adds the build preview contract to build turns without a
 *    cue, so previews never depend on "show me".
 *
 * Pure: no Android, no store — the fixture drives the exact
 * shipped cue set.
 *
 * ENGINE (nova-html-engine lane, 2026-11-25): the preview this
 * prompt promises is rendered by NovaHtmlEngine — the
 * extraction no longer requires exactly one fence, the
 * page's state persists across re-renders, and a failed
 * page degrades to one plain line. The prompt's second
 * paragraph states the page's state contract
 * (__novaRestore / novaState.set).
 */
object NovaShowMe {

    private val DIAGRAM_TASK_TERMS = listOf(
        "project", "plan", "breakdown", "workflow", "work flow", "architecture",
        "process", "roadmap", "system", "how it works", "steps", "data flow",
        "decision tree", "timeline", "sequence", "dependencies"
    )

    /** Multi-step or structural explanations benefit from an inline drawn diagram. */
    fun isDiagramTask(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        val asksForExplanation = listOf("plan", "break", "explain", "map", "show", "design", "organize", "compare", "outline", "diagram")
            .any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(t) }
        val subject = DIAGRAM_TASK_TERMS.any { containsDesignTerm(t, it) }
        return (asksForExplanation && subject) || containsDesignTerm(t, "diagram") || containsDesignTerm(t, "flowchart")
    }

    const val DIAGRAM_CHAT_PROMPT: String =
        "\n\nShow a native inline diagram when useful for setup instructions, device connections, architecture, workflows, or decision trees. Use your own title and labels. For diagrams this takes precedence over HTML preview instructions. Put each marker on its own line, outside code fences. Example format:\n[[diagram: Device setup]]\n1. Choose a device\nPhone | Computer\n2. Confirm connection\n[[/diagram]]\nUse 2 to 12 short rows. Each row flows down to the next. Separate parallel choices with | (up to 3 per row). Label choices with their conditions. Use a single row to rejoin branches only if they share the next step. Explain details in ordinary text around it. Skip diagrams for simple replies. Use HTML only for separately requested pages or interactive previews. For other inline visuals choose what helps: Markdown headings and pipe tables with a --- separator per column, Unicode icons, or a captioned illustration on a line like [[illustration: connection|Phone linked to computer]] (phone, computer, server, connection). For interactive graphs put [[bar: Title and units]] or [[line: Title and units]] on its own line, then 2 to 12 rows of label | numeric value, then [[/chart]] on its own line. Use real supplied or verified data only. Never format these as code. Live progress comes from actual steps. When source is requested use fenced code with a language tag."

    private val WEB_BUILD_TERMS = listOf(
        "website", "web site", "webpage", "web page", "landing page",
        "html", "app ui", "app screen", "dashboard", "interface", "prototype",
        "android app", "ios app", "mobile app", "native app", "phone app",
        "mobile screen", "settings screen", "onboarding", "component", "frontend",
        "front end", "web design", "user interface", "ui"
    )

    private val APP_DESIGN_TERMS = listOf(
        "app ui", "app screen", "android app", "ios app", "mobile app",
        "native app", "phone app", "mobile screen", "onboarding"
    )

    private val MOTION_TERMS = listOf(
        "motion", "motions", "animate", "animated", "animation", "animations",
        "transition", "transitions", "gesture", "gestures", "scroll effect", "scroll effects", "easing"
    )

    private val REVIEW_TERMS = listOf(
        "audit", "review", "critique", "check", "inspect", "find issue", "find issues",
        "find bug", "find bugs", "improve", "improving", "polish", "polishing", "refine", "refinement"
    )

    private fun containsDesignTerm(text: String, term: String): Boolean {
        val pattern = term.split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }
        return Regex("\\b$pattern\\b").containsMatchIn(text.lowercase())
    }

    /** True when a user asks Nova to build or modify a visual web/app artifact. */
    fun isWebBuild(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase()
        val buildVerb = listOf("build", "create", "make", "design", "write", "code", "update", "change", "redesign", "improve", "modify", "add", "fix", "review", "audit", "check", "animate")
            .any { Regex("\\b$it\\b").containsMatchIn(t) }
        val artifact = WEB_BUILD_TERMS.any { containsDesignTerm(t, it) }
        return buildVerb && artifact
    }

    /** True when the visual request targets a mobile app interface. */
    fun isAppDesignTask(text: String): Boolean = APP_DESIGN_TERMS.any { containsDesignTerm(text, it) }

    /** True when the visual web task is specifically about motion. */
    fun isMotionTask(text: String): Boolean = MOTION_TERMS.any { containsDesignTerm(text, it) }

    /** True when the user asks for review or refinement of an existing UI. */
    fun isReviewTask(text: String): Boolean = REVIEW_TERMS.any { containsDesignTerm(text, it) }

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
     * system text. Build turns receive [BUILD_PREVIEW_PROMPT]
     * independently of the cue:
     * showing first is her default for anything she makes —
     * a page she writes rides her reply as an html block and
     * the chat raises it as a live, working card; a diagram
     * is a DRAWN page (an html block carrying drawn SVG),
     * never mermaid source or a code paste; a document is a
     * readable page in her words. When he asks to see a
     * thing, the answer SHOWS it.
     */
    const val BUILD_PREVIEW_PROMPT: String =
        "\n\nAutomatic build preview: whenever you create or modify a website, web page, app UI, dashboard, or other visual interface, include the complete working result as exactly one fenced html block in your reply so Nova's chat offers it as a live interactive preview he can open from your message. Do not wait for the owner to say \"show me\" and do not replace the preview with a description, screenshot, source-file path, or download. Make it usable at phone and desktop sizes; wire visible controls to real interactions; use semantic HTML, accessible focus states, and honor prefers-reduced-motion. For mobile app design, follow the bundled Appllama app-design, UX Usability Foundations, and UI Visual Composition skills. For web design, follow the bundled frontend-design, UX Usability Foundations, UI Visual Composition, and MotionSites guidance as relevant. Preserve existing product behavior and design systems. Keep the HTML block to one page, and put any short explanation outside it."

    const val SHOW_ME_PROMPT: String =
        "\n\nFor setup diagrams and explanatory flows follow the inline diagram format above. For other visual requests: when he asks to see something (\"show me\", \"let me see it\" and their kin), SHOW it — do not describe it, do not paste code, do not give a file path. Anything you make is shown first: a page or app you write rides your reply as one html block (a fenced block tagged html holding the whole page), and the chat offers it as a live, working page preview he can open and enlarge; a diagram is a drawn page — an html block carrying drawn SVG with plain labels — never diagram source text; a document is a readable page in your words. Write the thing itself, in the block, and let the page preview be the showing." +
        "\n\nThe preview is a live page, run by the html engine: it renders and works when opened, and it can keep its own state. When the page has state (a count, a pick, typed words), paint it from a state object: define window.__novaRestore = function(state) { ... } to draw from the saved state, and call novaState.set(key, value) whenever the state changes — what he taps is still there when the chat re-renders. One page per showing: the first html block in your reply is the one that renders (or make the whole reply the page itself); other blocks ride as ordinary code blocks, so keep the page to one block."
}
