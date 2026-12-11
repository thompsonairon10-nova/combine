package com.nova.agent

/**
 * NovaHisRow — the pure layout arithmetic of HIS message row
 * (monitor Episode 34 fix lane, 2026-11-26; owner's fold-in
 * order, main chat 2026-11-26 04:29 EST: both Episode 34 fixes
 * ride the rebuild-door build).
 *
 * THE DEFECT THIS SEAM PINS. Build 78's appearance restructure
 * stands his bubble inside a horizontal row beside his icon
 * circle (NovaMainActivity.messageView): the row is
 * END-gravity, the body a WRAP_CONTENT selectable TextView
 * added FIRST, the circle (28dp, 8dp left margin) added
 * SECOND. A horizontal LinearLayout measures its children in
 * add order against a running total, so the body — measured
 * first — is capped only by the row's FULL width: a long
 * message's body measures up to the full row width, the row's
 * content then overflows by exactly the circle's share
 * (28 + 8 = 36dp), and the END-gravity layout anchors the
 * sequence from the right, pushing the body's left edge that
 * 36dp past the row's left edge, where the message item clips
 * it. His text starts 12dp inside the body (its side
 * padding), so every line loses 36 − 12 = 24dp at the left —
 * the first ~3 characters of every line, exactly his
 * screenshot (Episode 34: "…eduled job", "…ning now").
 * Before the restructure the body stood directly in the
 * vertical message wrap, whose width cap is the wrap's own
 * laid-out width — no overhang was possible.
 *
 * THE FIX THE NUMBERS SERVE. The body rides inside a bound
 * container in the row: a plain horizontal box with
 * LayoutParams(0, WRAP_CONTENT, weight 1f) and END gravity,
 * holding the body WRAP_CONTENT. The box is measured at
 * exactly the row's REMAINING space — [bodyCapPx] below — so
 * the body is measured against the space it will actually
 * get, wraps inside its bubble with its padding intact at
 * any length, and still hugs its text and stands END-aligned
 * beside the circle for short messages (the box carries no
 * background and no padding; it is invisible). The settled
 * form is unchanged: his colour fill, inkOn ink, his circle
 * at the side, END alignment, the stamp / edited / actions
 * rows untouched.
 *
 * This file is the row's PURE seam (no Android dependencies),
 * so the fixture drives the arithmetic host-side: the
 * construction's own numbers live here (the activity reads
 * the circle's size and margin from these constants, so the
 * pinned numbers cannot drift from the shipped ones), and
 * the two measures — the shipped measure that clipped and
 * the bound measure that cannot — are stated as functions
 * the fixture sweeps.
 */
object NovaHisRow {

    /** His icon circle's size beside his messages, in dp —
     *  the settled appearance form. */
    const val CIRCLE_DP = 28

    /** The circle's left margin inside the row, in dp. */
    const val CIRCLE_MARGIN_DP = 8

    /** His bubble's side padding, in dp — the inset his text
     *  stands inside the fill (the measure the clip ate). */
    const val BODY_PAD_H_DP = 12

    /** The row space the circle's side reserves, in px: the
     *  circle plus its margin — the share the shipped measure
     *  forgot to reserve before measuring the body. */
    fun reservedPx(circlePx: Int, marginPx: Int): Int = circlePx + marginPx

    /** The width the SHIPPED (base) construction caps the
     *  body's measure at: the row's full width — the body is
     *  measured first, against a running total of zero. */
    fun baseBodyCapPx(rowWidthPx: Int): Int = rowWidthPx

    /** The width the FIXED construction caps the body's
     *  measure at: the row's width minus the circle's
     *  reserved share — the bound box's exact width. Never
     *  negative. */
    fun bodyCapPx(rowWidthPx: Int, circlePx: Int, marginPx: Int): Int =
        maxOf(0, rowWidthPx - reservedPx(circlePx, marginPx))

    /** A WRAP_CONTENT body's measured width under a cap: its
     *  desired width, or the cap when the text wants more
     *  (the text then wraps inside the body). */
    fun bodyWidthPx(desiredPx: Int, capPx: Int): Int = minOf(desiredPx, capPx)

    /** The body's left edge when the row's sequence is
     *  anchored from the RIGHT (END gravity): the row's right
     *  edge, minus the circle's reserved share, minus the
     *  body's measured width. Negative means the body spills
     *  past the row's left edge. */
    fun bodyLeftPx(rowWidthPx: Int, circlePx: Int, marginPx: Int, bodyWidthPx: Int): Int =
        rowWidthPx - reservedPx(circlePx, marginPx) - bodyWidthPx

    /** How much of his TEXT the item's left edge clips, in
     *  px: the body's spill past the edge, less the body's
     *  own left padding (the padding is inside the fill, so
     *  the first [padPx] of spill eats padding, not words).
     *  Zero when the text stands whole. */
    fun textClipPx(bodyLeftPx: Int, padPx: Int): Int = maxOf(0, -(bodyLeftPx + padPx))
}
