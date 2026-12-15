package com.nova.agent

import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaCabinetPage — the CABINET HOME: the one place, behind
 * her logo (the Cabinet build, owner's word 2026-11-24:
 * "everything needs to be in one place").
 *
 * The header logo's tap opens this page and nothing else
 * opens a records surface: the Settings routes that once
 * opened their own memory and rollback pages now open
 * THIS home at the matching section. What stands here:
 *
 *  - every cabinet section (NovaCabinetHome.SECTIONS),
 *    rendered from the ONE index, rebuilt live on every
 *    render — the home can never show a stale shelf;
 *  - every entry its own node: tap to open its body (the
 *    one body the lookup opens — scan-then-open, on the
 *    face as in her searches);
 *  - HIS HAND in every section: a write-your-own-entry
 *    door, edit and delete on entries, his name on his
 *    entries, and the creator stamp over the whole home;
 *  - the LAWS section carries the registry's doors: her
 *    standing proposals shown as proposals (never as law),
 *    his approval with its time frame, his redo, his
 *    delete;
 *  - the RECORDS sections carry their doors: per-line
 *    delete on the log rings, and the rollback saves with
 *    RESTORE / PIN / MOVE TO VAULT / DELETE riding the
 *    shipped roads, every save showing the approved
 *    full-details form (Episode 46, 2026-11-26: the log
 *    once carried no restore door at all);
 *
 * All state is the page's own render state (which section
 * stands open, which node, which delete stands armed) —
 * the data is the cabinet's, read fresh each render.
 */
object NovaCabinetPage {

    private var openSection: String = ""
    private var openNodeId: String = ""
    private var armedDeleteId: String = ""
    private var armedRestoreId: String = ""
    private var armedNoteTs: Long = -1L
    private var status: String = ""

    private val SECTION_TITLES: Map<String, String> = mapOf(
        "memory" to "Memory",
        "goals" to "Goals",
        "people" to "People",
        "chats" to "Chats",
        "laws" to "Laws",
        "journey" to "Journey log",
        "watchdog" to "Watchdog log",
        "memorylog" to "Memory log",
        "rollback" to "Rollback log",
        "lessons" to "Lessons",
        "knowledge" to "Knowledge",
        "library" to "Library",
        "inhand" to "In hand",
        "gaps" to "To learn"
    )

    fun cabinetPage(act: NovaMainActivity, inner: LinearLayout, section: String, refresh: () -> Unit) {
        if (section.isNotEmpty() && section != openSection) {
            openSection = section
            openNodeId = ""
            armedDeleteId = ""
            armedRestoreId = ""
        }
        val storeDir = NovaStore.currentFile()?.parentFile
        if (storeDir == null) {
            NovaScreens.bodyText(act, inner, "Her cabinet is not open yet — her store is still loading.")
            return
        }
        val root = NovaStore.store()
        val index = NovaCabinetHome.freshIndex(storeDir, root) // saved list (owner 2026-12-15): rebuild only when sources changed
        val nodes = NovaCabinetHome.nodesOf(index)

        NovaScreens.bodyText(
            act, inner,
            "Everything she keeps, in one place — what she remembers, the laws she stands under, her logs, what she has learned, and what she is holding. " +
                NovaCabinetHome.creatorLine(index.optLong("builtAt", 0L)) + "."
        )
        NovaScreens.secondaryButton(act, inner, "Engine Workshop — connected modules and recent jobs") {
            act.show("setpage", "engineworkshop")
        }
        if (status.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, status)
        }

        if (openSection.isEmpty()) {
            renderHome(act, inner, nodes, refresh)
            return
        }
        if (openNodeId.isNotEmpty()) {
            val node = nodes.firstOrNull { it.id == openNodeId && it.section == openSection }
            if (node != null) {
                renderNode(act, inner, storeDir, root, node, refresh)
                return
            }
            openNodeId = ""
        }
        renderSection(act, inner, storeDir, root, nodes.filter { it.section == openSection }, refresh)
    }

    // ---------- the home: section list ----------

    private fun renderHome(act: NovaMainActivity, inner: LinearLayout, nodes: List<NovaCabinetHome.Node>, refresh: () -> Unit) {
        for (section in NovaCabinetHome.SECTIONS) {
            val count = nodes.count { it.section == section }
            val proposals = if (section == "laws") {
                NovaLawsRegistry.laws(NovaStore.store()).count { it.optString("proposal", "").isNotEmpty() }
            } else {
                0
            }
            val label = (SECTION_TITLES[section] ?: section) + " — " + count + " on file" +
                if (proposals > 0) " · $proposals proposal(s) standing" else ""
            NovaScreens.secondaryButton(act, inner, label) {
                openSection = section
                openNodeId = ""
                armedDeleteId = ""
                refresh()
            }
        }
    }

    // ---------- one section ----------

    private fun renderSection(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject,
        nodes: List<NovaCabinetHome.Node>, refresh: () -> Unit
    ) {
        val section = openSection
        NovaScreens.secondaryButton(act, inner, "← Cabinet") {
            openSection = ""
            openNodeId = ""
            armedDeleteId = ""
            refresh()
        }
        NovaScreens.section(act, inner, SECTION_TITLES[section] ?: section)
        if (section == "rollback") {
            renderRollback(act, inner, storeDir, root, refresh)
            return
        }
        if (nodes.isEmpty()) {
            NovaScreens.mutedText(act, inner, "Nothing stands here yet.")
        }
        // vc214 amendment §CABINET-ORDER (owner, 2026-12-01):
        // the section's entries read newest first — the
        // latest stands at the top, reading down into the
        // older (NovaCabinetHome.newestFirst; the records and
        // their filing order are untouched).
        for (node in NovaCabinetHome.newestFirst(nodes)) {
            // BUILD 94: time and date on everything — every
            // entry row carries its stamp.
            NovaScreens.secondaryButton(act, inner, NovaCabinetDoors.rowLine(node.l0, node.hand, node.created)) {
                openNodeId = node.id
                armedDeleteId = ""
                refresh()
            }
        }
        renderSendToVaultDoor(act, inner, storeDir, root, section, refresh)
        renderWriteDoor(act, inner, storeDir, root, section, refresh)
    }

    /** BUILD 94: SEND TO VAULT — the fourth door, standing
     *  at the head of EVERY category: file this category
     *  into the vault now. A send, never a move — the
     *  entries stand where they stood. */
    private fun renderSendToVaultDoor(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject,
        section: String, refresh: () -> Unit
    ) {
        if (!NovaCabinetDoors.hasDoor(section, NovaCabinetDoors.Door.SEND_TO_VAULT)) return
        NovaScreens.secondaryButton(act, inner, "Send to vault — file this whole category into the vault") {
            val n = NovaCabinetRecords.sendCategoryToVault(storeDir, root, section, System.currentTimeMillis())
            status = if (n > 0) {
                NovaJournal.write("cabinet", "send-to-vault", "He sent the cabinet's $section category to the vault — $n entries filed.")
                "Sent — $n ${if (n == 1) "entry stands" else "entries stand"} in the vault under this category now. Nothing here moved or changed."
            } else {
                "Nothing stands in this category to send."
            }
            refresh()
        }
    }

    /** The write-your-own-entry door, standing in every
     *  section that takes written entries. */
    private fun renderWriteDoor(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject,
        section: String, refresh: () -> Unit
    ) {
        // BUILD 94: ADD ENTRY stands on EVERY category —
        // the writable set is the whole section list; each
        // section's own store shape takes the entry (the
        // rollback section's add door is its Save now,
        // standing in that section's own render).
        val writable = section in NovaCabinetHome.SECTIONS
        if (!writable) return
        NovaScreens.section(act, inner, "Write your own entry")
        val title = NovaScreens.styledInput(act)
        title.hint = when (section) {
            "laws", "knowledge", "lessons", "library" -> "Name / title"
            "inhand" -> "Label for the file"
            else -> "Title (optional)"
        }
        inner.addView(title)
        val body = NovaScreens.styledInput(act)
        body.hint = if (section == "inhand") {
            "The file's path on this phone — she registers it with its fingerprint"
        } else {
            "Your words — they stand under your name"
        }
        inner.addView(body)
        NovaScreens.actionButton(act, inner, "Write entry") {
            val text = body.text.toString().trim()
            if (text.isEmpty()) {
                status = "Nothing written — the entry stands empty, so nothing was filed."
            } else {
                val node = NovaCabinetHome.hisWrite(
                    storeDir, root, section,
                    title.text.toString().trim(), text, System.currentTimeMillis()
                )
                status = if (node != null) {
                    NovaJournal.write("cabinet", "his-write", "He wrote an entry into the cabinet's $section section.")
                    NovaStore.saveSoon()
                    "Written — it stands in ${SECTION_TITLES[section] ?: section} under your name."
                } else if (section == "inhand") {
                    "That path stands for no file on this phone, so nothing was registered."
                } else {
                    "That section takes no written entries."
                }
            }
            refresh()
        }
    }

    // ---------- one node ----------

    private fun renderNode(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject,
        node: NovaCabinetHome.Node, refresh: () -> Unit
    ) {
        NovaScreens.secondaryButton(act, inner, "← " + (SECTION_TITLES[node.section] ?: node.section)) {
            openNodeId = ""
            armedDeleteId = ""
            refresh()
        }
        NovaScreens.section(act, inner, node.l0)
        NovaScreens.mutedText(
            act, inner,
            "Filed: ${NovaCabinetHome.stampLine(node.created)} · Changed: ${NovaCabinetHome.stampLine(node.changed)} · " +
                (if (node.hand == NovaCabinetHome.HAND_HIS) "His hand" else "Her hand") + "\n" +
                NovaCabinetHome.creatorLine(node.created)
        )
        val body = try {
            NovaCabinetHome.openNode(storeDir, root, node)
        } catch (e: Exception) {
            null
        }
        if (node.section == "laws") {
            renderLawDetail(act, inner, root, node, refresh)
        } else if (!body.isNullOrEmpty()) {
            NovaScreens.bodyText(act, inner, body)
        }
        renderNodeDoors(act, inner, storeDir, root, node, body ?: "", refresh)
    }

    /** The laws detail: what is in force, what is his of
     *  record, what stands proposed — and his doors over
     *  all three. */
    private fun renderLawDetail(
        act: NovaMainActivity, inner: LinearLayout,
        root: JSONObject, node: NovaCabinetHome.Node, refresh: () -> Unit
    ) {
        val law = NovaLawsRegistry.law(root, node.id) ?: return
        val live = law.optString("liveText", "")
        val record = law.optString("recordText", "")
        val proposal = law.optString("proposal", "")
        NovaScreens.section(act, inner, "In force")
        NovaScreens.bodyText(act, inner, if (live.isEmpty()) "(nothing of hers is in force)" else live)
        val until = law.optLong("liveUntil", 0L)
        if (until > 0L) {
            NovaScreens.mutedText(act, inner, "Her approved version runs until ${NovaCabinetHome.stampLine(until)}, then returns to his version of record.")
        }
        if (record.isNotEmpty() && record != live) {
            NovaScreens.section(act, inner, "His version of record")
            NovaScreens.bodyText(act, inner, record)
        }
        if (law.optBoolean("floor", false)) {
            NovaScreens.mutedText(act, inner, "This law is also enforced outside the registry — the environment itself holds it. Editing this text never lifts that enforcement.")
        }
        if (proposal.isNotEmpty()) {
            NovaScreens.section(act, inner, "Her proposal — not in force")
            NovaScreens.bodyText(act, inner, proposal)
            NovaScreens.mutedText(act, inner, "Approve it for:")
            for ((label, frame) in listOf(
                "1 day (the default frame)" to NovaLawsRegistry.DEFAULT_FRAME_MS,
                "7 days" to 7 * NovaLawsRegistry.DEFAULT_FRAME_MS,
                "30 days" to 30 * NovaLawsRegistry.DEFAULT_FRAME_MS
            )) {
                NovaScreens.actionButton(act, inner, "Approve — $label") {
                    val now = System.currentTimeMillis()
                    if (NovaLawsRegistry.approve(root, node.id, frame, now)) {
                        NovaJournal.write("cabinet", "law-approved", "He approved her proposal on the law '${law.optString("name", "")}'.")
                        NovaStore.saveSoon()
                        status = "Approved — her version runs for the frame you set, then returns to yours."
                    }
                    refresh()
                }
            }
            NovaScreens.secondaryButton(act, inner, "Refuse the proposal") {
                if (NovaLawsRegistry.refuse(root, node.id, System.currentTimeMillis())) {
                    NovaJournal.write("cabinet", "law-refused", "He refused her proposal on the law '${law.optString("name", "")}'.")
                    NovaStore.saveSoon()
                    status = "Refused — the law stands as it was."
                }
                refresh()
            }
        }
    }

    /** Edit + delete for an entry node, riding the
     *  cabinet's own doors (his hand; an edit stamps the
     *  entry with his hand). */
    private fun renderNodeDoors(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject,
        node: NovaCabinetHome.Node, body: String, refresh: () -> Unit
    ) {
        // BUILD 94: EVERYTHING in the cabinet is an option
        // to edit — the editable set is every section whose
        // entries open as nodes (the rollback saves carry
        // their edit door in their own section render).
        val editable = node.section in setOf(
            "memory", "goals", "people", "laws", "knowledge", "gaps",
            "chats", "journey", "watchdog", "memorylog", "lessons", "library", "inhand"
        )
        if (editable) {
            NovaScreens.section(act, inner, "Edit — your words stand")
            val input = NovaScreens.styledInput(act)
            // A held file's edit is its label; every other
            // entry's edit is its body.
            input.setText(if (node.section == "inhand") node.l0 else body)
            inner.addView(input)
            NovaScreens.actionButton(act, inner, "Save edit") {
                val text = input.text.toString().trim()
                if (text.isNotEmpty() &&
                    NovaCabinetHome.hisEdit(storeDir, root, node, text, System.currentTimeMillis())
                ) {
                    NovaJournal.write("cabinet", "his-edit", "He edited an entry in the cabinet's ${node.section} section.")
                    NovaStore.saveSoon()
                    status = "Edited — it stands under your hand now."
                } else {
                    status = "The edit did not land — nothing was changed."
                }
                refresh()
            }
        }
        val deletable = node.section in setOf(
            "memory", "goals", "people", "laws", "knowledge", "gaps", "inhand", "lessons", "library", "chats"
        )
        if (deletable) {
            if (armedDeleteId == node.id) {
                NovaScreens.actionButton(act, inner, "Tap again to delete — this is final") {
                    if (NovaCabinetHome.hisDelete(storeDir, root, node)) {
                        NovaJournal.write("cabinet", "his-delete", "He deleted an entry from the cabinet's ${node.section} section.")
                        NovaStore.saveSoon()
                        status = "Deleted."
                        openNodeId = ""
                    }
                    armedDeleteId = ""
                    refresh()
                }
            } else {
                NovaScreens.secondaryButton(act, inner, "Delete") {
                    armedDeleteId = node.id
                    refresh()
                }
            }
        }
        if (node.section == "watchdog" || node.section == "journey" || node.section == "memorylog") {
            renderLogLineDelete(act, inner, root, node, refresh)
        }
    }

    /** Per-line delete for the log rings: the node id
     *  carries its ring index + stamp, and the door checks
     *  both before anything is struck. */
    private fun renderLogLineDelete(
        act: NovaMainActivity, inner: LinearLayout,
        root: JSONObject, node: NovaCabinetHome.Node, refresh: () -> Unit
    ) {
        val parts = node.id.split("-")
        val index = parts.getOrNull(2)?.toIntOrNull() ?: return
        val ts = parts.getOrNull(1)?.toLongOrNull() ?: return
        if (armedDeleteId == node.id) {
            NovaScreens.actionButton(act, inner, "Tap again to delete this line — this is final") {
                val gone = if (node.section == "watchdog") {
                    NovaCabinetRecords.deleteWatchdogEntry(root, index, ts)
                } else {
                    NovaCabinetRecords.deleteJournalEntry(root, index, ts)
                }
                if (gone) {
                    NovaStore.saveSoon()
                    status = "Line deleted."
                    openNodeId = ""
                }
                armedDeleteId = ""
                refresh()
            }
        } else {
            NovaScreens.secondaryButton(act, inner, "Delete this line") {
                armedDeleteId = node.id
                refresh()
            }
        }
    }

    /** BUILD 94: the rollback section's own doors — ADD
     *  ENTRY (a save taken now, by his hand), SEND TO
     *  VAULT (the standing saves filed into the vault,
     *  a send not a move), and the AUTO-SAVE rule: she
     *  saves herself on her own on his interval, every
     *  hour where it starts, the choices running from
     *  30 minutes up, changed right here. Rendering this
     *  section also re-arms the one alarm from the rule,
     *  so the schedule stands true whenever he looks. */
    private fun renderRollbackDoors(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject, refresh: () -> Unit
    ) {
        try { NovaRollbackAutoSave.armNext(act) } catch (e: Exception) { }
        NovaScreens.actionButton(act, inner, "Add entry — save now") {
            val ok = try { NovaStore.snapshotBackupNow("taken by his hand from the cabinet's rollback log") } catch (e: Exception) { false }
            status = if (ok) {
                NovaJournal.write("cabinet", "rollback-save-now", "He took a rollback save by hand from the cabinet.")
                "Saved — she stands in the list at the top, stamped with this moment."
            } else {
                "The save did not land — nothing was written."
            }
            refresh()
        }
        NovaScreens.secondaryButton(act, inner, "Send to vault — file the standing saves into the vault") {
            val n = NovaCabinetRecords.sendCategoryToVault(storeDir, root, "rollback", System.currentTimeMillis())
            status = if (n > 0) {
                NovaJournal.write("cabinet", "send-to-vault", "He sent the cabinet's rollback category to the vault — $n saves filed.")
                "Sent — $n ${if (n == 1) "save stands" else "saves stand"} in the vault now. The saves here stand untouched."
            } else {
                "No saves stand in the list to send."
            }
            refresh()
        }
        NovaScreens.section(act, inner, "Rollback auto-save")
        val interval = NovaCabinetDoors.intervalSec(root)
        val last = NovaCabinetDoors.lastAutoSaveAt(root)
        NovaScreens.mutedText(
            act, inner,
            "She saves herself on her own every ${NovaCabinetDoors.intervalLabel(interval)}." +
                if (last > 0L) " Last auto-save: ${NovaCabinetHome.stampLine(last)}." else " No auto-save has landed yet."
        )
        for (choice in NovaCabinetDoors.INTERVAL_CHOICES_SEC) {
            val label = "Every ${NovaCabinetDoors.intervalLabel(choice)}" +
                if (choice == interval) " — standing" else ""
            NovaScreens.secondaryButton(act, inner, label) {
                val standing = NovaCabinetDoors.setIntervalSec(root, choice)
                NovaStore.saveSoon()
                try { NovaRollbackAutoSave.armNext(act) } catch (e: Exception) { }
                status = "Auto-save stands at every ${NovaCabinetDoors.intervalLabel(standing)}."
                refresh()
            }
        }
    }

    // ---------- the rollback section ----------

    /** The rollback log with its doors: RESTORE (the
     *  store's standing restore road, armed-confirmed in
     *  plain words — Episode 46, 2026-11-26: this log once
     *  listed the saves with pin / move / delete and NO
     *  restore, so he could not roll back from here at
     *  all), PIN (top of the list, cleanup-exempt), MOVE
     *  TO VAULT, DELETE — his hand alone, riding
     *  NovaCabinetRecords. Every save shows the approved
     *  full-details form (NovaSaveDetails) under its head
     *  line. Saves already moved stand below, in the
     *  vault; they stand as records there — the restore
     *  road consumes the store's snapshot files, and no
     *  road turns a vault note back into a live save, so
     *  the vault rows carry no restore door. */
    private fun renderRollback(
        act: NovaMainActivity, inner: LinearLayout,
        storeDir: java.io.File, root: JSONObject, refresh: () -> Unit
    ) {
        NovaScreens.mutedText(act, inner, "Her rollback saves. Tap a save and it rolls back — one confirm names the save first, and where she is now is saved first, so a rollback can itself be undone from this same list. A pinned save stands at the top and is never cleaned up; a moved save lives in the vault whole. Deleting is final.")
        renderRollbackDoors(act, inner, storeDir, root, refresh)
        val saves = NovaCabinetRecords.rollbackSaves(storeDir)
        if (saves.isEmpty()) {
            NovaScreens.mutedText(act, inner, "No saves stand in the list.")
        }
        val totalBytes = saves.sumOf { it.optLong("bytes", 0L) }
        for (save in saves) {
            val ts = save.optLong("ts", 0L)
            val pinned = save.optBoolean("pinned", false)
            // BUILD 94 (item 16): TAP A ROLLBACK, IT ROLLS
            // BACK — the save's own head line is the tap:
            // it arms the one confirm that names the save,
            // and the confirm's tap runs the restore. The
            // details stand under the head line as before,
            // and the named Restore button below arms the
            // same confirm.
            NovaScreens.secondaryButton(
                act, inner,
                "Rollback save · " + NovaCabinetHome.stampLine(ts) +
                    " · " + NovaSettingsRollback.sizeLine(save.optLong("bytes", 0L)) +
                    (if (pinned) " · Pinned" else "")
            ) {
                armedRestoreId = "rollback-$ts"
                armedDeleteId = ""
                refresh()
            }
            // The FULL-DETAILS form (approved form, owner
            // order 2026-11-26): the save's eight fields,
            // built from its record alone — "not recorded"
            // where the record holds nothing.
            val fields = NovaCabinetRecords.rollbackSaveFields(storeDir, save, totalBytes, saves.size)
            for ((label, value) in NovaSaveDetails.lines(fields)) {
                NovaScreens.mutedText(act, inner, "$label — $value")
            }
            if (armedRestoreId == "rollback-$ts") {
                NovaScreens.bodyText(act, inner, "Roll back to the ${NovaCabinetHome.stampLine(ts)} save? ${fields.restoringDoes}")
                NovaScreens.actionButton(act, inner, "Tap again to roll back to this save") {
                    val ok = NovaCabinetRecords.restoreSave(storeDir, ts)
                    if (ok) {
                        NovaJournal.write("cabinet", "rollback-restored", "He rolled back to a rollback save.")
                        status = "Rolled back — she stands as she was at ${NovaCabinetHome.stampLine(ts)}. Where she was just now is saved at the top of this list."
                    } else {
                        status = "That save could not be read, so nothing was rolled back."
                    }
                    armedRestoreId = ""
                    refresh()
                }
            } else {
                NovaScreens.secondaryButton(act, inner, "Restore this save") {
                    armedRestoreId = "rollback-$ts"
                    armedDeleteId = ""
                    refresh()
                }
            }
            if (pinned) {
                NovaScreens.secondaryButton(act, inner, "Unpin") {
                    NovaCabinetRecords.setSavePinned(storeDir, ts, false)
                    refresh()
                }
            } else {
                NovaScreens.secondaryButton(act, inner, "Pin") {
                    NovaCabinetRecords.setSavePinned(storeDir, ts, true)
                    refresh()
                }
            }
            NovaScreens.secondaryButton(act, inner, "Move to vault") {
                status = if (NovaCabinetRecords.moveSaveToVault(storeDir, ts, System.currentTimeMillis())) {
                    NovaJournal.write("cabinet", "rollback-moved", "He moved a rollback save into the vault.")
                    "Moved — the save lives in the vault now, whole."
                } else {
                    "The move did not land — the save stands where it was."
                }
                refresh()
            }
            // BUILD 94: the save's EDIT door — its recorded
            // note (why) is his to rewrite; the stored body
            // itself is never edited by hand.
            if (armedNoteTs == ts) {
                val noteInput = NovaScreens.styledInput(act)
                noteInput.setText(save.optString("why", ""))
                noteInput.hint = "Why this save stands — your words"
                inner.addView(noteInput)
                NovaScreens.actionButton(act, inner, "Save note") {
                    val note = noteInput.text.toString().trim()
                    if (NovaCabinetRecords.setSaveNote(storeDir, ts, note)) {
                        NovaJournal.write("cabinet", "rollback-note-edited", "He edited a rollback save's note.")
                        status = "Note saved — the save carries your words now."
                    } else {
                        status = "That save could not be found, so its note was not changed."
                    }
                    armedNoteTs = -1L
                    refresh()
                }
            } else {
                NovaScreens.secondaryButton(act, inner, "Edit note") {
                    armedNoteTs = ts
                    refresh()
                }
            }
            if (armedDeleteId == "rollback-$ts") {
                NovaScreens.actionButton(act, inner, "Tap again to delete this save — this is final") {
                    if (NovaCabinetRecords.deleteSave(storeDir, ts)) {
                        NovaJournal.write("cabinet", "rollback-deleted", "He deleted a rollback save.")
                        status = "Save deleted."
                    }
                    armedDeleteId = ""
                    refresh()
                }
            } else {
                NovaScreens.secondaryButton(act, inner, "Delete save") {
                    armedDeleteId = "rollback-$ts"
                    armedRestoreId = ""
                    refresh()
                }
            }
        }
        val moved = try { NovaMemoryVault.scanKind(storeDir, "rollback") } catch (e: Exception) { emptyList() }
        if (moved.isNotEmpty()) {
            NovaScreens.section(act, inner, "In the vault")
            for (n in moved) {
                NovaScreens.bodyText(act, inner, n.l0)
            }
        }
        // His write door stands in this section too (the
        // law-book build, owner 2026-11-26): his entry is a
        // note of his standing with the saves in the vault —
        // never a save itself; saves are born from the
        // store alone.
        NovaScreens.section(act, inner, "Write your own entry")
        val rbTitle = NovaScreens.styledInput(act)
        rbTitle.hint = "Title (optional)"
        inner.addView(rbTitle)
        val rbBody = NovaScreens.styledInput(act)
        rbBody.hint = "Your words — they stand under your name"
        inner.addView(rbBody)
        NovaScreens.actionButton(act, inner, "Write entry") {
            val text = rbBody.text.toString().trim()
            val root = NovaStore.store()
            if (text.isEmpty()) {
                status = "Nothing written — the entry stands empty, so nothing was filed."
            } else {
                val node = NovaCabinetHome.hisWrite(
                    storeDir, root, "rollback",
                    rbTitle.text.toString().trim(), text, System.currentTimeMillis()
                )
                status = if (node != null) {
                    NovaJournal.write("cabinet", "his-write", "He wrote an entry into the cabinet's rollback section.")
                    NovaStore.saveSoon()
                    "Written — it stands in Rollback log under your name, with the saves in the vault."
                } else {
                    "The entry did not land — nothing was filed."
                }
            }
            refresh()
        }
    }
}
