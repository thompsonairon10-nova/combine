package com.nova.agent


/**
 * NovaCheckpointRestore — vc206 Section F (owner's word,
 * 2026-11-30 06:52–06:54 EST): "When she does her loop I want
 * to see if she's have to roll back to the Snapshot I want to
 * see it say check point restore in the messages when she
 * have to use it" + the form steer: "Make it go across the
 * whole chat in Grey."
 *
 * VISIBILITY ONLY. This file builds no snapshot machinery and
 * restores nothing: it surfaces the restores her standing
 * roads already perform on her own motion —
 *  - the loop's rewind (NovaLoop.Guard.rollbackTo, wired in
 *    NovaChat's turn loop — the loop's recorded-step rollback;
 *    the loop holds no store rollback-save road of its own,
 *    and none is built here);
 *  - self-heal's save restores (NovaSelfHeal: the damaged-
 *    store rollback to her last good save, the verified-
 *    backup recovery, the pre-update rollback, the essential-
 *    settings restores) — her work service's fix-on-the-fly rides
 *    these same self-heal roads, so its restores surface here
 *    too.
 * A restore HE performs by hand (the Cabinet / Rollback page
 * tap) does not pass through here — his own act already shows.
 *
 * THE FORM (his word): the line is NOT a message bubble. It
 * is stored as a message of kind [KIND] and rendered by
 * NovaMainActivity.messageView as a full-width strip ACROSS
 * THE WHOLE CHAT — edge to edge of the message flow — in
 * GREY, standing apart from her bubbles and his: an event
 * marker in the thread, not a message from anyone. The strip
 * spec below is the one form every render reads, so the host
 * fixture pins the form here, at state level.
 *
 * The line's words: "Checkpoint restore" (his words) + what
 * was restored to — the save's name/stamp as her rollback
 * records carry it, or the loop step the turn rewound to.
 *
 * His 2026-11-26 removal of snapshots from the work loop
 * stands untouched: nothing here takes a snapshot, per-step
 * or otherwise.
 */
object NovaCheckpointRestore {

    /** The message kind the strip rides. Not "nova", not
     *  "note": no bubble, no stamp row, no actions row
     *  (NovaDeliver.messageActionsEligible admits only
     *  nova/user — a checkpoint strip is nobody's message). */
    const val KIND = "checkpoint"

    /** His words, verbatim, at the head of every strip. */
    const val HEAD = "Checkpoint restore"

    /** The strip's text: the head + what was restored to. */
    fun lineFor(what: String): String = "$HEAD — $what"

    // ---------- the strip form (pure spec, fixture-pinned) ----------

    /** Width: MATCH_PARENT (-1) — across the whole chat,
     *  edge to edge of the message flow. Never wrap-content:
     *  a strip that hugs its text would read as a bubble. */
    const val STRIP_WIDTH = -1

    /** The grey the strip wears, by mode. One grey family in
     *  both modes — mid-grey fill, ink chosen to read on it:
     *  soft white on the dark-mode grey, charcoal on the
     *  light-mode grey. */
    fun stripFill(dark: Boolean): Int =
        NovaTheme.checkpointRestoreFill(dark)

    fun stripInk(dark: Boolean): Int =
        NovaTheme.checkpointRestoreInk(dark)

    /** The strip's text size (sp) and vertical padding (dp):
     *  a divider's measure, smaller than a message body. */
    const val STRIP_TEXT_SP = 12.5f
    const val STRIP_PAD_V_DP = 7

    /** True when [kind] renders as the checkpoint strip. */
    fun isCheckpointKind(kind: String): Boolean = kind == KIND

    // ---------- the surfacing seam ----------

    /**
     * Land the strip in the chat message flow, at the moment
     * the restore happens. Rides NovaChat.appendMessage — the
     * one message-store funnel — so the strip stands in the
     * thread in time order, beside the work it interrupted.
     * Guarded whole: a strip that cannot land never takes the
     * restore (or the turn) down with it; the restore's own
     * journal lines stand regardless.
     */
    fun note(what: String) {
        try {
            NovaChat.appendMessage(KIND, lineFor(what))
        } catch (e: Exception) {
            // Visibility only — never a failure of the restore.
        }
    }
}
