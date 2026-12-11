package com.nova.agent

import android.view.ViewGroup
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaSettingsRollback — vc90 Change 6 (owner order
 * 2026-11-18 20:53 EST): a Rollback entry in Settings, its
 * own page. The app saves itself automatically as
 * timestamped saves; the page lists each save with its date
 * and time; he can delete a save; he can pick a save and
 * roll the app back to it.
 *
 * AUDIT (this build, against the shipped vc89 tree): the
 * machinery shipped complete and page-shaped — NovaStore
 * snapshots on every save (minute-bucketed, newest 20
 * kept), [NovaStore.snapshots] ("Snapshot list for the
 * Rollback page"), [NovaStore.deleteSnapshot] and
 * [NovaStore.restoreSnapshot] (which force-snapshots the
 * current body first, so a rollback is itself reversible) —
 * but NO Settings category and NO page existed: vc73
 * Amendment 13 deleted the page with the rest of the old
 * Settings furniture, and the index rebuilt since never
 * re-added the row. vc90 restores the page over the shipped
 * machinery; nothing about the store changes.
 */
object NovaSettingsRollback {

    // Armed-row state, keyed by snapshot timestamp so a
    // refresh re-render keeps the confirm under its own row.
    private var armedRestoreTs: Long = -1L
    private var armedDeleteTs: Long = -1L
    private var armedMoveTs: Long = -1L
    private var armedDetailsTs: Long = -1L

    /**
     * BUILD 69 (owner order 2026-11-24 01:54 EST): MOVE TO
     * VAULT — the save leaves this list and lives in the
     * vault as its own node (kind "rollback", folder
     * rollbacks/), its full stored body carried verbatim in
     * the note, so the state it holds is never lost. A MOVE,
     * not a copy: the snapshot file is deleted only after
     * the note stands filed and the index rebuilt; any
     * failure leaves the save exactly where it was.
     */
    fun moveSnapshotToVault(act: NovaMainActivity, ts: Long): Boolean {
        return try {
            val storeDir = NovaStore.currentFile()?.parentFile ?: return false
            val body = NovaStore.snapshotBody(act, ts) ?: return false
            val stamp = stampLine(ts)
            val noteBody = "# Rollback save — $stamp\n\n" +
                "Moved out of Settings › Rollback into the vault by his hand. " +
                "The save's full stored body stands below, verbatim — the state it holds is preserved whole.\n\n" +
                "```\n$body\n```\n"
            val state = NovaVaultNotes.stateJson(storeDir)
            val filed = NovaVaultNotes.fileNote(
                storeDir, state, "rollbackLedger", "rollbacks", "",
                "rollback-$ts", "rollback",
                "Rollback save $stamp",
                "Rollback save $stamp — moved to the vault from Settings › Rollback",
                "", "Settings › Rollback", noteBody, System.currentTimeMillis()
            )
            NovaVaultNotes.saveStateJson(storeDir, state)
            NovaMemoryVault.refreshIndex(storeDir)
            if (filed.outcome == NovaVaultNotes.Outcome.EDIT_KEPT) {
                // A note he edited stands in the way — his
                // bytes win; the save stays in the list.
                return false
            }
            NovaStore.deleteSnapshot(act, ts)
        } catch (e: Exception) {
            false
        }
    }

    /** The date+time line for one save. BUILD 66 (owner's
     *  word 2026-11-23 23:00 EST: "make the roll back in
     *  the Settings tab not military time change to real
     *  time"): the time renders 12-hour with AM/PM —
     *  yyyy-MM-dd h:mm a — the way he reads a clock.
     *  DISPLAY ONLY: the stored snapshot timestamps are
     *  epoch millis and do not change. This formatter is
     *  the Rollback page's own; NovaArchive.stampLine (the
     *  memory surfaces' rendering) keeps the 24-hour form
     *  and is named for the parent's ruling in the lane's
     *  FINAL-REPORT, not silently swept. Pure: the battery
     *  pins it. */
    fun stampLine(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd h:mm a", Locale.US).format(Date(ts))

    /** Human size line for one save. Pure. */
    fun sizeLine(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun rollbackPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        // vc130 (the approved Rollback form): the intro is a
        // card and every save is its own card — stamp, size,
        // its buttons and its armed confirm inside the card.
        val introCard = NovaScreens.v14Card(act, inner)
        NovaScreens.bodyText(act, introCard, "I save myself automatically — up to 20 timestamped saves are kept here, newest first. When another save is made, the oldest unpinned save is removed; pinned saves count toward the 20-save limit too. Pick a save to roll the app back to how things were then; rolling back first saves where you are now, so it can be undone from this same list. Pin a save to keep it at the top while it remains within the limit, or move it to your vault, where it lives as its own note.")
        val snaps = NovaStore.snapshots(act)
        if (snaps.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No saves yet. The first one lands the next time anything in the app changes and is saved.")
        }
        // BUILD 69: pinned saves stand at the TOP of the
        // list (each group newest first, as the store list
        // already runs).
        val ordered = snaps.filter { it.optBoolean("pinned", false) } + snaps.filter { !it.optBoolean("pinned", false) }
        for (s in ordered) {
            val ts = s.optLong("ts", 0)
            if (ts <= 0) continue
            val pinned = s.optBoolean("pinned", false)
            val card = NovaScreens.v14Card(act, inner)
            NovaScreens.bodyText(act, card, "Saved ${stampLine(ts)} · ${sizeLine(s.optLong("bytes", 0))}" + (if (pinned) " · Pinned" else ""), 14f)
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            // The FULL-DETAILS form (owner order 2026-11-26,
            // approved form): the save opens with its eight
            // fields (NovaSaveDetails) — what its record
            // holds, "not recorded" where it holds nothing.
            val details = NovaScreens.styledButton(act)
            details.text = "Details"
            details.setOnClickListener {
                armedDetailsTs = if (armedDetailsTs == ts) -1L else ts
                refresh()
            }
            row.addView(details)
            val restore = NovaScreens.styledButton(act)
            restore.text = "Roll back to this save"
            restore.setOnClickListener {
                armedRestoreTs = ts
                armedDeleteTs = -1L
                armedMoveTs = -1L
                refresh()
            }
            row.addView(restore, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            // BUILD 69: the PIN door — one tap, no arm (it is
            // reversible and harmless): a pinned save stands
            // at the top; the hard 20-save limit still applies.
            val pin = NovaScreens.styledButton(act)
            pin.text = if (pinned) "Unpin" else "Pin"
            pin.setOnClickListener {
                NovaStore.setSnapshotPinned(act, ts, !pinned)
                NovaJournal.logAction(if (pinned) "Unpinned a rollback save" else "Pinned a rollback save", "done")
                refresh()
            }
            row.addView(pin, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            // BUILD 69: the MOVE TO VAULT door — armed like
            // the other two, because the save leaves the list.
            val move = NovaScreens.styledButton(act)
            move.text = "Move to vault"
            move.setOnClickListener {
                armedMoveTs = ts
                armedRestoreTs = -1L
                armedDeleteTs = -1L
                refresh()
            }
            row.addView(move, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            val del = NovaScreens.styledButton(act)
            del.text = "Delete"
            del.setOnClickListener {
                armedDeleteTs = ts
                armedRestoreTs = -1L
                armedMoveTs = -1L
                refresh()
            }
            row.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            card.addView(row)
            if (armedDetailsTs == ts) {
                // The full-details form for this save: its
                // recorded why/belongs (the snapshot-meta
                // sidecar, carried on the list entry), its
                // last-done derived from the journal inside
                // its own saved body, and the family's real
                // rules for the rest. A field the record does
                // not hold renders "not recorded".
                val totalBytes = snaps.sumOf { it.optLong("bytes", 0) }
                val fields = NovaSaveDetails.rollbackFields(
                    why = s.optString("why", "").ifEmpty { null },
                    belongs = s.optString("belongs", "").ifEmpty { null },
                    lastDone = NovaSaveDetails.lastDoneFromBody(NovaStore.snapshotBody(act, ts)),
                    savedLine = stampLine(ts),
                    pinned = pinned,
                    sizeLine = sizeLine(s.optLong("bytes", 0)),
                    totalLine = sizeLine(totalBytes),
                    count = snaps.size
                )
                for ((label, value) in NovaSaveDetails.lines(fields)) {
                    NovaScreens.mutedText(act, card, "$label — $value")
                }
            }
            if (armedMoveTs == ts) {
                NovaScreens.bodyText(act, card, "Move the ${stampLine(ts)} save to your vault? It leaves this list and lives in the vault as its own note, its full contents carried with it.")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = NovaScreens.styledButton(act)
                yes.text = "Yes, move it"
                yes.setOnClickListener {
                    val ok = moveSnapshotToVault(act, ts)
                    armedMoveTs = -1L
                    NovaJournal.logAction("Moved a rollback save to the vault", if (ok) "done" else "failed")
                    NovaChat.surfaceNote(
                        if (ok) "Moved your ${stampLine(ts)} save into the vault — it stands there as its own note now."
                        else "That save could not be moved, so it stays in this list, untouched."
                    )
                    refresh()
                }
                confirmRow.addView(yes)
                val no = NovaScreens.styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    armedMoveTs = -1L
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                card.addView(confirmRow)
            }
            if (armedRestoreTs == ts) {
                NovaScreens.bodyText(act, card, "Roll back to ${stampLine(ts)}? Everything I hold now is saved first, so you can come back.")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = NovaScreens.styledButton(act)
                yes.text = "Yes, roll back"
                yes.setOnClickListener {
                    val ok = NovaStore.restoreSnapshot(act, ts)
                    armedRestoreTs = -1L
                    NovaJournal.logAction("Rolled back to a save", if (ok) "done" else "failed")
                    NovaChat.surfaceNote(
                        if (ok) "Rolled back to your ${stampLine(ts)} save. Where you were just now is saved at the top of Settings › Rollback if you want it back."
                        else "That save could not be read, so nothing was rolled back."
                    )
                    refresh()
                }
                confirmRow.addView(yes)
                val no = NovaScreens.styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    armedRestoreTs = -1L
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                card.addView(confirmRow)
            }
            if (armedDeleteTs == ts) {
                NovaScreens.bodyText(act, card, "Delete the ${stampLine(ts)} save?")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = NovaScreens.styledButton(act)
                yes.text = "Yes, delete"
                yes.setOnClickListener {
                    NovaStore.deleteSnapshot(act, ts)
                    armedDeleteTs = -1L
                    NovaJournal.logAction("Deleted a rollback save", "done")
                    refresh()
                }
                confirmRow.addView(yes)
                val no = NovaScreens.styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    armedDeleteTs = -1L
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                card.addView(confirmRow)
            }
        }
    }
}
