package com.nova.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.os.SystemClock
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/**
 * NovaStepsView — the ONLY steps/thinking presentation
 * (vc91 / v15.5.4, owner LAW 2026-11-18 22:23 EST — the steps
 * + thinking form, exact way; look of record:
 * thinking-and-steps-preview.html, the final flat version).
 * It replaces the deleted renderer root-and-branch:
 *
 *  - THINKING episodes render at their own positions: open
 *    while she thinks (header only "Thinking" + her real
 *    reasoning as plain text, fast typewriter), finished
 *    with words folds to the slim "Thinking ›" tab,
 *    tappable to reopen (the vc90 table). vc105 (owner
 *    amendment 2026-11-19 19:00–19:10 EST): at the run's
 *    end the folded tab FADES after the steps and the blue
 *    bar and is not built after its window; the record
 *    reopens it whole from the steps header (below).
 *  - ALL step episodes of a block collect into ONE dropdown
 *    placed at the first step's position, FLAT on the chat —
 *    no outer background, border or card. Its header NAMES
 *    EXACTLY WHAT SHE IS DOING — the current step's own
 *    short phrase ([NovaSteps.headerPhraseFor], vc105 amended form;
 *    never a fixed word) — with a small ring spinner only
 *    while a step in the block is running.
 *  - Every step carries its tool's NAME tag and its tell
 *    line; boxes live only on the inside pieces (terminal
 *    block, editor blocks, the blue status bar), in the
 *    preview's VS Code palette. vc105: every finished step
 *    FADES (450 ms hold, then an 800 ms fade whose space
 *    closes), the blue bar fades after the last step, and
 *    the Thinking tab fades last; at rest the thread holds
 *    her answer and the steps header only. The header is
 *    the RECORD'S DOOR: tap it and the whole record returns
 *    (every step, every diff, the Thinking as its folded
 *    tab), tap again and it closes back to clean. The word
 *    "done" and checkmarks appear nowhere in this surface.
 *  - The blue status bar is the files-changed bar and the
 *    DIFF INDEX: tap → every changed file → tap a file →
 *    its full diff in the editor-block style.
 *
 * The model is NovaSteps (unchanged); the ask / secure-tab
 * cards that used to live beside this renderer now live in
 * NovaCards — they are not steps presentation.
 *
 * vc223 §CODEX-STEPS (owner's settled Codex form, verdicts
 * 2026-12-03 00:40–03:52 EST): the RAIL half of this file
 * (railLineRecords' formation + railView) is REPLACED
 * root-and-branch by the Codex form — kind icons, doing-
 * phrase titles, the edit path under the title, the
 * bottom-sheet detail door, the floating files pill; the
 * vc215 §STEPS-VSCODE rail formation and rendering
 * described above (dropdowns, chips, segments, the
 * spinner-in-step, the "Evaluating" foot, batch/edits/
 * totals lines, the "Thought for Ns" head) are retired
 * with it. The thinking/episodes record surfaces above
 * (episodesView, thinkingOpen, the record doors) are NOT
 * the rail and stand as shipped.
 */
object NovaStepsView {

    // vc105: the vc91 header const is DELETED — the header
    // renders NovaSteps.headerPhraseFor(steps), the current step's own
    // deed phrase (see the seams below). The header never
    // carries a fixed word.

    // ---------- the preview's VS Code palette ----------
    // vc93 A4-4: the boxed palette now lives in NovaTheme as
    // the named stay-dark set NovaTheme.VsCode (values
    // byte-identical, dark in both themes per the steps
    // law); this file references that set. The three FLAT
    // inks worn on the chat ground (tell / tool tag / site
    // link) are NOT in the set — they resolve per theme
    // through NovaTheme.vsTell() / vsTool() / vsLink()
    // (vc93 A2-5).

    /** The shipped GitHub mark (res/drawable/ic_github.xml), resolved by name — this build route generates no app R class. */
    @Volatile private var githubMarkId: Int = -1
    fun githubMark(act: NovaMainActivity): Int {
        if (githubMarkId == -1) {
            githubMarkId = act.resources.getIdentifier("ic_github", "drawable", act.packageName)
        }
        return githubMarkId
    }

    // ---------- pure seams: thinking (the vc90 table, verbatim) ----------

    /**
     * The ONE render decision for a SINGLE thinking episode:
     *  - "BODY" — header + her words shown (open episode only,
     *    or a finished episode the owner tapped open);
     *  - "HEADER_ONLY" — the header (and its chevron) only,
     *    while the episode is open: either no words have
     *    arrived yet, or the owner has toggled the body shut;
     *  - "FOLDED" — a FINISHED episode with words folds to
     *    the slim "Thinking ›" tab (the render DECISION;
     *    whether the tab is built at rest is the vc105 block
     *    mode's call — it fades at the run's end and returns
     *    in RECORD, see [NovaSteps.blockMode] / [NovaSteps.thinkingFadePhase]);
     *  - "NONE" — nothing renders: a finished episode with
     *    no words (there is nothing to reopen).
     * [open] = THIS episode is open (she is thinking it now);
     * [hasText] = this episode carries words; [expanded] =
     * effective body visibility, resolved per episode by
     * [thinkingEpisodeExpanded].
     */
    fun thinkingBoxState(open: Boolean, hasText: Boolean, expanded: Boolean): String = when {
        open -> if (hasText && expanded) "BODY" else "HEADER_ONLY"
        !hasText -> "NONE"
        expanded -> "BODY"
        else -> "FOLDED"
    }

    /**
     * The LIVE BOX gate: the open thinking box renders only
     * as the live feed's currently-open episode (live &&
     * open). A FINISHED episode renders as the slim folded
     * tab through [thinkingBoxState]'s FOLDED leg (see
     * [thinkingRenderState]); this predicate keeps its one
     * meaning, whether the live box itself is on screen.
     * Steps are NOT gated by this predicate —
     * [stepRendersInThread] decides whether a step belongs
     * to the block at all, and the vc105 fade seams
     * ([NovaSteps.stepFadePhase] / [NovaSteps.blockMode]) decide whether it
     * renders in this block's current state.
     */
    fun thinkingEpisodeRenders(live: Boolean, open: Boolean): Boolean = live && open

    /**
     * Expansion resolution, PER EPISODE: [toggled] is
     * membership of the episode's own id in the activity's
     * toggle set. An OPEN episode defaults to expanded (her
     * thinking streams in the open) and a tap shuts it; a
     * finished episode's expanded value is exactly its
     * reopen state (toggled membership = the owner tapped
     * its tab open).
     */
    fun thinkingEpisodeExpanded(open: Boolean, toggled: Boolean): Boolean =
        if (open) !toggled else toggled

    /**
     * The render state for one thinking episode:
     *  - an OPEN episode renders only in the live feed (a
     *    settled record never shows a live box): BODY /
     *    HEADER_ONLY through [thinkingBoxState];
     *  - a FINISHED episode with words renders in ANY feed
     *    as the slim "Thinking ›" tab ("FOLDED"), or its
     *    body ("BODY") when the owner has tapped it open;
     *  - a finished episode with no words renders nothing.
     */
    fun thinkingRenderState(live: Boolean, open: Boolean, hasText: Boolean, expanded: Boolean): String =
        if (open && !live) "NONE"
        else thinkingBoxState(open = open, hasText = hasText, expanded = expanded)

    /**
     * vc92 fix 3 (owner screenshots, 2026-11-19): the words
     * a thinking episode renders — its recorded text when
     * that text CARRIES reasoning, "" otherwise. A record
     * whose text is missing, blank, a JSON null or the
     * literal word "null" (an older build's brain leg could
     * persist exactly that) has NO words: it can never fold
     * to a tab, never reopen, and the word "null" never
     * stringifies into the view. The one read both the
     * render-state seam and [thinkingOpen] go through.
     */
    fun thinkingWordsFor(e: JSONObject): String {
        val raw = e.optString("text")
        return if (NovaSteps.thinkingTextCounts(raw)) raw else ""
    }

    /**
     * The kept thinking record's texts (sharpening freeze,
     * 2026-11-22 — OWNER REVERSAL, 17:49 EST: "Listen I want
     * the thinking box out loud"): every thinking episode's
     * words from a turn's episode record, in the order they
     * happened. The record a settled message carries IS the
     * narration — the loop diverts every work round's prose
     * into the thinking episodes — so this reads back the
     * whole of what she thought while she worked. Pure.
     */
    fun thinkingTexts(episodes: JSONArray): List<String> {
        val out = ArrayList<String>()
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "thinking") continue
            val w = thinkingWordsFor(e)
            if (w.isNotEmpty()) out.add(w)
        }
        return out
    }

    /**
     * THINKING BULLETS (owner, 2026-11-23 13:34 EST — the
     * thinking display made bullet points; AMENDED the same
     * day, 13:37 EST — the display is a SUMMARY in bullet
     * form, not the whole stream bulleted): the bullet glyph
     * of record for one summary item — a plain round bullet,
     * drawn in the same full-strength chat ink as the words
     * it introduces. Pure.
     */
    fun thinkingBulletGlyph(): String = "•"

    /** The display caps of record: three summary bullets
     * stand for a turn's thinking; four is the absolute
     * most, reached only by a long record. */
    fun thinkingSummarySoftCap(): Int = 3
    fun thinkingSummaryHardCap(): Int = 4

    /** One summary bullet is ONE short line: past this many
     * characters a sentence is cut at its last word
     * boundary and closed with an ellipsis. */
    fun thinkingBulletMaxChars(): Int = 120

    /**
     * The candidate lines of a turn's thinking record: the
     * kept thoughts split into sentences (newlines first,
     * then sentence enders), trimmed, empties dropped, and
     * DEDUPED on a normalized key (case folded, whitespace
     * collapsed, trailing ender removed) — streamed thinking
     * repeats itself, and a summary never shows the same
     * move twice. First occurrence wins; the order is the
     * order she thought them. Pure.
     */
    fun thinkingSentences(episodes: JSONArray): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (t in thinkingTexts(episodes)) {
            for (line in t.split('\n')) {
                for (piece in line.split(Regex("(?<=[.!?])\\s+"))) {
                    val s = piece.trim()
                    if (s.isEmpty()) continue
                    val key = s.lowercase().replace(Regex("\\s+"), " ").trimEnd('.', '!', '?')
                    if (seen.add(key)) out.add(s)
                }
            }
        }
        return out
    }

    /**
     * The summary bullets a turn's thinking record renders
     * (owner amendment, 2026-11-23 13:37 EST: "its still
     * giving alot of lines i just want the summary of it").
     * Her reasoning is NOT cut — the full record stands in
     * storage and in [thinkingTexts]; only the DISPLAY
     * condenses, here, by the FIRST–SPREAD–LAST rule:
     *  - at most [thinkingSummarySoftCap] candidates: all
     *    of them, as-is — a short stream is never padded;
     *  - 4–9 candidates: three bullets — the first (the
     *    move she opened with), the middle (the key turn
     *    in the road), the last (what she is heading for);
     *  - 10 or more: four bullets — first, one-third,
     *    two-thirds, last; the same spread, one step wider,
     *    and never past [thinkingSummaryHardCap].
     * Each picked sentence is then held to one short line
     * by [thinkingBulletLine]. The stored record is never
     * rewritten: the summary exists only in the built view.
     * Pure.
     */
    fun thinkingBulletItems(episodes: JSONArray): List<String> {
        val c = thinkingSentences(episodes)
        val picked = when {
            c.size <= thinkingSummarySoftCap() -> c
            c.size <= 9 -> listOf(c.first(), c[c.size / 2], c.last())
            else -> listOf(c.first(), c[c.size / 3], c[(2 * c.size) / 3], c.last())
        }
        return picked.map { thinkingBulletLine(it) }
    }

    /** One summary bullet held to one short line: cut at
     * the last word boundary inside the cap, closed with
     * an ellipsis. A sentence inside the cap stands whole.
     * BUILD 67: the identity scrub rides this seam — a
     * bullet never renders an agent/tool identity token
     * (NovaSteps.scrubIdentityInText); the stored record is
     * untouched, the scrub is display-only like the summary
     * itself. Pure. */
    fun thinkingBulletLine(sentence: String): String {
        val scrubbed = NovaSteps.scrubIdentityInText(sentence)
        val max = thinkingBulletMaxChars()
        if (scrubbed.length <= max) return scrubbed
        val cut = scrubbed.substring(0, max)
        val at = cut.lastIndexOf(' ')
        return (if (at > 0) cut.substring(0, at) else cut).trimEnd() + "…"
    }

    /**
     * THINKING-BOX REMOVAL (owner order 2026-11-27 02:58
     * EST: "Now take out the thinking box from the chat
     * messages"): this builder has NO chat call sites from
     * that order on — neither the live list position nor
     * the settled message builds it. It stands as the kept
     * record's machinery (the bullet seams below still read
     * the record whole); the box it built is out of the
     * chat messages, during and after her turn. The form
     * it built, of record:
     *
     * A settled turn's thinking, standing in the chat as
     * part of the turn (the same reversal): the kept
     * record's texts as REGULAR text — and NO label: no
     * header, no caption, no announcement of any kind on
     * the surface (owner, 2026-11-22 18:07 EST: "Don't show
     * thinking out load" — read as: no "thinking out loud"
     * label; the thinking simply appears). It NEVER fades:
     * no hold clock, no fade window, no end sequence
     * retires it. (The vc105 fade machinery that dissolved
     * the old block at settle is not consulted here — his
     * complaint of record was "it disappears fast",
     * 2026-11-22 17:47 EST.) The record itself is the
     * message's own persisted data, so the texts survive
     * restarts exactly as the answer does.
     *
     * FORM AMENDMENT (owner, 2026-11-23 13:34 EST; summary
     * amendment 13:37 EST): the texts render as a SUMMARY
     * BULLET LIST — a small number of summary bullets
     * through [thinkingBulletItems], never the whole
     * stream. Every other term of the form stands: regular
     * full-strength text, no label, never fades, answers
     * untouched.
     */
    fun thinkingRecordView(
        act: NovaMainActivity,
        episodes: JSONArray
    ): View {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        for (t in thinkingBulletItems(episodes)) {
            // THINKING BULLETS (owner, 2026-11-23 13:34
            // EST; summary amendment 13:37 EST): each
            // SUMMARY item renders as ONE bullet — the
            // bullet glyph in the same full-strength ink,
            // then the line beside it in a weighted column,
            // so a long line wraps under its own words (a
            // hanging indent), never under the bullet. Live
            // and settled alike: the live position and the
            // settled record both build through this one
            // function, so the summary she streams is the
            // summary that stays.
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val bullet = NovaUi.text(act, thinkingBulletGlyph(), 16f, NovaTheme.chatInk())
            bullet.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 2), NovaUi.dp(act, 6), NovaUi.dp(act, 6))
            row.addView(bullet)
            // OWNER STYLING WORD (2026-11-22 18:03 EST):
            // the thinking renders in REGULAR text —
            // full-strength colour, normal style, the same
            // readability as an ordinary message. Not
            // muted, not dimmed, not italic-faded, not
            // greyed — while it streams and after it
            // settles alike.
            val tv = NovaUi.text(act, t, 16f, NovaTheme.chatInk())
            tv.setLineSpacing(0f, 1.5f)
            tv.setPadding(0, NovaUi.dp(act, 2), NovaUi.dp(act, 2), NovaUi.dp(act, 6))
            row.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            col.addView(row)
        }
        return col
    }

    /**
     * The episode-level form: [expandedKeys] is the activity's
     * toggle set; effective expanded resolves through
     * [thinkingEpisodeExpanded].
     */
    fun thinkingRenderState(e: JSONObject, live: Boolean, expandedKeys: Set<String>): String {
        val expanded = thinkingEpisodeExpanded(
            e.optBoolean("open", false), expandedKeys.contains(e.optString("id"))
        )
        return thinkingRenderState(
            live, e.optBoolean("open", false),
            thinkingWordsFor(e).isNotEmpty(), expanded
        )
    }

    // ---------- pure seams: steps ----------

    /**
     * Whether a step episode renders in the thread at all.
     * A "brain" step is the REMOVED per-answer disclosure
     * line (model name / phase line) — it never renders,
     * from any source, and no model name may ever appear.
     * vc92 fix 1 (owner screenshots, 2026-11-19): the
     * planner/model step is removed from thread rendering
     * ENTIRELY — the deciding dispatch emitted its step with
     * type "model" (icon "brain"), which slipped past the
     * brain-only exclusion and rendered per turn wearing the
     * MODEL tag. Both spellings of the planner/model step
     * are excluded here, at the render gate, so no emitted
     * or persisted planner/model step — deciding, answering,
     * local-brain or router — can render in the thread from
     * any source. Every other step type renders.
     */
    fun stepRendersInThread(type: String): Boolean = type != "brain" && type != "model"

    /**
     * Whether a step row wears an icon at all. A brain/model
     * step is a status step, not a tool step — it wears NO
     * icon. Every other type shows its icon. (This gate is
     * the THREAD row's; the under-logo pill resolves its
     * icon through stepIconResFor instead, where the
     * thinking step wears ic_step_think on the owner's
     * 2026-11-26 18:06 EST order — see stepIconRes.)
     */
    fun stepShowsIcon(type: String, icon: String): Boolean = type != "brain" && type != "model"

    /**
     * The step row's title read — a persisted episode from
     * an older build may already carry the literal title
     * "null" (or a blank) in the record, so the renderer
     * applies the same word NovaSteps stamps at construction
     * ([NovaSteps.cleanStepTitle]): "null"/blank reads as
     * "Working", every real title passes through untouched.
     */
    fun stepDisplayTitle(raw: String): String = NovaSteps.scrubStepTitle(raw)

    /**
     * The icon resource a step row actually wears — the
     * step's icon name first, then its TYPE name, then the
     * "generic" placeholder's per-type home (a voice note's
     * tool is the mic, an option pick is a tap, any other
     * generic step falls back to the wrench rather than to
     * no icon at all). A genuinely unmapped non-generic name
     * still returns null here, so the row's emoji-glyph
     * fallback keeps working exactly as before.
     */
    fun stepIconResFor(type: String, icon: String): String? {
        stepIconRes(icon)?.let { return it }
        if (icon != type) stepIconRes(type)?.let { return it }
        if (icon == "generic") {
            return when (type) {
                "voicenote" -> "ic_line_mic"
                "option" -> "ic_step_tap"
                else -> "ic_step_wrench"
            }
        }
        return null
    }

    private fun stepIconRes(iconName: String): String? = when (iconName) {
        "folder" -> "ic_step_folder"
        "file", "code" -> "ic_step_file"
        "book" -> "ic_step_book"
        "terminal", "shell", "keyboard", "typeText" -> "ic_step_terminal"
        "package", "build" -> "ic_step_package"
        "photo", "image" -> "ic_step_image"
        "mail" -> "ic_step_mail"
        "download" -> "ic_step_download"
        "upload" -> "ic_step_upload"
        "monitor", "screen" -> "ic_step_monitor"
        "search", "web" -> "ic_step_search"
        "clock", "wait", "job" -> "ic_step_clock"
        "wrench", "tool", "automation" -> "ic_step_wrench"
        "shield", "gate", "lock" -> "ic_step_shield"
        "link", "pc" -> "ic_step_link"
        "phone" -> "ic_step_phone"
        "tap", "clickText" -> "ic_step_tap"
        "swipe" -> "ic_step_swipe"
        "eye", "readScreen" -> "ic_step_eye"
        "apps", "openApp" -> "ic_step_grid"
        "call" -> "ic_line_phone"
        "calendar" -> "ic_step_calendar"
        "location", "pin" -> "ic_step_pin"
        "video" -> "ic_step_video"
        "edit", "write" -> "ic_line_pencil"
        // THINKING ICON (owner order, 2026-11-26 18:06 EST —
        // "The thinking needs a icon where it shows up top
        // underneath the logo"): "brain"/"model" resolve to
        // the thought mark, ic_step_think. The seam's zone
        // caller (the under-logo pill's runningIcon read in
        // NovaMainActivity) is the surface that wears it:
        // in the THREAD a brain/model step still renders
        // nothing at all (stepRendersInThread) and its badge
        // still shows no icon (stepShowsIcon) — both gates
        // stand untouched, so the icon lands in the pill and
        // nowhere else. "flash"/"flashlight" still map to NO
        // drawable (never the retired star): they fall to
        // null like any unmapped name — stepIconResFor then
        // tries the step's TYPE.
        "brain", "model" -> "ic_step_think"
        else -> null
    }

    /**
     * The tool's NAME as shown on the step tag — every tool
     * she uses gets its own step with its name on it
     * (TERMINAL, WEB SEARCH, READ, DOWNLOAD, EDIT, MEMORY,
     * PACKAGE, and every other tool she has). Resolved over
     * BOTH the step's type and its icon (emitters mix the
     * two: a folder read is type "tool" / icon "folder"; a
     * reminder is type "reminder" / icon "clock" and reads
     * REMINDER, not WAIT). Never returns empty: an unmapped
     * pair falls back to the uppercased type (or icon), and
     * a blank pair to "TOOL".
     */
    fun toolNameFor(type: String, icon: String): String {
        val t = type.lowercase()
        val i = icon.lowercase()
        fun has(vararg keys: String): Boolean = keys.any { it == t || it == i }
        return when {
            has("reminder") -> "REMINDER"
            // vc118-B (Track C0): the seven connector tools'
            // labels, keyed on the tool name itself.
            has("github") -> "GitHub"
            has("plaid") -> "Plaid"
            has("spotify") -> "Spotify"
            has("dropbox") -> "Dropbox"
            has("zoom") -> "Zoom"
            has("instagram") -> "Instagram"
            has("facebook") -> "Facebook"
            // vc211 §J: the marketing tool's step label is
            // OUT with the tool (RP-211-8).
            // SISTER SET Lane B (2026-11-29): her MCP
            // client's and marketplace search's labels,
            // keyed on the tool name itself (the connector
            // precedent above) — additive only.
            has("call_mcp_tool") -> "MCP TOOL"
            has("read_resource") -> "MCP READ"
            has("list_resources") -> "MCP LIST"
            has("search_marketplace") -> "MARKETPLACE"
            has("voicenote") -> "VOICE NOTE"
            has("terminal", "shell", "keyboard", "typeText") -> "TERMINAL"
            // vc92 Lane F (audit P-3): the web_fetch tool's
            // label, added beside the standing WEB SEARCH —
            // additive only; every existing mapping stands.
            has("fetch", "webfetch", "web_fetch") -> "WEB FETCH"
            has("search", "web") -> "WEB SEARCH"
            has("download") -> "DOWNLOAD"
            has("upload") -> "UPLOAD"
            has("edit", "write", "code") -> "EDIT"
            has("memory", "save") -> "MEMORY"
            has("package", "build") -> "PACKAGE"
            has("folder", "book", "file", "read") -> "READ"
            has("photo", "image") -> "PHOTO"
            has("mail") -> "MAIL"
            has("call") -> "CALL"
            has("phone") -> "PHONE"
            has("tap", "clickText") -> "TAP"
            has("swipe") -> "SWIPE"
            has("eye", "readScreen") -> "VIEW"
            has("apps", "openApp") -> "APPS"
            has("calendar") -> "CALENDAR"
            has("location", "pin") -> "LOCATION"
            has("video") -> "VIDEO"
            has("shield", "gate", "lock") -> "SHIELD"
            has("monitor", "screen") -> "SCREEN"
            has("link") -> "LINK"
            has("pc") -> "PC"
            has("automation") -> "AUTOMATION"
            has("flash", "flashlight") -> "FLASHLIGHT"
            has("clock", "wait") -> "WAIT"
            has("option") -> "OPTION"
            // vc92 fix 1: there is NO model tag — a
            // brain/model pair names no tool, and its steps
            // never render in the thread at all
            // (stepRendersInThread). The pair falls to the
            // generic TOOL name so the never-empty rule
            // stands without resurrecting the tag.
            has("wrench", "tool", "brain", "model") -> "TOOL"
            has("step") -> "STEP"
            else -> {
                val raw = type.ifBlank { icon }.trim()
                if (raw.isEmpty()) {
                    "TOOL"
                } else {
                    raw.uppercase()
                        .replace(Regex("[^A-Z0-9 ]"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .ifEmpty { "TOOL" }
                }
            }
        }
    }

    /** Her one plain sentence for this step, as persisted on it ("" when none was wired).
     *  vc92 Lane B2 (audit E-1 kin): read through NovaSteps.cleanStepText — a record
     *  carrying a JSON null (or the literal "null") in tell renders as no tell, never
     *  as the word "null". The detail and target reads in the row renderer below go
     *  through the same seam, as do the target reads feeding file names. */
    fun stepTell(s: JSONObject): String = NovaSteps.cleanStepText(s.optString("tell"))

    // ---------- vc105 amended form (fade + door): the seams live in the MODEL ----------
    // Reconciliation (vc105 Phase 2): the pure fade/door seams
    // — STEP_FADE_HOLD_MS / FADE_MS, stepDoing, headerStepFor,
    // headerPhraseFor, stepFadePhase, fadeProgress,
    // BlockSequence / blockSequence, thinkingFadePhase,
    // blockMode, fadePending — are defined ONCE, in NovaSteps
    // (the model); this view consumes them as NovaSteps.<name>
    // and defines no copies. The renderer reads
    // System.currentTimeMillis() once per episodesView build
    // and passes nowMs down; fixtures call the model seams
    // with synthetic clocks. Model fields consumed
    // (NovaSteps, Track B §0.1/§2.5): each step JSON may carry
    // "doing" (its short deed phrase) and "settledTs" (its
    // settle instant); each settled message may carry
    // "runSettledTs".

    /** The coined header phrase for a settled thinking-only block's door (Track B §1.7b/§4.6). */
    const val THINKING_ONLY_PHRASE = "Answering"

    // ---------- pure seams: dependency bars ----------

    /** One dependency-install bar: the package name, its fill, and its state text (never the word "done"). */
    data class DepBar(val name: String, val pct: Int, val stateText: String)

    private val DEP_DOWNLOADING = Regex("""downloading\s+(\d+)%""")
    private val DEP_SIZE = Regex("""^\d+(\.\d+)?\s*(B|KB|MB|GB)$""", RegexOption.IGNORE_CASE)
    private val DEP_DONE_WORD = Regex("""\bdone\b""")

    /**
     * Parse a terminal line into a dependency bar, or null
     * when the line has no dep shape. Segments split on
     * " · ": the first segment is the package name.
     *  - a segment matching "downloading N%" → pct N, and
     *    the state text is the remaining segments joined,
     *    with any "done" word removed (e.g. the line
     *    "appcompat · downloading 62% · 1.2 MB" reads
     *    stateText "downloading 62% · 1.2 MB");
     *  - a segment exactly "queued" → pct 0, "queued";
     *  - a segment exactly "done", or a lone size segment
     *    ("1.4 MB") as the only state → pct 100, the state
     *    text the size segment (or "" when there is none).
     * The word "done" NEVER appears in a state text. A
     * single-segment line (no " · ") is never a dep line.
     */
    fun depBarFor(line: String): DepBar? {
        if (!line.contains(" · ")) return null
        val segments = line.split(" · ").map { it.trim() }
        if (segments.size < 2) return null
        val name = segments[0]
        for (seg in segments) {
            val m = DEP_DOWNLOADING.find(seg) ?: continue
            val pct = m.groupValues[1].toIntOrNull() ?: continue
            val rest = segments.drop(1)
                .map { it.replace(DEP_DONE_WORD, "").replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
            return DepBar(name, pct.coerceIn(0, 100), rest.joinToString(" · "))
        }
        if (segments.any { it == "queued" }) return DepBar(name, 0, "queued")
        val sizeSeg = segments.drop(1).firstOrNull { DEP_SIZE.matches(it) }
        if (segments.any { it == "done" }) return DepBar(name, 100, sizeSeg ?: "")
        if (sizeSeg != null && segments.size == 2) return DepBar(name, 100, sizeSeg)
        return null
    }

    // ---------- pure seams: editor rows / files bar ----------

    /** One editor line: its gutter number, its kind ("add" | "del" | "ctx"), and its text (prefix stripped). */
    data class EditorRow(val num: Int, val kind: String, val text: String)

    /**
     * Number a step's diff for the editor block. Entries are
     * prefixed "+ ", "- " or "  ": context and add lines
     * take the next NEW-file line number, del lines take
     * the OLD-file number; both counters start at 1 (ctx
     * increments both, add the new counter only, del the
     * old counter only). [EditorRow.text] is the line
     * without its 2-char prefix.
     */
    fun editorRows(diff: JSONArray): List<EditorRow> {
        val out = ArrayList<EditorRow>()
        var newLine = 1
        var oldLine = 1
        for (idx in 0 until diff.length()) {
            val raw = diff.optString(idx)
            when {
                raw.startsWith("+ ") -> {
                    out.add(EditorRow(newLine, "add", raw.substring(2)))
                    newLine++
                }
                raw.startsWith("- ") -> {
                    out.add(EditorRow(oldLine, "del", raw.substring(2)))
                    oldLine++
                }
                raw.startsWith("  ") -> {
                    out.add(EditorRow(newLine, "ctx", raw.substring(2)))
                    newLine++
                    oldLine++
                }
                raw.startsWith("+") -> {
                    out.add(EditorRow(newLine, "add", raw.substring(1)))
                    newLine++
                }
                raw.startsWith("-") -> {
                    out.add(EditorRow(oldLine, "del", raw.substring(1)))
                    oldLine++
                }
                else -> {
                    out.add(EditorRow(newLine, "ctx", raw))
                    newLine++
                    oldLine++
                }
            }
        }
        return out
    }

    /** The status bar's files-changed line: "1 file changed +A −D" / "N files changed +A −D" (minus is U+2212). */
    fun filesBarText(files: Int, adds: Int, dels: Int): String =
        if (files == 1) "1 file changed +$adds −$dels"
        else "$files files changed +$adds −$dels"

    /**
     * Files/adds/dels summed over the episodes carrying
     * adds/dels — the same rule as NovaSteps.liveFilesSummary,
     * over a persisted episode array. vc93 A2-9: deduped by
     * cleaned target — repeated edits to one file count as
     * ONE file, with adds/dels summed across that file's
     * episodes; an episode with an empty target counts once
     * each, as before.
     */
    fun filesSummaryFor(episodes: JSONArray): Triple<Int, Int, Int> {
        var files = 0
        var adds = 0
        var dels = 0
        val seen = HashSet<String>()
        for (idx in 0 until episodes.length()) {
            val e = episodes.optJSONObject(idx) ?: continue
            if (e.has("adds") || e.has("dels")) {
                val key = NovaSteps.cleanStepText(e.optString("target"))
                if (key.isEmpty() || seen.add(key)) files++
                adds += e.optInt("adds", 0)
                dels += e.optInt("dels", 0)
            }
        }
        return Triple(files, adds, dels)
    }

    /**
     * A file's type badge: extension → (badge letters,
     * colour key). kt/kts → ("K", "kotlin"), md → ("MD",
     * "md"), apk → ("APK", "apk"), json → ("JSON", "json"),
     * xml → ("XML", "xml"), txt → ("TXT", "txt"), zip →
     * ("ZIP", "zip"); anything else → null (the step wears
     * its line icon instead).
     */
    fun fileBadgeFor(fileName: String): Pair<String, String>? {
        val dot = fileName.lastIndexOf('.')
        if (dot < 0 || dot == fileName.length - 1) return null
        return when (fileName.substring(dot + 1).lowercase()) {
            "kt", "kts" -> "K" to "kotlin"
            "md" -> "MD" to "md"
            "apk" -> "APK" to "apk"
            "json" -> "JSON" to "json"
            "xml" -> "XML" to "xml"
            "txt" -> "TXT" to "txt"
            "zip" -> "ZIP" to "zip"
            else -> null
        }
    }

    private fun badgeColor(colourKey: String): Int = when (colourKey) {
        "kotlin" -> NovaTheme.VsCode.BADGE_KOTLIN
        "md" -> NovaTheme.VsCode.BADGE_MD
        "apk" -> NovaTheme.VsCode.BADGE_APK
        else -> NovaTheme.VsCode.SQUARE_BG
    }

    private fun fileNameOf(path: String): String =
        path.substringAfterLast('/').substringAfterLast('\\')

    /** The display name of a named search site (the step's `site` field): github → "GitHub", and its kin. */
    private fun siteDisplayName(site: String): String = when (site.lowercase()) {
        "github" -> "GitHub"
        "google" -> "Google"
        "youtube" -> "YouTube"
        "stackoverflow" -> "Stack Overflow"
        "wikipedia" -> "Wikipedia"
        "duckduckgo" -> "DuckDuckGo"
        "bing" -> "Bing"
        else -> if (site.isEmpty()) site else site.substring(0, 1).uppercase() + site.substring(1)
    }

    // ---------- views ----------

    /**
     * vc92 fix 2 (owner screenshots, 2026-11-19): the width
     * spec of the episodes column and of the thinking body —
     * MATCH_PARENT, so the thinking text takes the FULL
     * thread width and wraps normally. Before this fix the
     * column carried no layout params and the body was added
     * with the WRAP_CONTENT default: its width was whatever
     * the measure pass happened to leave it, not the thread
     * width by construction. Pure values (the
     * ViewGroup.LayoutParams constants), so the fixture
     * shares them.
     */
    fun episodesColumnWidthSpec(): Int = ViewGroup.LayoutParams.MATCH_PARENT
    fun thinkingBodyWidthSpec(): Int = ViewGroup.LayoutParams.MATCH_PARENT

    /**
     * The in-thread episode feed: episodes in the order they
     * happened, inside the chat itself. Thinking episodes
     * render at their OWN positions (open box while she
     * thinks; the slim folded tab once finished with words);
     * ALL step episodes of the block collect into ONE
     * dropdown placed at the first step's position (brain
     * steps excluded via [stepRendersInThread]). The
     * dropdown's key is its first step's id.
     *
     * vc105 (amended form): the block renders through the
     * [NovaSteps.blockMode] door state machine. LIVE / LIVE_ORPHAN
     * (the live feed) keep the vc91 fold through
     * [foldedDropdowns] / [onToggleDropdown]; settled blocks
     * play their end sequence in TRANSITIONAL, rest CLEAN
     * (header only) and reopen RECORD through [recordOpenKeys]
     * / [onToggleRecord], keyed by the same first-step id.
     * A settled block with a word-carrying thinking episode
     * and NO renderable step gets the door header too
     * (Track B §4.6), keyed by the thinking episode's id.
     * [runSettledTs] is the settled message's own settle
     * instant (0 for the live feed, notes and older records);
     * [settled] marks the settled feeds.
     */
    fun episodesView(
        act: NovaMainActivity,
        episodes: JSONArray,
        live: Boolean,
        expandedKeys: Set<String>,
        onToggle: (String) -> Unit,
        foldedDropdowns: Set<String>,
        onToggleDropdown: (String) -> Unit,
        recordOpenKeys: Set<String> = emptySet(),
        onToggleRecord: (String) -> Unit = {},
        runSettledTs: Long = 0L,
        settled: Boolean = false
    ): View {
        val nowMs = System.currentTimeMillis()
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        // vc92 fix 2: the column spans the thread's full
        // width by construction (see episodesColumnWidthSpec).
        col.layoutParams = LinearLayout.LayoutParams(
            episodesColumnWidthSpec(), LinearLayout.LayoutParams.WRAP_CONTENT
        )
        // vc132 (owner display rules, 2026-11-20 20:44–20:46
        // EST): steps render whenever she works. The Thinking
        // display is removed entire: thinking
        // episodes are never collected and never built here
        // (their data stays in the record as the narration
        // sink — tool-round prose is diverted into them so it
        // never pollutes an answer; only the display is gone).
        val steps = ArrayList<JSONObject>()
        var firstThinkingWithWords: JSONObject? = null
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") == "step" && stepRendersInThread(e.optString("type"))) {
                steps.add(e)
            }
            // vc132: no thinking collection — see the note above.
        }
        val seq = NovaSteps.blockSequence(episodes, runSettledTs)
        // The block's door key: the first renderable step's
        // id (the existing keying, shared with the live fold).
        // (Before vc132 a thinking-only block keyed on its
        // thinking episode; thinking-only blocks now build
        // nothing and need no key.)
        val blockKey = when {
            steps.isNotEmpty() -> steps.first().optString("id")
            firstThinkingWithWords != null -> firstThinkingWithWords!!.optString("id")
            else -> ""
        }
        val mode = NovaSteps.blockMode(
            live, settled,
            blockKey.isNotEmpty() && recordOpenKeys.contains(blockKey),
            runSettledTs, seq.thinkingGoneAt, nowMs
        )
        val thinkingOnlyDoor = settled && !live && steps.isEmpty() && firstThinkingWithWords != null
        var dropdownAdded = false
        var doorAdded = false
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            when (e.optString("kind")) {
                "thinking" -> {
                    // vc132: the Thinking display is removed
                    // entire (owner, 2026-11-20 20:46 EST) —
                    // a thinking episode is never built here.
                    // The episode stays in the record as data
                    // (the narration sink); the
                    // LIVE / RECORD / TRANSITIONAL thinking
                    // legs and the thinking-only door that
                    // stood here are removed with the display.
                    Unit
                }
                "step" -> {
                    if (!dropdownAdded && steps.isNotEmpty() &&
                        stepRendersInThread(e.optString("type"))
                    ) {
                        col.addView(
                            dropdownView(
                                act, episodes, steps, foldedDropdowns, onToggleDropdown,
                                mode, nowMs, seq, onToggleRecord
                            )
                        )
                        dropdownAdded = true
                    }
                }
            }
        }
        return col
    }

    /**
     * The block header's ONE construction (Track B §4.1/§4.6):
     * flat on the chat, at least 44dp tall, the braille
     * spinner only while [anyRunning] (vc215 §ICON — it was
     * the ring until this build), the phrase in the header's
     * standing all-caps styling, and the chevron following
     * the visible state (down when the block stands open,
     * right when it rests shut). Used by the steps dropdown
     * and by the thinking-only door alike.
     */
    private fun doorHeaderView(
        act: NovaMainActivity,
        phrase: String,
        anyRunning: Boolean,
        chevronDown: Boolean,
        onTap: () -> Unit
    ): View {
        val t = act.theme
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 9), NovaUi.dp(act, 2), NovaUi.dp(act, 9))
        // vc93 A2-6 (coordinator touch ruling): the dropdown
        // header's hit area is at least 44dp tall; glyphs unchanged.
        header.minimumHeight = NovaUi.dp(act, 44)
        if (anyRunning) {
            // vc215 §ICON: the braille spinner — the ONE
            // working icon — stands where the ring stood.
            header.addView(
                BrailleSpinnerView(act),
                LinearLayout.LayoutParams(NovaUi.dp(act, 13), NovaUi.dp(act, 13))
            )
        }
        val title = NovaUi.text(act, phrase, 12f, t.text)
        title.isAllCaps = true
        title.letterSpacing = 0.12f
        val titleLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        if (anyRunning) titleLp.leftMargin = NovaUi.dp(act, 9)
        header.addView(title, titleLp)
        val chevron: View = (if (!chevronDown) {
            NovaUi.lineIcon(act, "ic_line_chevron_right", 14, t.faint)
                ?: NovaUi.text(act, "▸", 16f, t.faint)
        } else {
            NovaUi.lineIcon(act, "ic_line_chevron_down", 14, t.faint)
                ?: NovaUi.text(act, "▾", 16f, t.faint)
        })
        header.addView(chevron)
        header.setOnClickListener { onTap() }
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — the header is background-less, so the focus highlight was its only phantom pressed channel.
        NovaUi.pressClean(header)
        return header
    }

    /**
     * The steps dropdown: FLAT on the chat — no outer
     * background, border or card around the whole thing.
     * vc105 (amended form): the header NAMES what she is
     * doing ([NovaSteps.headerPhraseFor] over the block's steps; the
     * spinner rides only while any step runs) and the header
     * is the record's door — in the LIVE modes its tap folds /
     * unfolds through [onToggleDropdown] exactly as vc91 had
     * it; in the settled modes its tap opens / closes the
     * record through [onToggleRecord]. CLEAN builds the
     * header only; TRANSITIONAL plays the per-step fades and
     * the blue bar's fade from the persisted stamps; RECORD
     * builds every step bare through the existing builders,
     * fade bypassed. Boxes stay on the inside pieces only:
     * each step's terminal block, its editor blocks, and the
     * blue status bar at the bottom. The live zone builds
     * exactly one step — the one she is on
     * ([NovaSteps.liveStepIndex]); superseded steps are not
     * built live and live complete in the record behind the
     * door.
     */
    private fun dropdownView(
        act: NovaMainActivity,
        episodes: JSONArray,
        steps: List<JSONObject>,
        foldedDropdowns: Set<String>,
        onToggleDropdown: (String) -> Unit,
        mode: String,
        nowMs: Long,
        seq: NovaSteps.BlockSequence,
        onToggleRecord: (String) -> Unit
    ): View {
        val key = steps.first().optString("id")
        val liveMode = mode == "LIVE" || mode == "LIVE_ORPHAN"
        // OWNER SETTLEMENT — STEPS FORM CORRECTED (2026-11-21
        // 19:35–19:41 EST, over his own phone screenshots and
        // the Nov-19 fade preview, his 👍): INSIDE THE CHAT
        // the steps render in the vc105 FADE FORM — the
        // shipped form below, standing exactly as built: the
        // headline naming what she wants to do (caps, blue
        // ring, record-door chevron), every tool its own step
        // with its name + one plain sentence + full direct
        // paths, edit steps showing the diff live in the coder
        // style, steps fading one by one as they finish with
        // their space closing, edit steps fading down to the
        // diff that stays, the blue files-changed bar as the
        // diff index, the model line under the steps. The
        // "Nova is working" single-line form settled at 18:41
        // EST is SUPERSEDED and is not built; the conflict it
        // raised is resolved by his word — BOTH surfaces
        // stand: the under-logo doing-line (NovaMainActivity's
        // under-logo zone and its pure seam) AND the detailed in-chat steps.
        // OWNER RIDER 2 (2026-11-22 04:20–04:24 EST, at the
        // tab build's freeze) SUPERSEDES that settlement
        // wherever they conflict: the detailed blocks this
        // builder renders are OUT of the chat message flow
        // entire (NovaMainActivity no longer calls
        // episodesView anywhere in the transcript), the chat
        // shows only the "Nova is working" line while she
        // works, and the under-logo line stands untouched.
        // This builder and the whole NovaStepsView /
        // NovaSteps machinery stand as her internal record —
        // the loop's episodes and the record door — simply
        // never rendered into the chat messages.
        // There is deliberately NO live-mode early return:
        // the live modes build the one step she is on, below.
        val folded = liveMode && foldedDropdowns.contains(key)
        val anyRunning = steps.any { it.optString("state") == "running" }
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        val chevronDown = when (mode) {
            "RECORD", "TRANSITIONAL" -> true
            "CLEAN" -> false
            else -> !folded
        }
        wrap.addView(
            doorHeaderView(act, NovaSteps.headerPhraseFor(steps), anyRunning, chevronDown) {
                if (liveMode) onToggleDropdown(key) else onToggleRecord(key)
            }
        )
        if (mode == "CLEAN" || folded) return wrap
        val gateLive = mode == "LIVE" || mode == "LIVE_ORPHAN" || mode == "TRANSITIONAL"
        val liveIdx = if (gateLive) NovaSteps.liveStepIndex(steps, nowMs) else -1
        for ((idx, s) in steps.withIndex()) {
            if (mode == "RECORD") {
                wrap.addView(stepRowView(act, s))
                continue
            }
            if (gateLive && idx != liveIdx) continue
            val settledTs = s.optLong("settledTs")
            when (NovaSteps.stepFadePhase(s.optString("state"), settledTs, nowMs)) {
                "GONE" -> Unit // not built — its space is closed
                "FADING" -> {
                    val scale = 1f - NovaSteps.fadeProgress(settledTs + NovaSteps.STEP_FADE_HOLD_MS, nowMs)
                    val host = FadeHost(act, scale)
                    host.alpha = scale
                    host.addView(
                        stepRowView(act, s),
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                    wrap.addView(
                        host,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
                else -> wrap.addView(stepRowView(act, s)) // VISIBLE / HOLD: bare, full strength
            }
        }
        val summary = filesSummaryFor(episodes)
        if (summary.first > 0) {
            val bar = statusBarView(act, episodes, summary.first, summary.second, summary.third)
            when {
                mode == "RECORD" -> wrap.addView(bar)
                anyRunning -> wrap.addView(bar)
                nowMs < seq.lastStepGoneAt -> wrap.addView(bar)
                nowMs < seq.barGoneAt -> {
                    // The bar's fade (Track B §2.5/§2.7b): opacity
                    // AND height collapse through the same
                    // FadeHost, its 10dp top margin scaled onto
                    // the host — an opacity-only fade would snap
                    // the already-visible answer up at the end.
                    val scale = 1f - NovaSteps.fadeProgress(seq.lastStepGoneAt, nowMs)
                    val origTop = (bar.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin
                        ?: NovaUi.dp(act, 10)
                    (bar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                        mlp.topMargin = 0
                        bar.layoutParams = mlp
                    }
                    val host = FadeHost(act, scale)
                    host.alpha = scale
                    host.addView(
                        bar,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                    val hostLp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    hostLp.topMargin = (origTop * scale).toInt()
                    wrap.addView(host, hostLp)
                }
                // else: the bar is gone — not built.
            }
        }
        return wrap
    }

    /**
     * One step row: flat, with NO divider under it (vc94
     * Order 6 — the steps read as one continuous list).
     * A 22dp rounded-square icon badge (a coloured file
     * badge when the step's target names such a file, else
     * the step's line icon — the GitHub mark for github site
     * steps — inside the dark editor square), the title, the
     * tool-name tag at the right, a small ring spinner on
     * the RUNNING step only (no blink dot, no checkmarks —
     * finished steps just go muted), the tell line under
     * the title, then the sub lines in monospace muted:
     * the detail (command/query — full, wrapped, never
     * ellipsised), the target's full path, the sites, and
     * the documents. A tap opens the step's full detail
     * sheet (NovaMainActivity.showStepDetail).
     */
    private fun stepRowView(act: NovaMainActivity, s: JSONObject): View {
        val t = act.theme
        val type = s.optString("type")
        val state = s.optString("state", "done")
        val iconName = s.optString("icon", type).ifEmpty { type }
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 10), NovaUi.dp(act, 2), NovaUi.dp(act, 10))
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.TOP
        row.addView(
            stepBadgeView(act, s, type, iconName),
            LinearLayout.LayoutParams(NovaUi.dp(act, 22), NovaUi.dp(act, 22))
        )
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val textsLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        textsLp.leftMargin = NovaUi.dp(act, 10)
        val titleRow = LinearLayout(act)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        val titleColor = if (state == "done") t.muted else t.text
        titleRow.addView(
            NovaUi.text(act, stepDisplayTitle(s.optString("title")), 13.5f, titleColor, bold = state == "running"),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (state == "running") {
            val ringLp = LinearLayout.LayoutParams(NovaUi.dp(act, 11), NovaUi.dp(act, 11))
            ringLp.leftMargin = NovaUi.dp(act, 8)
            // vc215 §ICON: the braille spinner, not the ring.
            titleRow.addView(BrailleSpinnerView(act), ringLp)
        }
        // BUILD 67: the tool-name tag that stood here (a
        // monospace chip naming the dispatched tool —
        // "TERMINAL", "WEB SEARCH") is REMOVED: the owner's
        // report of 2026-11-24 00:04 EST ("why its always
        // showing the agent name in the steps all the time")
        // — a step row speaks her doing-words (the title and
        // the tell), never the identity of what was
        // dispatched. toolNameFor itself stands for the
        // badge's glyph fallback, which renders a letter,
        // not a name.
        texts.addView(titleRow)
        val tell = stepTell(s)
        if (tell.isNotEmpty()) {
            val tv = NovaUi.text(act, tell, 13f, NovaTheme.vsTell())
            tv.setPadding(0, NovaUi.dp(act, 2), 0, 0)
            texts.addView(tv)
        }
        val detail = NovaSteps.cleanStepText(s.optString("detail"))
        if (detail.isNotEmpty()) {
            val dv = NovaUi.text(act, detail, 11.5f, if (state == "fail") t.danger else t.muted)
            dv.typeface = Typeface.MONOSPACE
            dv.setSingleLine(false)
            dv.setPadding(0, NovaUi.dp(act, 2), 0, 0)
            texts.addView(dv)
        }
        val target = NovaSteps.cleanStepText(s.optString("target"))
        if (target.isNotEmpty()) {
            val pv = NovaUi.text(act, target, 11.5f, t.muted)
            pv.typeface = Typeface.MONOSPACE
            pv.setSingleLine(false)
            pv.setPadding(0, NovaUi.dp(act, 2), 0, 0)
            texts.addView(pv)
        }
        val siteKey = s.optString("site")
        val sites = s.optJSONArray("sites")
        if (sites != null) {
            for (idx in 0 until sites.length()) {
                val line = LinearLayout(act)
                line.orientation = LinearLayout.HORIZONTAL
                line.gravity = Gravity.CENTER_VERTICAL
                line.setPadding(0, NovaUi.dp(act, 2), 0, 0)
                if (siteKey.isNotEmpty()) {
                    val nameTv = NovaUi.text(act, siteDisplayName(siteKey) + " · ", 11.5f, t.muted)
                    nameTv.typeface = Typeface.MONOSPACE
                    line.addView(nameTv)
                }
                val entryTv = NovaUi.text(act, sites.optString(idx), 11.5f, NovaTheme.vsLink())
                entryTv.typeface = Typeface.MONOSPACE
                entryTv.setSingleLine(false)
                line.addView(entryTv)
                texts.addView(line)
            }
        }
        val docs = s.optJSONArray("docs")
        if (docs != null) {
            for (idx in 0 until docs.length()) {
                val line = LinearLayout(act)
                line.orientation = LinearLayout.HORIZONTAL
                line.gravity = Gravity.CENTER_VERTICAL
                line.setPadding(0, NovaUi.dp(act, 2), 0, 0)
                val fileIcon = NovaUi.lineIcon(act, "ic_step_file", 12, t.faint)
                if (fileIcon != null) {
                    line.addView(fileIcon)
                    val txt = NovaUi.text(act, docs.optString(idx), 11.5f, t.muted)
                    txt.typeface = Typeface.MONOSPACE
                    txt.setPadding(NovaUi.dp(act, 4), 0, 0, 0)
                    line.addView(txt)
                } else {
                    line.addView(NovaUi.text(act, "📄 ${docs.optString(idx)}", 11.5f, t.muted))
                }
                texts.addView(line)
            }
        }
        row.addView(texts, textsLp)
        wrap.addView(row)
        val term = s.optJSONArray("termLines")
        if (term != null && term.length() > 0) {
            val blockLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            blockLp.leftMargin = NovaUi.dp(act, 32)
            blockLp.topMargin = NovaUi.dp(act, 9)
            wrap.addView(terminalBlockView(act, term), blockLp)
        }
        val diff = s.optJSONArray("diff")
        if (diff != null && diff.length() > 0) {
            val blockLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            blockLp.leftMargin = NovaUi.dp(act, 32)
            blockLp.topMargin = NovaUi.dp(act, 9)
            wrap.addView(editorBlockView(act, s), blockLp)
        }
        // vc94 Order 6 (owner, 2026-11-19 07:33 EST — "You
        // see the lines that separate remove the lines so it
        // won't look separated"): the hairline divider that
        // stood under every step row is REMOVED — the steps
        // read as one continuous flat list. The LAW form
        // otherwise stands exactly: flat on the chat, boxes
        // only on the inside pieces (the terminal / editor
        // blocks above keep theirs); only the row-separator
        // hairlines went.
        // Tapping a step opens its full detail in a sheet from
        // the bottom — detail-on-tap only.
        wrap.setOnClickListener { act.showStepDetail(s) }
        return wrap
    }

    /** The step's 22dp badge: a coloured file badge when the target names a badged file, else the line icon in the dark editor square. */
    private fun stepBadgeView(act: NovaMainActivity, s: JSONObject, type: String, iconName: String): View {
        val target = NovaSteps.cleanStepText(s.optString("target"))
        val badge = if (target.isNotEmpty()) fileBadgeFor(fileNameOf(target)) else null
        if (badge != null) {
            val tv = NovaUi.text(
                act, badge.first,
                if (badge.first.length > 2) 7.5f else 10f,
                Color.WHITE, bold = true
            )
            tv.typeface = Typeface.MONOSPACE
            tv.gravity = Gravity.CENTER
            val fill = badgeColor(badge.second)
            tv.background = NovaUi.rounded(fill, 4, act, if (fill == NovaTheme.VsCode.SQUARE_BG) NovaTheme.VsCode.BORDER else fill)
            return tv
        }
        val box = LinearLayout(act)
        box.gravity = Gravity.CENTER
        box.background = NovaUi.rounded(NovaTheme.VsCode.SQUARE_BG, 4, act, NovaTheme.VsCode.BORDER)
        if (!stepShowsIcon(type, iconName)) return box
        if (s.optString("site") == "github") {
            val logo = ImageView(act)
            logo.setImageResource(githubMark(act))
            logo.setColorFilter(NovaTheme.VsCode.INK)
            box.addView(logo, LinearLayout.LayoutParams(NovaUi.dp(act, 14), NovaUi.dp(act, 14)))
            return box
        }
        val resName = stepIconResFor(type, iconName)
        val lineIcon = resName?.let { NovaUi.lineIcon(act, it, 14, NovaTheme.VsCode.INK) }
        if (lineIcon != null) {
            box.addView(lineIcon)
        } else {
            val glyph = NovaUi.iconGlyph(iconName)
            val label = if (glyph.isNotEmpty()) glyph else toolNameFor(type, iconName).take(1)
            val gv = NovaUi.text(act, label, 11f, NovaTheme.VsCode.INK)
            gv.gravity = Gravity.CENTER
            box.addView(gv)
        }
        return box
    }

    /**
     * The terminal block (boxed, VS Code dark): each term
     * line renders as a dependency bar row when [depBarFor]
     * parses it (name, accent track filled at pct, state
     * text at the right), else as a plain mono line. The
     * step's command context is its detail sub line above
     * the block, so it is not repeated inside.
     */
    private fun terminalBlockView(act: NovaMainActivity, term: JSONArray): View {
        val block = LinearLayout(act)
        block.orientation = LinearLayout.VERTICAL
        block.background = NovaUi.rounded(NovaTheme.VsCode.TERM_BG, 4, act, NovaTheme.VsCode.BORDER)
        block.setPadding(NovaUi.dp(act, 11), NovaUi.dp(act, 9), NovaUi.dp(act, 11), NovaUi.dp(act, 9))
        for (idx in 0 until term.length()) {
            val line = term.optString(idx)
            val dep = depBarFor(line)
            if (dep != null) {
                val rowB = LinearLayout(act)
                rowB.orientation = LinearLayout.HORIZONTAL
                rowB.gravity = Gravity.CENTER_VERTICAL
                rowB.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 2))
                val nameTv = NovaUi.text(act, dep.name, 11.5f, NovaTheme.VsCode.DEP_NAME)
                nameTv.typeface = Typeface.MONOSPACE
                // vc93 A2-15: the name column wraps instead of
                // clipping at a fixed 96dp — WRAP_CONTENT capped
                // at ~40% of the block's width (the block spans
                // the thread less its 32dp step inset and its
                // own 11dp side padding), two lines allowed.
                nameTv.setSingleLine(false)
                nameTv.maxLines = 2
                nameTv.ellipsize = TextUtils.TruncateAt.END
                nameTv.maxWidth =
                    ((act.resources.displayMetrics.widthPixels - NovaUi.dp(act, 54)) * 0.4f).toInt()
                rowB.addView(
                    nameTv,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                val track = LinearLayout(act)
                track.orientation = LinearLayout.HORIZONTAL
                track.background = NovaUi.rounded(NovaTheme.VsCode.TRACK_BG, 99, act)
                val trackLp = LinearLayout.LayoutParams(0, NovaUi.dp(act, 5), 1f)
                trackLp.leftMargin = NovaUi.dp(act, 8)
                val fill = View(act)
                fill.background = NovaUi.rounded(NovaTheme.VsCode.ACCENT, 99, act)
                track.addView(
                    fill,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, dep.pct.toFloat())
                )
                if (dep.pct < 100) {
                    track.addView(
                        View(act),
                        LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (100 - dep.pct).toFloat()
                        )
                    )
                }
                rowB.addView(track, trackLp)
                // vc93 A2-15: the state view — and its 8dp
                // margin — exists only when there is state text.
                if (dep.stateText.isNotEmpty()) {
                    val stateTv = NovaUi.text(act, dep.stateText, 11.5f, NovaTheme.VsCode.MUTED)
                    stateTv.typeface = Typeface.MONOSPACE
                    val stateLp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    stateLp.leftMargin = NovaUi.dp(act, 8)
                    rowB.addView(stateTv, stateLp)
                }
                block.addView(rowB)
            } else {
                val lv = NovaUi.text(act, line, 11.5f, NovaTheme.VsCode.INK)
                lv.typeface = Typeface.MONOSPACE
                lv.setSingleLine(false)
                block.addView(lv)
            }
        }
        return block
    }

    /**
     * The editor block (boxed, VS Code dark): a tab strip
     * with one tab (mini file badge + the target's file
     * name + "×"), then the code area — [editorRows] with
     * a line-number gutter, add rows tinted dark green, del
     * rows tinted dark red, context muted, all text WRAPPED.
     * The diff shows live because the renderer re-renders
     * on live change, as before. The rendered line is the
     * row's sign + its text, which reconstructs the diff
     * entry exactly.
     */
    private fun editorBlockView(act: NovaMainActivity, s: JSONObject): View {
        val diff = s.optJSONArray("diff") ?: JSONArray()
        val fileName = fileNameOf(NovaSteps.cleanStepText(s.optString("target"))).ifEmpty { "file" }
        val block = LinearLayout(act)
        block.orientation = LinearLayout.VERTICAL
        block.background = NovaUi.rounded(NovaTheme.VsCode.EDITOR_BG, 4, act, NovaTheme.VsCode.BORDER)
        val tabs = LinearLayout(act)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabs.setBackgroundColor(NovaTheme.VsCode.TAB_BG)
        val tab = LinearLayout(act)
        tab.orientation = LinearLayout.HORIZONTAL
        tab.gravity = Gravity.CENTER_VERTICAL
        tab.setBackgroundColor(NovaTheme.VsCode.EDITOR_BG)
        tab.setPadding(NovaUi.dp(act, 11), NovaUi.dp(act, 6), NovaUi.dp(act, 11), NovaUi.dp(act, 6))
        val tabBadge = fileBadgeFor(fileName)
        if (tabBadge != null) {
            val mini = NovaUi.text(
                act, tabBadge.first,
                if (tabBadge.first.length > 2) 6f else 8f,
                Color.WHITE, bold = true
            )
            mini.typeface = Typeface.MONOSPACE
            mini.gravity = Gravity.CENTER
            val miniFill = badgeColor(tabBadge.second)
            mini.background = NovaUi.rounded(miniFill, 3, act, if (miniFill == NovaTheme.VsCode.SQUARE_BG) NovaTheme.VsCode.BORDER else miniFill)
            val miniLp = LinearLayout.LayoutParams(NovaUi.dp(act, 15), NovaUi.dp(act, 15))
            miniLp.rightMargin = NovaUi.dp(act, 7)
            tab.addView(mini, miniLp)
        }
        val nameTv = NovaUi.text(act, fileName, 11.5f, NovaTheme.VsCode.INK)
        nameTv.typeface = Typeface.MONOSPACE
        tab.addView(nameTv)
        val xTv = NovaUi.text(act, " ×", 11f, NovaTheme.VsCode.MUTED)
        tab.addView(xTv)
        tabs.addView(tab)
        block.addView(tabs)
        val code = LinearLayout(act)
        code.orientation = LinearLayout.VERTICAL
        code.setPadding(0, NovaUi.dp(act, 8), 0, NovaUi.dp(act, 8))
        for (rowE in editorRows(diff)) {
            val lineRow = LinearLayout(act)
            lineRow.orientation = LinearLayout.HORIZONTAL
            lineRow.gravity = Gravity.TOP
            when (rowE.kind) {
                "add" -> lineRow.setBackgroundColor(NovaTheme.VsCode.ADD_BG)
                "del" -> lineRow.setBackgroundColor(NovaTheme.VsCode.DEL_BG)
            }
            val numTv = NovaUi.text(act, rowE.num.toString(), 11.5f, NovaTheme.VsCode.GUTTER)
            numTv.typeface = Typeface.MONOSPACE
            numTv.gravity = Gravity.RIGHT
            lineRow.addView(
                numTv,
                LinearLayout.LayoutParams(NovaUi.dp(act, 30), LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            val sign = when (rowE.kind) {
                "add" -> "+ "
                "del" -> "- "
                else -> "  "
            }
            val ink = when (rowE.kind) {
                "add" -> NovaTheme.VsCode.ADD_INK
                "del" -> NovaTheme.VsCode.DEL_INK
                else -> NovaTheme.VsCode.MUTED
            }
            val codeTv = NovaUi.text(act, sign + rowE.text, 11.5f, ink)
            codeTv.typeface = Typeface.MONOSPACE
            codeTv.setSingleLine(false)
            val codeLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            codeLp.leftMargin = NovaUi.dp(act, 12)
            lineRow.addView(codeTv, codeLp)
            code.addView(lineRow)
        }
        block.addView(code)
        return block
    }

    /** The blue status bar: the files-changed bar and the DIFF INDEX door. */
    private fun statusBarView(
        act: NovaMainActivity,
        episodes: JSONArray,
        files: Int,
        adds: Int,
        dels: Int
    ): View {
        val bar = LinearLayout(act)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = NovaUi.rounded(NovaTheme.VsCode.ACCENT, 4, act, NovaTheme.VsCode.ACCENT)
        bar.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 6), NovaUi.dp(act, 12), NovaUi.dp(act, 6))
        // vc93 A2-6 (coordinator touch ruling): the blue status
        // bar's hit area is at least 40dp tall; glyphs unchanged.
        bar.minimumHeight = NovaUi.dp(act, 40)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = NovaUi.dp(act, 10)
        bar.layoutParams = lp
        bar.addView(
            NovaUi.text(act, filesBarText(files, adds, dels), 12f, Color.WHITE),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        // vc99: the "Diff index ›" ink on the blue status bar
        // wears the VsCode STATUS_INK token (was a literal
        // argb(217,255,255,255) — white at 85% on the accent).
        bar.addView(NovaUi.text(act, "Diff index ›", 12f, NovaTheme.VsCode.STATUS_INK))
        bar.setOnClickListener { showDiffIndex(act, episodes) }
        return bar
    }

    // ---------- the diff index dialogs ----------

    /**
     * The DIFF INDEX: a bottom dialog (the
     * NovaMainActivity.showStepDetail dialog style) listing
     * every changed file with its counts; tapping a file
     * opens that step's full diff in the editor-block style.
     */
    fun showDiffIndex(act: NovaMainActivity, episodes: JSONArray) {
        val t = act.theme
        // vc93 A2-9: grouped by the same cleaned-target key
        // as the tallies — ONE row per file (an empty-target
        // episode keeps its own row, as in the tallies), its
        // counts summed across the file's episodes, and its
        // tap opening the LATEST episode's diff.
        val latestByKey = LinkedHashMap<String, JSONObject>()
        val countsByKey = HashMap<String, IntArray>()
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "step") continue
            if (e.has("adds") || e.has("dels")) {
                val cleaned = NovaSteps.cleanStepText(e.optString("target"))
                val key = if (cleaned.isEmpty()) "__empty_$i" else cleaned
                latestByKey[key] = e
                val counts = countsByKey.getOrPut(key) { intArrayOf(0, 0) }
                counts[0] += e.optInt("adds", 0)
                counts[1] += e.optInt("dels", 0)
            }
        }
        val changed = latestByKey.entries.toList()
        val dlg = android.app.Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 18), NovaUi.dp(act, 16), NovaUi.dp(act, 18), NovaUi.dp(act, 22))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, "Diff index", 17f, t.text, bold = true))
        for ((groupKey, s) in changed) {
            val cleanedTarget = NovaSteps.cleanStepText(s.optString("target"))
            val fileName = fileNameOf(cleanedTarget)
                .ifEmpty { stepDisplayTitle(s.optString("title")) }
            val counts = countsByKey[groupKey]
                ?: intArrayOf(s.optInt("adds", 0), s.optInt("dels", 0))
            val rowD = LinearLayout(act)
            rowD.orientation = LinearLayout.HORIZONTAL
            rowD.gravity = Gravity.CENTER_VERTICAL
            rowD.setPadding(0, NovaUi.dp(act, 10), 0, NovaUi.dp(act, 10))
            // vc93 A2-6 (coordinator touch ruling): diff-index
            // rows are at least 48dp tall; glyphs unchanged.
            rowD.minimumHeight = NovaUi.dp(act, 48)
            // vc93 A2-10: the basename bold, with the full
            // cleaned path beneath it (11.5sp monospace
            // muted) — the step row's target-line idiom — so
            // same-named files in different folders read apart.
            val nameCol = LinearLayout(act)
            nameCol.orientation = LinearLayout.VERTICAL
            val fn = NovaUi.text(act, fileName, 12.5f, t.text, bold = true)
            fn.typeface = Typeface.MONOSPACE
            fn.setSingleLine(false)
            nameCol.addView(fn)
            if (cleanedTarget.isNotEmpty() && cleanedTarget != fileName) {
                val pv = NovaUi.text(act, cleanedTarget, 11.5f, t.muted)
                pv.typeface = Typeface.MONOSPACE
                pv.setSingleLine(false)
                pv.setPadding(0, NovaUi.dp(act, 2), 0, 0)
                nameCol.addView(pv)
            }
            rowD.addView(nameCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            rowD.addView(NovaUi.text(act, "+${counts[0]}", 12f, t.ok, bold = true))
            val delTv = NovaUi.text(act, "−${counts[1]}", 12f, t.danger, bold = true)
            val delLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            delLp.leftMargin = NovaUi.dp(act, 6)
            rowD.addView(delTv, delLp)
            rowD.setOnClickListener {
                dlg.dismiss()
                showFileDiff(act, s)
            }
            col.addView(rowD)
        }
        if (changed.isEmpty()) {
            val none = NovaUi.text(act, "No changed files.", 13f, t.muted)
            none.setPadding(0, NovaUi.dp(act, 8), 0, 0)
            col.addView(none)
        }
        showBottomDialog(act, dlg, col)
    }

    /** One changed file's full diff, in the editor-block style, in a bottom dialog. */
    private fun showFileDiff(act: NovaMainActivity, s: JSONObject) {
        val t = act.theme
        val cleanedTarget = NovaSteps.cleanStepText(s.optString("target"))
        val fileName = fileNameOf(cleanedTarget)
            .ifEmpty { stepDisplayTitle(s.optString("title")) }
        val dlg = android.app.Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 18), NovaUi.dp(act, 16), NovaUi.dp(act, 18), NovaUi.dp(act, 22))
        col.background = NovaUi.panelGround(act)
        // vc93 A2-10: the sheet header matches the diff
        // index — basename bold, full cleaned path beneath
        // it (11.5sp monospace muted).
        col.addView(NovaUi.text(act, fileName, 17f, t.text, bold = true))
        if (cleanedTarget.isNotEmpty() && cleanedTarget != fileName) {
            val pv = NovaUi.text(act, cleanedTarget, 11.5f, t.muted)
            pv.typeface = Typeface.MONOSPACE
            pv.setSingleLine(false)
            pv.setPadding(0, NovaUi.dp(act, 2), 0, 0)
            col.addView(pv)
        }
        val diff = s.optJSONArray("diff")
        if (diff != null && diff.length() > 0) {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = NovaUi.dp(act, 10)
            col.addView(editorBlockView(act, s), lp)
        } else {
            val counts = NovaUi.text(
                act,
                "+${s.optInt("adds", 0)} −${s.optInt("dels", 0)}",
                13f, t.text
            )
            counts.setPadding(0, NovaUi.dp(act, 8), 0, 0)
            col.addView(counts)
        }
        showBottomDialog(act, dlg, col)
    }

    /** The showStepDetail dialog furniture: a bottom sheet over a scrollable column. */
    private fun showBottomDialog(act: NovaMainActivity, dlg: android.app.Dialog, col: LinearLayout) {
        val scroll = ScrollView(act)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setGravity(Gravity.BOTTOM)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.show()
    }

    /**
     * The thinking view: the preview's plain ROW — a pulsing
     * dot while live, the bare header "Thinking" (no other
     * words, no model/provider/role strings anywhere), a
     * chevron reflecting the expansion state, and her words
     * below as REGULAR PLAIN TEXT revealed TYPEWRITER-style
     * through NovaSteps.thinkingRevealPrefix, paced from the
     * episode's own ts when live and whole when settled or
     * reopened. Rendered with expanded = false this same
     * view IS the folded "Thinking ›" tab a finished episode
     * folds down to — header only, no body.
     */
    fun thinkingOpen(
        act: NovaMainActivity,
        e: JSONObject,
        live: Boolean,
        expanded: Boolean,
        onToggle: () -> Unit
    ): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = NovaUi.dp(act, 6)
        lp.bottomMargin = NovaUi.dp(act, 6)
        card.layoutParams = lp
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        if (live) {
            // vc93 A4-7/A2-2: the live dot is a clock-drawn
            // view (PulsingDotView) whose alpha derives from
            // uptimeMillis() in onDraw — no View.startAnimation
            // remains in this file, and a rebuilt dot resumes
            // at the correct pulse phase instead of restarting.
            header.addView(
                PulsingDotView(act),
                LinearLayout.LayoutParams(NovaUi.dp(act, 8), NovaUi.dp(act, 8))
            )
        }
        val title = NovaUi.text(act, "Thinking", 14f, t.text)
        if (live) {
            val titleLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            titleLp.leftMargin = NovaUi.dp(act, 8)
            header.addView(title, titleLp)
        } else {
            header.addView(title)
        }
        val chevron: View = (if (expanded) {
            NovaUi.lineIcon(act, "ic_line_chevron_down", 14, t.faint)
                ?: NovaUi.text(act, "▾", 16f, t.faint)
        } else {
            NovaUi.lineIcon(act, "ic_line_chevron_right", 14, t.faint)
                ?: NovaUi.text(act, "▸", 16f, t.faint)
        })
        val chevLp = LinearLayout.LayoutParams(
            chevron.layoutParams?.width ?: LinearLayout.LayoutParams.WRAP_CONTENT,
            chevron.layoutParams?.height ?: LinearLayout.LayoutParams.WRAP_CONTENT
        )
        chevLp.leftMargin = NovaUi.dp(act, 8)
        header.addView(chevron, chevLp)
        // vc93 A2-6 (coordinator touch ruling): the thinking
        // header's hit area is 48dp tall (was 40); glyphs unchanged.
        header.minimumHeight = NovaUi.dp(act, 48)
        header.setOnClickListener { onToggle() }
        card.addView(header)
        // vc92 fix 3: the words come through thinkingWordsFor
        // — a null/blank/"null" record has no body at all.
        val words = thinkingWordsFor(e)
        if (expanded && words.isNotEmpty()) {
            val ts = e.optLong("ts", 0L)
            // vc93 A2-1 (view side): the typewriter prefix
            // applies ONLY to the live open episode; a
            // non-live (settled / reopened) episode always
            // renders its words whole.
            val shown = if (live && ts > 0L) {
                NovaSteps.thinkingRevealPrefix(words, System.currentTimeMillis() - ts)
            } else {
                words
            }
            val body = NovaUi.text(act, shown, 14f, t.muted)
            body.setSingleLine(false)
            body.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            // vc92 fix 2: the body spans the card's full
            // width (the thread width) and wraps inside it —
            // never the WRAP_CONTENT default that could
            // collapse it to a narrow column.
            card.addView(
                body,
                LinearLayout.LayoutParams(
                    thinkingBodyWidthSpec(), LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        return card
    }

    // ---------- vc214 amendment §STEPS: THE LIVE RAIL ----------
    // Owner's settled form (2026-12-01: shaped 13:59–14:21 EST,
    // "Do it" 14:21 EST; placement 14:24 EST: "This goes inside
    // the chat — then it disappears"; the thought addition
    // 14:26 EST: "The thought should tell u what its about to
    // do.. show everything"). The rail is the work display
    // INSIDE the chat transcript while she works: FLAT (no
    // bubble around her work, no line down the side connecting
    // the steps), SLOW (lines land at a reading pace — see
    // [RAIL_PACE_MS]), EVERY STEP SHOWN (one line per action —
    // reads, searches, fetches, edits, waits, retries, and
    // failures on their own lines; batch lines only in his
    // picture's own form, honestly counted, their tap opening
    // the names), EVERY STEP SHOWING ITS REAL OBJECT (a
    // website step its URL, a search its pattern, a read its
    // file and line range when read that way, an edit its file
    // + counts, the totals at the foot), and each step's
    // BREAKDOWN BEHIND ITS TAP. The thought line opens the
    // rail: while she thinks it reads "Thinking…"; folded, it
    // reads "Thought for Ns", and its breakdown is her
    // PROSPECTIVE PLAN — the whole of what she said she is
    // about to do, in her own words, nothing held back
    // ([thoughtPlanLines]). VISIBILITY IS THE TOGGLE'S
    // (owner's governing rule, 2026-12-01 14:32 EST: "It does
    // disappear cuz u have toggle to show live or not"): with
    // the "Show her work live" switch ON the rail stands in
    // the chat while she works and REMAINS in the chat as the
    // job's record — the live tail item during the run, then
    // her settled message's own rendering from its persisted
    // episodes, the way his picture shows the finished rail
    // standing in the transcript; with the switch OFF, at any
    // moment, mid-job included, no rail stands anywhere — the
    // doing-line only, and the job still runs. (This
    // supersedes the 14:24 EST settle-clear reading: there is
    // no automatic disappearance at settle; disappearance is
    // the toggle's doing, at his hand.) The vc105 dropdown /
    // fade machinery above is NOT consulted here; it stands
    // as her internal record's machinery, exactly as shipped.
    //
    // vc215 §STEPS-VSCODE + §ICON (owner's settled form,
    // 2026-12-01 evening: the VS Code Copilot photos 18:43
    // EST — "Give me the vs code look"; the dotted side line
    // OUT 19:07 EST; per-tool dropdowns 19:07 EST; the
    // braille spinner in each step's slot 19:23 EST,
    // 👍-confirmed on the preview of record): the 122
    // formation is RESHAPED, not replaced — timed heads take
    // the photos' " - Ns" dash; thinking episodes after the
    // first form PROSE lines (her own words between the
    // steps) instead of repeated "Thought for Ns" heads; two
    // or more edits form the photos' "Edited N files +X −Y"
    // summary under the head; step lines carry file chips
    // and coloured label/count segments; every step's
    // breakdown opens with its family's head line (the
    // per-tool dropdown payload); the running line's mark
    // slot wears the braille spinner (the ring is deleted —
    // §ICON), and the live foot ("Evaluating") stands when
    // the record is live with no running line visible. The
    // toggle's other home is fixed in the same build: the
    // up-top doing-line now stands down while the switch is
    // ON (in 122 it ran under both homes — see
    // NovaMainActivity's zone drive).

    /** The standing reading pace (vc218 §STEP-PACE split): a
     *  line lands at least this long after the line before it,
     *  however fast the work underneath runs — steps land at a
     *  reading pace, never batched in a blink. This was the
     *  rail's one pace until the owner's 2026-12-02 06:56 EST
     *  amendment ("Speed up the steps only in the chat") moved
     *  the IN-CHAT rail onto [RAIL_CHAT_PACE_MS]; this constant
     *  stands as the named pace any slower-paced read must pass
     *  explicitly. The up-top zone's fading line never rode
     *  this constant (it fades on NovaUnderLogo's own hold) and
     *  is untouched by the split. */
    const val RAIL_PACE_MS = 1200L

    /** vc218 §STEP-PACE (owner amendment, 2026-12-02 06:56 EST:
     *  "Speed up the steps only in the chat"): the IN-CHAT
     *  rail's landing pace — half the standing reading pace.
     *  A line every 600 ms still lands one by one, in order,
     *  readable as it lands — faster, never a blink-batch.
     *  This constant governs ONLY the chat rail (railView and
     *  the render scheduler's railNextRevealMs read ride its
     *  default); the up-top zone reads [RAIL_PACE_MS].
     *  vc230 §STEP-DWELL (owner's settled word, 2026-12-05 —
     *  build 138): the 600 ms landing pace is superseded —
     *  the LIVE step now DWELLS ~4 s a step, so his eye can
     *  read the one standing line before the next replaces
     *  it. This constant is the dwell: the chat rail's reveal
     *  spacing (railView / railNextRevealMs ride its default)
     *  AND the up-top zone's hold (NovaUnderLogo.MIN_HOLD_MS
     *  carries the same 4000 ms figure) — one clock, both
     *  places. [RAIL_PACE_MS] stands as the slower-paced
     *  explicit read it always was, untouched.
     *  vc233 §STEPS-STEADY (owner's word, 2026-12-06 —
     *  build 141: "Top should be 3 second / Bottom 3
     *  second"): the dwell moves 4000 → 3000 ms, both
     *  clocks together — this constant and
     *  NovaUnderLogo.MIN_HOLD_MS read 3000, so the two
     *  live surfaces still cut on the one clock. */
    const val RAIL_CHAT_PACE_MS = 3000L

    /** The rail's render spec, pure — the form's hard terms in
     *  one read: no bubble around the work, no connecting line
     *  down the side, NO BOX around any breakdown (owner
     *  reaffirmation, 2026-12-01 14:32 EST: "don't put a bubble
     *  around it" — breakdowns are plain text under their
     *  line), the landing pace, and the ONE store key the
     *  under-composer toggle writes (the standing "Show her
     *  work live" switch's own key — the two manner switches
     *  are never merged; the self-drive key is not this key). */
    data class RailSpec(
        val bubble: Boolean,
        val connectorLine: Boolean,
        val breakdownBoxed: Boolean,
        val paceMs: Long,
        val toggleKey: String
    )

    fun railSpec(): RailSpec = RailSpec(
        bubble = false,
        connectorLine = false,
        breakdownBoxed = false,
        paceMs = RAIL_CHAT_PACE_MS,
        toggleKey = NovaPhoneHands.LIVE_KEY
    )

    /** One formed rail line. [kind]: "thought" | "prose" |
     *  "step" | "batch" | "edits" | "totals". [breakdown] is
     *  what its tap opens — for a step, what it read / found
     *  / changed; for a batch, the names behind its counts;
     *  for the thought, her prospective plan; for the edits
     *  summary and the totals, the per-file lines. [state]
     *  rides the underlying step's state ("running" | "done"
     *  | "fail" | "stopped"). vc215 §STEPS-VSCODE: [family],
     *  [fileName], [adds] / [dels] ride along (adds/dels −1
     *  when the record carries none) so the view can form
     *  the line's coloured segments and its file chip from
     *  the record itself — the chip and the colours are
     *  formed, never parsed back out of the text. */
    data class RailLine(
        val id: String,
        val kind: String,
        val text: String,
        val breakdown: List<String>,
        val state: String,
        val family: String = "",
        val fileName: String = "",
        val adds: Int = -1,
        val dels: Int = -1,
        /** vc216 §STEPS-INFORMATION: the step's findings
         *  line, rendered muted UNDER the label (only when
         *  non-empty — a payload-less step's line is
         *  byte-identical to the 123 form). */
        val substance: String = "",
        /** vc216 §STEPS-INFORMATION: the step's pictures —
         *  the breakdown opens with their thumbnail strip. */
        val pics: List<NovaSteps.Pic> = emptyList(),
        /** vc223 §CODEX-STEPS: the full path an EDIT step
         *  names, worn under its title in small dim mono
         *  (the Codex running form); "" for every other
         *  line — nothing is invented for show. */
        val path: String = "",
        /** vc223 §CODEX-STEPS: the step's plain title for
         *  its detail sheet's head — the doing phrase,
         *  without the line's failure rewrite (a failed
         *  step's SHEET is titled by its deed; the failure
         *  stands in the sheet's footer and on the line). */
        val sheetTitle: String = "",
        /** vc223 §CODEX-STEPS: the detail sheet's status
         *  footer, formed from the step's own record
         *  ("Running…" / "Completed · 4s" /
         *  "Completed · 1 file edited · +10 −3" /
         *  "Failed · 6658 ms") — [codexFooterOf]. */
        val footer: String = "",
        /** vc232 §STEPS-FORM-RESTORE (owner's correction,
         *  2026-12-03 13:15 EST — EACH STEP HAS ITS OWN
         *  ICON FOR WHAT IT DOES): the step's kind word
         *  ([codexKindFor] — thinking, planning, reading,
         *  searching, fetching, command, edit, download,
         *  verify, verdict, speaking, …), resolved from its
         *  own record at formation; [codexIconKind] wears
         *  it. "" on lines that carry no kind (prose). */
        val iconKind: String = "",
        /** vc235 §STEPS-UPTOP-DEEP, ported onto this branch
         *  on the owner's word (2026-12-05): the step's
         *  SPECIFIC DEEP-DETAIL wording — the real target
         *  its own record carries (the site and the query,
         *  the full path, the real page, the whole command,
         *  the part being edited and its file), formed by
         *  [deepStepText]. This is the up-top live line's
         *  text and no other surface's: NO generic phrase
         *  ever stands alone up top, and a record carrying
         *  no specific target forms "" here — the zone then
         *  shows nothing for that step rather than a
         *  category word. "" on non-step lines. */
        val deepText: String = "",
        /** vc235 §STEPS-CHAT-LINE, ported with leg 1: the
         *  SHORT specific the in-chat line joins to its
         *  generic wording ("Searching the web ·
         *  github.com") — [specificStepName]. "" when the
         *  record names no short specific. */
        val specific: String = "",
        /** vc235 §STEPS-CHAT-LINE, ported with leg 1: the
         *  step's SOURCE DETAIL — the query, the full path
         *  and range, the real page's address — formed by
         *  [stepSourceDetail] from the same record. On this
         *  branch it stands ONLY inside the line's folded
         *  dropdown ([stepDetailLines]) — never printed
         *  under the line (owner, 2026-12-05: the second
         *  line is the dropdown, one not double). */
        val sourceDetail: String = "",
        /** vc233 §STEPS-STEADY (owner, 2026-12-06 —
         *  build 141): the LIVE line's text — the SAME
         *  string on both live surfaces (the up-top bubble
         *  under the logo and the in-chat live line),
         *  formed by [stepLineText] from this step's own
         *  record: its deed and its object compressed
         *  honestly to FOUR WORDS at most. The full
         *  specific detail stands in the dropdown and
         *  the record ([stepDetailLines] /
         *  [railStepBreakdown]), never on the live line.
         *  "" on non-step lines; the settled record's
         *  rows keep their standing formation
         *  ([chatLineText]) — this field is the live
         *  surfaces' text only. */
        val lineText: String = ""
    )

    /** vc232 §STEPS-FORM-RESTORE (owner's correction,
     *  2026-12-03 13:15 EST — EACH STEP HAS ITS OWN ICON
     *  FOR WHAT IT DOES): the ONE kind icon a formed line
     *  wears — one DISTINCT icon per step kind (thinking,
     *  planning, reading, searching, fetching, command,
     *  edit, download, verify, verdict, speaking, and the
     *  listening / list / wait / other kinds the record
     *  can carry), never one glyph repeated down the list.
     *  This supersedes the vc223 "Codex's three" reading
     *  (thought cloud / pencil / terminal for everything),
     *  under which every information step wore the same
     *  cloud — the old rail's same-glyph-on-every-line
     *  defect in a new shape. Prose wears none — it is a
     *  paragraph, not a step. A step line's kind rides its
     *  [RailLine.iconKind] ([codexKindFor], resolved from
     *  its own record at formation); the family fallback
     *  below stands only for lines formed without one. */
    fun codexIconKind(line: RailLine): String = when {
        line.kind == "thought" -> "think"
        line.kind == "prose" -> ""
        line.iconKind.isNotEmpty() -> line.iconKind
        line.family == "EDIT" -> "edit"
        line.family == "TERMINAL" -> "terminal"
        line.family == "READ" -> "read"
        line.family == "SEARCH" -> "search"
        line.family == "FETCH" -> "fetch"
        line.family == "LIST" -> "list"
        line.family == "WAIT" -> "wait"
        else -> "other"
    }

    /** vc232 §STEPS-FORM-RESTORE: a step record's own kind
     *  word, from its own fields — its type/icon first
     *  (the step's own declaration of what it does), then
     *  its family ([railFamilyOf]), then the doing-word /
     *  title prefix a planning, verifying or speaking step
     *  names itself by. Never invented: an unmapped record
     *  reads "other" and wears the generic tool mark. */
    fun codexKindFor(e: JSONObject): String {
        val type = e.optString("type").lowercase()
        val icon = e.optString("icon").lowercase()
        fun has(vararg keys: String): Boolean = keys.any { it == type || it == icon }
        if (has("plan", "planning")) return "plan"
        if (has("download")) return "download"
        if (has("verify", "check", "shield", "gate", "lock")) return "verify"
        if (has("verdict", "decide", "decision")) return "verdict"
        if (has("speak", "speaker", "voice", "talk")) return "speak"
        if (has("voicenote")) return "listen"
        if (has("think", "thinking", "brain", "model")) return "think"
        // vc238 §REGISTRY (build 146): the widened icon
        // leg — the service and phone families wear their
        // own glyphs on the rail, as they already do on
        // the pill through stepIconResFor; every drawable
        // named here already ships in res/drawable.
        if (has("calendar")) return "calendar"
        if (has("mail")) return "mail"
        if (has("call")) return "call"
        if (has("tap", "clickText", "hand")) return "tap"
        if (has("swipe")) return "swipe"
        if (has("eye", "readScreen")) return "eye"
        if (has("screen", "monitor")) return "screen"
        if (has("apps", "openApp")) return "apps"
        if (has("photo", "image")) return "image"
        if (has("video")) return "video"
        if (has("location", "pin")) return "pin"
        if (has("phone")) return "phone"
        if (has("pc", "link")) return "link"
        if (has("keyboard", "typeText")) return "terminal"
        return when (railFamilyOf(e)) {
            "EDIT" -> "edit"
            "TERMINAL" -> "terminal"
            "SEARCH" -> "search"
            "FETCH" -> "fetch"
            "READ" -> "read"
            "LIST" -> "list"
            "WAIT" -> "wait"
            else -> {
                val doing = NovaSteps.cleanStepText(e.optString("doing")).lowercase()
                val title = stepDisplayTitle(e.optString("title")).lowercase()
                when {
                    doing.startsWith("planning") || title.startsWith("planning") -> "plan"
                    doing.startsWith("verifying") || doing.startsWith("checking") ||
                        title.startsWith("verifying") || title.startsWith("checking") -> "verify"
                    doing.startsWith("speaking") || title.startsWith("speaking") -> "speak"
                    else -> "other"
                }
            }
        }
    }

    /** The shipped drawable a Codex kind icon names — one
     *  DISTINCT drawable per kind (see [codexIconKind]):
     *  no two kinds share a glyph. Every drawable named
     *  here already ships in res/drawable. */
    fun codexIconRes(kind: String): String? = when (kind) {
        "think" -> "ic_step_think"
        "plan" -> "ic_step_calendar"
        "read" -> "ic_step_book"
        "search" -> "ic_step_search"
        "fetch" -> "ic_step_link"
        "terminal" -> "ic_step_terminal"
        "edit" -> "ic_line_pencil"
        "download" -> "ic_step_download"
        "verify" -> "ic_step_shield"
        "verdict" -> "ic_line_goals_check"
        "speak" -> "ic_line_speaker"
        "listen" -> "ic_line_mic"
        "list" -> "ic_step_folder"
        "wait" -> "ic_step_clock"
        // vc238 §REGISTRY (build 146): the widened kinds'
        // glyphs — drawables already shipped in
        // res/drawable, the same marks stepIconRes names
        // for the pill.
        "calendar" -> "ic_step_calendar"
        "mail" -> "ic_step_mail"
        "call" -> "ic_line_phone"
        "tap" -> "ic_step_tap"
        "swipe" -> "ic_step_swipe"
        "eye" -> "ic_step_eye"
        "screen" -> "ic_step_monitor"
        "apps" -> "ic_step_grid"
        "image" -> "ic_step_image"
        "video" -> "ic_step_video"
        "pin" -> "ic_step_pin"
        "phone" -> "ic_step_phone"
        "other" -> "ic_step_wrench"
        else -> null
    }

    /** vc223 §CODEX-STEPS: a step's title in the Codex
     *  form — her doing phrase (the main thing + its
     *  deeper part in a few words, the same phrase the
     *  under-logo chain names, so two surfaces never name
     *  two deeds for one step), falling back to the formed
     *  rail text when the record carries no phrase. */
    fun codexStepTitle(e: JSONObject): String =
        railFallbackText(e).ifEmpty { railStepText(e) }

    /** vc223 §CODEX-STEPS: the full path an edit step
     *  names — its record's cleaned target, else its first
     *  read document; "" when the record names none. */
    fun codexStepPathOf(e: JSONObject): String {
        val target = NovaSteps.cleanStepText(e.optString("target"))
        if (target.isNotEmpty()) return target
        val docs = e.optJSONArray("docs")
        if (docs != null && docs.length() > 0) {
            return NovaSteps.cleanStepText(docs.optString(0))
        }
        return ""
    }

    /** vc223 §CODEX-STEPS: the detail sheet's status
     *  footer for ONE step record, from the record alone:
     *  running reads "Running…"; a failure names itself
     *  and its wall time in ms when the stamps carry it;
     *  an edit's completion carries its counts in the
     *  clone's form; any other completion carries its
     *  whole seconds when they run past a second. */
    fun codexFooterOf(e: JSONObject): String {
        val state = e.optString("state", "done")
        val ts = e.optLong("ts", 0L)
        val settled = e.optLong("settledTs", 0L)
        val durMs = if (ts > 0L && settled > ts) settled - ts else -1L
        return when (state) {
            "running" -> "Running…"
            "fail" -> if (durMs >= 0L) "Failed · $durMs ms" else "Failed"
            "stopped" -> if (durMs >= 1000L) "Stopped · ${durMs / 1000L}s" else "Stopped"
            else -> when {
                e.has("adds") || e.has("dels") ->
                    "Completed · 1 file edited · +${e.optInt("adds", 0)} −${e.optInt("dels", 0)}"
                durMs >= 1000L -> "Completed · ${durMs / 1000L}s"
                else -> "Completed"
            }
        }
    }

    /** A formed line with its members and its event instant
     *  (the settle instant of its last member, or its start
     *  while it runs) — the pacing seam's input. */
    private data class RailRecord(
        val line: RailLine,
        val eventMs: Long,
        val members: List<JSONObject>
    )

    /** The action family a step episode belongs to, for line
     *  formation — keyed on the same type/icon families the
     *  shipped seams speak. A reminder wears the clock icon
     *  but is no wait; the github tool wears "code" but is no
     *  file edit (an EDIT line forms only from an edit/write
     *  step or a step carrying counts / a diff). */
    fun railFamilyOf(e: JSONObject): String {
        val type = e.optString("type")
        val icon = e.optString("icon").ifEmpty { type }
        fun has(vararg keys: String): Boolean = keys.any { it == type || it == icon }
        val carriesChange = e.has("adds") || e.has("dels") ||
            (e.optJSONArray("diff")?.length() ?: 0) > 0
        return when {
            has("terminal", "shell") -> "TERMINAL"
            has("edit", "write") || (carriesChange && e.optString("target").isNotEmpty()) -> "EDIT"
            has("fetch", "webfetch", "web_fetch") -> "FETCH"
            has("search", "web") -> "SEARCH"
            type != "reminder" && has("wait") -> "WAIT"
            has("folder", "file", "read", "book") ->
                if (stepDisplayTitle(e.optString("title")).startsWith("List", ignoreCase = true)) "LIST" else "READ"
            else -> "OTHER"
        }
    }

    /** vc216 §STEPS-INFORMATION: a step's substance line —
     *  its record's findings line, cleaned; "" when the step
     *  found nothing (no second line stands). */
    fun railStepSubstance(e: JSONObject): String =
        NovaSteps.cleanStepText(e.optString("found"))

    /** vc216 §STEPS-INFORMATION: a step's pictures from its
     *  record's pics array (empty when it carries none). */
    fun railStepPics(e: JSONObject): List<NovaSteps.Pic> {
        val arr = e.optJSONArray("pics") ?: return emptyList()
        val out = ArrayList<NovaSteps.Pic>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val img = o.optString("image")
            if (img.isNotEmpty()) out.add(NovaSteps.Pic(img, o.optString("link"), o.optString("label")))
        }
        return out
    }

    /** The file a step names: its target's basename, else its
     *  first read document, else the object of its own
     *  "Read …" title — "" when the record names none (the
     *  line then falls back to the step's own words; nothing
     *  is invented for show). */
    fun railFileNameOf(e: JSONObject): String {
        val target = NovaSteps.cleanStepText(e.optString("target"))
        if (target.isNotEmpty()) return fileNameOf(target)
        val docs = e.optJSONArray("docs")
        if (docs != null && docs.length() > 0) return fileNameOf(docs.optString(0))
        val title = stepDisplayTitle(e.optString("title"))
        if (title.startsWith("Read ")) {
            val obj = title.removePrefix("Read ").trim()
            if (obj.isNotEmpty()) return fileNameOf(obj)
        }
        return ""
    }

    private val RAIL_RANGE = Regex("""lines\s+(\d+)\s*(?:to|–|-)\s*(\d+)""")

    /** The line range a read was taken at, when the step's
     *  record carries one ("lines 470 to 530") — "" otherwise. */
    fun railRangeOf(e: JSONObject): String {
        val m = RAIL_RANGE.find(NovaSteps.cleanStepText(e.optString("detail"))) ?: return ""
        return "lines ${m.groupValues[1]} to ${m.groupValues[2]}"
    }

    /** The address a web step touched: the first site it
     *  recorded, else its detail when the detail IS an
     *  address — "" otherwise. */
    fun railUrlOf(e: JSONObject): String {
        val sites = e.optJSONArray("sites")
        if (sites != null && sites.length() > 0) return sites.optString(0)
        val detail = NovaSteps.cleanStepText(e.optString("detail"))
        return if (detail.contains("://")) detail else ""
    }

    /** vc235 §STEPS-UPTOP-DEEP, ported onto this branch on
     *  the owner's word (2026-12-05): the host of an address
     *  — scheme, path and query stripped ("https://
     *  github.com/a/b" → "github.com"); a bare host passes
     *  through. "" for an empty address. */
    fun hostOf(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        return s.substringAfter("://", s)
            .substringBefore("/").substringBefore("?").trim()
    }

    /** True when a step's own words name the web as its
     *  ground (the web_search step's title / doing carry
     *  "web"; a contacts or files search's do not) — the
     *  search formation's web test, beside the record's
     *  sites / site evidence. */
    private fun searchIsWebShaped(e: JSONObject): Boolean {
        val sites = e.optJSONArray("sites")
        if (sites != null && sites.length() > 0) return true
        if (NovaSteps.cleanStepText(e.optString("site")).isNotEmpty()) return true
        val words = (e.optString("doing") + " " + e.optString("title")).lowercase()
        return words.contains("web")
    }

    /** The host a web search step names: the host of the
     *  first site it actually touched (its result payload's
     *  real addresses), else its named site's display name
     *  (the wire road's `site` field, through the shipped
     *  [siteDisplayName] seam) — "" while neither stands
     *  (a running search has not touched a site yet). */
    private fun searchHostOf(e: JSONObject): String {
        val sites = e.optJSONArray("sites")
        if (sites != null && sites.length() > 0) return hostOf(sites.optString(0))
        val site = NovaSteps.cleanStepText(e.optString("site")).trim()
        return if (site.isNotEmpty()) siteDisplayName(site) else ""
    }

    /** vc235 §STEPS-UPTOP-DEEP (owner, 2026-12-05: "It
     *  steps are deep detail not just generic. It's
     *  detailed no more generic phrases"): ONE step's
     *  SPECIFIC DEEP-DETAIL wording — the real target the
     *  step's own record carries, in the owner's table:
     *  a web search reads the site and the query
     *  ("Searching github.com for '<query>'"); a file
     *  search reads the path; a read reads the real file
     *  (its full path); a fetch reads the real page; a
     *  terminal step reads the command (its record's
     *  detail — the command's first line, as the shipped
     *  emit stamps it); an edit reads the part in its
     *  plain name and the file ("Editing display ·
     *  <file>"), the part from the step's own authored
     *  doing phrase. Every word comes from the record —
     *  a record carrying NO specific target forms "" (the
     *  up-top zone then shows nothing for that step).
     *  A failed step's deep wording is its shipped failure
     *  form — the failure is the deed's honest name. */
    fun deepStepText(e: JSONObject): String {
        val state = e.optString("state", "done")
        if (state == "fail") return railStepText(e)
        val detail = NovaSteps.cleanStepText(e.optString("detail")).trim()
        val target = NovaSteps.cleanStepText(e.optString("target")).trim()
        return when (railFamilyOf(e)) {
            "SEARCH" -> deepSearchText(e, detail, target)
            "FETCH" -> {
                val url = railUrlOf(e)
                if (url.isNotEmpty()) "Fetching $url" else ""
            }
            "READ" -> {
                val path = codexStepPathOf(e).ifEmpty {
                    if (looksLikePath(detail)) detail else ""
                }
                when {
                    path.isEmpty() -> ""
                    searchNamedStep(e) -> "Searching $path"
                    else -> "Reading $path"
                }
            }
            "LIST" -> {
                val path = target.ifEmpty { detail }
                if (path.isNotEmpty()) "Listing $path" else ""
            }
            "TERMINAL" -> {
                val cmd = detail.lineSequence()
                    .firstOrNull { it.isNotBlank() }?.trim() ?: ""
                if (cmd.isNotEmpty()) "Running $cmd" else ""
            }
            "EDIT" -> deepEditText(e)
            else -> deepOtherText(e, detail)
        }
    }

    /** True when [s] is shaped like a path (it carries a
     *  separator) — the read formation's guard against
     *  wearing a prose detail as a file's address. */
    private fun looksLikePath(s: String): Boolean =
        s.contains('/') || s.contains('\\')

    /** True when the step's own words name searching (a
     *  device_files search step's title is "Files:
     *  search") — its deed is the search, whatever family
     *  its icon keys it to. */
    private fun searchNamedStep(e: JSONObject): Boolean {
        val words = (e.optString("doing") + " " + e.optString("title")).lowercase()
        return words.contains("search")
    }

    /** The SEARCH family's deep wording (see
     *  [deepStepText]): the web form when the record is
     *  web-shaped (its sites / named site / its own words
     *  name the web), else the object the record names —
     *  the path it searched, or the phrase it searched
     *  for, as recorded. */
    private fun deepSearchText(e: JSONObject, detail: String, target: String): String {
        if (searchIsWebShaped(e)) {
            val host = searchHostOf(e)
            return when {
                host.isNotEmpty() && detail.isNotEmpty() ->
                    "Searching $host for '$detail'"
                host.isNotEmpty() -> "Searching $host"
                detail.isNotEmpty() -> "Searching for '$detail'"
                else -> ""
            }
        }
        val obj = target.ifEmpty { detail }
        return if (obj.isNotEmpty()) "Searching $obj" else ""
    }

    /** The EDIT family's deep wording: the part in its
     *  plain name from the step's own authored doing
     *  phrase ("Editing display" → the part "display";
     *  "Editing that message" → "that message") and the
     *  file from its record — "Editing <part> · <file>".
     *  A doing phrase that does not open with "Editing"
     *  names no part (nothing is invented for show); the
     *  file alone then carries the line. */
    private fun deepEditText(e: JSONObject): String {
        val doing = NovaSteps.cleanStepText(e.optString("doing")).trim()
        val part = if (doing.startsWith("Editing "))
            doing.removePrefix("Editing ").trim() else ""
        val name = railFileNameOf(e)
        return when {
            part.isNotEmpty() && name.isNotEmpty() -> "Editing $part · $name"
            part.isNotEmpty() -> "Editing $part"
            name.isNotEmpty() -> "Editing $name"
            else -> ""
        }
    }

    /** The deep wording for a step outside the table's
     *  families: its own authored doing phrase (through
     *  the under-logo chain, as the rail's fallback reads
     *  it) with the record's object joined when the record
     *  carries one the phrase does not already name. The
     *  phrase alone when the record carries no object; ""
     *  only when the record names nothing at all. */
    private fun deepOtherText(e: JSONObject, detail: String): String {
        val phrase = railFallbackText(e)
        if (phrase.isEmpty()) return ""
        if (detail.isEmpty() || detail == phrase || phrase.contains(detail)) return phrase
        return "$phrase · $detail"
    }

    /** vc233 §STEPS-STEADY (owner, 2026-12-06 — build
     *  141, shaped in his previews and approved
     *  "Perfect"): the LIVE step line's text — ONE string
     *  for both live surfaces (the up-top bubble under the
     *  logo and the in-chat live line read the same
     *  words), formed from the step's own record over the
     *  same fields [deepStepText] reads: its deed and its
     *  object, compressed honestly to FOUR WORDS at most
     *  ("Searching GitHub for automation" · "Reading
     *  android automation file" · "Running terminal ls
     *  command" · "Editing the display file" — his
     *  examples of record). Nothing is invented: every
     *  word comes from the record — its site, its query,
     *  its file, its command, its authored doing phrase —
     *  and the full specific detail (the site and the
     *  whole query, the full path, the whole command)
     *  stands where it stood, inside the line's dropdown
     *  and the record ([stepDetailLines] /
     *  [railStepBreakdown]).
     *
     *  THE COMPOSITION (owner's implementation rule,
     *  2026-12-06 — build 141, his words: "Make every
     *  step producer record a kind and a specific
     *  target, then build the live line from both: kind
     *  supplies the deed and target supplies what it
     *  acts on"): the line is built from the record's
     *  two stamped fields ONLY — the KIND (the
     *  producer's icon/type stamp, resolved by
     *  [stepKindOf], §KIND-REGISTRY below) supplies the
     *  deed word, and the TARGET (the producer's
     *  target/detail/sites stamps) supplies what it acts
     *  on. When a target genuinely isn't available on
     *  the record, the line is [WORKING_LINE] — his
     *  fallback word, used only in that case. A failed
     *  step's line is its shipped failure form, which
     *  already stands at two words.
     *  (vc238 §REGISTRY, build 146 — owner, 2026-12-07:
     *  the registry widened to the producers' whole
     *  stamp vocabulary, so the kinds below the standing
     *  six compose here too — from the record's stamped
     *  deed phrase, then the kind's bare deed; and the
     *  OTHER fallback composes from the record's deed
     *  phrase and target before it may read "Working".
     *  The standing six legs above are unmoved, word for
     *  word.) */
    fun stepLineText(e: JSONObject): String {
        val state = e.optString("state", "done")
        if (state == "fail") return railStepText(e)
        val detail = NovaSteps.cleanStepText(e.optString("detail")).trim()
        val target = NovaSteps.cleanStepText(e.optString("target")).trim()
        return when (stepKindOf(e)) {
            "SEARCH" -> steadySearchText(e, detail, target)
            "FETCH" -> {
                val site = steadySiteWord(
                    hostOf(railUrlOf(e)).ifEmpty { hostOf(detail) }
                )
                if (site.isNotEmpty()) "Fetching $site page"
                else WORKING_LINE
            }
            "READ" -> {
                val path = codexStepPathOf(e).ifEmpty {
                    if (looksLikePath(detail)) detail else ""
                }
                if (path.isEmpty()) WORKING_LINE
                else steadyFileText("Reading", fileNameOf(path))
            }
            "LIST" -> {
                val path = target.ifEmpty { detail }
                if (path.isEmpty() || !looksLikePath(path)) WORKING_LINE
                else steadyFileText("Listing", fileNameOf(path), "folder")
            }
            "TERMINAL" -> {
                val cmd = detail.lineSequence()
                    .firstOrNull { it.isNotBlank() }?.trim()
                    ?: target.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
                val tok = cmd.split(Regex("\\s+")).firstOrNull()
                    ?.substringAfterLast('/') ?: ""
                if (tok.isNotEmpty()) "Running terminal $tok command"
                else "Running terminal command"
            }
            "EDIT" -> steadyEditText(e)
            // vc238 §REGISTRY (build 146 — owner, 2026-12-07:
            // "So u need to update the registry right" /
            // "Add this to this build"): the widened
            // registry's kinds. Each composes from its own
            // record the same honest way: the record's
            // stamped deed phrase first (steadyDoingLine),
            // then the kind's bare deed — the deed word the
            // kind stands for, in the app's standing
            // doing-word vocabulary. A kinded record never
            // reads the bare "Working".
            "DOWNLOAD" -> steadyDoingLine(e).ifEmpty {
                val obj = target.ifEmpty { detail }
                val f = if (obj.isNotEmpty()) steadyFileText("Downloading", fileNameOf(obj)) else ""
                f.ifEmpty { "Downloading your file" }
            }
            "UPLOAD" -> steadyDoingLine(e).ifEmpty {
                val obj = target.ifEmpty { detail }
                val f = if (obj.isNotEmpty()) steadyFileText("Uploading", fileNameOf(obj)) else ""
                f.ifEmpty { "Uploading your file" }
            }
            "PLAN" -> steadyDoingLine(e).ifEmpty { "Planning" }
            "THINK" -> steadyDoingLine(e).ifEmpty { "Thinking" }
            "SPEAK" -> steadyDoingLine(e).ifEmpty { "Speaking" }
            "REMINDER" -> steadyDoingLine(e).ifEmpty { "Setting your reminder" }
            "CALENDAR" -> steadyDoingLine(e).ifEmpty { "Checking your calendar" }
            "MAIL" -> steadyDoingLine(e).ifEmpty { "Working on your mail" }
            "CALL" -> steadyDoingLine(e).ifEmpty { "Making the call" }
            "PHONE" -> steadyDoingLine(e).ifEmpty { "Working on your phone" }
            "VERIFY" -> steadyDoingLine(e).ifEmpty { "Checking at the gate" }
            "AGENTS" -> steadyDoingLine(e).ifEmpty { "Putting agents to work" }
            "VIDEO" -> steadyDoingLine(e).ifEmpty { "Working on your video" }
            "IMAGE" -> steadyDoingLine(e).ifEmpty { "Making your picture" }
            "BUILD" -> steadyDoingLine(e).ifEmpty { "Building it" }
            "CODE" -> steadyDoingLine(e).ifEmpty { "Working on the code" }
            "PC" -> steadyDoingLine(e).ifEmpty { "Working with your computer" }
            "WEB" -> steadyDoingLine(e).ifEmpty { "Working on the web" }
            "BANK" -> steadyDoingLine(e).ifEmpty { "Checking your bank" }
            else -> steadyFallbackLine(e, detail, target)
        }
    }

    /** vc238 §REGISTRY: a record's own deed phrase as the
     *  steady line — its stamped `doing` phrase when that
     *  phrase is a deed phrase (a gerund-led doing, the
     *  shape every producer stamps: "Reading your
     *  calendar", "Putting Nova Coder on this job"), else
     *  its title when the title itself is a deed phrase.
     *  A status sentence standing in the doing field
     *  ("No engine-held plan for this turn") is NOT a
     *  deed phrase and never composes a line. "" when the
     *  record carries no deed phrase at all. */
    private fun steadyDoingLine(e: JSONObject): String {
        val doing = NovaSteps.cleanStepText(e.optString("doing")).trim()
        if (isDeedPhrase(doing)) return steadyCompressPhrase(doing)
        val title = stepDisplayTitle(e.optString("title"))
        if (isDeedPhrase(title)) return steadyCompressPhrase(title)
        return ""
    }

    /** A deed phrase leads with its gerund — the doing
     *  word itself ("Reading", "Putting", "Working",
     *  "Saving" ...). Anything else standing in the
     *  field is prose about the step, not its deed. */
    private fun isDeedPhrase(p: String): Boolean {
        val first = p.trim().split(Regex("\\s+")).firstOrNull() ?: return false
        return first.length >= 4 && first.endsWith("ing", ignoreCase = true)
    }

    /** Compress a deed phrase to the four-word form,
     *  honestly: the phrase whole when it already fits;
     *  over the cap, the deed word leads and the phrase's
     *  own content words close it (the joiner words —
     *  "the", "your", "on", "of" — yield first, as the
     *  search form's joiner yields). Every word comes
     *  from the phrase; nothing is invented. */
    private fun steadyCompressPhrase(phrase: String): String {
        val words = phrase.split(Regex("\\s+"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        if (words.size <= 4) return words.joinToString(" ")
        val stop = setOf(
            "a", "an", "the", "your", "my", "own", "on", "of",
            "for", "to", "into", "with", "in", "at", "by",
            "her", "his", "this", "that", "it"
        )
        val kept = ArrayList<String>()
        kept.add(words.first())
        for (w in words.drop(1)) {
            val bare = w.lowercase().trim('"', '\'', '‘', '’', '“', '”', ',', '.')
            if (bare !in stop) kept.add(w)
        }
        return when {
            kept.size in 2..4 -> kept.joinToString(" ")
            kept.size > 4 ->
                (listOf(kept.first()) + kept.takeLast(3)).joinToString(" ")
            else -> listOf(words.first(), words.last()).joinToString(" ")
        }
    }

    /** vc238 §REGISTRY: the fallback line for a record
     *  whose stamp maps to no kind — the brief's order:
     *  the record's own deed phrase first (with its
     *  target's closing word joined where it fits and
     *  is not already named), then a line built on the
     *  target alone, and [WORKING_LINE] ONLY when the
     *  record carries no kind, no deed phrase and no
     *  target — nothing it does or touches can be
     *  named from the record. */
    private fun steadyFallbackLine(e: JSONObject, detail: String, target: String): String {
        val doing = steadyDoingLine(e)
        if (doing.isNotEmpty()) {
            val dw = doing.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (dw.size <= 3 && target.isNotEmpty() &&
                !looksLikePath(target) && !target.contains("://")
            ) {
                val tw = target.split(Regex("\\s+"))
                    .map { it.trim() }.filter { it.isNotEmpty() }
                val word = tw.lastOrNull() ?: ""
                if (tw.size <= 2 && word.isNotEmpty() &&
                    word.all { it.isLetter() } &&
                    !doing.contains(word, ignoreCase = true)
                ) {
                    return "$doing $word"
                }
            }
            return doing
        }
        if (target.isNotEmpty()) {
            if (looksLikePath(target)) {
                val f = steadyFileText("Working", fileNameOf(target))
                if (f.isNotEmpty()) return f
            }
            val word = steadyLastWord(target)
            if (word.isNotEmpty()) return "Working on $word"
        }
        return WORKING_LINE
    }

    /** The fallback line (owner's implementation rule,
     *  2026-12-06): "Working" — used ONLY when a step's
     *  record carries no target the line can name.
     *  (vc238 §REGISTRY, build 146: the reservation is
     *  narrower still — only a record with no kind, no
     *  deed phrase and no target reads it.) */
    const val WORKING_LINE = "Working"

    /** §KIND-REGISTRY — the ONE shared registry the
     *  steps read their kind from (owner's
     *  implementation rule, 2026-12-06: "Keep the kind's
     *  icon and color mapping in one shared registry").
     *  It stands in this one place, in three legs that
     *  never scatter: the KIND leg — [stepKindOf], the
     *  producer's icon/type stamp resolved to the step's
     *  kind (the deed [stepLineText] composes from); the
     *  ICON leg — [stepIconRes] / [stepIconResFor], the
     *  kind's stamp resolved to its drawable; the COLOUR
     *  leg — the render rule in [stepRowView] (a kind's
     *  glyph wears its artwork's own colours; a failed
     *  step's glyph tints danger) — one rule for every
     *  kind, applied in one place, never a per-producer
     *  mapping. [railFamilyOf] keeps its own wider
     *  formation for the SETTLED record's text; the LIVE
     *  line composes from this registry only.
     *
     *  The kind from the producer's stamps alone: the
     *  record's icon (or its type where the icon defers
     *  to it), matched exactly as the producers stamp
     *  them; an edit's change fields (adds/dels/diff
     *  with a target) stamp EDIT as they do in the
     *  settled formation; the LIST deed is the
     *  producer's own titled deed on a folder record.
     *  No title/doing prose is mined for a kind — a
     *  record whose producer stamped no kind is OTHER.
     *  (vc238 §REGISTRY, build 146: the legs below the
     *  standing six are the widened census legs — every
     *  stamp the producers use maps to a kind; and an
     *  OTHER record's line no longer falls straight to
     *  [WORKING_LINE]: it composes from the record's own
     *  deed phrase and target first (steadyFallbackLine),
     *  and "Working" stands only for a record carrying
     *  no kind, no deed phrase and no target.) */
    fun stepKindOf(e: JSONObject): String {
        val type = e.optString("type")
        val icon = e.optString("icon").ifEmpty { type }
        fun has(vararg keys: String): Boolean = keys.any { it == type || it == icon }
        val carriesChange = e.has("adds") || e.has("dels") ||
            (e.optJSONArray("diff")?.length() ?: 0) > 0
        return when {
            has("terminal", "shell") -> "TERMINAL"
            has("edit", "write") || (carriesChange && e.optString("target").isNotEmpty()) -> "EDIT"
            has("fetch", "webfetch", "web_fetch") -> "FETCH"
            has("search", "web") -> "SEARCH"
            type != "reminder" && has("wait") -> "WAIT"
            has("folder", "file", "read", "book") ->
                if (stepDisplayTitle(e.optString("title")).startsWith("List", ignoreCase = true)) "LIST" else "READ"
            // vc238 §REGISTRY (build 146 — owner, 2026-12-07):
            // the widened legs. The census of record (the
            // freeze report for this build) counted every
            // producer stamp in the tree — the emit /
            // emitTool / emitOwned sites, the step engine's
            // iconFor table, the phone tools' and hands'
            // runTool icons, the doors' icons: at the base,
            // 30 of the 38 distinct literal stamp pairs —
            // 55 of 72 literal sites, and most engine-stamped
            // steps besides — resolved to OTHER and read the
            // bare "Working" on the owner's phone. Every
            // stamped pair now maps to a kind here, in this
            // one leg of the one registry; the tokens that
            // stand for her tool road in general (generic /
            // tool / call_mcp_tool) stay OTHER, whose line
            // composes from the record itself
            // (steadyFallbackLine) — no stamped pair reaches
            // the bare "Working" unless its record carries
            // nothing at all.
            has("download") -> "DOWNLOAD"
            has("upload") -> "UPLOAD"
            has("plan", "planning") -> "PLAN"
            has("brain", "model", "think", "thinking") -> "THINK"
            has("voicenote", "speak", "speaker", "voice", "talk") -> "SPEAK"
            has("reminder") -> "REMINDER"
            has("calendar") -> "CALENDAR"
            has("mail") -> "MAIL"
            has("call") -> "CALL"
            has("shield", "gate", "lock", "verify", "check") -> "VERIFY"
            has("agents") -> "AGENTS"
            has("video") -> "VIDEO"
            has("photo", "image") -> "IMAGE"
            has("package", "build", "self_maintain", "self_evolve") -> "BUILD"
            has("github", "code") -> "CODE"
            has("pc") -> "PC"
            has("globe", "link", "snaga_bridge") -> "WEB"
            has("bank") -> "BANK"
            has("search_marketplace") -> "SEARCH"
            has("rewrite_doc") -> "EDIT"
            has("read_resource") -> "READ"
            has("list_resources") -> "LIST"
            has("tap", "clickText", "swipe", "keyboard", "typeText",
                "hand", "automation", "apps", "openApp", "eye",
                "readScreen", "screen", "monitor", "flash",
                "flashlight", "location", "pin", "phone",
                "wrench", "call_mcp_tool") -> "PHONE"
            else -> "OTHER"
        }
    }

    /** The steady SEARCH form: a web search names its
     *  site and closes on its query's last word
     *  ("Searching GitHub for automation"); a file search
     *  names the folder it reads, in the file form; a
     *  phrase search closes on the phrase's last word.
     *  The four-word cap is hard: the query word yields
     *  first, then the joiner, and a line never ends on
     *  the joiner. */
    private fun steadySearchText(e: JSONObject, detail: String, target: String): String {
        // The producer-stamped TARGET phrase (the owner's
        // example of record, verbatim: a Search step
        // targeting "GitHub automation" becomes
        // "Searching GitHub for automation") — the
        // phrase's first word names the site, its last
        // word the topic it closes on.
        if (target.isNotEmpty() && !looksLikePath(target) && !target.contains("://")) {
            val words = target.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size >= 2) {
                val site = steadyTargetSiteWord(words.first())
                val parts = ArrayList<String>()
                parts.add("Searching")
                if (site.isNotEmpty()) parts.addAll(site.split(" "))
                parts.add("for")
                parts.add(words.last())
                if (parts.size > 4) parts.remove("for")
                while (parts.size > 4) parts.removeAt(parts.lastIndex)
                if (parts.lastOrNull() == "for") parts.removeAt(parts.lastIndex)
                return parts.joinToString(" ")
            }
        }
        if (searchIsWebShaped(e)) {
            val site = steadySiteWord(searchHostOf(e))
            val word = steadyLastWord(detail)
            val parts = ArrayList<String>()
            parts.add("Searching")
            if (site.isNotEmpty()) parts.addAll(site.split(" "))
            if (word.isNotEmpty()) {
                parts.add("for")
                parts.add(word)
            }
            while (parts.size > 4) parts.removeAt(parts.lastIndex)
            if (parts.lastOrNull() == "for") parts.removeAt(parts.lastIndex)
            return if (parts.size > 1) parts.joinToString(" ")
            else WORKING_LINE
        }
        val obj = target.ifEmpty { detail }
        if (obj.isEmpty()) return WORKING_LINE
        if (looksLikePath(obj)) return steadyFileText("Searching", fileNameOf(obj))
        val word = steadyLastWord(obj)
        return if (word.isNotEmpty()) "Searching for $word" else WORKING_LINE
    }

    /** A target phrase's first word as the site word it
     *  names: a word already carrying its display casing
     *  ("GitHub") stands as written; a plain word reads
     *  through the host display names ("github" →
     *  "GitHub", as the shipped site names stand). */
    private fun steadyTargetSiteWord(word: String): String {
        val w = word.trim().trim('"', '\'', ',', '.')
        if (w.isEmpty()) return ""
        if (w.drop(1).any { it.isUpperCase() }) return w
        return siteDisplayName(w.lowercase())
    }

    /** The steady EDIT form (his example of record:
     *  "Editing the display file"): the part from the
     *  step's own authored doing phrase, in its first
     *  word; without a part, the file in the file form. */
    private fun steadyEditText(e: JSONObject): String {
        val doing = NovaSteps.cleanStepText(e.optString("doing")).trim()
        val part = if (doing.startsWith("Editing "))
            doing.removePrefix("Editing ").trim()
                .split(Regex("\\s+")).firstOrNull() ?: ""
        else ""
        val name = railFileNameOf(e)
        return when {
            part.isNotEmpty() -> "Editing the $part file"
            name.isNotEmpty() -> steadyFileText("Editing", name)
            else -> WORKING_LINE
        }
    }

    /** The steady file form: a file's name in its first
     *  and last components ("android-sdk-automation.md"
     *  → "android" + "automation"), the verb ahead and
     *  the noun behind — "Reading android automation
     *  file", four words; a one-component name stands at
     *  three ("Reading NovaMainActivity file"). */
    private fun steadyFileText(verb: String, name: String, noun: String = "file"): String {
        val parts = name.substringBeforeLast('.')
            .split(Regex("[-_.\\s]+")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> ""
            parts.size == 1 -> "$verb ${parts[0]} $noun"
            else -> "$verb ${parts.first()} ${parts.last()} $noun"
        }
    }

    /** The ONE site word a steady line names (two for a
     *  two-word display name like Stack Overflow): the
     *  display name of the host's own label —
     *  "github.com" and "m.youtube.com" read "GitHub" /
     *  "YouTube", as his examples of record stand. A
     *  value carrying no dot already IS a display name
     *  (the wire road's `site` field, through
     *  [searchHostOf]) and passes through. */
    private fun steadySiteWord(hostOrName: String): String {
        val s = hostOrName.trim()
        if (s.isEmpty()) return ""
        if (!s.contains('.')) return s
        val labels = s.split('.').filter { it.isNotEmpty() }
        val label = when {
            labels.size >= 2 -> labels[labels.size - 2]
            labels.size == 1 -> labels[0]
            else -> return ""
        }
        return siteDisplayName(label)
    }

    /** The last word of a phrase, cleaned of the quoting
     *  and punctuation the record wraps it in — the
     *  object word a steady line closes on ("android sdk
     *  phone automation" → "automation"). */
    private fun steadyLastWord(s: String): String =
        s.trim().trim('"', '\'', '‘', '’', '“', '”')
            .split(Regex("\\s+")).lastOrNull()
            ?.trim('"', '\'', ',', '.', '…', ':', ';') ?: ""

    /** vc235 §STEPS-CHAT-LINE, ported with leg 1: the SHORT
     *  specific the in-chat line joins to its generic
     *  wording — the host a search touched, a file's name,
     *  a page's host, the command a terminal step runs, the
     *  path a file search reads. "" when the record names
     *  none (a running web search has touched no site yet —
     *  its host joins the line when its result lands). */
    fun specificStepName(e: JSONObject): String {
        if (e.optString("state", "done") == "fail") return ""
        val detail = NovaSteps.cleanStepText(e.optString("detail")).trim()
        val target = NovaSteps.cleanStepText(e.optString("target")).trim()
        return when (railFamilyOf(e)) {
            "SEARCH" ->
                if (searchIsWebShaped(e)) searchHostOf(e)
                else target.ifEmpty { detail }
            "FETCH" -> hostOf(railUrlOf(e))
            "READ", "LIST" -> railFileNameOf(e).ifEmpty {
                if (looksLikePath(detail)) detail else ""
            }
            "EDIT" -> railFileNameOf(e)
            "TERMINAL" -> detail.lineSequence()
                .firstOrNull { it.isNotBlank() }?.trim() ?: ""
            else -> ""
        }
    }

    /** vc235 §STEPS-CHAT-LINE, ported with leg 1: the
     *  step's SOURCE DETAIL — the search's query, the
     *  read's full path and line range, the fetched page's
     *  whole address. "" when the specific on the line
     *  already carries the detail (a terminal step's
     *  command stands on the line itself; an edit's full
     *  path stands under its title in the shipped form,
     *  on [RailLine.path]). On this branch the source
     *  detail is rendered ONLY inside the line's folded
     *  dropdown ([stepDetailLines]) — it is never printed
     *  under the line (owner, 2026-12-05: one dropdown,
     *  not double).
     *  (vc238 §DEEP-PARTS, build 146: TERMINAL and EDIT
     *  gain their legs below — the command and the path
     *  stand in the dropdown as the source detail, not
     *  only down the breakdown; the dedupe in
     *  [stepDetailLines] keeps either from doubling a
     *  line or path already standing.) */
    fun stepSourceDetail(e: JSONObject): String {
        if (e.optString("state", "done") == "fail") return ""
        val detail = NovaSteps.cleanStepText(e.optString("detail")).trim()
        return when (railFamilyOf(e)) {
            "SEARCH" -> if (searchIsWebShaped(e)) detail else ""
            "FETCH" -> railUrlOf(e)
            "READ" -> {
                val full = codexStepPathOf(e).ifEmpty {
                    if (looksLikePath(detail)) detail else ""
                }
                val base = if (full.isNotEmpty() && full != specificStepName(e)) full else ""
                val range = railRangeOf(e)
                when {
                    base.isNotEmpty() && range.isNotEmpty() -> "$base, $range"
                    base.isNotEmpty() -> base
                    else -> range
                }
            }
            "LIST" -> {
                val path = NovaSteps.cleanStepText(e.optString("target")).trim()
                    .ifEmpty { detail }
                if (path.isNotEmpty() && path != railFileNameOf(e)) path else ""
            }
            // vc238 §DEEP-PARTS (build 146 — owner, 2026-12-07):
            // the two families that carried no source detail
            // at all. A terminal step's source detail is its
            // full command — the detail's first line, whole
            // (the dropdown wraps; it is not the one-line
            // surface, so nothing here is cut to the line's
            // four words). An edit step's is its full path,
            // formed as READ forms its own — from the
            // record's target / read documents, else a
            // path-shaped detail; it stands in the dropdown
            // whenever it is not already the path standing
            // under the row's title (stepDetailLines dedupes
            // the two, so it never doubles).
            "TERMINAL" -> detail.lineSequence()
                .firstOrNull { it.isNotBlank() }?.trim() ?: ""
            "EDIT" -> {
                val full = codexStepPathOf(e).ifEmpty {
                    if (looksLikePath(detail)) detail else ""
                }
                if (full.isNotEmpty() && full != specificStepName(e)) full else ""
            }
            else -> ""
        }
    }

    /** vc235 §STEPS-CHAT-LINE, ported with leg 1: the
     *  in-chat line's whole text — BOTH wordings, the
     *  generic and the specific joined ("Searching the
     *  web · github.com"); the generic alone when the
     *  record names no specific or already names it. */
    fun chatLineText(line: RailLine): String =
        if (line.specific.isEmpty() || line.text.contains(line.specific)) line.text
        else "${line.text} · ${line.specific}"

    /** The folded dropdown's content for one step line —
     *  the ONLY place the step's detail stands in the
     *  chat (owner, 2026-12-05, the sealed bottom form:
     *  the second line is ONE dropdown row carrying no
     *  preview copy; the full detail lives only inside
     *  it). The lines, in standing order: the source
     *  detail, the step's findings ([RailLine.substance]),
     *  then its breakdown (what it read / found /
     *  changed). Each stands ONCE — a line equal to the
     *  text the row itself shows ([shownText] — the
     *  joined chat text by default; the LIVE row passes
     *  its four-word line, vc233 §STEPS-STEADY, so the
     *  full wording the live line no longer carries —
     *  the research section's progress sentence above
     *  all — stands here instead of doubling the row),
     *  to the edit path under the title, or to a line
     *  already standing is not repeated. Empty when the
     *  step carries no detail at all — its row then
     *  wears no dropdown. */
    fun stepDetailLines(
        line: RailLine,
        shownText: String = chatLineText(line)
    ): List<String> {
        val out = ArrayList<String>()
        fun add(s: String) {
            val v = s.trim()
            if (v.isNotEmpty() && v != shownText &&
                v != line.path &&
                !out.contains(v)
            ) out.add(v)
        }
        add(line.sourceDetail)
        add(line.substance)
        for (b in line.breakdown) add(b)
        return out
    }

    /** The ONE step line standing in the chat while a job
     *  runs (owner, 2026-12-05: one by one, no stacking):
     *  the LAST step line the pace has revealed at
     *  [nowMs] — the current step. Every earlier step
     *  waits out of the live rail; each stands once in
     *  the settled record when the job finishes. Null
     *  when no step has revealed yet. Prose lines are
     *  not steps and never stand here. */
    fun liveStepLine(episodes: JSONArray, nowMs: Long): RailLine? {
        val records = railLineRecords(episodes)
        val reveals = railRevealTimes(episodes)
        var found: RailLine? = null
        for ((idx, rec) in records.withIndex()) {
            if (reveals[idx] <= nowMs && rec.line.kind == "step") found = rec.line
        }
        return found
    }

    /** vc230 §ONE-LINE-SETTLE-CLEAR (owner's settled words,
     *  2026-12-05 — build 138, device proof against 137: the
     *  sealed live form held only for the first step; as the
     *  job ran, every finished step stayed standing in the
     *  thread — 8 search rows at once): the ONE toggle key
     *  that opens a settled job's step RECORD behind its
     *  files-changed pill. It is not a line id — it folds no
     *  line's expansion; [railExpansionStamp] folds it apart
     *  so a pill tap moves the settled row's version and the
     *  record opens or closes on the tap. */
    const val RAIL_RECORD_KEY = "rail:record"

    /** Whether a settled rail's record stands open (its
     *  pill tapped) — a pure read of the toggle set the
     *  rail's own tap road writes. */
    fun railRecordOpen(expandedKeys: Set<String>): Boolean =
        expandedKeys.contains(RAIL_RECORD_KEY)

    /** vc230 §ONE-LINE-SETTLE-CLEAR: the step lines that
     *  STAND on a surface, as opposed to the record's whole
     *  formation ([railLines] — every step, exactly once,
     *  which is the RECORD and never changes):
     *  - LIVE (a real clock, the job running): exactly ONE
     *    line — the current step ([liveStepLine]; the
     *    research progress section is that one line while
     *    research runs, by the §RESEARCH-PROGRESS fold).
     *    Finished steps do NOT stand live; they live in the
     *    record. (The seam this fixes: the settled formation
     *    was rendered wherever a record-carrying message
     *    stood — mid-job included — so settled episodes
     *    stood live alongside the current line, and at the
     *    finish the whole rail stayed standing.)
     *  - SETTLED (the end of time, the job done): NO step
     *    lines stand — every step line clears; her closing
     *    words and the files-changed pill are all that stand
     *    on the message. The record itself stands only when
     *    [recordOpen] (the pill's tap), and then it is the
     *    whole formation, every step exactly once. */
    fun railStandingStepLines(
        episodes: JSONArray, nowMs: Long, recordOpen: Boolean
    ): List<RailLine> =
        if (nowMs == Long.MAX_VALUE) {
            if (recordOpen) railLines(episodes).filter { it.kind == "step" }
            else emptyList()
        } else {
            listOfNotNull(liveStepLine(episodes, nowMs))
        }

    /** A step's whole seconds on the wall (settle stamp less
     *  start stamp) — null while it runs or unstamped. */
    fun railSecondsOf(e: JSONObject): Long? {
        val settled = e.optLong("settledTs", 0L)
        val ts = e.optLong("ts", 0L)
        return if (settled > ts && ts > 0L) (settled - ts) / 1000L else null
    }

    /** The gerund heads whose settled lines carry their
     *  seconds, in his picture's form ("Inspecting app.js
     *  settings - 2s", "Analyzing script implementation -
     *  5s", "Fixing bugs in model server - 1s", "Planning
     *  file inspection - 2s"). Formed lines (Read / Edited /
     *  Search for / Fetched) never take the suffix — the
     *  picture doesn't put it there either. */
    private val RAIL_TIMED_HEADS = setOf(
        "Inspecting", "Analyzing", "Planning", "Fixing",
        "Verifying", "Evaluating", "Checking"
    )

    /** The step's own words as a line: its doing phrase
     *  through the under-logo chain (the two surfaces can
     *  never name two deeds for one step), else its guarded
     *  title. */
    private fun railFallbackText(e: JSONObject): String {
        val phrase = NovaUnderLogo.lineFor(
            e.optString("doing"), e.optString("title"),
            e.optString("type"), e.optString("icon")
        )
        return phrase.ifEmpty { stepDisplayTitle(e.optString("title")) }
    }

    /** The verb a failed step's own line names, by family —
     *  his picture's form: '"Read" failed'. */
    private fun railFailVerb(e: JSONObject): String = when (railFamilyOf(e)) {
        "TERMINAL" -> "Run"
        "READ" -> "Read"
        "LIST" -> "List"
        "SEARCH" -> "Search"
        "FETCH" -> "Fetch"
        "EDIT" -> "Edit"
        "WAIT" -> "Wait"
        else -> stepDisplayTitle(e.optString("title"))
            .split(" ").firstOrNull()?.trimEnd(',', '…')?.ifEmpty { "Step" } ?: "Step"
    }

    /** ONE step's rail line text (no batching — see
     *  [railLines]). A failed step's line is its failure,
     *  whatever its family; a running step's line is its
     *  doing phrase; a settled step's line is formed from
     *  its record's real object, falling back to its own
     *  words when the record names no object. */
    fun railStepText(e: JSONObject): String {
        val state = e.optString("state", "done")
        if (state == "fail") return "\"${railFailVerb(e)}\" failed"
        if (state == "running") return railFallbackText(e)
        return when (railFamilyOf(e)) {
            "EDIT" -> {
                val name = railFileNameOf(e)
                if ((e.has("adds") || e.has("dels")) && name.isNotEmpty()) {
                    "Edited $name +${e.optInt("adds", 0)} −${e.optInt("dels", 0)}"
                } else railStepFallbackWithSeconds(e)
            }
            "READ" -> {
                val name = railFileNameOf(e)
                if (name.isNotEmpty()) {
                    val range = railRangeOf(e)
                    if (range.isNotEmpty()) "Read $name, $range" else "Read $name"
                } else railStepFallbackWithSeconds(e)
            }
            "LIST" -> {
                val name = railFileNameOf(e)
                if (name.isNotEmpty()) "Listed $name" else railStepFallbackWithSeconds(e)
            }
            "SEARCH" -> {
                val pattern = NovaSteps.cleanStepText(e.optString("detail"))
                if (pattern.isNotEmpty()) "Search for $pattern" else railStepFallbackWithSeconds(e)
            }
            "FETCH" -> {
                val url = railUrlOf(e)
                if (url.isNotEmpty()) "Fetched $url" else railStepFallbackWithSeconds(e)
            }
            "WAIT" -> {
                val secs = railSecondsOf(e)
                if (secs != null && secs >= 1L) "Waited ${secs}s" else railStepFallbackWithSeconds(e)
            }
            "TERMINAL" -> {
                val cmd = NovaSteps.cleanStepText(e.optString("detail"))
                    .lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
                if (cmd.isNotEmpty()) "Ran $cmd" else railStepFallbackWithSeconds(e)
            }
            else -> railStepFallbackWithSeconds(e)
        }
    }

    /** The fallback line with its seconds appended when the
     *  line is one of the picture's timed heads and the step
     *  stood a whole second or more — in the picture's own
     *  form, " - Ns" (vc215: the dash of his photos; the 122
     *  form appended the seconds bare). */
    private fun railStepFallbackWithSeconds(e: JSONObject): String {
        val base = railFallbackText(e)
        val head = base.split(" ").firstOrNull() ?: ""
        val secs = railSecondsOf(e)
        return if (head in RAIL_TIMED_HEADS && secs != null && secs >= 1L) "$base - ${secs}s" else base
    }

    /** ONE step's breakdown — what it read / found / changed,
     *  from its own record, AS PLAIN TEXT LINES (his 14:32 EST
     *  word: no box around a breakdown): her tell, its detail,
     *  its target's full path (the line shows the name; the
     *  breakdown carries the path), the sites it touched, the
     *  documents it read, its terminal output's lines, and
     *  its diff's lines in their shipped "+ / −" dress.
     *  vc215 §STEPS-VSCODE (per-tool dropdowns, his word
     *  2026-12-01 19:07 EST: each tool drops down ITS detail):
     *  the payload opens with its family's head line naming
     *  what the dropdown holds — a Read: "Read from:" over
     *  the paths (+ the range, which rides the detail); a
     *  Search: "Searched the web:" when the record carries
     *  sites, "Searched her files:" when it does not, over
     *  the phrases and the places; an Edit: "Changed:" over
     *  the file's own counts line, its path and its struck /
     *  changed lines; a Fetch: "Fetched from:". The 122
     *  payload lines all stand below the head, unchanged. */
    fun railStepBreakdown(e: JSONObject): List<String> {
        val out = ArrayList<String>()
        val family = railFamilyOf(e)
        val sitesArr = e.optJSONArray("sites")
        when (family) {
            "TERMINAL" -> out.add("Ran:")
            "READ" -> out.add("Read from:")
            "LIST" -> out.add("Listed:")
            "SEARCH" -> out.add(
                if (sitesArr != null && sitesArr.length() > 0) "Searched the web:" else "Searched her files:"
            )
            "FETCH" -> out.add("Fetched from:")
            "EDIT" -> {
                out.add("Changed:")
                val name = railFileNameOf(e)
                if (name.isNotEmpty() && (e.has("adds") || e.has("dels"))) {
                    out.add("$name +${e.optInt("adds", 0)} −${e.optInt("dels", 0)}")
                }
            }
        }
        val tell = stepTell(e)
        if (tell.isNotEmpty()) out.add(tell)
        val detail = NovaSteps.cleanStepText(e.optString("detail"))
        if (detail.isNotEmpty() && detail != tell) out.add(detail)
        val target = NovaSteps.cleanStepText(e.optString("target"))
        if (target.isNotEmpty() && target != detail) out.add(target)
        val sites = e.optJSONArray("sites")
        if (sites != null) for (i in 0 until sites.length()) {
            val s = sites.optString(i)
            if (s.isNotEmpty() && s !in out) out.add(s)
        }
        val docs = e.optJSONArray("docs")
        if (docs != null) for (i in 0 until docs.length()) {
            val d = docs.optString(i)
            if (d.isNotEmpty() && d !in out) out.add(d)
        }
        val term = e.optJSONArray("termLines")
        if (term != null) for (i in 0 until term.length()) {
            val s = term.optString(i)
            if (s.isNotEmpty()) out.add(s)
        }
        val diff = e.optJSONArray("diff")
        if (diff != null) for (i in 0 until diff.length()) {
            val s = diff.optString(i)
            if (s.isNotEmpty()) out.add(s)
        }
        // vc218 §SHOW-USAGE: the machinery that did the deed,
        // from the step's own record (Step.via — stamped by the
        // tool runner / the engine wiring from their records).
        // No record, no line: the name is never inferred here.
        val via = NovaSteps.cleanStepText(e.optString("via"))
        if (via.isNotEmpty() && via !in out) out.add(via)
        return out
    }

    /** The thought's breakdown — HER PROSPECTIVE PLAN (owner
     *  addition, 2026-12-01 14:26 EST: "The thought should
     *  tell u what its about to do.. show everything"): the
     *  thinking record's sentences, ALL of them, in the order
     *  she thought them — the plan she stated leads, because
     *  the record's order is her thought order (her pre-tool
     *  narration is what the loop diverts into the episode
     *  first) — each held to the one-line form through
     *  [thinkingBulletLine]. NOT the ≤3-bullet summary spread
     *  ([thinkingBulletItems]): that summary stands for the
     *  settled message's thinking display, a different
     *  surface; the rail's thought holds nothing back. */
    fun thoughtPlanLines(episodes: JSONArray): List<String> {
        val out = ArrayList<String>()
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "thinking") continue
            val one = JSONArray().put(e)
            for (s in thinkingSentences(one)) out.add(thinkingBulletLine(s))
        }
        return out
    }

    /** The totals' breakdown: one line per changed file —
     *  its name and its summed counts — under the same
     *  cleaned-target dedupe as [filesSummaryFor] (repeated
     *  edits to one file are ONE file, counts summed; an
     *  empty-target episode keeps its own line, named by its
     *  step's title). */
    fun perFileLines(episodes: JSONArray): List<String> {
        val order = ArrayList<String>()
        val names = HashMap<String, String>()
        val counts = HashMap<String, IntArray>()
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "step") continue
            if (!e.has("adds") && !e.has("dels")) continue
            val cleaned = NovaSteps.cleanStepText(e.optString("target"))
            val key = if (cleaned.isEmpty()) "__empty_$i" else cleaned
            if (!counts.containsKey(key)) {
                order.add(key)
                names[key] = if (cleaned.isNotEmpty()) fileNameOf(cleaned)
                    else stepDisplayTitle(e.optString("title"))
                counts[key] = intArrayOf(0, 0)
            }
            val c = counts.getValue(key)
            c[0] += e.optInt("adds", 0)
            c[1] += e.optInt("dels", 0)
        }
        return order.map { key ->
            val c = counts.getValue(key)
            "${names[key]} +${c[0]} −${c[1]}"
        }
    }

    /** The batch line's text from its members' honest counts,
     *  in his picture's grammar: "Read 5 files, searched for
     *  4 phrases, listed 1 directory" — and ", 1 tool call
     *  failed" when the run held failures (the failed steps
     *  ALSO stand as their own lines below the batch — see
     *  [railLineRecords]). Only settled successes count
     *  toward the read / search / list tallies. */
    private fun railBatchText(members: List<JSONObject>): String {
        var reads = 0
        var searches = 0
        var lists = 0
        var fails = 0
        for (e in members) {
            if (e.optString("state") == "fail") {
                fails++
                continue
            }
            when (railFamilyOf(e)) {
                "READ" -> reads++
                "SEARCH" -> searches++
                "LIST" -> lists++
            }
        }
        val parts = ArrayList<String>()
        if (reads > 0) parts.add("Read $reads ${if (reads == 1) "file" else "files"}")
        if (searches > 0) parts.add("searched for $searches ${if (searches == 1) "phrase" else "phrases"}")
        if (lists > 0) parts.add("listed $lists ${if (lists == 1) "directory" else "directories"}")
        var text = parts.joinToString(", ")
        if (fails > 0) {
            text += ", $fails tool ${if (fails == 1) "call" else "calls"} failed"
        }
        return text
    }

    /** The batch's breakdown: the names behind its counts —
     *  every member's own formed line, in order (a failed
     *  member names its failure here too; its own line below
     *  the batch is the same fact standing in the open). */
    private fun railBatchBreakdown(members: List<JSONObject>): List<String> =
        members.flatMap { m ->
            val head = railStepText(m)
            val found = railStepSubstance(m)
            if (found.isNotEmpty()) listOf(head, found) else listOf(head)
        }

    /** The only thinking text allowed into the chat rail:
     *  the opening narration preview, capped at three short
     *  sentence lines. The full episode remains internal. */
    private fun railNarrationRecord(e: JSONObject): RailRecord? {
        val preview = thinkingSentences(JSONArray().put(e))
            .take(3)
            .map { thinkingBulletLine(it) }
            .joinToString("\n")
        if (preview.isBlank()) return null
        return RailRecord(
            RailLine(e.optString("id"), "prose", preview, emptyList(),
                if (e.optBoolean("open", false)) "running" else "done"),
            e.optLong("ts", 0L), listOf(e)
        )
    }

    /** ONE step's formed line with its vc215 render fields
     *  (family / file / counts) filled from its own record.
     *  vc223 §CODEX-STEPS: the line's TEXT is the Codex
     *  title — her doing phrase ([codexStepTitle]) — except
     *  a failure, whose line keeps the shipped failure form
     *  ("\"Run\" failed": the failure named on its own
     *  line); the edit path, the sheet title and the sheet
     *  footer ride along from the same record. */
    private fun railStepLine(e: JSONObject, id: String = e.optString("id")): RailLine {
        val state = e.optString("state", "done")
        val family = railFamilyOf(e)
        val title = codexStepTitle(e)
        return RailLine(
            id, "step",
            if (state == "fail") railStepText(e) else title,
            railStepBreakdown(e), state,
            family = family,
            fileName = railFileNameOf(e),
            adds = if (e.has("adds")) e.optInt("adds", 0) else -1,
            dels = if (e.has("dels")) e.optInt("dels", 0) else -1,
            substance = railStepSubstance(e),
            pics = railStepPics(e),
            path = if (family == "EDIT") codexStepPathOf(e) else "",
            sheetTitle = title,
            footer = codexFooterOf(e),
            iconKind = codexKindFor(e),
            // vc235 legs 1+3, ported onto this branch: the
            // deep wording (the up-top line's text), the
            // short specific and the source detail (the
            // in-chat line's second wording and its folded
            // dropdown's head) — all formed from this same
            // record, at this same seam, so no surface ever
            // invents its own.
            deepText = deepStepText(e),
            specific = specificStepName(e),
            sourceDetail = stepSourceDetail(e),
            // vc233 §STEPS-STEADY: the live surfaces' text,
            // formed from this same record at this same
            // seam — the four-word line both live homes
            // read, so they can never name two deeds.
            lineText = stepLineText(e)
        )
    }

    /** The whole formation: every line of the rail for one
     *  record, in record order, with its members and event
     *  instant. Brain/model steps never form lines (the
     *  shipped [stepRendersInThread] gate).
     *  vc223 §CODEX-STEPS formation (the owner's settled
     *  Codex form, replacing the vc215 §STEPS-VSCODE
     *  formation whole): EVERY step forms its own line —
     *  no batch line, no edits-summary line, no totals
     *  line (the tally is the rail foot's floating pill);
     *  only the first three short narration lines from a
     *  thinking episode may appear; the rest stays internal.
     *  The vc215 formation this replaces — batch
     *  runs of settled read/search/list steps, the edits
     *  summary under the head, the closing totals line —
     *  is retired with the VS Code form it belonged to.
     *  §RESEARCH-PROGRESS exception (owner's order,
     *  2026-12-05): the turn's WEB RESEARCH steps are the
     *  one fold — two or more of them form the single
     *  progress section ([researchGroupLine]) instead of a
     *  line each; every other step still forms its own
     *  line, and every research member stands in the
     *  section's breakdown. */
    /** §RESEARCH-PROGRESS (owner's order, 2026-12-05: "Make
     *  Nova's work steps read like concise progress updates,
     *  not a raw list of tool calls… Don't create a visible
     *  row for every search or repeat"): true when a step
     *  record is one of the turn's WEB RESEARCH deeds — a web
     *  search (the SEARCH family, web-shaped by its own
     *  record) or a page read (the FETCH family) — plus the
     *  two guards' skip notices, whose deeds are web research
     *  refused before it ran. A file search or a contacts
     *  search is NOT web research and keeps its own line. */
    private fun isWebResearchStep(e: JSONObject): Boolean {
        val title = NovaSteps.cleanStepText(e.optString("title"))
        if (title == "Repeated search skipped" ||
            title == "Repeated page read skipped"
        ) return true
        return when (railFamilyOf(e)) {
            "FETCH" -> true
            "SEARCH" -> searchIsWebShaped(e)
            else -> false
        }
    }

    /** §RESEARCH-PROGRESS: ONE research member's progress
     *  sentence, formed from its own record alone — what she
     *  is checking, what she found, the limitation she hit —
     *  read against the running [seenHosts] trail (the hosts
     *  earlier members of this same section actually
     *  returned), which the sentence then joins. Nothing is
     *  claimed the record does not carry: a host is named
     *  only when the member's own sites / address stand in
     *  its record, a finding only when its result stands. */
    private fun researchEventText(e: JSONObject, seenHosts: MutableSet<String>): String {
        val title = NovaSteps.cleanStepText(e.optString("title"))
        if (title == "Repeated search skipped")
            return "That exact search already ran — using its results"
        if (title == "Repeated page read skipped")
            return "That page was already read — using it"
        val state = e.optString("state", "done")
        val detail = NovaSteps.cleanStepText(e.optString("detail")).trim()
        return when (railFamilyOf(e)) {
            "SEARCH" -> when {
                state == "running" ->
                    if (detail.isNotEmpty()) "Searching for '${clipProgress(detail)}'"
                    else "Searching the web"
                state == "fail" ->
                    if (detail.contains("found no results")) "That search found no results"
                    else "\"Search\" failed"
                else -> {
                    val hosts = ArrayList<String>()
                    val sites = e.optJSONArray("sites")
                    if (sites != null) for (k in 0 until sites.length()) {
                        val h = hostOf(sites.optString(k))
                        if (h.isNotEmpty() && h !in hosts) hosts.add(h)
                    }
                    val fresh = hosts.filter { it !in seenHosts }
                    val firstResearch = seenHosts.isEmpty()
                    seenHosts.addAll(hosts)
                    when {
                        hosts.isEmpty() -> "Search finished"
                        fresh.isEmpty() ->
                            if (hosts.size == 1) "Search returned the same source again — ${hosts[0]}"
                            else "Search returned the same sources again"
                        firstResearch -> "Found ${fresh[0]}"
                        else -> "Found a new source — ${fresh[0]}"
                    }
                }
            }
            "FETCH" -> {
                val host = hostOf(railUrlOf(e)).ifEmpty { hostOf(detail) }
                when {
                    state == "running" ->
                        if (host.isNotEmpty()) "Checking $host" else "Checking that page"
                    state == "fail" -> when {
                        detail.contains("JavaScript") ->
                            if (host.isNotEmpty()) "Page needs JavaScript — $host"
                            else "Page needs JavaScript"
                        detail.contains("could not be reached") && host.isNotEmpty() ->
                            "Couldn't reach $host"
                        host.isNotEmpty() -> "Couldn't read $host"
                        else -> "\"Fetch\" failed"
                    }
                    else -> {
                        if (host.isNotEmpty()) seenHosts.add(host)
                        if (host.isNotEmpty()) "Read $host" else "Read that page"
                    }
                }
            }
            else -> railStepText(e)
        }
    }

    /** A progress sentence's clipped object (a long query
     *  never floods the one line — the full words stand in
     *  the section's breakdown). */
    private fun clipProgress(s: String, max: Int = 60): String =
        if (s.length <= max) s else s.substring(0, max).trimEnd() + "…"

    /** §RESEARCH-PROGRESS: the ONE visible line the turn's
     *  web research forms when it holds two or more deeds.
     *  Its text is the LATEST member's progress sentence
     *  ([researchEventText] walked over every member in
     *  order, so the same-source reads are the trail's, not
     *  a guess), and it UPDATES as later members land instead
     *  of a new row standing per search. Every member's own
     *  formed line, its findings and the addresses it
     *  touched stand in the breakdown, in order — the calls
     *  that actually ran stay visible in the section's
     *  detail, and the underlying records are untouched
     *  (this formation folds the VIEW; it erases nothing).
     *  Meaningful non-research deeds — a file read, an edit,
     *  a build, a blocker — are never members and keep their
     *  own lines. The line wears the first member's id
     *  (stable as the section grows) and the latest member's
     *  state, icon kind, deep wording and footer. */
    private fun researchGroupLine(members: List<JSONObject>): RailLine {
        val seen = LinkedHashSet<String>()
        var text = ""
        val breakdown = ArrayList<String>()
        for (m in members) {
            text = researchEventText(m, seen)
            val head = railStepText(m)
            if (head.isNotEmpty() && head !in breakdown) breakdown.add(head)
            val found = railStepSubstance(m)
            if (found.isNotEmpty() && found !in breakdown) breakdown.add(found)
            val sites = m.optJSONArray("sites")
            if (sites != null) for (k in 0 until sites.length()) {
                val s = sites.optString(k)
                if (s.isNotEmpty() && s !in breakdown) breakdown.add(s)
            }
        }
        // vc233 §STEPS-STEADY: the section's full progress
        // sentence stands in its breakdown — the live line
        // now carries only the four-word form (below), so
        // the sentence's home is the section's detail, as
        // the owner's order names it ("its full progress
        // text moves inside its breakdown").
        if (text.isNotEmpty() && text !in breakdown) breakdown.add(text)
        val first = members.first()
        val last = members.last()
        val state = when {
            members.any { it.optString("state") == "running" } -> "running"
            else -> last.optString("state", "done")
        }
        return RailLine(
            first.optString("id"), "step", text, breakdown, state,
            family = railFamilyOf(last),
            substance = railStepSubstance(last),
            pics = railStepPics(last),
            sheetTitle = "Web research",
            footer = codexFooterOf(last),
            iconKind = codexKindFor(last),
            deepText = deepStepText(last),
            // vc233 §STEPS-STEADY: the section is ONE of
            // the steps for the four-word rule — its live
            // line is the latest member's steady form,
            // formed from that member's own record like
            // every other step's.
            lineText = stepLineText(last)
        )
    }

    private fun railLineRecords(episodes: JSONArray): List<RailRecord> {
        val out = ArrayList<RailRecord>()
        // §RESEARCH-PROGRESS: the turn's web-research members,
        // gathered before the walk — two or more fold into the
        // ONE progress section ([researchGroupLine]) standing
        // at the LAST member's place; a lone research deed
        // keeps its ordinary line, unchanged.
        val researchIdx = ArrayList<Int>()
        for (j in 0 until episodes.length()) {
            val e = episodes.optJSONObject(j) ?: continue
            if (e.optString("kind") == "step" &&
                stepRendersInThread(e.optString("type")) &&
                isWebResearchStep(e)
            ) researchIdx.add(j)
        }
        val researchMembers: List<JSONObject> =
            researchIdx.map { episodes.optJSONObject(it) }
        val groupAt = if (researchIdx.size >= 2) researchIdx.last() else -1
        var i = 0
        while (i < episodes.length()) {
            val e = episodes.optJSONObject(i)
            if (e == null) {
                i++
                continue
            }
            when (e.optString("kind")) {
                "thinking" -> {
                    railNarrationRecord(e)?.let { out.add(it) }
                    i++
                }
                "step" -> {
                    if (!stepRendersInThread(e.optString("type"))) {
                        i++
                        continue
                    }
                    if (groupAt >= 0 && i in researchIdx) {
                        // §RESEARCH-PROGRESS: a research member
                        // never stands as its own row — the one
                        // section stands at the last member's
                        // place, carrying every member in its
                        // breakdown.
                        if (i == groupAt) {
                            val lastM = researchMembers.last()
                            out.add(
                                RailRecord(
                                    researchGroupLine(researchMembers),
                                    lastM.optLong(
                                        "settledTs",
                                        lastM.optLong("ts", 0L)
                                    ),
                                    researchMembers
                                )
                            )
                        }
                        i++
                        continue
                    }
                    // vc223 §CODEX-STEPS: EVERY step forms
                    // its OWN line \u2014 no batching, no folding
                    // into counts (the owner’s standing rule,
                    // carried into the Codex form whole: every
                    // step shown, failures and small steps
                    // included; a failed step stands as its
                    // own line by this same formation, its
                    // failure named in its text and its icon
                    // tinted at render). The run’s file
                    // tally rides the floating pill at the
                    // rail’s foot (railView), never a line.
                    out.add(
                        RailRecord(
                            railStepLine(e),
                            e.optLong("settledTs", e.optLong("ts", 0L)), listOf(e)
                        )
                    )
                    i++
                }
                else -> i++
            }
        }
        // vc223 §CODEX-STEPS: no edits-summary line and no
        // totals line close the rail — the run's file tally
        // is the floating pill at the rail's foot (railView,
        // from this same [filesSummaryFor] accounting), and
        // every step already stands as its own line above.
        return out
    }

    /** Every formed line of the rail for [episodes], in
     *  order — the formation whole, before pacing. */
    fun railLines(episodes: JSONArray): List<RailLine> =
        railLineRecords(episodes).map { it.line }

    /** Each line's reveal instant under the pace: a line
     *  reveals at its own event instant, but never sooner
     *  than [paceMs] after the line before it revealed — a
     *  burst of fast steps still lands one by one. Aligned
     *  with [railLines]. [paceMs] defaults to the in-chat
     *  rail's pace ([RAIL_CHAT_PACE_MS], vc218 §STEP-PACE);
     *  a slower-paced read passes [RAIL_PACE_MS] explicitly. */
    fun railRevealTimes(episodes: JSONArray, paceMs: Long = RAIL_CHAT_PACE_MS): List<Long> {
        val records = railLineRecords(episodes)
        val out = ArrayList<Long>(records.size)
        var prev = Long.MIN_VALUE / 2
        for (r in records) {
            val reveal = maxOf(r.eventMs, prev + paceMs)
            out.add(reveal)
            prev = reveal
        }
        return out
    }

    /** The lines standing at [nowMs] — the paced rail. */
    fun railVisibleLines(episodes: JSONArray, nowMs: Long, paceMs: Long = RAIL_CHAT_PACE_MS): List<RailLine> {
        val records = railLineRecords(episodes)
        val reveals = railRevealTimes(episodes, paceMs)
        return records.filterIndexed { idx, _ -> reveals[idx] <= nowMs }.map { it.line }
    }

    /** The next instant a line lands (0 when every line
     *  stands) — the render scheduler's read. */
    fun railNextRevealMs(episodes: JSONArray, nowMs: Long, paceMs: Long = RAIL_CHAT_PACE_MS): Long {
        for (t in railRevealTimes(episodes, paceMs)) if (t > nowMs) return t
        return 0L
    }

    /** vc218 §FOLD-FIX: the rail's expansion stamp — a pure
     *  fold of every FORMED line's membership in [expandedKeys],
     *  in formation order. The chat list's version seams
     *  (NovaMainActivity's messageVersion + the live rail's
     *  stepsVersion) fold this stamp in, so a tap that flips a
     *  line's membership MOVES the row's version and the
     *  reconcile rebinds the row — before this stamp, expansion
     *  lived in no version at all, the reconcile left the row
     *  untouched, and a settled step's breakdown would not fold
     *  (RP-218-F1). Only formed lines count: an id left in the
     *  set by an earlier formation (an orphan) never moves the
     *  stamp, and the stamp is a pure function of (record, set)
     *  — the same pair stamps the same across every re-render. */
    fun railExpansionStamp(episodes: JSONArray, expandedKeys: Set<String>): Long {
        var v = 0x5EEDL
        for (line in railLines(episodes)) {
            v = v * 31 + line.id.hashCode()
            v = v * 31 + if (expandedKeys.contains(line.id)) 1L else 0L
        }
        // vc230 §ONE-LINE-SETTLE-CLEAR: the settled record's
        // open state (the pill's tap, [RAIL_RECORD_KEY]) folds
        // in apart — it is no line's id, so without this fold a
        // pill tap would move no version and the settled row
        // would never rebind to open or close the record.
        v = v * 31 + if (expandedKeys.contains(RAIL_RECORD_KEY)) 1L else 0L
        return v
    }

    // ---------- vc215 §ICON: the braille spinner ----------

    // vc223 §CODEX-STEPS: the retired VS Code rail's
    // segment/foot seams stood below the spinner block —
    // railChipSegs, railCountSegs, railStyledSegments,
    // railFootText, railFootShows and the RailSeg type —
    // DELETED with the form they served (the Codex rail
    // forms its lines directly; its pins are re-formed in
    // StepsCodexFixture). The spinner seams stand:
    // BrailleSpinnerView (the working line's and the
    // up-top doing-line's mark, outside the rail) derives
    // its frame and colour from them.

    /** The ONE working icon's frames (owner pick, settled
     *  2026-12-01): the braille spinner, in order. */
    private val SPINNER_FRAMES =
        listOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

    /** One frame every 90ms — the preview of record's pace. */
    const val SPINNER_FRAME_MS = 90L

    /** The spinner's frames, in turning order. */
    fun railSpinnerFrames(): List<String> = SPINNER_FRAMES

    /** The spinner's colours: her logo's colour cycle, the
     *  preview of record's palette (NovaTheme's set). */
    fun railSpinnerPalette(): List<String> = NovaTheme.LOGO_CYCLE_HEX

    /** The frame standing at [uptimeMs] — a pure function of
     *  the clock, so a view rebuilt by a thread render resumes
     *  mid-turn exactly where the old one stood (the shipped
     *  clock-drawn discipline of the views it replaces). */
    fun railSpinnerFrameAt(uptimeMs: Long): String {
        val n = SPINNER_FRAMES.size
        val idx = ((uptimeMs / SPINNER_FRAME_MS) % n).toInt()
        return SPINNER_FRAMES[if (idx < 0) idx + n else idx]
    }

    /** The spinner's colour at [uptimeMs]: the logo cycle
     *  advances one colour per frame. */
    fun railSpinnerColorAt(uptimeMs: Long): Int {
        val cycle = NovaTheme.LOGO_CYCLE
        val idx = ((uptimeMs / SPINNER_FRAME_MS) % cycle.size).toInt()
        return cycle[if (idx < 0) idx + cycle.size else idx]
    }

    /** vc216 §STEPS-INFORMATION: a step picture's bitmap —
     *  a remote URL reads the standing thread-image cache
     *  (keyed by URL; a miss warms off-thread and this pass
     *  renders without it); a local attachment record (a
     *  JSON record string) decodes from the attachments
     *  store, down-sampled to the thumb box. Null = the
     *  picture does not stand. */
    fun railPicBitmap(act: NovaMainActivity, pic: NovaSteps.Pic): android.graphics.Bitmap? {
        val img = pic.image
        if (img.startsWith("http")) {
            return act.cachedThreadImage("url:" + img)
        }
        if (img.startsWith("{")) {
            return try {
                val rec = JSONObject(img)
                val attachId = rec.optString("attachId", "").ifEmpty { rec.optString("id", "") }
                if (attachId.isEmpty()) return null
                val bytes = NovaAttach.readStoredBytes(attachId) ?: return null
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0) return null
                var sample = 1
                while (bounds.outWidth / sample > 240) sample *= 2
                android.graphics.BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                )
            } catch (e: Exception) {
                null
            }
        }
        if (img.startsWith("content://")) {
            return try {
                val uri = android.net.Uri.parse(img)
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                act.contentResolver.openInputStream(uri)?.use { st ->
                    android.graphics.BitmapFactory.decodeStream(st, null, bounds)
                }
                if (bounds.outWidth <= 0) return null
                var sample = 1
                while (bounds.outWidth / sample > 240) sample *= 2
                act.contentResolver.openInputStream(uri)?.use { st ->
                    android.graphics.BitmapFactory.decodeStream(
                        st, null,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                }
            } catch (e: Exception) {
                null
            }
        }
        return null
    }

    /**
     * One step's row in the chat rail — the sealed form
     * (owner, 2026-12-05), rebuilt on this branch's
     * current form: a flat line — HIS SPINNER ON THE
     * LEFT while the step runs (the braille spinner in
     * her logo's colours, beside the step and nothing
     * else; no spinner view at all once it finishes) —
     * then the step's own kind icon ([codexIconKind];
     * a failed step's icon tints danger, its title text
     * never turns red), then the title, with an EDIT
     * step's full path under its title in small dim
     * mono, as shipped. Under the line stands ONE
     * dropdown row — the word "Details" and its
     * chevron, carrying NO preview copy of the detail
     * (owner: one, not double). A tap on the line or on
     * the dropdown row calls [onToggle] with the line's
     * id; while the id stands in [expandedKeys], the
     * detail itself ([stepDetailLines]) stands inline
     * beneath the dropdown row, each of its lines once.
     * A step carrying no detail wears no dropdown row
     * and takes no tap.
     * vc233 §STEPS-STEADY (owner, 2026-12-06 — build
     * 141): the LIVE row ([live] — the one current step
     * while the job runs) wears the four-word line
     * ([RailLine.lineText] — the same string the up-top
     * bubble reads), and its dropdown is formed against
     * that shown text, so the full wording stands
     * inside it. The settled record's rows keep the
     * standing both-wordings title ([chatLineText]).
     * NO FADE stands on the live step: the row is
     * rebuilt whole at each reveal — a hard cut, the
     * current step standing steady until the next
     * replaces it in the same frame (the running icon's
     * old alpha pulse is removed with the fade form).
     */
    private fun stepRowView(
        act: NovaMainActivity,
        line: RailLine,
        expandedKeys: Set<String>,
        onToggle: (String) -> Unit,
        live: Boolean = false
    ): View {
        val t = act.theme
        val root = LinearLayout(act)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 5), NovaUi.dp(act, 2), NovaUi.dp(act, 5))
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.TOP
        if (line.state == "running") {
            // The spinner rides the LEFT of the running
            // step (owner's standing correction) — the
            // braille spinner in her logo's colours, only
            // while that step runs.
            val spinLp = LinearLayout.LayoutParams(NovaUi.dp(act, 13), NovaUi.dp(act, 13))
            spinLp.topMargin = NovaUi.dp(act, 2)
            spinLp.rightMargin = NovaUi.dp(act, 8)
            row.addView(BrailleSpinnerView(act), spinLp)
        }
        val iconRes = codexIconRes(codexIconKind(line))
        val glyph = iconRes?.let {
            NovaUi.lineIcon(
                act, it, 14,
                when {
                    line.state == "fail" -> t.danger
                    line.state == "running" -> t.text
                    else -> t.faint
                }
            )
        }
        if (glyph != null) {
            val gLp = LinearLayout.LayoutParams(NovaUi.dp(act, 14), NovaUi.dp(act, 14))
            gLp.topMargin = NovaUi.dp(act, 2)
            gLp.rightMargin = NovaUi.dp(act, 8)
            row.addView(glyph, gLp)
            // vc233 §STEPS-STEADY: no alpha pulse on the
            // running line's icon — the fade form's last
            // in-chat alpha drive is removed with it; the
            // live step stands steady (the spinner's own
            // turning is the only motion, as shipped).
        }
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        // vc233 §STEPS-STEADY: the LIVE row's title is
        // the four-word line (the same string up top);
        // a live record that formed none keeps the
        // standing title rather than stand blank. The
        // settled record's rows read [chatLineText] as
        // shipped.
        val shownText = if (live && line.lineText.isNotEmpty()) {
            line.lineText
        } else {
            chatLineText(line)
        }
        // BUILD 149 §STEP-NO-GREY (owner order 2026-12-07
        // 13:24 EST — "I don't want Grey at all", from his
        // phone on build 148: a step stood white while it
        // ran, then turned grey once it settled): the step
        // line holds the answer text's near-white ink in
        // EVERY state — running and settled alike. The
        // settled-dim that stood here (else -> t.muted) is
        // removed; nothing else about the line's form
        // moves (the running line still stands bold, the
        // kind icon keeps its settled colours, a failed
        // step's icon still tints danger).
        val titleTv = NovaUi.text(
            act, shownText, 14.5f,
            t.text,
            bold = line.state == "running"
        )
        // vc230 §ONE-LINE-TO-SHOW (owner's settled word,
        // 2026-12-05 — build 138): the showing step line is
        // a SINGLE line, never wrapped — a long specific
        // (a whole terminal command) is cut with an ellipsis
        // to fit the one line. The full text is not lost: it
        // stands whole in the line's folded dropdown detail
        // ([stepDetailLines]) and in the record breakdown.
        titleTv.setSingleLine(true)
        titleTv.maxLines = 1
        titleTv.ellipsize = TextUtils.TruncateAt.END
        texts.addView(titleTv)
        if (line.path.isNotEmpty()) {
            val pathTv = NovaUi.text(act, line.path, 11.5f, t.faint)
            pathTv.typeface = Typeface.MONOSPACE
            pathTv.setSingleLine(false)
            val pLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            pLp.topMargin = NovaUi.dp(act, 1)
            texts.addView(pathTv, pLp)
        }
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row)
        // vc233 §STEPS-STEADY: the dropdown is formed
        // against the text the row actually shows — on
        // the live row the four-word line, so the full
        // wording (the research section's progress
        // sentence above all) stands inside the dropdown
        // instead of being deduped against a title the
        // row no longer carries.
        val detail = if (live) stepDetailLines(line, shownText)
        else stepDetailLines(line)
        if (detail.isNotEmpty()) {
            val open = expandedKeys.contains(line.id)
            val dropRow = LinearLayout(act)
            dropRow.orientation = LinearLayout.HORIZONTAL
            dropRow.gravity = Gravity.CENTER_VERTICAL
            dropRow.setPadding(NovaUi.dp(act, 22), 0, 0, 0)
            // BUILD 149 §STEP-NO-GREY: the "Details" label
            // and its chevron hold the same near-white ink
            // as the step line — no grey on the step at any
            // point of its life (they stood t.faint in every
            // state before this leg).
            dropRow.addView(NovaUi.text(act, "Details", 12f, t.text))
            val chev = NovaUi.text(act, if (open) "▴" else "▾", 12f, t.text)
            val chevLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            chevLp.leftMargin = NovaUi.dp(act, 6)
            dropRow.addView(chev, chevLp)
            val dropLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            dropLp.topMargin = NovaUi.dp(act, 2)
            root.addView(dropRow, dropLp)
            if (open) {
                for (d in detail) {
                    val dv = NovaUi.text(act, d, 12.5f, t.muted)
                    dv.setSingleLine(false)
                    dv.setPadding(NovaUi.dp(act, 22), NovaUi.dp(act, 1), 0, 0)
                    root.addView(dv)
                }
            }
            root.setOnClickListener { onToggle(line.id) }
        }
        return root
    }

    /**
     * vc223 §CODEX-STEPS: the steps rail, in the owner's
     * settled Codex form — this renderer REPLACES the
     * vc215 §STEPS-VSCODE rail root-and-branch (its
     * per-tool dropdowns, in-step spinner, file chips,
     * coloured segments, inline breakdowns and the
     * "Evaluating" foot are deleted with it; only one
     * steps form exists). The form, from the clone of
     * record (artifact nova-steps-codex-clone):
     *  - her plan/thought stands as plain PROSE paragraphs
     *    in the flow (formation's prose lines, no icon, no
     *    box);
     *  - each step is ONE flat line: a small kind icon at
     *    the left ([codexIconKind] — one DISTINCT icon per
     *    step kind, vc232 §STEPS-FORM-RESTORE), then its
     *    title (her doing phrase; no status-word prefix);
     *    the RUNNING line wears her braille spinner beside
     *    it (vc232 §STEPS-FORM-RESTORE) and is lit, finished
     *    lines settle dimmer, a FAILED step's icon tints
     *    danger and its line names the failure (its title
     *    text never turns red);
     *  - an EDIT step's full path rides under its title in
     *    small dim mono;
     *  - NO arrows anywhere: a step's tap pulls its
     *    details up from the bottom of the screen as a
     *    sheet ([showCodexSheet]) — title, the full real
     *    detail (what it read / found / changed; command +
     *    output for command steps), and the status footer;
     *  - the run's file tally floats at the rail's foot as
     *    a PILL ("N files changed +X −Y", adds green,
     *    removals red — [filesSummaryFor] + [filesBarText]
     *    accounting, the same the retired totals line
     *    carried), updating as renders land during the run;
     *  - lines land one by one under the standing reveal
     *    pace ([railRevealTimes]); the chat's follow +
     *    jump-arrow machinery (the activity's) rides the
     *    list this rail stands in, unchanged.
     * vc235 port (owner, 2026-12-05 — the sealed steps
     * form, rebuilt on this branch's current form): the
     * LIVE rail (a real clock) shows ONE step line at a
     * time — the current step ([liveStepLine]), spinner
     * on its LEFT, both wordings on the line — with its
     * detail folded in ONE dropdown row under it
     * ([stepRowView]); the SETTLED rail (the end of time)
     * stands every step exactly ONCE as the job's saved
     * record, each with the same folded dropdown.
     * vc230 (owner's settled words, 2026-12-05 — build
     * 138) supersedes the settled half: at the finish
     * every step line CLEARS from the rail — her closing
     * words and the files-changed pill are all that stand
     * on her message — and the settled formation stands
     * only behind the pill's tap, as the record
     * ([railStandingStepLines] / [RAIL_RECORD_KEY]).
     * [expandedKeys] / [onToggle] govern the dropdowns:
     * a line whose id stands in the set shows its detail
     * inline beneath it; a tap on the line or its
     * dropdown row calls [onToggle] with its id.
     */
    fun railView(
        act: NovaMainActivity,
        episodes: JSONArray,
        expandedKeys: Set<String>,
        onToggle: (String) -> Unit,
        nowMs: Long
    ): View {
        val t = act.theme
        val records = railLineRecords(episodes)
        val reveals = railRevealTimes(episodes)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.layoutParams = LinearLayout.LayoutParams(
            episodesColumnWidthSpec(), LinearLayout.LayoutParams.WRAP_CONTENT
        )
        // vc230 §ONE-LINE-SETTLE-CLEAR (owner's settled
        // words, 2026-12-05 — build 138): what STANDS is
        // [railStandingStepLines], never the whole formation:
        // LIVE, exactly the one current step line (finished
        // steps wait in the record — no stacking, in this
        // chat rail and, by the same formation, wherever a
        // record-carrying message would have rendered its
        // settled rail mid-job); SETTLED, no step line at
        // all — every step line clears at the finish, and
        // the record stands only behind the files-changed
        // pill's tap ([RAIL_RECORD_KEY] in [expandedKeys]),
        // when the whole formation stands once, as the
        // job's record. Prose follows the same law: live it
        // never stands in the rail (the one line is the
        // step's); settled it stands only inside the opened
        // record.
        val settled = nowMs == Long.MAX_VALUE
        val recordOpen = settled && railRecordOpen(expandedKeys)
        val standingIds = railStandingStepLines(episodes, nowMs, recordOpen)
            .map { it.id }.toSet()
        for ((idx, rec) in records.withIndex()) {
            if (reveals[idx] > nowMs) continue
            val line = rec.line
            if (line.kind == "prose") {
                if (!recordOpen) continue
                // The short narration preview — plain text,
                // limited to three visible lines.
                val pv = NovaUi.text(act, line.text, 14.5f, t.text)
                pv.setSingleLine(false)
                pv.maxLines = 3
                pv.ellipsize = TextUtils.TruncateAt.END
                pv.setPadding(NovaUi.dp(act, 2), NovaUi.dp(act, 5), NovaUi.dp(act, 2), NovaUi.dp(act, 5))
                col.addView(pv)
                continue
            }
            if (line.kind != "step") continue
            if (line.id !in standingIds) {
                // Not the standing line: live, it is a
                // finished (or not-yet-current) step and
                // lives in the record; settled with the
                // record closed, every step lives there.
                continue
            }
            // vc233 §STEPS-STEADY: a row standing on a
            // live rail is the live row (the four-word
            // line); a row standing at the end of time is
            // the record's (the standing formation).
            col.addView(
                stepRowView(act, line, expandedKeys, onToggle, live = !settled)
            )
        }
        // The floating pill: the run's file tally, at the
        // rail's foot — the same accounting the retired
        // totals line carried, in the Codex pill's form.
        val summary = filesSummaryFor(episodes)
        if (summary.first > 0) {
            val pillRow = LinearLayout(act)
            pillRow.orientation = LinearLayout.HORIZONTAL
            pillRow.gravity = Gravity.CENTER
            val pill = LinearLayout(act)
            pill.orientation = LinearLayout.HORIZONTAL
            pill.gravity = Gravity.CENTER_VERTICAL
            pill.background = NovaUi.flatPanel(act, 999)
            pill.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 4), NovaUi.dp(act, 12), NovaUi.dp(act, 4))
            pill.addView(
                NovaUi.text(
                    act,
                    if (summary.first == 1) "1 file changed" else "${summary.first} files changed",
                    12.5f, t.text
                )
            )
            val addsTv = NovaUi.text(act, "+${summary.second}", 12.5f, NovaTheme.vsAddCount(), bold = true)
            val addsLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addsLp.leftMargin = NovaUi.dp(act, 10)
            pill.addView(addsTv, addsLp)
            val delsTv = NovaUi.text(act, "−${summary.third}", 12.5f, NovaTheme.vsDelCount(), bold = true)
            val delsLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            delsLp.leftMargin = NovaUi.dp(act, 6)
            pill.addView(delsTv, delsLp)
            pillRow.addView(pill)
            if (settled) {
                // vc230 §ONE-LINE-SETTLE-CLEAR: the settled
                // pill is the record's ONE door — its tap
                // toggles [RAIL_RECORD_KEY], opening the
                // job's step record (the whole formation,
                // each step with its folded dropdown) or
                // closing it back behind the pill. The live
                // pill takes no tap: while the job runs it is
                // the tally only, as shipped.
                pill.setOnClickListener { onToggle(RAIL_RECORD_KEY) }
            }
            val pillLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            pillLp.topMargin = NovaUi.dp(act, 6)
            col.addView(pillRow, pillLp)
            if (nowMs != Long.MAX_VALUE) {
                // The pill's landing pop on a live rail —
                // it grows in place as edits land and the
                // tally moves (a settled record's pill
                // simply stands).
                pill.scaleX = 0.92f
                pill.scaleY = 0.92f
                pill.alpha = 0.6f
                pill.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).start()
            }
        }
        return col
    }

    /**
     * vc223 §CODEX-STEPS: a step's details as a sheet
     * pulling up from the bottom of the screen — the
     * Codex form's one detail door (no arrows, no inline
     * expansion). Furniture: the standing bottom-dialog
     * road ([showBottomDialog] — bottom gravity, the
     * input-method rise animation), a grab handle at the
     * head, the step's plain title, its pictures when it
     * carries any, the full real detail lines (the
     * step's findings first, then its breakdown — what
     * it read / found / changed, command + output for
     * command steps), and the status footer at the foot.
     * The sheet settles on an outside tap or the system
     * back (the Dialog's own roads), as the clone's does.
     */
    fun showCodexSheet(act: NovaMainActivity, line: RailLine) {
        val t = act.theme
        val dlg = android.app.Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 18), NovaUi.dp(act, 10), NovaUi.dp(act, 18), NovaUi.dp(act, 20))
        col.background = NovaUi.panelGround(act)
        // The grab handle — a small centred bar at the
        // sheet's head, the pull-up affordance.
        val grabRow = LinearLayout(act)
        grabRow.orientation = LinearLayout.HORIZONTAL
        grabRow.gravity = Gravity.CENTER
        val grab = View(act)
        grab.background = NovaUi.flatPanel(act, 999)
        grabRow.addView(grab, LinearLayout.LayoutParams(NovaUi.dp(act, 36), NovaUi.dp(act, 4)))
        val grabLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        grabLp.bottomMargin = NovaUi.dp(act, 10)
        col.addView(grabRow, grabLp)
        col.addView(
            NovaUi.text(act, line.sheetTitle.ifEmpty { line.text }, 16f, t.text, bold = true)
        )
        if (line.pics.isNotEmpty()) {
            val strip = LinearLayout(act)
            strip.orientation = LinearLayout.HORIZONTAL
            for (pic in line.pics.take(4)) {
                val bmp = railPicBitmap(act, pic)
                if (bmp != null) {
                    val iv = ImageView(act)
                    iv.setImageBitmap(bmp)
                    iv.scaleType = ImageView.ScaleType.CENTER_CROP
                    val ivLp = LinearLayout.LayoutParams(NovaUi.dp(act, 56), NovaUi.dp(act, 56))
                    ivLp.rightMargin = NovaUi.dp(act, 6)
                    ivLp.topMargin = NovaUi.dp(act, 6)
                    strip.addView(iv, ivLp)
                } else if (pic.image.startsWith("http")) {
                    act.warmThreadImageUrl(pic.image)
                }
            }
            if (strip.childCount > 0) col.addView(strip)
        }
        val body = ArrayList<String>()
        if (line.substance.isNotEmpty()) body.add(line.substance)
        body.addAll(line.breakdown)
        for (b in body) {
            val bv = NovaUi.text(act, b, 13.5f, t.muted)
            bv.setSingleLine(false)
            bv.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 2))
            col.addView(bv)
        }
        val footer = line.footer.ifEmpty {
            if (line.state == "running") "Running…" else ""
        }
        if (footer.isNotEmpty()) {
            val fv = NovaUi.text(
                act, footer, 12.5f,
                if (line.state == "fail") t.danger else t.faint
            )
            val fLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            fLp.topMargin = NovaUi.dp(act, 10)
            col.addView(fv, fLp)
        }
        showBottomDialog(act, dlg, col)
    }
}

/**
 * vc105: the fade wrapper (Track B §0.6). A rebuilt-from-
 * scratch view has no stored natural height to interpolate
 * from, so the fade is state + clock: each rebuild during a
 * FADING window constructs this host with the current
 * scale, and onMeasure clips the child's measured height
 * to that scale — opacity (the host's alpha, set by the
 * caller) and height share the one fade progress, so the
 * step's space closes as it fades. The child is laid out at
 * its natural height and clipped to the host's bounds
 * (clipChildren defaults true). It holds no animation state
 * of its own — the spinner discipline applied to
 * layout. NO background, NO border, NO stroke, NO padding
 * of its own: a wrapper carrying any of those would draw a
 * box around a step block where the law wants flat chat
 * (change 5, Track B §5.3).
 */
private class FadeHost(ctx: Context, private val scale: Float) : FrameLayout(ctx) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val child = getChildAt(0)
        if (child == null) {
            super.onMeasure(wSpec, hSpec)
            return
        }
        child.measure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(
            resolveSize(child.measuredWidth, wSpec),
            ceil(child.measuredHeight * scale).toInt()
        )
    }
}

/**
 * vc215 §ICON: THE working icon — the braille spinner
 * (owner pick, settled 2026-12-01: "delete the chat
 * [spinner] and leave the coding one for just chat too" —
 * one icon for chat, coding, debugging, every working
 * surface). It REPLACES the ring spinner entire: the
 * RingSpinnerView class is deleted and every site that
 * wore it wears this. (The tree carried no classic
 * | / — \ frame spinner to delete — the typing dots were
 * retired in vc60; the ring was the shipped working icon,
 * and it is the ring that goes.) The glyph and its colour
 * both derive from SystemClock.uptimeMillis() in onDraw —
 * the frame from [NovaStepsView.railSpinnerFrameAt], the
 * colour from [NovaStepsView.railSpinnerColorAt], turning
 * through her logo's colours at 90ms a frame — so a view
 * recreated by a thread rebuild resumes mid-turn instead
 * of restarting, the clock-drawn discipline of the views
 * it supersedes. While attached it re-invalidates on the
 * animation frame; detaching stops the loop with no
 * bookkeeping. Not private: the activity hosts it too (the
 * working line, the up-top doing-line's mark slot).
 */
class BrailleSpinnerView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }
    @Volatile private var spinning = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        paint.textSize = minOf(w, h).toFloat().coerceAtLeast(1f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        paint.color = NovaStepsView.railSpinnerColorAt(now)
        val frame = NovaStepsView.railSpinnerFrameAt(now)
        val fm = paint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(frame, width / 2f, baseline, paint)
        if (spinning) postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        spinning = true
        invalidate()
    }

    override fun onDetachedFromWindow() {
        spinning = false
        super.onDetachedFromWindow()
    }
}

/**
 * The thinking header's live dot. vc93 A4-7/A2-2: replaces
 * the AlphaAnimation / startAnimation pair — which had no
 * detach cleanup and restarted at alpha 1.0 on every thread
 * rebuild — with a clock-drawn view: its alpha derives from
 * SystemClock.uptimeMillis() in onDraw on the original
 * 1100ms reverse cycle (1.0 → 0.3 → 1.0 over 2200ms), so a
 * recreated dot resumes in phase. While attached it
 * re-invalidates on the animation frame; detaching stops
 * the loop. Paints the VsCode PULSE colour as a filled circle.
 */
private class PulsingDotView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = NovaTheme.VsCode.PULSE
    }
    @Volatile private var pulsing = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = SystemClock.uptimeMillis() % 2200L
        val alpha = if (t < 1100L) {
            1.0f - 0.7f * (t / 1100f)
        } else {
            0.3f + 0.7f * ((t - 1100L) / 1100f)
        }
        paint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        val r = minOf(width, height) / 2f
        if (r > 0f) canvas.drawCircle(width / 2f, height / 2f, r, paint)
        if (pulsing) postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pulsing = true
        invalidate()
    }

    override fun onDetachedFromWindow() {
        pulsing = false
        super.onDetachedFromWindow()
    }
}

