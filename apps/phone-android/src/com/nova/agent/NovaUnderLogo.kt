package com.nova.agent

/**
 * NovaUnderLogo — the under-logo step line (owner's STEPS +
 * HEADER DISPLAY law, 2026-11-21 18:14–19:07 EST; lane
 * nova-underlogo, chartered 2026-11-21 19:46 EST: "I still want
 * the step underneath the logo now building"). The look of
 * record is the held preview "sellers under logo".
 *
 * WHAT IT IS. While she performs, ONE line pops up directly
 * underneath the floating logo: a small icon for the step's
 * kind and a doing-line naming exactly what the model is
 * doing live — regular weight, smaller than body text.
 * THE WORDING STANDARD (owner, 2026-11-22 10:03 EST):
 * SHORT BUT TO THE POINT — a few plain words, verb-first,
 * naming exactly what she is doing ("Reading your
 * instructions", "Writing the code", "Correcting the diff",
 * "Checking the build"), no file or part names appended.
 * The line is the step's doing phrase standing WHOLE as
 * authored: nothing is padded on and nothing is cut off.
 * This supersedes the length rules that went before it —
 * the five-words-max cap (2026-11-21) and the at-least-
 * five-words floor (2026-11-22 04:36 EST, which EXTENDED a
 * short phrase with its step's object words; that
 * construction is removed entire, object words and all).
 * The line's dress is the owner's STEP-LINE LAW (2026-11-22
 * 09:24–09:35 EST, "Law"): the line sits in a soft pill
 * BUBBLE under the logo, its words in LIGHT SILVER #C9C9C9,
 * the kind icon in her blue, and the bubble ALWAYS shows the
 * WHOLE sentence — never truncated, never ellipsised; a long
 * line wraps to a second line and the bubble grows to hold
 * it. (The bare grey form this surface shipped with is
 * superseded by that law; the grey washed out unreadable on
 * his phone.) The silver and the blue are the dark face's
 * dress: since the fade amendment (2026-11-25, Episode 31)
 * the inks follow the theme — on the light face the words
 * and the icon take their light steps at the same standing,
 * because the dark values standing absolute washed out
 * unreadable on white exactly as the old grey had on black.
 * The form — bubble, whole sentence, icon — never changes. When she finishes, the line disappears
 * entirely, leaving the logo standing alone. The line shows WHENEVER she works — it keys
 * off a step running, never off any mode state (owner,
 * 2026-11-21 19:59 EST: the Plan/Build mode is removed, folded
 * into the unified-loop build; the charter's Build-only clause
 * died with the mode).
 *
 * This file is the surface's PURE seam (no Android UI
 * dependencies, so the fixture drives it host-side): the line's
 * text (the phrase standing whole as authored), the visibility
 * predicate and the zone's placement arithmetic. The view itself lives in
 * NovaMainActivity beside the floating-logo site and is driven
 * from tickChrome; it reads NovaSteps' live feed — the same
 * feed the in-chat steps block renders — and touches no in-chat
 * render path.
 */
object NovaUnderLogo {

    /** The doing-line's minimum hold, in milliseconds — the
     *  owner's pace of record for the TOP part, on his speed
     *  dial (2026-11-22: nominal is a 2.0 s minimum hold;
     *  04:31 EST "The top part make it -.2" → 2.5 s; 04:32
     *  EST "Slow it down the top part speed -1" → 5.0 s,
     *  the standing figure). A line, once shown, holds for
     *  at least this long before the next step's line
     *  replaces it — the line changes when the step
     *  changes, and never flickers through faster steps.
     *  AMENDED (sharpening freeze, 2026-11-22 — owner,
     *  17:47 EST: "But it disappears fast"): the finish is
     *  NOT an instant disappearance any more. The hold now
     *  also spans the gaps between steps (a moment with no
     *  step running never blanks the zone mid-turn) and the
     *  final line stands until the turn's answer has
     *  rendered — see [zoneLine]. The earlier form ("when
     *  she finishes, the line disappears entirely at once")
     *  is superseded: on his phone the line flashed away
     *  mid-read at every step gap and at every finish,
     *  because a hide was never a "swap" the hold could
     *  govern. (The in-chat "Nova is working" blink is a
     *  different pace — it stays nominal, a 2.0 s cycle.)
     *  AMENDED AGAIN (Episode 60, build 105 — owner,
     *  2026-11-29 16:06 EST: "switch back to the steps or
     *  it disappears"): the gap-spanning half of the
     *  2026-11-22 amendment is superseded by his newest
     *  word. The hold now governs ONLY the swaps between
     *  running steps — a shown line still stands at least
     *  this long before the NEXT step's line replaces it —
     *  and it no longer holds a line across a gap: when no
     *  step is running the zone clears (see [zoneLine]),
     *  so the hold stamp resets with the clear and the
     *  next step's line shows at once.
     *  vc230 §STEP-DWELL (owner's settled word, 2026-12-05 —
     *  build 138): the figure itself moves 5000 → 4000 ms,
     *  so the up-top line dwells on the SAME clock as the
     *  in-chat rail's live step (NovaStepsView
     *  .RAIL_CHAT_PACE_MS, 4000 ms) — one dwell, both
     *  places. The 2026-11-22 speed-dial figure stands
     *  superseded by his newest word, as this file's own
     *  amendment discipline provides.
     *  vc233 §STEPS-STEADY (owner's word, 2026-12-06 —
     *  build 141: "Top should be 3 second / Bottom 3
     *  second"): the figure moves 4000 → 3000 ms, the
     *  in-chat dwell moving with it (NovaStepsView
     *  .RAIL_CHAT_PACE_MS, 3000 ms) — still one clock,
     *  both places, now at his 3-second pace. */
    const val MIN_HOLD_MS = 3000L

    /** The step-line law's colours (owner, 2026-11-22
     *  09:24–09:35 EST, "Law"): the doing-line's words stand
     *  in LIGHT SILVER #C9C9C9 — his final pick over the soft
     *  white first suggested — and the step-kind icon in her
     *  blue #8AB6FF, the blue of the previews he approved.
     *  The values themselves live in NovaTheme, the token
     *  source (the vc99 tokenisation law: no colour literals
     *  outside it); this seam reads them from there.
     *  FADE AMENDMENT (owner's phone report, 2026-11-25 —
     *  monitor Episode 31): those were the DARK face's
     *  colours, and standing absolute they washed out
     *  unreadable on his white theme (1.55:1 / 1.92:1 on the
     *  bubble ground). The seam therefore reads NovaTheme's
     *  mode-following door: in dark these properties return
     *  the law's values byte-for-byte; in light they return
     *  the same roles' light steps, which stand at the dark
     *  values' own contrast on the light grounds. The
     *  getters keep every reader's form — the values are
     *  read at drive time, in the standing mode. */
    val TEXT_ARGB: Int get() = NovaTheme.stepText()
    val ICON_ARGB: Int get() = NovaTheme.stepIcon()

    /** The bubble's corner radius in dp: at the zone's
     *  height this renders the soft pill of the law. */
    const val BUBBLE_RADIUS_DP = 24

    /** The bubble's inner padding in dp (horizontal,
     *  vertical): the sentence sits inside the pill, never
     *  flush to its edge. */
    const val BUBBLE_PAD_H_DP = 14
    const val BUBBLE_PAD_V_DP = 7

    /** The doing-line's dress (data): whether the line wears
     *  a bubble, and whether it wears its dot. */
    data class DoingLineDress(val bubble: Boolean, val dot: Boolean)

    /**
     * vc216 amendment 3 §TOP-BUBBLE (owner's word, 2026-12-01
     * 21:45 EST — "Add a bubble around the steps on top"):
     * the doing-line's dress is THE BUBBLE WITH ITS DOT —
     * the STEP-LINE LAW's pill dress (2026-11-22, above)
     * restored for the top home. This supersedes the
     * vc214 amendment's bare form (his 14:21 word the same
     * day), which itself superseded the bubble: his latest
     * word stands, and it is the bubble. The line's words,
     * its whole-sentence rule, its inks and its pace
     * (MIN_HOLD_MS) all stand exactly as before; only the
     * dress changes, and the step-kind icon still gives
     * its seat to the dot. The BUBBLE_* consts above now
     * dress this zone as well as standing for the
     * step-list panel, which keeps its card — a different
     * surface, untouched by this word. The chat rail's
     * no-bubble form is NovaStepsView.railSpec — also a
     * different surface, also untouched.
     * vc233 §STEPS-STEADY (owner's word, 2026-12-06 —
     * build 141: "take out the spinner from uptop"): the
     * DOT LEAVES the dress. The bubble stands — it is the
     * STEP-LINE LAW's pill, and §STEPS-ATTACHED below
     * joins it to the mark — but it now carries the
     * four-word line ALONE: no spinner turns in the
     * under-logo slot, and the drive seats none. The
     * in-chat live line keeps its spinner on the left,
     * untouched (NovaStepsView.stepRowView). The dot
     * half of the vc216 dress stands superseded by his
     * newest word, under this file's amendment
     * discipline; the bubble half stands.
     */
    fun doingLineDress(): DoingLineDress = DoingLineDress(bubble = true, dot = false)

    /** vc233 §STEPS-ATTACHED (owner's word, 2026-12-06 —
     *  build 141: "Attach the step bubble up top to the
     *  logo"; his correction the same morning, 05:07 EST:
     *  "It needs to be attached"; his precision, 05:14
     *  EST: "The bubble should attach to the word nova";
     *  his join detail, 05:36 EST: NO connector piece —
     *  the bubble ITSELF is pulled up to the word): the
     *  bubble does not float apart from the logo, it does
     *  not hang from the emblem, and NO neck, stub, tab
     *  or patch bridges it to anything. Her logo is one
     *  artwork (nova-header-mark.png): the N emblem
     *  above, the word NOVA lettered beneath it. THE
     *  BUBBLE ITSELF is pulled up until its own top edge
     *  meets the word: the zone's seat is the word's
     *  baseline less [ZONE_WORD_TUCK_DP], so the bubble's
     *  surface tucks just into the lettering's bottom
     *  edge, centred under the word — one continuous
     *  surface, emblem → word → bubble, no gap on either
     *  side of the join and no third piece in it. The
     *  logo's glow is a light field behind the assembly
     *  (the drive's glow view — a wash, not a piece of
     *  joinery), spilling continuously across the join
     *  onto the bubble. The settled attached form of
     *  build 135 (§STEPS-BOTH-WAYS), reinstated for the
     *  steady form and anchored to his precision. ONLY
     *  the steps attach: the bubble stands exactly while
     *  a step stands and clears with it; every other card
     *  keeps its own place in the flow, unattached. The
     *  seat arithmetic stands here, in one place, so the
     *  join can never drift.
     * vc237 §STEPS-DROP (owner's word, 2026-12-06 —
     *  build 145: "Build it — drop the up-top steps in
     *  the app"; the look settled on his preview the
     *  same night, approved "Perfectly"; his reason in
     *  his words: "right now its covering the logo"):
     *  THE SEAT DROPS. The bubble no longer tucks into
     *  the lettering — on his phone the tucked seat
     *  covered the logo. The seat is now the word's
     *  baseline PLUS [ZONE_WORD_GAP_DP]: the bubble's
     *  top edge hangs 6 dp BELOW the word's bottom
     *  edge, a small clear gap under the word, the
     *  emblem and the word fully visible, never
     *  covered. The tuck half of the vc233 form stands
     *  superseded by his newest word; the rest of the
     *  form stands — no connector piece, the bubble
     *  steady under the logo zone, only the steps
     *  attach, the seat arithmetic in this one place. */
    const val ZONE_WORD_GAP_DP = 6

    /** The mark's seat within the bar, as the drive
     *  builds it (NovaMainActivity's header mark: an
     *  8dp top margin, a 68dp frame) — recorded here
     *  because the join's arithmetic stands on it. */
    const val MARK_TOP_DP = 8
    const val MARK_DP = 68 // vc215 owner pick: big logo stood (name removed, logo kept big)

    /** The word's baseline within the bar, in dp: the
     *  artwork is 256x256 and the frame [MARK_DP] tall
     *  (FIT_CENTER, square into square — the artwork
     *  fills the frame); the word NOVA's lowest opaque
     *  row in the artwork measures 205 of 256 (the
     *  emblem ends at 149, a clear row stands at 167,
     *  the lettering runs 168–205 — measured on the
     *  shipped nova-header-mark.png). The word's bottom
     *  edge inside the frame: [MARK_TOP_DP] + 68×205/256
     *  ≈ 62. THIS is the join point — the bottom of the
     *  word, not the bottom of the emblem's frame. */
    fun wordBottomDp(): Int = MARK_TOP_DP + (MARK_DP * 205) / 256

    /** The bubble's top-edge seat in dp: the word's
     *  baseline PLUS the gap (vc237 §STEPS-DROP) — the
     *  bubble hangs just below the word, its top edge
     *  clear of the lettering's bottom edge by
     *  [ZONE_WORD_GAP_DP], so the logo stands fully
     *  visible above it. (No bar-height term: the
     *  anchor is the word, whose seat inside the bar
     *  is fixed.) */
    fun zoneSeatDp(): Int = wordBottomDp() + ZONE_WORD_GAP_DP

    /** The hold predicate, pure: a shown line may be
     *  replaced once [MIN_HOLD_MS] has passed since it was
     *  shown; when no line stands (shownSinceMs <= 0) a new
     *  line never waits. */
    fun holdExpired(shownSinceMs: Long, nowMs: Long): Boolean =
        shownSinceMs <= 0L || nowMs - shownSinceMs >= MIN_HOLD_MS

    /**
     * Which line the zone shows, decided purely.
     *
     * EPISODE 60 FORM (build 105 — owner's tap, 2026-11-29
     * 16:06 EST: "switch back to the steps or it
     * disappears"): the running step's line when one
     * stands — and NOTHING when none does. No step running
     * means the pill CLEARS: it never parks on the last
     * line, not through a step gap, not after the turn
     * settles, not while the answer is still rendering.
     * His screenshot on build 100 showed the pill parked
     * on "Opening my screen" for a whole turn; that
     * stillness is the defect this form removes.
     *
     * Superseded: the sharpening-freeze retention
     * (2026-11-22 — the "disappears fast" fix), under which
     * the last shown line kept standing through gaps and
     * after settle until the answer rendered. His newest
     * word overrules that stickiness. The [lastShown],
     * [turnLive] and [answerRendered] inputs stand in the
     * signature because the drive still computes them —
     * the turn anchor and the completion-speech scan in
     * tickChrome (the Episode 51 seams, still pinned by
     * their fixtures) — but they no longer hold the line.
     * The anti-flicker hold ([MIN_HOLD_MS]) still governs
     * swaps between running steps in the drive.
     */
    fun zoneLine(
        runningLine: String,
        lastShown: String,
        turnLive: Boolean,
        answerRendered: Boolean
    ): String = runningLine

    /**
     * BUILD 149 §UPTOP-BUBBLE-STAYS + §UPTOP-SPECIFIC
     * (owner, 2026-12-07 13:26 EST, from his phone on
     * build 148: "when it goes to the next step the whole
     * bubble disappears... it should act like urs uptop"
     * and "the top doesn't show my steps at all only
     * generics"). The traced seams, both in tickChrome's
     * zone drive:
     *
     *  - THE GAP: between two tool steps of one job (a
     *    model round, a settle) NO step is running, so
     *    the shipped drive's line was the thinking
     *    feeder's generic phase line — or, with no feeder
     *    step standing either, "" — and a "" line GONEs
     *    the zone: the whole bubble vanished at every
     *    step transition and the next step's bubble came
     *    in after. And where the feeder's generic did
     *    stand, the swap hold ([MIN_HOLD_MS]) ran from
     *    IT, so a short tool step's own specific line —
     *    [NovaStepsView.stepLineText] of its record, the
     *    same string the in-chat live line reads — could
     *    live and settle entirely inside the feeder's
     *    hold and never stand up top at all.
     *
     * [gapLine] is the drive's one choice of the tick's
     * line, in standing order: a running step's own line
     * first; then, while the job is still open, THE LINE
     * ALREADY STANDING (the bubble persists across the
     * gap on the last step's words — it never leaves the
     * screen between steps, and no generic takes its
     * place); the feeder's phase line only when nothing
     * has stood yet in this job (the job's first breath,
     * before its first step). When the job closes, the
     * gap leg falls through to the feeder (which is ""
     * with no thinking step standing), so the zone
     * clears at the finish exactly as settled.
     */
    fun gapLine(
        stepLine: String,
        shownLine: String,
        workOpen: Boolean,
        feederLine: String
    ): String = when {
        stepLine.isNotEmpty() -> stepLine
        workOpen && shownLine.isNotEmpty() -> shownLine
        else -> feederLine
    }

    /**
     * BUILD 149 §UPTOP-SPECIFIC: whether this tick's swap
     * may land. The anti-flicker hold ([holdExpired])
     * still governs step-to-step swaps — one step's words
     * never chase another's inside the hold — but a real
     * step's line never waits out a hold that a feeder
     * (phase) line imposed: when the standing line is not
     * a step's own line and the incoming line IS one, the
     * swap is due at once, so the specific words stand
     * for the step's own life instead of being starved
     * by the generic that stood before it.
     */
    fun swapDue(
        shownSinceMs: Long,
        nowMs: Long,
        incomingStepLine: Boolean,
        shownStepLine: Boolean
    ): Boolean =
        holdExpired(shownSinceMs, nowMs) || (incomingStepLine && !shownStepLine)

    /**
     * Whether the settled answer stands in the chat, from
     * message ids alone (pure): the newest of her messages
     * is a different message than the one that stood newest
     * when the turn began (the anchor). Notes and his
     * messages never move this — only her answer does.
     */
    fun answerRendered(newestNovaId: String, anchorNovaId: String): Boolean =
        newestNovaId.isNotEmpty() && newestNovaId != anchorNovaId

    /**
     * Whether a chat message kind is HER completion speech —
     * the speech a finished piece of work speaks into the
     * chat, which is what [answerRendered] waits for before
     * the zone clears. Her turn answers are kind "nova". The
     * screen-automation / background-agent road posts NO
     * "nova" answer: an automation run's finish is spoken
     * once as a NOTE (NovaAutoRun.settle →
     * NovaConfirm.postJob → NovaChat.surfaceNote, kind
     * "note"; a chat-door batch likewise lands through
     * NovaChat.noteWithIdleSteps, kind "note"). Before this
     * seam the zone's driver scanned for kind "nova" only,
     * so for that road [answerRendered] could never become
     * true: with no running line and no open work the zone
     * still returned the last shown line forever — the pill
     * froze on the automation's last step ("Looking at my
     * own screen", the self_view look step; owner's Episode
     * 51 report, 2026-11-27) and no later step's finish ever
     * showed. His messages (kind "user") and every other
     * kind never count: only her two speech kinds do. The
     * retention itself is unchanged — while work is open
     * [zoneLine] holds the last line regardless of speech;
     * this seam only names which messages can stand as the
     * settled work's spoken finish once no work is open.
     */
    fun isCompletionSpeech(kind: String): Boolean =
        kind == "nova" || kind == "note"

    // ---- SPEC-SLOT64 §4: the WorkDisplayState projection ----
    // The pinned work display's view model, as a pure seam:
    // a COMPOSITE over every non-terminal job of the chat
    // (running first, then queued FIFO), plus terminal jobs
    // still inside the retention window (terminalUnseen).
    // The under-logo line is this state's one-line face (its
    // running line = the first running job's current step);
    // the in-chat steps block is its full face (NovaSteps'
    // owner-set read). The projection is computed from plain
    // inputs so the fixture pins the spec's §5 display tests
    // directly.

    /** One job's line in the composite projection. [status]
     *  is the lifecycle word: "running", "queued",
     *  "blocked_on_lease", "completed", "failed",
     *  "cancelled". [progressLabel] is the job's current
     *  step line, or its wait/terminal label. */
    data class DisplayJob(
        val jobId: String,
        val title: String,
        val status: String,
        val progressLabel: String
    )

    /** The composite state (SPEC-SLOT64 §4's JSON shape, in
     *  her types): [isPinned] is the visibility rule — true
     *  while any job is active or queued, OR terminal items
     *  sit unacknowledged inside the retention window; it
     *  never unpins on the FIRST job's completion while
     *  others remain. [unpinCondition] names the only road
     *  down, verbatim from the spec. */
    data class WorkDisplayState(
        val isPinned: Boolean,
        val activeCount: Int,
        val queuedCount: Int,
        val terminalUnseenCount: Int,
        val unpinCondition: String,
        val jobs: List<DisplayJob>
    )

    private val TERMINAL_STATUSES = setOf("completed", "failed", "cancelled")

    /**
     * Project the composite state from [jobs] (any order —
     * the projection orders: running-class first in input
     * order, then queued FIFO, then terminal) and
     * [terminalUnseenCount] (terminal jobs inside the
     * retention window, already counted by the caller from
     * its own settle records). Failure isolation is the
     * projection's shape: a failed job is a line with status
     * "failed"; it neither removes nor alters another job's
     * line. Pure.
     */
    fun workDisplayState(jobs: List<DisplayJob>, terminalUnseenCount: Int): WorkDisplayState {
        val running = jobs.filter { it.status == "running" || it.status == "blocked_on_lease" }
        val queued = jobs.filter { it.status == "queued" }
        val terminal = jobs.filter { it.status in TERMINAL_STATUSES }
        return WorkDisplayState(
            isPinned = running.isNotEmpty() || queued.isNotEmpty() || terminalUnseenCount > 0,
            activeCount = running.size,
            queuedCount = queued.size,
            terminalUnseenCount = terminalUnseenCount,
            unpinCondition = "all_active_and_queued_jobs_terminal",
            jobs = running + queued + terminal
        )
    }

    /** The zone's gap under the emblem's bottom edge, in dp. */
    const val GAP_DP = 4

    /** The emblem asset's aspect (nova-n-top.png, 1043x711) —
     *  the same numbers the logo placement and the thread
     *  clearance already use, so the zone's seat is computed
     *  from the placement's own geometry. */
    private const val EMBLEM_W = 1043f
    private const val EMBLEM_H = 711f

    /**
     * The zone's line for one step, from the step's own fields.
     * The chain mirrors NovaSteps.headerPhraseFor — doing, then
     * the guarded title, then the step kind's DOING-WORD — so the
     * line under the logo and her step record can never name
     * two different deeds for the same step. BUILD 67: the
     * chain's last leg was the title-cased tool name; the
     * owner's report of 2026-11-24 00:04 EST retires it here
     * as in the header — the line speaks what she is DOING,
     * never what was dispatched. The chosen phrase
     * stands WHOLE as authored (the SHORT BUT TO THE POINT
     * standard, owner 2026-11-22 10:03 EST): a few plain words,
     * verb-first, naming exactly the deed — nothing is appended
     * (no target, title-surplus or site words; the five-word
     * floor construction that wove the step's object into the
     * line is removed entire) and nothing is cut (no cap; a
     * longer phrase stands whole and the bubble wraps it).
     * "" when nothing is nameable (a blank doing, a banned or
     * blank title, no step kind at all): the zone shows nothing rather
     * than a banned or empty word.
     */
    fun lineFor(doing: String, title: String, type: String, icon: String): String {
        val d = NovaSteps.cleanStepText(doing).trim()
        if (d.isNotEmpty() && !NovaSteps.containsIdentity(d)) return d
        val t = NovaSteps.scrubStepTitle(title).trim()
        if (t.isNotEmpty() && t != "Working" && t != "Working on your PC") return t
        if (type.isEmpty() && icon.isEmpty()) return ""
        return NovaSteps.doingWordFor(type, icon)
    }

    /**
     * The THINKING line (EPISODE 39 — owner order,
     * 2026-11-26 07:17 EST): while a job thinks, the zone's
     * line is the phase word ALONE — "Thinking", the
     * shipped thread form. The name leg of the 2026-11-25
     * bubble item is REMOVED: the job's name was the turn's
     * own ask, so the one bubble wore HIS whole sentence as
     * her headline — and when his message was a whole
     * document, the bubble grew to hold the entire text,
     * his words standing as her steps (his screenshots,
     * Episode 39: "This the steps its writing what I
     * wrote"). His words never stand in her steps. The
     * bubble item's own defect — the job's deed trailing
     * OUTSIDE the bubble (Episode 31) — cannot return: the
     * zone holds exactly one line inside the one bubble,
     * and the deed takes that line through the same bubble
     * the moment a step runs (the tool read outranks this
     * phase feeder in the zone's feed order). The line is
     * HER word for the phase she is in; the job is named
     * by its steps, in her words, as they run.
     */
    fun thinkingLineFor(): String = "Thinking"

    /**
     * The zone's visibility, one seam: on the chat screen, the
     * logo itself standing (no overlay, no side open — the
     * caller's logoVisible term is tickChrome's own painting of
     * NovaLayoutState.floatingLogoVisible), and a step actually
     * running. The zone keys off SHE IS WORKING and nothing
     * else: no mode state is consulted (owner, 2026-11-21
     * 19:59 EST — the Plan/Build mode is removed, folded into
     * the unified-loop build; the line shows whenever she
     * works). Any term false and the zone is gone entirely.
     */
    fun shouldShow(
        onChat: Boolean,
        logoVisible: Boolean,
        hasRunningStep: Boolean
    ): Boolean = onChat && logoVisible && hasRunningStep

    /**
     * vc224 §STEPS-STAY: the step list's settle freeze, pure.
     * The list reads the LIVE ledger, and a turn's settle
     * drains that ledger (NovaSteps.drainSettledEpisodes) —
     * before this seam the drained read rebuilt the open list
     * empty in the same tick the turn ended, and the list
     * closed with it. The steps are the job's record: when
     * the live read comes back empty but the list already
     * stands with rows (the finished turn's, as they stood
     * at the finish), the drive freezes — the standing rows
     * keep standing until the next turn's first step lands
     * (a non-empty live read always rebuilds as shipped) or
     * he closes the list himself.
     */
    fun stepListFreezes(liveRowCount: Int, standingRowCount: Int): Boolean =
        liveRowCount == 0 && standingRowCount > 0

    /**
     * The zone's top offset in dp: the logo's top margin plus
     * the emblem's height at the given width, plus [GAP_DP] —
     * computed from the placement's own numbers so the zone's
     * seat can never drift from the mark it sits under.
     */
    fun zoneTopMarginDp(logoTopMarginDp: Int, logoWidthDp: Int): Int =
        logoTopMarginDp + (logoWidthDp * EMBLEM_H / EMBLEM_W).toInt() + GAP_DP
}
