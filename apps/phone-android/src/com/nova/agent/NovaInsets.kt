package com.nova.agent

/**
 * NovaInsets — F1 (vc66, owner's A16 screenshots, 2026-11-17):
 * the ONE pure decision for bottom clearance under targetSdk 35
 * edge-to-edge. Pure ints in, ints out — no Android types — so
 * the decision is fixture-pinnable host-side
 * (Vc66InsetsFixture) and every surface calls THIS instead of
 * re-deriving its own inset arithmetic.
 *
 * The defect it closes: the vc59 tab bar carried the system
 * navigation-bar inset in its own bottom padding; layout ruling
 * L2 removed the tab bar and the inset was never re-homed. The
 * face column padded its bottom by the IME inset ONLY (vc61
 * H5), so with the keyboard down every bottom control in the
 * column — the chat composer stack, the docked panels' bottom
 * edges (incl. the left dock's gear / Search / pencil row), the
 * bottom (terminal) dock, every screenBox page — ended flush at
 * the raw screen bottom, under the navigation bar. Surfaces
 * built OUTSIDE the column (the slide-over drawer, the Her and
 * Monitor overlays, the login gate) each needed the same
 * decision at their own root.
 *
 * The law, per surface:
 *  - IME down: bottom clearance is the system bottom inset —
 *    nothing interactive sits under the navigation bar.
 *  - IME up: the IME rules. Its inset is measured from the
 *    screen bottom and already covers the nav strip, so the
 *    clearance is the MAX of the two — never their sum (a sum
 *    would double-count the strip and float the composer).
 *  - No insets at all (both 0): clearance is 0 — the shipped
 *    geometry is restored exactly, never a double pad.
 *
 * Surfaces wired to this decision (NovaMainActivity /
 * NovaLogin): the face column, the slide-over drawer, the Her
 * overlay, the Monitor overlay, the login gate shell.
 * (vc73 Amendment 9: the work panel that also read these
 * insets is removed; see work/track-VC66-INSETS.md for the
 * historical wiring.)
 */
object NovaInsets {

    /**
     * The bottom padding (px) a full-height surface root takes
     * so its bottom controls clear the system bars: the larger
     * of the navigation-bar inset and the IME inset, floored
     * at 0 (captured insets are never negative in practice; the
     * floor keeps the decision total for any host-side input).
     */
    fun bottomClearance(sysBottomInset: Int, imeBottom: Int): Int =
        maxOf(0, sysBottomInset, imeBottom)

    /**
     * The same decision for a surface that carries its own
     * designed bottom padding ([basePx], e.g. the login shell's
     * 24dp): the inset may only ever GROW that padding, never
     * shrink it — effective padding is max(base, clearance).
     */
    fun bottomPadding(sysBottomInset: Int, imeBottom: Int, basePx: Int): Int =
        maxOf(basePx, bottomClearance(sysBottomInset, imeBottom))
}
