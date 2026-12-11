package com.nova.agent

import org.json.JSONObject

/**
 * NovaLayoutState — the single source of layout truth for the
 * V14 docked shell (INTERFACE-V14.md, W2). Pure logic: no
 * Android UI dependencies beyond org.json, so every function
 * here is fixture-pinnable host-side.
 *
 * Panels: "left" (chats/nav) — the one remaining dock.
 * Each panel carries open/closed + a size in dp.
 * Defaults: left 272dp. Clamps: left 180..340
 * (dp, before density). vc66 "CLONE IT" (owner, 2026-11-17
 * 03:22 EST): the defaults and drag minimums/maximum are
 * the approved prototype's (nova-touch.html: drawer opens
 * at min(272, 80%W) and drags 180..86%W). The side MAXes stay stored-size
 * clamps — the fitted display is capped by fit()'s chat
 * minimum, which is how the prototype's %-of-width maxima
 * are expressed in this stored-size model.
 * vc73 Amendment 9 (owner order 2026-11-18 04:52 EST): the
 * RIGHT (preview) dock is REMOVED with the right-side panel
 * — its state, clamps and fit legs are deleted here; a
 * persisted "right" entry in an old layout state is simply
 * never read again.
 * vc107 (owner amendment 2026-11-19 20:01 EST): the BOTTOM
 * (terminal) dock is REMOVED ENTIRE with the terminal
 * panel — builds and commands show in chat only. Its state,
 * clamps (including vc104's usable-minimum floor, which
 * retires with the panel), fit leg and
 * persisted size are deleted here, by the same form as the
 * right dock's removal: a persisted "bottom" entry in an
 * old layout state is simply never read again. With no
 * bottom dock, [fit] divides WIDTH only — the chat column
 * keeps the row's whole height, and the chat bar's seat
 * never moves (the layout law stands untouched).
 *
 * Chat survival (FIX-A): [fit] is a display-time computation
 * that never mutates the stored state. It reserves
 * [CHAT_MIN_W] dp of width for the chat whenever the
 * available box can hold it, scaling the open side dock
 * down proportionally, so the
 * chat can never be squeezed to zero by the panels alone.
 *
 * vc66 shell additions (owner directive: "Make it mobile
 * style — make it easy for people"):
 *  - F2 grab targets: [GRAB_SIDE_DP] / [GRAB_BOTTOM_DP] are
 *    the TOUCH sizes of the dock drag handles. The visual
 *    grip pills stay SMALL (owner law: small grips — 8dp in
 *    every panel); only the invisible grab area around each
 *    divider grows to thumb size. The drag model is the
 *    prototype's plain live clamp (see the F2 drag-model
 *    note at the work-width section): no snap gestures.
 *    (vc94 Order 10, owner 2026-11-19: the LEFT handle is
 *    removed — the left panel keeps its set size and can no
 *    longer be dragged; [GRAB_SIDE_DP] stands as the
 *    constant of record for the retired strip. vc107: the
 *    BOTTOM handle is removed with the terminal dock
 *    entire; [GRAB_BOTTOM_DP] likewise stands as the
 *    constant of record for the retired strip — no live
 *    handle reads either constant.)
 *  - F3 work dock: REMOVED in vc73 Amendment 9 with the
 *    work panel itself (see the removal note above).
 *  - F4 chrome: [floatingLogoVisible] is the floating
 *    logo's pure visibility predicate. Form of record is
 *    the owner's approved prototype (2026-11-17,
 *    layout-preview/nova-touch.html renderPanels): the
 *    logo lives with the chat and HIDES while any side
 *    panel is open — it never sits over a panel. (This
 *    supersedes the v14 work-split re-centring considered
 *    earlier in this track; the prototype governs.)
 *
 * Persistence: [encode]/[decode] convert to/from a JSONObject;
 * the activity (NovaMainActivity) wires the read/write against
 * NovaStore's settings under the key `layout.panels.v1`. This
 * object never touches NovaStore itself.
 */
object NovaLayoutState {

    const val LEFT = "left"
    // vc107: the BOTTOM panel id, its default, and its
    // clamps (with vc104's usable-minimum floor) are
    // REMOVED with the terminal dock — no bottom panel
    // exists to name, size, or clamp.

    const val LEFT_DEFAULT = 272

    const val LEFT_MIN = 180
    const val LEFT_MAX = 340

    /** Minimum chat width [fit] reserves whenever the
     *  available width can hold it (availW >= CHAT_MIN_W). */
    const val CHAT_MIN_W = 140

    /** Minimum chat-column height the shell reserves
     *  whenever the available height can hold it
     *  (availH >= CHAT_MIN_H). vc107: [fit] no longer
     *  divides height (the bottom dock that yielded to
     *  this reserve is removed); the constant stands as
     *  the shell's record of the chat column's minimum. */
    const val CHAT_MIN_H = 160

    /** vc66 F2: TOUCH width (dp) of a SIDE dock's drag
     *  handle — the grab strip centred on the divider, in
     *  the owner's approved prototype form (2026-11-17,
     *  layout-preview/nova-touch.html: .grab.on is 26px wide
     *  carrying a small 4x44px pill). 26dp supersedes this
     *  charter's earlier 32–40dp band by the owner's ruling
     *  (the prototype is the reference of record): a clearly
     *  grabbable strip, still slim enough to read as a
     *  divider, with the visual pill at 4dp (small grips).
     *  One constant for the side (shell) handle, so no handle
     *  can quietly shrink back
     *  to the old 12dp strip. */
    const val GRAB_SIDE_DP = 26

    /** vc66 F2: TOUCH height (dp) of the BOTTOM dock's drag
     *  handle — the grab strip centred on the top divider,
     *  prototype form (.tgrab is 24px tall carrying a 44x4px
     *  pill). The visual pill inside it is 44x4dp.
     *  vc107: the bottom dock and its handle are REMOVED;
     *  this stands as the constant of record for the retired
     *  strip (the [GRAB_SIDE_DP] precedent) — nothing reads
     *  it. */
    const val GRAB_BOTTOM_DP = 24

    /** One panel's state: open/closed + size in dp. */
    data class Panel(var open: Boolean, var sizeDp: Int)

    /** The whole layout state — one [Panel] per dock.
     *  vc107: the left dock is the only dock; the bottom
     *  (terminal) panel's seat is removed entire. */
    class State(
        val left: Panel
    ) {
        fun panel(id: String): Panel = when (id) {
            LEFT -> left
            else -> throw IllegalArgumentException("unknown panel: $id")
        }

        fun copy(): State = State(
            Panel(left.open, left.sizeDp)
        )
    }

    /** The shipped default: every dock closed at its default size. */
    fun defaults(): State = State(
        Panel(false, LEFT_DEFAULT)
    )

    /** The live state the shell renders from. Mutated only
     *  through the live helpers below (or wholesale replacement
     *  by the activity after a persisted decode). */
    @Volatile
    var current: State = defaults()

    // ---------- pure functions (fixture-pinnable) ----------

    /** Clamp a size for [panel] into its chartered range. */
    fun clamp(panel: String, dp: Int): Int = when (panel) {
        LEFT -> dp.coerceIn(LEFT_MIN, LEFT_MAX)
        else -> dp
    }

    /** A NEW state with [panel] flipped open/closed; the input
     *  state is never mutated. */
    fun toggle(state: State, panel: String): State {
        val s = state.copy()
        val p = s.panel(panel)
        p.open = !p.open
        return s
    }

    /** True when at least one dock is open. */
    fun anyOpen(state: State): Boolean =
        state.left.open

    /** True when every dock is open. */
    fun allOpen(state: State): Boolean =
        state.left.open

    /**
     * Fit [state] into an available box of [availW] x [availH]
     * dp, returning a NEW state holding the FITTED sizes (the
     * input is never mutated — fitting is a display-time
     * computation; the stored user sizes and open flags stay
     * exactly as the user set them, so reopening a panel or
     * rotating to a wider space restores it in full).
     *
     * Guarantees:
     * (1) No fitted size is ever negative.
     * (2) Chat width >= [CHAT_MIN_W] whenever availW >=
     *     [CHAT_MIN_W]: the open side docks share at most
     *     availW - CHAT_MIN_W, scaled down PROPORTIONALLY
     *     toward 0 so their relative
     *     proportions survive. When availW < CHAT_MIN_W the
     *     docks fit to 0 and the chat takes the whole width.
     * (3) vc107: HEIGHT IS NOT DIVIDED. The bottom dock
     *     whose fitted height capped at availH - CHAT_MIN_H
     *     (floored, vc104 Scope A, at its usable minimum) is
     *     removed with the terminal panel; the chat column
     *     takes the row's whole height. [availH] stays in
     *     the signature — the shell's call form is unchanged
     *     — and is simply no longer consumed here.
     * (4) When space is ample (the open docks already leave
     *     the chat its minimum), fitted == stored sizes
     *     exactly (after the same clamp normalisation the
     *     old fit applied; stored sizes set through the live
     *     doors are always in-clamp, so this is identity).
     * (5) A panel fitted to 0 is marked closed in the FITTED
     *     copy only, so the shell renders it closed; its
     *     stored open flag and size are untouched.
     *
     * Shell contract (unchanged): NovaMainActivity's
     * applyLayoutState() calls fit(current, availW, availH)
     * and reads fitted.left .open + .sizeDp —
     * this signature and that read form are preserved.
     */
    fun fit(state: State, availW: Int, availH: Int): State {
        val s = state.copy()
        // Normalise stored sizes into their clamps first.
        s.left.sizeDp = clamp(LEFT, s.left.sizeDp)
        val w = availW.coerceAtLeast(0)
        // Width: the open side dock shares at most
        // w - CHAT_MIN_W; over that budget it scales down
        // (floor, so the fitted sum never
        // exceeds the budget and the chat keeps its minimum).
        var totalOpen = 0
        if (s.left.open) totalOpen += s.left.sizeDp
        val allowedW = if (w >= CHAT_MIN_W) w - CHAT_MIN_W else 0
        if (totalOpen > allowedW && totalOpen > 0) {
            if (s.left.open) {
                s.left.sizeDp =
                    ((s.left.sizeDp.toLong() * allowedW.toLong()) / totalOpen.toLong()).toInt()
            }
        }
        // Height: no leg — vc107 removed the only height
        // consumer (the bottom dock); the chat column takes
        // the whole row height.
        // (1) Never negative (defensive; the arithmetic above
        // already yields >= 0 from clamped sizes + budgets).
        if (s.left.sizeDp < 0) s.left.sizeDp = 0
        // (5) A panel fitted to 0 renders closed — fitted
        // copy only; the stored state is untouched.
        if (s.left.sizeDp == 0) s.left.open = false
        return s
    }

    // vc66 F2 drag model — PROTOTYPE FORM (owner "CLONE IT",
    // 2026-11-17 03:22 EST, supersedes this charter's earlier
    // snap/rest steer): the prototype's drag is a plain live
    // clamp — the panel follows the finger inside its
    // chartered range (clamp(), applied by setSize on every
    // move) and a release simply rests at the clamped size.
    // There is NO snap-shut gesture in the prototype: panels
    // close only through their toggles / in-out icons. The
    // snap helpers briefly added under the charter steer are
    // removed; nothing in the tree calls them.

    // ---------- vc66 F3: the work panel's docked width ----------
    // vc73 Amendment 9: this section's two width helpers are
    // REMOVED with the work panel — nothing sizes a work dock
    // any more.

    // ---------- vc66 F4: floating chrome (pure) ----------

    /** True when the SIDE dock (left) is open in [state].
     *  (vc73 Amendment 9: the right dock is removed; vc107:
     *  the bottom dock is removed — the left dock is the
     *  only dock.) */
    fun anySideOpen(state: State): Boolean = state.left.open

        // vc131 (build 65 freeze): floatingLogoVisible /
    // floatingLogoImageBottom / chatTopClearance are
    // RETIRED with the floating overlay itself — the mark
    // stands in the top bar's flow now, the thread's top
    // inset is the plain 12dp gap, and no clearance
    // geometry remains to compute. The fixtures that drove
    // these symbols are re-pinned at the freeze (parent
    // sign-off, 2026-11-23).

    /** Encode a state for NovaStore persistence. vc107:
     *  only the left dock is encoded — the bottom dock's
     *  persisted size state is removed with the panel. */
    fun encode(state: State): JSONObject {
        fun enc(p: Panel): JSONObject =
            JSONObject().put("open", p.open).put("size", p.sizeDp)
        return JSONObject()
            .put(LEFT, enc(state.left))
    }

    /** Decode a persisted state; null / partial / corrupt input
     *  falls back per-panel to the defaults, and every size is
     *  clamped into its chartered range.
     *
     *  vc104 Scope C (owner, 2026-11-19 18:24 EST — "it
     *  should come out regular"): the LEFT panel's size is
     *  normalised to [LEFT_DEFAULT] at decode — the left
     *  drag handle was removed in vc94, so a stored custom
     *  width is pre-vc94 residue; ignoring it here makes
     *  the stored record itself regular, rewritten at
     *  the default size on the next persist. Open flags are untouched.
     *  vc107: a persisted "bottom" entry (the removed
     *  terminal dock's open flag + size) is simply never
     *  read again — the vc73 "right"-entry precedent — and
     *  drops out of the stored record on the next persist,
     *  since [encode] no longer writes it. */
    fun decode(json: JSONObject?): State {
        val d = defaults()
        if (json == null) return d
        fun dec(id: String, fallback: Panel): Panel {
            val o = json.optJSONObject(id) ?: return Panel(fallback.open, fallback.sizeDp)
            return Panel(
                o.optBoolean("open", fallback.open),
                clamp(id, o.optInt("size", fallback.sizeDp))
            )
        }
        val decodedLeft = dec(LEFT, d.left)
        return State(
            Panel(decodedLeft.open, LEFT_DEFAULT)
        )
    }

    // ---------- live helpers (the shell's mutation doors) ----------

    fun isOpen(panel: String): Boolean = current.panel(panel).open

    fun sizeDp(panel: String): Int = current.panel(panel).sizeDp

    fun togglePanel(panel: String) {
        current = toggle(current, panel)
    }

    fun setOpen(panel: String, open: Boolean) {
        current.panel(panel).open = open
    }

    /** Set a panel's size, clamped into its chartered range. */
    fun setSize(panel: String, dp: Int) {
        current.panel(panel).sizeDp = clamp(panel, dp)
    }
}

/**
 * NovaComposerLock — the vc67 structural form of the chat-bar
 * invariant (owner law; origin: his approval of the touchable
 * prototype, layout-preview/nova-touch.html — "that's what I
 * want: the panel resize not the chat bar"; sharpest form
 * 2026-11-17 06:24 EST against his own v15.2.9 screenshots,
 * where the panel-open state rendered the composer as a tall
 * stretched card).
 *
 * The prototype's mechanics: the bottom dock bar is flex:none
 * at a fixed height (.comp height 50px) and every panel
 * resizes in the space around it. The native form: the
 * composer strip (files pill + model bar + composer) is a
 * direct child of the FACE column, below the dock row, and
 * its rect is a function of the FACE geometry and the strip's
 * own height ONLY:
 *
 *   stripRect(faceW, faceH, stripH, bottomClearance)
 *     = [0, faceH - clearance - stripH, faceW, faceH - clearance]
 *
 * Panel state is NOT a parameter — that absence is the
 * structural claim, and it is executable: Vc67ChatBarFixture
 * runs scripted NovaLayoutState panel sequences (open /
 * close / resize every dock, incl. the v15.2.9 panel-open
 * state) and asserts this rect is byte-identical before and
 * after each step, in both themes. The layout side matches:
 * the row above the strip carries the column's weight, so it
 * yields exactly the strip's height; composerLp's margins
 * are written once at build and no panel path writes them
 * again (the same fixture audits every layout path that
 * names the strip and shows each is read-only after build).
 *
 * Pure arithmetic — no Android types — so the host fixture
 * exercises the production function itself.
 */
object NovaComposerLock {
    /** The strip rect [left, top, right, bottom] in face
     *  coordinates. bottomClearance is the face column's
     *  bottom padding (the system-bar clearance the chrome
     *  already applies); it is a face property, never a panel
     *  property. */
    fun stripRect(faceW: Int, faceH: Int, stripH: Int, bottomClearance: Int): IntArray =
        intArrayOf(0, faceH - bottomClearance - stripH, faceW, faceH - bottomClearance)
}
