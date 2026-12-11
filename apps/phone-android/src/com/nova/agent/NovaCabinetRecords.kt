package com.nova.agent

import org.json.JSONObject
import java.io.File

/**
 * NovaCabinetRecords — the RECORDS HOME inside the cabinet
 * (the Cabinet build; the design of 2026-11-24 06:21 EST:
 * all the logs inside the logo, one home behind one door).
 *
 * The four logs live here as cabinet sections:
 *  - JOURNEY — her action journal (NovaJournal's ring):
 *    actions, refusals, gate decisions, failures, as they
 *    happened.
 *  - WATCHDOG — the watchdog log (NovaWatchdogLog's ring):
 *    self-watch catches, repairs, guard stops, seeded with
 *    the catches of record.
 *  - MEMORY LOG — the journal's memory family: what was
 *    filed, labelled, pruned and reconciled (the cabinet's
 *    MEMORY_LOG_KINDS).
 *  - ROLLBACK — her rollback saves (NovaStore's snapshots),
 *    with the doors build 69 shipped riding along whole:
 *    per-save PIN (top of the list, cleanup-exempt), MOVE
 *    TO VAULT (a move, not a copy), DELETE — his hand
 *    alone — and, since Episode 46 (2026-11-26), RESTORE:
 *    the store's standing restore road, confirmed on the
 *    page, with the approved full-details form on every
 *    save. (The log once listed the saves with no restore
 *    at all; the Settings Rollback page carried the only
 *    restore door.)
 *
 * AUTO-FILE IS STRUCTURAL: these sections are views over
 * the live stores (NovaCabinetHome's index enumerates the
 * rings and the saves), so a record is a cabinet node the
 * moment it exists — no save step, no filing pass, nothing
 * that can be forgotten. What she REMEMBERS still waits
 * for his word elsewhere; records are clerical, and
 * clerical work files itself.
 *
 * This file carries the sections' DOORS (per-line delete
 * for the log rings, the rollback doors) and their
 * RENDERS (every render carries the creator stamp of the
 * names rule). The surfaces that stood elsewhere — the
 * Settings memory page, the Settings rollback page, the
 * archive page — are re-pointed into this home by the
 * build; no records surface stands anywhere else.
 */
object NovaCabinetRecords {

    /** The four log sections, in the home's order. */
    val LOG_SECTIONS: List<String> = listOf("journey", "watchdog", "memorylog", "rollback")

    // ---------- renders ----------

    /** One log entry rendered for the home: its line, its
     *  stamp, and the creator stamp the names rule puts on
     *  every log the cabinet holds. */
    fun renderEntry(section: String, ts: Long, line: String): String {
        val head = when (section) {
            "journey" -> "Journey"
            "watchdog" -> "Watchdog"
            "memorylog" -> "Memory log"
            "rollback" -> "Rollback"
            else -> "Record"
        }
        return "$head · ${NovaCabinetHome.stampLine(ts)}\n$line\n${NovaCabinetHome.creatorLine(ts)}"
    }

    /** The section's own header line for the home: its
     *  name and how much stands in it. */
    fun sectionLine(section: String, count: Int): String {
        val name = when (section) {
            "journey" -> "Journey log"
            "watchdog" -> "Watchdog log"
            "memorylog" -> "Memory log"
            "rollback" -> "Rollback log"
            else -> section
        }
        return "$name — $count on file"
    }

    // ---------- per-line delete doors (his hand) ----------

    /** Delete one watchdog line by his hand — the root
     *  form of NovaWatchdogLog.deleteAt (which rides the
     *  loaded store); the page persists after. The entry
     *  is named by its ring index + stamp so a shifted
     *  ring never deletes the wrong line. */
    fun deleteWatchdogEntry(root: JSONObject, index: Int, ts: Long): Boolean {
        val arr = root.optJSONArray(NovaWatchdogLog.STORE_KEY) ?: return false
        val e = arr.optJSONObject(index) ?: return false
        if (e.optLong("ts", 0L) != ts) return false
        arr.remove(index)
        return true
    }

    /** Delete one journal line by his hand (the journey
     *  and memory-log sections read this ring). Named by
     *  index + stamp, as the watchdog's door. */
    fun deleteJournalEntry(root: JSONObject, index: Int, ts: Long): Boolean {
        val arr = root.optJSONArray("journal") ?: return false
        val e = arr.optJSONObject(index) ?: return false
        if (e.optLong("ts", 0L) != ts) return false
        arr.remove(index)
        return true
    }

    // ---------- the rollback doors ----------

    /** The rollback section's saves: pinned first (the
     *  pin's whole point), newest first inside each half —
     *  the order the Rollback page has always shown. */
    fun rollbackSaves(storeDir: File): List<JSONObject> {
        val saves = NovaStore.snapshotsIn(storeDir)
        val (pinned, rest) = saves.partition { it.optBoolean("pinned", false) }
        return pinned + rest
    }

    /** Pin / unpin one save — his hand alone. A pinned
     *  save stands at the top and is exempt from the
     *  store's cleanup; the pin never exempts his delete. */
    fun setSavePinned(storeDir: File, ts: Long, pinned: Boolean): Boolean =
        NovaStore.setPinnedIn(storeDir, ts, pinned)

    /** Delete one save — his hand alone (the store's own
     *  door; a deleted save's pin goes with it). */
    fun deleteSave(storeDir: File, ts: Long): Boolean =
        NovaStore.deleteSnapshotIn(storeDir, ts)

    /**
     * RESTORE one save — his hand alone (Episode 46,
     * 2026-11-26: the rollback log listed the saves with
     * pin / move / delete and NO restore, so he could not
     * roll back at all from the cabinet). This door rides
     * the store's standing restore road whole —
     * [NovaStore.restoreSnapshotFrom], the dir-based core
     * of the same restore the Settings Rollback page has
     * always confirmed into: BEFORE the root is swapped,
     * the current body is force-snapshotted, so the
     * rollback is itself reversible from this same list.
     * No second engine stands here.
     */
    fun restoreSave(storeDir: File, ts: Long): Boolean =
        NovaStore.restoreSnapshotFrom(storeDir, ts)

    /**
     * The FULL-DETAILS form for one save standing in this
     * log (the approved form, owner order 2026-11-26 —
     * NovaSaveDetails): the eight fields built from only
     * what the save's record holds — why/belongs off the
     * snapshot-meta sidecar the list entry carries,
     * last-done derived from the journal inside the save's
     * own stored body, the rest the family's standing
     * rules. A field the record does not hold stays null
     * here and renders "not recorded" — never invented.
     * [totalBytes] / [count] run over the saves standing
     * in the list, as the page shows them.
     */
    fun rollbackSaveFields(
        storeDir: File, save: JSONObject, totalBytes: Long, count: Int
    ): NovaSaveDetails.Fields {
        val ts = save.optLong("ts", 0L)
        return NovaSaveDetails.rollbackFields(
            why = save.optString("why", "").ifEmpty { null },
            belongs = save.optString("belongs", "").ifEmpty { null },
            lastDone = NovaSaveDetails.lastDoneFromBody(NovaStore.snapshotBodyIn(storeDir, ts)),
            savedLine = NovaCabinetHome.stampLine(ts),
            pinned = save.optBoolean("pinned", false),
            sizeLine = NovaSettingsRollback.sizeLine(save.optLong("bytes", 0L)),
            totalLine = NovaSettingsRollback.sizeLine(totalBytes),
            count = count
        )
    }

    /**
     * MOVE TO VAULT — the save leaves the list and lives
     * in the vault as its own node (kind "rollback",
     * folder rollbacks/), its full stored body carried
     * verbatim in the note. The same road the Rollback
     * page's door has always taken (NovaVaultNotes), ridden
     * here dir-based: the snapshot file is deleted only
     * after the note stands filed and the vault index is
     * rebuilt; a note he edited stands in the way
     * (EDIT_KEPT) and the save stays; any failure leaves
     * the save exactly where it was. A move, not a copy.
     */
    fun moveSaveToVault(storeDir: File, ts: Long, now: Long): Boolean {
        return try {
            val body = NovaStore.snapshotBodyIn(storeDir, ts) ?: return false
            val stamp = NovaCabinetHome.stampLine(ts)
            val noteBody = "# Rollback save — $stamp\n\n" +
                "Moved out of the rollback list into the vault by his hand, through the cabinet. " +
                "The save's full stored body stands below, verbatim — the state it holds is preserved whole.\n\n" +
                "```\n$body\n```\n"
            val state = NovaVaultNotes.stateJson(storeDir)
            val filed = NovaVaultNotes.fileNote(
                storeDir, state, "rollbackLedger", "rollbacks", "",
                "rollback-$ts", "rollback",
                "Rollback save $stamp",
                "Rollback save $stamp — moved to the vault from the cabinet's rollback log",
                "", "Cabinet › Rollback log", noteBody, now
            )
            NovaVaultNotes.saveStateJson(storeDir, state)
            NovaMemoryVault.refreshIndex(storeDir)
            if (filed.outcome == NovaVaultNotes.Outcome.EDIT_KEPT) {
                // A note he edited stands in the way — his
                // bytes win; the save stays in the list.
                return false
            }
            NovaStore.deleteSnapshotIn(storeDir, ts)
        } catch (e: Exception) {
            false
        }
    }

    // ---------- BUILD 94: send to vault + the save's note ----------

    /**
     * SEND TO VAULT — the fourth door, standing on EVERY
     * cabinet category (owner's words, 2026-11-28): an
     * explicit "file this category into the vault now" —
     * every entry standing in the category is written out
     * as a vault note in the vault's cabinet/ folder (the
     * kind's flat directory, as every vault kind files —
     * the category rides in the note's id and source),
     * through the vault's standing filing door (NovaVaultNotes),
     * its body the entry's own body as the cabinet opens
     * it. A SEND, never a move: the entries stand exactly
     * where they stood; nothing is deleted, nothing is
     * struck. A note he has since edited in the vault is
     * kept as his (the filing door's EDIT_KEPT rule), and
     * still counts as sent — it stands in the vault.
     * Returns how many entries were filed. For the
     * rollback category the send files the standing SAVES
     * (their full stored bodies); saves already moved
     * into the vault stand there already and are not
     * copied a second time.
     */
    fun sendCategoryToVault(storeDir: File, root: JSONObject, section: String, now: Long): Int {
        val index = NovaCabinetHome.buildIndex(storeDir, root)
        var nodes = NovaCabinetHome.nodesOf(index).filter { it.section == section }
        if (section == "rollback") {
            nodes = nodes.filter { it.l2.startsWith("store:snapshots/") }
        }
        if (nodes.isEmpty()) return 0
        val state = NovaVaultNotes.stateJson(storeDir)
        var filed = 0
        for (node in nodes) {
            val body = try {
                NovaCabinetHome.openNode(storeDir, root, node)
            } catch (e: Exception) {
                null
            } ?: node.l1
            val safeId = "cabinet-$section-" + node.id.replace(Regex("[^A-Za-z0-9-]"), "-")
            try {
                NovaVaultNotes.fileNote(
                    storeDir, state, "cabinetSend", "cabinet", "",
                    safeId, "cabinet",
                    node.l0.take(80), node.l0, node.l1,
                    "Cabinet › $section", body, now
                )
                filed++
            } catch (e: Exception) {
                // One entry failing to file never stops the
                // category's send; the count tells the truth.
            }
        }
        NovaVaultNotes.saveStateJson(storeDir, state)
        NovaMemoryVault.refreshIndex(storeDir)
        return filed
    }

    /** Edit one save's recorded note (its why) — the
     *  rollback entry's EDIT door (BUILD 94: everything in
     *  the cabinet is an option to edit). The save's stored
     *  BODY is never touched by hand — a rollback must
     *  restore exactly what was saved; what he edits is
     *  the note the save carries, through the store's own
     *  meta sidecar. */
    fun setSaveNote(storeDir: File, ts: Long, why: String): Boolean {
        val save = NovaStore.snapshotsIn(storeDir).firstOrNull { it.optLong("ts", 0L) == ts }
            ?: return false
        NovaStore.recordSaveMetaIn(
            storeDir, ts, why,
            save.optString("belongs", "").ifEmpty { null }
        )
        return true
    }

    /** The rollback log's own count for the home: saves in
     *  the list plus saves already moved into the vault —
     *  the log is the whole family, wherever each save
     *  stands. */
    fun rollbackCount(storeDir: File): Int {
        val inList = try { NovaStore.snapshotsIn(storeDir).size } catch (e: Exception) { 0 }
        val inVault = try { NovaMemoryVault.scanKind(storeDir, "rollback").size } catch (e: Exception) { 0 }
        return inList + inVault
    }
}
