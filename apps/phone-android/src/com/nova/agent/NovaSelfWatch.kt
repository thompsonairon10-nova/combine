package com.nova.agent

import org.json.JSONArray

/**
 * NovaSelfWatch — her self-observation pass (vc92 Fix 11,
 * owner 2026-11-19 00:19 EST: "She should know her UI layout
 * failures… she should see everything on the app and the way
 * it's behaving… she should heal herself.").
 *
 * The companion heal engine (its journal kind, the
 * scoped pending-report queue, the chat note door) already
 * watches her FILES and STORES. Nothing watched her RENDERED
 * surfaces — a message squeezed to a word per line, a floating
 * view sitting on top of her words, content running off the
 * side of the thread, a turn leaving two thinking tabs or a
 * step still spinning after the turn ended. This module is
 * that watch.
 *
 * Shape: PURE functions over a view-state snapshot. The
 * snapshot is plain measures / bounds / states — no Android
 * types anywhere in this file — so host fixtures seed faults
 * without a device, and the live collector (wired by the
 * coordinator at integration, see the lane report) only has
 * to FILL the snapshot from her real views after a turn's
 * rendering settles. The pass runs on-device only; nothing
 * here reaches an external service.
 *
 * Audit sharpening (vc92 audit, E-S2 / P-13): the watch has
 * TWO seams, as the audit names them — (i) a CONTENT
 * post-condition over the episode model ([inspectContent] /
 * [runContentPass]: a literal-"null" body or step field, a
 * one-word-per-line body shape — caught where episodes
 * settle, the step-title guard's precedent extended), and
 * (ii) a LAYOUT read-back over the rendered view state
 * ([runLayoutReadBack]: the snapshot checks above, run after
 * the chat render attaches the episode views). The
 * coordinator wires both hooks at integration; the exact
 * call shapes are in the lane report.
 *
 * Discipline (Fix 10): every fault carries an exact tell —
 * the fault name plus the measured values that tripped it.
 * A fault repairable at STATE level (stale episodes left in
 * the live feed, a step left running after its turn ended)
 * is repaired through the seams below and reported as
 * healed. A fault that is a CODE defect (a layout rule
 * producing the collapse / overflow / occlusion) is NEVER
 * healed over and never claimed fixed: it is named exactly
 * and reported as a defect for the next build.
 *
 * There is no surface for this anywhere: no settings entry,
 * no control, nothing to tap. Findings land in chat as plain
 * notes through the installed [Reporter] (the heal engine
 * installs its reporter at start; until then reports are
 * counted in the result and dropped, never faked).
 *
 * vc94 Defect 2 (owner screenshot, 2026-11-19 06:42 EST —
 * the OCCLUDING_OVERLAY flood): the watch used to emit one
 * fault per (overlay x message) pair and report EVERY fault
 * on EVERY pass, so one defect became six-plus identical
 * chat posts and re-fired as rendering continued — against
 * the owner's D9 rule (2026-11-16, refined: told ONCE per
 * actual change, one quiet line; repetition is the defect).
 * Two root repairs, both in this module:
 *  - AGGREGATION at detection: a check that fans out over
 *    many victims of one culprit (an overlay crossing many
 *    messages, many steps hung by one turn end) produces
 *    ONE [Fault] per culprit, naming the count. Every fault
 *    carries a [Fault.subject] — the thing at fault — so a
 *    fault's identity is its name + subject.
 *  - The [DefectLedger]: defect REPORTS are state changes,
 *    not per-pass events. A defect is posted once when its
 *    identity appears, once when it clears, and is silent
 *    while it persists unchanged. Healed reports stay
 *    per-event (a repair landing is an event, and a healed
 *    identity leaves the ledger silently — the healed line
 *    IS its resolution report).
 *
 * vc94 Defect 1 (same screenshot): the occlusion check now
 * judges a message's PAINTED area — its bounds clipped to
 * the snapshot's viewport — because a message scrolled out
 * of the viewport paints nothing and cannot be sat on. The
 * layout repair that keeps the logo's zone disjoint from
 * the viewport is NovaMainActivity's (the thread reserve);
 * this check stays a true guard over painted geometry: an
 * overlay entering the viewport over a painted message
 * still faults, with the painted overlap as its area.
 */
object NovaSelfWatch {

    // ---------------- fault names (the Fix-10 tells) ----------------

    const val FAULT_COLLAPSED_TEXT = "COLLAPSED_TEXT_WIDTH"
    const val FAULT_OCCLUDING_OVERLAY = "OCCLUDING_OVERLAY"

    /** The floating logo's overlay id in the layout
     *  snapshot. vc94 Order 13 (owner, 2026-11-19): the
     *  floating logo is her own intended furniture at its
     *  size of record (Muse-avatar size, its box the
     *  emblem itself), and messages flowing UNDERNEATH it
     *  are the design — it is exempt from the occlusion
     *  check by identity. Its size is pinned by the
     *  geometry fixtures; every OTHER overlay faults
     *  exactly as before. */
    const val FAULT_OFFSCREEN_OVERFLOW = "OFFSCREEN_OVERFLOW"
    const val FAULT_DUPLICATE_THINKING = "DUPLICATE_THINKING_IN_TURN"
    const val FAULT_HUNG_STEP = "HUNG_STEP_AFTER_TURN_END"

    // Content post-condition faults (audit E-S2 seam (i) —
    // the episode MODEL, checked where episodes settle, the
    // cleanStepTitle precedent extended past titles).
    const val FAULT_NULL_CONTENT = "NULL_EPISODE_CONTENT"
    const val FAULT_ONE_WORD_PER_LINE = "ONE_WORD_PER_LINE_CONTENT"

    // BUILD 67 (owner order 2026-11-23 23:43 EST): the
    // wall-narration repeat — a turn whose answer narrates
    // the wall of a probe that already stands PARKED
    // instead of rendering the one park line. SO-168-2
    // (vc168): the park is deleted entire and the park
    // line with it; the fault's quoted-form leg stands
    // (see inspectWallNarration). Same family as
    // DUPLICATE_THINKING: a drainable self-watch fault,
    // told once on appearance through the ledger, never
    // once per turn.
    const val FAULT_WALL_NARRATION_REPEAT = "WALL_NARRATION_REPEAT"

    /** One-word-per-line content shape: at least this many
     *  non-blank lines… */
    const val ONE_WORD_MIN_LINES = 8

    /** …carrying at least this many words in total… */
    const val ONE_WORD_MIN_WORDS = 10

    // ---------------- thresholds ----------------

    /** A text is "long" (collapse is meaningful) at this many chars… */
    const val COLLAPSED_MIN_CHARS = 60

    /** …and at least this many words… */
    const val COLLAPSED_MIN_WORDS = 10

    /** …while measured narrower than this percent of the thread. */
    const val COLLAPSED_MAX_WIDTH_PERCENT = 35

    /** Horizontal slack (px) before a child counts as off-screen. */
    const val OVERFLOW_TOLERANCE_PX = 2

    // ---------------- snapshot model (pure) ----------------

    /** Integer bounds in one shared coordinate space (the
     *  collector uses window coordinates for every entry). */
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top

        /** Positive overlap area with [o], or 0 when disjoint / touching. */
        fun intersectArea(o: Bounds): Int {
            val w = minOf(right, o.right) - maxOf(left, o.left)
            val h = minOf(bottom, o.bottom) - maxOf(top, o.top)
            return if (w > 0 && h > 0) w * h else 0
        }

        /** The overlap box with [o] — this bounds clipped to
         *  [o]. Empty (zero area, possibly inverted) when
         *  disjoint; judge emptiness with [intersectArea]. */
        fun clippedTo(o: Bounds): Bounds = Bounds(
            maxOf(left, o.left), maxOf(top, o.top),
            minOf(right, o.right), minOf(bottom, o.bottom)
        )

        fun describe(): String = "[$left,$top,$right,$bottom]"
    }

    /** One rendered text: its id, its full text, its measured width. */
    data class TextSnap(val id: String, val text: String, val measuredWidthPx: Int)

    /** One rendered view the pass reasons about by bounds. */
    data class ViewSnap(val id: String, val kind: String, val bounds: Bounds)

    /** One step's state, read through [StepsSeam] / carried in the snapshot. */
    data class StepSnap(val id: String, val title: String, val state: String)

    /**
     * Everything one pass needs, captured after a turn's
     * rendering settles:
     *  - [threadWidthPx] / [viewport]: the chat thread's own
     *    width and visible bounds;
     *  - [texts]: the thread's message texts with measured widths;
     *  - [messages]: the thread's message containers (bounds);
     *  - [overlays]: floating views above the thread (bounds);
     *  - [children]: the thread's direct children (bounds) —
     *    horizontal overflow is judged against [viewport];
     *  - [thinkingTabsInTurn]: thinking tabs rendered for the
     *    ONE current turn (live feed + its settled message);
     *  - [steps] / [turnEnded]: the turn's steps and whether
     *    the turn has ended.
     */
    data class Snapshot(
        val turnId: String = "",
        val threadWidthPx: Int = 0,
        val viewport: Bounds = Bounds(0, 0, 0, 0),
        val texts: List<TextSnap> = emptyList(),
        val messages: List<ViewSnap> = emptyList(),
        val overlays: List<ViewSnap> = emptyList(),
        val children: List<ViewSnap> = emptyList(),
        val thinkingTabsInTurn: Int = 0,
        val thinkingEpisodeIds: List<String> = emptyList(),
        val steps: List<StepSnap> = emptyList(),
        val turnEnded: Boolean = false
    )

    /**
     * STEPS-BUILD-OVER (2026-11-25): the ONE-turn thinking
     * count behind [Snapshot.thinkingTabsInTurn], as a pure
     * seam the capture site and the fixtures share.
     *
     * The field's own doc names it "thinking tabs rendered
     * for the ONE current turn" — but the shipped capture
     * summed the thinking episodes of EVERY turn standing
     * in the live feed and added the settled message's.
     * With a parallel job running beside a settled face
     * turn, that sum is 2 for two healthy turns, the
     * duplicate check faults, and its drain repair gutted
     * the running job's feed — the under-logo line never
     * showed the agents' work (monitor Episodes 25/30;
     * StepsAgentsFeedFixture SA3/SA4).
     *
     * The count is PER TURN: [liveThinkingOwners] is the
     * owner key of each thinking episode standing in the
     * live feed (one entry per episode); the fullest
     * single turn's count is weighed against the settled
     * message's own thinking count
     * ([settledMessageThinking]) and the larger stands —
     * a turn's live episode and its settled message are
     * the same tab at two moments, never two tabs, and
     * two turns' episodes are never one turn's duplicate.
     */
    fun thinkingTabsInTurn(liveThinkingOwners: List<String>, settledMessageThinking: Int): Int {
        val liveMax = liveThinkingOwners.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
        return maxOf(liveMax, settledMessageThinking)
    }

    // ---------------- episode content model (pure) ----------------

    /** One episode as the steps model carries it (the shape
     *  its snapshot JSON uses): a thinking episode's body, or
     *  a step's title / tell / detail / target / state. The
     *  content post-condition reads these fields — the model
     *  seam, before any view exists. */
    data class EpisodeSnap(
        val kind: String = "",
        val id: String = "",
        val text: String = "",
        val title: String = "",
        val tell: String = "",
        val detail: String = "",
        val target: String = "",
        val state: String = ""
    )

    /** Convert an episodes record (the steps model's snapshot
     *  JSON array) into content snapshots — the one conversion
     *  the coordinator's content hook needs. */
    fun episodesFromJson(arr: JSONArray): List<EpisodeSnap> {
        val out = mutableListOf<EpisodeSnap>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                EpisodeSnap(
                    kind = o.optString("kind", ""),
                    id = o.optString("id", ""),
                    text = o.optString("text", ""),
                    title = o.optString("title", ""),
                    tell = o.optString("tell", ""),
                    detail = o.optString("detail", ""),
                    target = o.optString("target", ""),
                    state = o.optString("state", "")
                )
            )
        }
        return out
    }

    /** What kind of repair a fault admits. */
    enum class RepairKind { NONE, DRAIN_STALE_EPISODES, SETTLE_HUNG_STEPS }

    /** One detected fault: the name, the measured evidence,
     *  and whether it is state-repairable or a code defect.
     *
     *  vc94 Defect 2: [subject] is the thing at fault (the
     *  overlay's id, the text's id, the hung steps' ids, the
     *  episode + field) — a fault's IDENTITY is its name +
     *  subject, and the [DefectLedger] dedupes reports on
     *  that identity. [count] is the fan-out the fault
     *  aggregates (messages one overlay crosses, steps one
     *  turn end left hung); 1 for a fault that never fanned
     *  out. A check that finds one culprit harming many
     *  victims emits ONE fault with the count in its
     *  evidence — never one fault per victim. */
    data class Fault(
        val name: String,
        val evidence: String,
        val repairKind: RepairKind,
        val subject: String = "",
        val count: Int = 1
    ) {
        val stateRepairable: Boolean get() = repairKind != RepairKind.NONE

        /** The exact tell (Fix 10): name + measured evidence. */
        fun tell(): String = "$name: $evidence"

        /** The report identity: same name + same subject =
         *  the same defect, however often it is re-measured. */
        val identity: String get() = "$name|${subject}"
    }

    /** One pass's outcome: every fault, split by what happened to it. */
    data class PassResult(
        val faults: List<Fault>,
        val healed: List<Fault>,
        val defects: List<Fault>
    )

    // ---------------- seams (coordinator wires the live ones) ----------------

    /** Fills a [Snapshot] from her real views. Implemented at
     *  integration over the thread's view tree; null = nothing
     *  to observe yet (face not up), which is a no-pass, never
     *  a fault. */
    interface SnapshotSource {
        fun capture(): Snapshot?
    }

    /** The small steps-model seam: the read the hung-step and
     *  duplicate-thinking checks need, plus the two state
     *  repairs. The production adapter (integration) is backed
     *  by the steps model: settle = mark the named running
     *  steps failed with the hung-step detail; drain = the
     *  model's settled-episode drain. */
    interface StepsSeam {
        fun settleRunningSteps(ids: List<String>): List<String>
        fun drainStaleEpisodes(): Boolean
    }

    /** Where findings land: a healed line and a defect line,
     *  composed in her voice. The heal engine installs its
     *  implementation at start — BUILD 69 (the silencing
     *  order): journal + the watchdog log in her records,
     *  never a chat post; fixtures install a fake. */
    interface Reporter {
        fun healed(text: String)
        fun defect(text: String)
    }

    @Volatile
    var reporter: Reporter? = null
        private set

    /** Called once by the heal engine's start. Idempotent in
     *  effect: the last install wins, installs are one-per-process.
     *  vc94 Defect 2: installing a reporter also resets the
     *  [DefectLedger] — a new telling session starts clean,
     *  so a defect still standing is told once in the new
     *  session rather than being carried as already-told
     *  from a dead one.
     *  vc96 Defect C: the heal engine now GUARANTEES the
     *  once-per-process call (its watchReporterInstalled
     *  flag on the engine) — through vc95 the reset
     *  below fired on every start() re-entry (every
     *  in-process activity recreate), wiping the ledger and
     *  re-posting every standing defect as newly appeared. */
    fun installReporter(r: Reporter) {
        reporter = r
        defectLedger.reset()
    }

    // ---------------- the defect ledger (vc94 Defect 2) ----------------

    /**
     * The telling state for DEFECT reports, kept per pass
     * family ("layout" / "content" — each pass diffs only
     * the identities its own checks can produce, so one
     * pass can never "clear" the other family's defects).
     *
     * A pure state machine over fault identities (name +
     * subject):
     *  - an identity in the current pass but not the ledger
     *    APPEARED — it is reported once;
     *  - an identity in the ledger but not the current pass
     *    CLEARED — it is reported once;
     *  - an identity in both is UNCHANGED — silent, however
     *    its measured evidence drifted meanwhile: a count
     *    moving while the same culprit persists is the same
     *    defect state, and the owner's D9 rule dedupes on
     *    the state itself;
     *  - a healed identity is removed silently before the
     *    diff — the healed line is its resolution report,
     *    so no separate cleared line follows it.
     */
    private class DefectLedger {
        private val active = mutableMapOf<String, MutableMap<String, Fault>>()

        /** One diff step for [family]: [current] is this
         *  pass's defect faults, [healed] this pass's healed
         *  faults. Returns (appeared, cleared) — the faults
         *  to report now, appeared in pass order, cleared in
         *  ledger order with their last-seen evidence. */
        fun diff(
            family: String,
            current: List<Fault>,
            healed: List<Fault>
        ): Pair<List<Fault>, List<Fault>> {
            val book = active.getOrPut(family) { mutableMapOf() }
            for (h in healed) book.remove(h.identity)
            val now = LinkedHashMap<String, Fault>()
            for (f in current) now.putIfAbsent(f.identity, f)
            val appeared = now.values.filter { it.identity !in book }
            val cleared = book.values.filter { it.identity !in now }
            book.clear()
            book.putAll(now)
            return appeared to cleared
        }

        fun reset() {
            active.clear()
        }
    }

    private val defectLedger = DefectLedger()

    // ---------------- the checks (pure) ----------------

    /** Every check over one snapshot. Pure: same snapshot in,
     *  same faults out, no seams touched. */
    fun inspect(s: Snapshot): List<Fault> {
        val out = mutableListOf<Fault>()
        checkCollapsedText(s, out)
        checkOccludingOverlays(s, out)
        checkOffscreenOverflow(s, out)
        checkDuplicateThinking(s, out)
        checkHungSteps(s, out)
        return out
    }

    /** (a) A long text measured far below the thread width —
     *  the one-word-per-line squeeze. A layout-rule product:
     *  CODE DEFECT, never healed over. */
    private fun checkCollapsedText(s: Snapshot, out: MutableList<Fault>) {
        if (s.threadWidthPx <= 0) return
        for (t in s.texts) {
            if (t.measuredWidthPx <= 0) continue
            val words = t.text.split(Regex("\\s+")).count { it.isNotEmpty() }
            if (t.text.length < COLLAPSED_MIN_CHARS || words < COLLAPSED_MIN_WORDS) continue
            if (t.measuredWidthPx * 100 >= s.threadWidthPx * COLLAPSED_MAX_WIDTH_PERCENT) continue
            val pct = t.measuredWidthPx * 100 / s.threadWidthPx
            out.add(
                Fault(
                    FAULT_COLLAPSED_TEXT,
                    "text '${t.id}' measured ${t.measuredWidthPx}px wide against a " +
                        "${s.threadWidthPx}px thread ($pct%) while carrying ${t.text.length} chars / " +
                        "$words words — about one word per line",
                    RepairKind.NONE,
                    subject = t.id
                )
            )
        }
    }

    /** (b) A floating view sitting on a message's PAINTED
     *  area. CODE DEFECT (placement), never healed over.
     *
     *  vc94 Defect 1: the message's judged bounds are its
     *  bounds clipped to the snapshot's viewport — the part
     *  actually painted. A message scrolled wholly out of
     *  the viewport paints nothing and cannot be occluded;
     *  before this, its raw layout bounds (which travel the
     *  whole thread as it scrolls) intersected any overlay
     *  sharing the column and the fault could never be
     *  silent while the thread scrolled. A snapshot with no
     *  usable viewport (zero-area) is judged on raw bounds,
     *  the pre-vc94 semantics, so a viewport-less seed loses
     *  no guard.
     *
     *  vc94 Defect 2: ONE fault per overlay, however many
     *  messages it crosses — the evidence names the count,
     *  the first crossed message in full (the vc92 tell's
     *  shape), and the total painted overlap. The pre-vc94
     *  form emitted one fault per (overlay x message) pair;
     *  on the owner's phone one logo over six messages was
     *  six faults and six chat posts.
     *
     *  vc94 Order 13 (owner correction, 2026-11-19 07:55
     *  EST): the floating logo itself is EXEMPT — at its
     *  corrected size (Muse-avatar size, box == the
     *  emblem) it is intended furniture, and messages
     *  passing beneath it as the thread scrolls are the
     *  design working, not a defect. The pre-correction
     *  flood was the oversized halo box's doing; the size
     *  is the repair, and this exemption keeps the watch
     *  from ever naming the mark itself again. */
    private fun checkOccludingOverlays(s: Snapshot, out: MutableList<Fault>) {
        val clip = s.viewport.width > 0 && s.viewport.height > 0
        for (o in s.overlays) {
            // vc131: the floating-logo exemption that stood
            // here is retired with the overlay — no snap
            // carries the mark anymore (it stands in the
            // bar's flow, never over the thread).
            var crossed = 0
            var totalArea = 0
            var firstId = ""
            var firstBounds: Bounds? = null
            var firstArea = 0
            for (m in s.messages) {
                val painted = if (clip) m.bounds.clippedTo(s.viewport) else m.bounds
                val area = o.bounds.intersectArea(painted)
                if (area <= 0) continue
                crossed++
                totalArea += area
                if (firstBounds == null) {
                    firstId = m.id
                    firstBounds = painted
                    firstArea = area
                }
            }
            if (crossed == 0) continue
            val fb = firstBounds!!
            val evidence = if (crossed == 1) {
                "overlay '${o.id}' (${o.kind}) bounds ${o.bounds.describe()} intersect " +
                    "message '$firstId' bounds ${fb.describe()} over $firstArea px2 of message area"
            } else {
                "overlay '${o.id}' (${o.kind}) bounds ${o.bounds.describe()} overlaps " +
                    "$crossed messages (first: message '$firstId' bounds ${fb.describe()} over " +
                    "$firstArea px2) — $totalArea px2 of painted message area in total"
            }
            out.add(
                Fault(
                    FAULT_OCCLUDING_OVERLAY,
                    evidence,
                    RepairKind.NONE,
                    subject = o.id,
                    count = crossed
                )
            )
        }
    }

    /** (c) A thread child extending horizontally beyond the
     *  thread viewport (vertical extent is scroll, not a
     *  fault). CODE DEFECT, never healed over. */
    private fun checkOffscreenOverflow(s: Snapshot, out: MutableList<Fault>) {
        if (s.viewport.width <= 0) return
        for (c in s.children) {
            val leftExcess = s.viewport.left - c.bounds.left
            val rightExcess = c.bounds.right - s.viewport.right
            val excess = maxOf(leftExcess, rightExcess)
            if (excess <= OVERFLOW_TOLERANCE_PX) continue
            val side = if (rightExcess >= leftExcess) "right" else "left"
            out.add(
                Fault(
                    FAULT_OFFSCREEN_OVERFLOW,
                    "child '${c.id}' (${c.kind}) bounds ${c.bounds.describe()} extend ${excess}px " +
                        "beyond the thread viewport ${s.viewport.describe()} on the $side",
                    RepairKind.NONE,
                    subject = c.id
                )
            )
        }
    }

    /** (d) More than one thinking tab rendered for a single
     *  turn. The stale-episode shape (a settled turn's episode
     *  still live, painting a second tab) is STATE: draining
     *  the settled episodes is the repair. */
    private fun checkDuplicateThinking(s: Snapshot, out: MutableList<Fault>) {
        if (s.thinkingTabsInTurn <= 1) return
        val ids = if (s.thinkingEpisodeIds.isNotEmpty()) {
            " (episode ids: ${s.thinkingEpisodeIds.joinToString(", ")})"
        } else {
            ""
        }
        out.add(
            Fault(
                FAULT_DUPLICATE_THINKING,
                "this turn rendered ${s.thinkingTabsInTurn} thinking tabs$ids — one turn keeps exactly one",
                RepairKind.DRAIN_STALE_EPISODES,
                subject = if (s.turnId.isNotEmpty()) s.turnId else "turn",
                count = s.thinkingTabsInTurn
            )
        )
    }

    /** (e) Steps still in state "running" after their turn
     *  has ended. STATE: settling the named steps is the
     *  repair. Mid-turn running steps are legitimate and
     *  never faulted.
     *
     *  vc94 Defect 2: ONE aggregated fault per turn end,
     *  however many steps hung — the culprit is the turn
     *  end that left them, not each step. A single hung
     *  step keeps the vc92 evidence sentence exactly; many
     *  hung steps are named in one evidence with the count.
     *  The subject is the sorted id set, so the same set
     *  re-measured is the same defect identity. */
    private fun checkHungSteps(s: Snapshot, out: MutableList<Fault>) {
        if (!s.turnEnded) return
        val hung = s.steps.filter { it.state == "running" }
        if (hung.isEmpty()) return
        val evidence = if (hung.size == 1) {
            "step '${hung[0].id}' ('${hung[0].title}') is still in state 'running' after the turn ended"
        } else {
            "${hung.size} steps are still in state 'running' after the turn ended: " +
                hung.joinToString(", ") { "'${it.id}' ('${it.title}')" }
        }
        out.add(
            Fault(
                FAULT_HUNG_STEP,
                evidence,
                RepairKind.SETTLE_HUNG_STEPS,
                subject = hung.map { it.id }.sorted().joinToString(","),
                count = hung.size
            )
        )
    }

    // ---------------- the content post-condition (E-S2 seam (i)) ----------------

    /**
     * Content checks over the EPISODE MODEL — run where a
     * turn's episodes settle, before (and regardless of) any
     * view. Two fault classes, both CODE defects (the producer
     * coerced a no-value into text, or emitted a collapsed
     * shape): named exactly, reported as defects, never
     * healed over and never silently dropped.
     *  - a thinking body, or a step's title / tell / detail /
     *    target, that is the literal string "null" (audit E-1's
     *    species — the title guard existed; the body and the
     *    step fields were never guarded);
     *  - a thinking body shaped one word per line (many lines,
     *    ~one word each) — the content form of the collapse
     *    the layout check catches in measured widths.
     */
    fun inspectContent(episodes: List<EpisodeSnap>): List<Fault> {
        val out = mutableListOf<Fault>()
        for (e in episodes) {
            if (e.kind == "thinking") {
                val body = e.text.trim()
                if (body == "null") {
                    out.add(
                        Fault(
                            FAULT_NULL_CONTENT,
                            "thinking episode '${e.id}' body is the literal string \"null\" — " +
                                "a coerced no-value carried as her reasoning",
                            RepairKind.NONE,
                            subject = "${e.id}:body"
                        )
                    )
                    continue
                }
                val lines = e.text.lines().filter { it.isNotBlank() }
                if (lines.size >= ONE_WORD_MIN_LINES) {
                    val words = lines.sumOf { ln -> ln.split(Regex("\\s+")).count { w -> w.isNotEmpty() } }
                    // Average <= 1.5 words per line, in integer math.
                    if (words >= ONE_WORD_MIN_WORDS && words * 2 <= lines.size * 3) {
                        out.add(
                            Fault(
                                FAULT_ONE_WORD_PER_LINE,
                                "thinking episode '${e.id}' body is shaped one word per line in the " +
                                    "content itself: ${lines.size} lines carrying $words words",
                                RepairKind.NONE,
                                subject = e.id
                            )
                        )
                    }
                }
            } else if (e.kind == "step") {
                val fields = listOf(
                    "title" to e.title, "tell" to e.tell,
                    "detail" to e.detail, "target" to e.target
                )
                for ((field, value) in fields) {
                    if (value.trim() == "null") {
                        out.add(
                            Fault(
                                FAULT_NULL_CONTENT,
                                "step '${e.id}' field '$field' is the literal string \"null\" — " +
                                    "a coerced no-value carried as step content",
                                RepairKind.NONE,
                                subject = "${e.id}:$field"
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    /** The content pass: detect, then report through the
     *  [DefectLedger] (vc94 Defect 2) — a content defect is
     *  told once when it appears and once when it clears,
     *  never once per settle of the same episodes. */
    fun runContentPass(episodes: List<EpisodeSnap>): PassResult {
        val faults = inspectContent(episodes)
        val (appeared, cleared) = defectLedger.diff("content", faults, emptyList())
        for (f in appeared) reporter?.defect(defectLine(f))
        for (f in cleared) reporter?.defect(defectClearedLine(f))
        return PassResult(faults, emptyList(), faults)
    }

    // ---------------- BUILD 67: the wall-narration pass ----------------

    /**
     * The wall-narration check (BUILD 67): a settled turn's
     * answer is read against the probes that stood PARKED
     * when the turn ran ([parkedKinds] — under BUILD 67,
     * the wall kinds on the chat's park record; SO-168-2
     * deleted the park entire, and production now feeds
     * this pass no parked kinds — the parked-kind leg is
     * inert in production and the quoted-form leg below
     * is the live one). The park line itself was
     * the one legal form; an answer that instead carries the
     * wall's full narration again — the report's own opening
     * ("I stopped on that one:") over a parked kind's wall,
     * or the retired quoted-system-text shape ("What the
     * system said") for ANY kind — is the repeat fault: the
     * same drainable family as DUPLICATE_THINKING, a CODE
     * defect (the producer re-narrated instead of parking),
     * named exactly and reported once through the ledger.
     * Pure.
     */
    fun inspectWallNarration(answerText: String, parkedKinds: Set<String>): List<Fault> {
        if (answerText.isBlank()) return emptyList()
        val out = mutableListOf<Fault>()
        if (answerText.contains("What the system said")) {
            out.add(
                Fault(
                    FAULT_WALL_NARRATION_REPEAT,
                    "the turn's answer carries the retired quoted-system-text form (\"What the system said\") — " +
                        "a wall renders as one plain line in her own words, never as quoted system text",
                    RepairKind.NONE,
                    subject = "quoted-system-text"
                )
            )
        }
        if (parkedKinds.isNotEmpty() && answerText.contains("I stopped on that one:")) {
            for (kind in parkedKinds.sorted()) {
                out.add(
                    Fault(
                        FAULT_WALL_NARRATION_REPEAT,
                        "the turn's answer re-narrates the wall for parked probe kind '$kind' " +
                            "instead of the one park line — the probe was already parked and re-probes only on his word",
                        RepairKind.NONE,
                        subject = kind
                    )
                )
            }
        }
        return out
    }

    /** The wall-narration pass: detect, then report through
     *  the ledger under its own family — told once when it
     *  appears, once when it clears. */
    fun runWallNarrationPass(answerText: String, parkedKinds: Set<String>): PassResult {
        val faults = inspectWallNarration(answerText, parkedKinds)
        val (appeared, cleared) = defectLedger.diff("wallnarration", faults, emptyList())
        for (f in appeared) reporter?.defect(defectLine(f))
        for (f in cleared) reporter?.defect(defectClearedLine(f))
        return PassResult(faults, emptyList(), faults)
    }

    // ---------------- the pass ----------------

    /**
     * One full pass over [snapshot]: detect, then per fault —
     * state-repairable faults go through [steps] and are
     * reported healed ONLY when the repair actually landed
     * (a repair that does not land escalates to a defect
     * report, never a healed claim); code defects are named
     * exactly and reported as defects. Reporting goes through
     * the installed [Reporter]; with none installed the
     * result still carries every fault (nothing is hidden).
     */
    fun runPass(snapshot: Snapshot, steps: StepsSeam?): PassResult {
        val faults = inspect(snapshot)
        val healed = mutableListOf<Fault>()
        val defects = mutableListOf<Fault>()
        // Hung steps settle in ONE seam call (all named ids).
        val hung = faults.filter { it.repairKind == RepairKind.SETTLE_HUNG_STEPS }
        val settledIds: Set<String> = if (hung.isNotEmpty() && steps != null) {
            try {
                steps.settleRunningSteps(snapshot.steps.filter { it.state == "running" }.map { it.id }).toSet()
            } catch (e: Exception) {
                emptySet()
            }
        } else {
            emptySet()
        }
        val runningIds = snapshot.steps.filter { it.state == "running" }.map { it.id }
        var drainTried = false
        var drainLanded = false
        // vc94 Defect 2: this loop CLASSIFIES — it does not
        // emit defect lines. Defect telling goes through the
        // DefectLedger diff after the loop (once on
        // appearance, once on clearing, silent while
        // unchanged); the per-fault line text, including an
        // escalation's "did not land" suffix, is composed
        // here and keyed by identity for the diff to use.
        // Healed lines stay per-event, emitted where the
        // repair lands.
        val defectLines = mutableMapOf<String, String>()
        for (f in faults) {
            when (f.repairKind) {
                RepairKind.NONE -> {
                    defects.add(f)
                    defectLines[f.identity] = defectLine(f)
                }
                RepairKind.DRAIN_STALE_EPISODES -> {
                    if (!drainTried) {
                        drainTried = true
                        drainLanded = try {
                            steps?.drainStaleEpisodes() == true
                        } catch (e: Exception) {
                            false
                        }
                    }
                    if (drainLanded) {
                        healed.add(f)
                        reporter?.healed(healedLine(f, "I cleared the stale episode out of the live feed, so the turn keeps the one tab it settled with."))
                    } else {
                        defects.add(f)
                        defectLines[f.identity] = defectLine(f) + " I tried clearing the stale episode from inside the app and it did not land."
                    }
                }
                RepairKind.SETTLE_HUNG_STEPS -> {
                    // vc94: the fault is the ONE aggregated
                    // turn-end fault (see checkHungSteps), so
                    // the verdict is over the whole set the
                    // seam was handed: healed iff every step
                    // left running was settled. (The pre-vc94
                    // code parsed a step id back out of the
                    // evidence string per fault — with one
                    // fault per step that was exact; with the
                    // aggregate it would have healed on the
                    // first settled id and hidden the rest.)
                    if (runningIds.isNotEmpty() && settledIds.containsAll(runningIds)) {
                        healed.add(f)
                        reporter?.healed(healedLine(f, "I settled that step where it stood, so nothing is left spinning over a finished turn."))
                    } else {
                        defects.add(f)
                        defectLines[f.identity] = defectLine(f) + " I tried settling the step from inside the app and it did not land."
                    }
                }
            }
        }
        val (appeared, cleared) = defectLedger.diff("layout", defects, healed)
        for (f in appeared) reporter?.defect(defectLines[f.identity] ?: defectLine(f))
        for (f in cleared) reporter?.defect(defectClearedLine(f))
        return PassResult(faults, healed, defects)
    }

    /** The turn-end entry the coordinator's hook calls (after
     *  rendering settles): capture, then run. Null capture =
     *  no pass, null result. */
    fun runTurnEndPass(source: SnapshotSource, steps: StepsSeam?): PassResult? {
        val snap = try {
            source.capture()
        } catch (e: Exception) {
            null
        } ?: return null
        return runPass(snap, steps)
    }

    /** The LAYOUT READ-BACK entry (audit E-S2 seam (ii)) —
     *  the same pass under the name its hook carries: the
     *  coordinator calls this after the chat render attaches
     *  the episode views, posted on the rendered thread view
     *  so layout has settled before the capture reads it. */
    fun runLayoutReadBack(source: SnapshotSource, steps: StepsSeam?): PassResult? =
        runTurnEndPass(source, steps)

    // ---------------- chat lines (her voice, exact tells) ----------------

    fun healedLine(f: Fault, whatSheDid: String): String =
        "I caught a problem in my own display and fixed it — ${f.tell()}. $whatSheDid"

    fun defectLine(f: Fault): String =
        "I found a defect in my own display that I can't fix from inside the app — it needs the next build, named exactly: ${f.tell()}."

    /** The clearing tell (vc94 Defect 2): a defect she named
     *  before is gone — told once, with the same exact name
     *  + last measured evidence she named it with, so the
     *  pair of lines brackets the defect's whole life. */
    fun defectClearedLine(f: Fault): String =
        "An update on a defect I named in my own display: ${f.tell()} — it is not there any more."
}
