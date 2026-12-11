package com.nova.agent

/**
 * BUILD 29 LEG 3 — FACE FIX (owner order, 2026-12-02 14:29
 * EST, from his screenshot of build 28's fresh chat; his
 * words: "My logo the very first one should only come out
 * till the first message. And the second one remove it.
 * The chat bar should be in the middle of the screen until
 * I send the first message").
 *
 * The pure state rule of the chat's opening face — the one
 * decision NovaMainActivity renders (refreshOpeningFace on
 * every renderChat reconcile, show() on every screen
 * switch):
 *
 *  - THE FIRST LOGO — the top bar's centre mark (the 68dp
 *    ImageView fed by the nova-header-mark.png asset, the
 *    cabinet's door) — stood ONLY while the chat on screen
 *    was empty under build 29's rule (the first message
 *    retired it to INVISIBLE, its seat held). BUILD 31
 *    §LOGO-OVER-FLOW (owner's 👍 on the preview, 2026-12-02
 *    20:49 EST) SUPERSEDES the retiring rule: the mark
 *    FLOATS at the top of the chat at ALL times — fresh and
 *    running — over the steps and messages, the thread
 *    flowing underneath it behind the V14 fade scrim (the
 *    bar already floats at root level, vc216 §OVERLAY; the
 *    scrim already stands in the thread host). So
 *    [State.logoShown] is simply "on the chat screen", and
 *    [State.logoSeatHeld] is retired to a pinned false (the
 *    seat is always the drawn mark on chat; off the chat
 *    screen the mark is GONE, as show() has always driven
 *    it). Every seat derived from the bar — the under-logo
 *    zone, the chat overlay inset, the menu card — stands
 *    exact, unchanged.
 *  - THE SECOND LOGO — the opening banner's hero tile
 *    (NovaUi.logoTile at 72dp, radius 20, standing above
 *    the "Nova AI" name in the banner) — is REMOVED: it is
 *    not built at all anymore. [State.heroBuilt] is false
 *    in every state, pinned here so the removal is a
 *    tested fact and not just an absence. The banner keeps
 *    the rest of its build whole: his icon's top row, the
 *    "Nova AI" name, the greeting by name.
 *  - THE CHAT BAR sits in the MIDDLE of the screen while
 *    the chat is empty (the opening spacer takes an equal
 *    share with the weight-1 dock row, so the composer
 *    strip lands at the vertical middle) and takes its
 *    standing place at the bottom from the first message
 *    on (spacer weight 0).
 *
 * The rule is a pure function of (onChat, chatEmpty) —
 * nothing latches: returning to a fresh (empty) chat
 * restores the opening state whole.
 */
object NovaOpeningFace {

    /** The rendered opening-face state.
     *  [logoShown] is the floating mark drawn — true at ALL
     *  times on the chat screen since build 31
     *  §LOGO-OVER-FLOW (fresh and running alike).
     *  [logoSeatHeld] is retired: pinned false in every
     *  state (build 29's INVISIBLE seat-hold is superseded;
     *  the render seam still reads the field, so the state
     *  shape stands). Off the chat screen the mark is GONE
     *  and holds nothing. */
    data class State(
        val opening: Boolean,
        val logoShown: Boolean,
        val logoSeatHeld: Boolean,
        val heroBuilt: Boolean,
        val bannerShown: Boolean,
        val barCentered: Boolean
    )

    fun state(onChat: Boolean, chatEmpty: Boolean): State {
        val opening = onChat && chatEmpty
        return State(
            opening = opening,
            logoShown = onChat,
            logoSeatHeld = false,
            heroBuilt = false,
            bannerShown = opening,
            barCentered = opening
        )
    }
}
