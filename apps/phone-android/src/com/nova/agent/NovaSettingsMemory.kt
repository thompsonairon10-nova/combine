package com.nova.agent

import android.content.Intent
import android.widget.LinearLayout
import org.json.JSONArray
import java.io.File

/**
 * NovaSettingsMemory — vc90 Change 5 (owner order 2026-11-18
 * 20:51 EST): a Memory entry in Settings, its own page, where
 * he can edit, delete and save memories.
 *
 * AUDIT (this build, against the shipped vc89 tree): the
 * Settings index carried NO Memory category and no Settings
 * page over the store existed. The hand controls themselves
 * shipped earlier and live in ONE place —
 * [NovaSettings2.renderMemories] (per-memory Edit with save,
 * Delete with confirm, Add, Forget-all; every mutation
 * NovaStore.saveNow() over the one "memories" array, so every
 * save is a timestamped snapshot in the Rollback net and
 * edits are honoured on next load). That renderer survived
 * vc73 Amendment 13 as the Her page Identity › Memory card's
 * inline surface; the Settings page wrapper that also called
 * it was cut there. His ask says the Settings door is what he
 * cannot find, so vc90 restores exactly that wrapper — this
 * page delegates to the SAME renderer over the SAME store.
 * No second implementation, no second store: the Settings
 * page, the Her-page card and the chat memory doors all read
 * and write NovaStore "memories".
 *
 * vc92 Lane H (P-24, 2026-11-19): the page gains Export,
 * Import memory and Import chats. The export is HER OWN
 * format — the whole-store JSON of NovaStore.exportStateJson
 * (the recovery export, §1.8; this page and Settings › Data
 * controls are its callers, so the recovery-export claim is
 * wired, not just mentioned), stamped with the source
 * account by NovaImport. An import parses and validates
 * through the NovaImport seam, refuses a file stamped for a
 * different account by name, takes a timestamped snapshot
 * BEFORE merging (NovaStore.snapshotBackupNow — the import
 * is rollback-able from Settings › Rollback), merges only
 * the named slice into the current account's loaded store,
 * and reports exactly what was imported or the exact failure.
 */
object NovaSettingsMemory {

    private var importStatus: String = ""
    private var exportStatus: String = ""
    // A3-7: the last export's file name — the Share door below
    // renders only once a real export exists to share.
    private var lastExportName: String = ""

    // LEARN (build 65 freeze): the packs surface's state —
    // the last packs action's outcome line, and the note
    // whose body stands open for reading.
    private var packsStatus: String = ""
    private var readNoteId: String = ""

    /**
     * THE CABINET BUILD: the Check-ins page — her quiet
     * check-in's own controls (on/off, the 5/10/15-minute
     * rhythm of build 69, the stand-down fact with its lift
     * door), standing as their own Settings page. They
     * lived inside the memory page until the cabinet took
     * memory home; preferences do not follow records into
     * the cabinet, so the section stands alone, rendered
     * by this one function wherever it appears.
     */
    fun checkinsPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "Check-ins")
        NovaScreens.mutedText(act, inner, "When you've been quiet a while, Nova checks on you — a notification, and a message waiting in chat with anything that's still open. She taps you at the interval you pick, and keeps tapping at that interval while the quiet lasts — only between 6:30 AM and 9:30 PM, and never after you've told her to leave you be.")
        val p = try { NovaPresence.prefs() } catch (e: Exception) { NovaPresence.Prefs(true, NovaPresence.DEFAULT_QUIET_MS, NovaPresence.DEFAULT_WINDOW_START_MIN, NovaPresence.DEFAULT_WINDOW_END_MIN) }
        val st = try { NovaPresence.state() } catch (e: Exception) { NovaPresence.State(0L, 0L, 0L, 0L, false, 0L) }
        NovaScreens.bodyText(act, inner, "Check-ins are " + (if (p.enabled) "ON." else "OFF.") + (if (st.stoodDown) " You told her to leave you be — she is standing down." else ""))
        if (p.enabled) {
            NovaScreens.secondaryButton(act, inner, "Turn check-ins off") {
                NovaPresence.savePrefs(p.copy(enabled = false))
                refresh()
            }
        } else {
            NovaScreens.actionButton(act, inner, "Turn check-ins on") {
                NovaPresence.savePrefs(p.copy(enabled = true))
                try { NovaPresence.armNext(act) } catch (e: Exception) { }
                refresh()
            }
        }
        NovaScreens.mutedText(act, inner, "How often she taps you while you're quiet:")
        // BUILD 69: the quiet set is 5 / 10 / 15 MINUTES
        // (owner, 2026-11-24) — the hours set is out. A pick
        // re-arms at once, so a shorter interval takes effect
        // on the standing silence, not the next one.
        for (minutes in listOf(5, 10, 15)) {
            val ms = minutes * 60_000L
            val label = (if (p.quietMs == ms) "✓ " else "") + minutes + " minutes"
            NovaScreens.secondaryButton(act, inner, label) {
                NovaPresence.savePrefs(p.copy(quietMs = ms))
                try { NovaPresence.armNext(act) } catch (e: Exception) { }
                refresh()
            }
        }
        if (st.stoodDown) {
            NovaScreens.actionButton(act, inner, "Check on me again") {
                NovaPresence.liftStandDown(act)
                refresh()
            }
        }
    }

    fun memoryPage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.bodyText(act, inner, "Everything I remember about you, in one place. Edit, delete or add — changes save right away, and every save is kept as a timestamped snapshot you can roll back to from Settings › Rollback.")
        NovaSettings2.renderMemories(act, inner, refresh)
        // PRESENCE (build 65 freeze, 2026-11-23): the Check-ins section —
        // her quiet check-in's own controls, on the page the
        // proactive doc names as the preferences' home: on/off,
        // how long quiet before she checks in, and the stand-down
        // fact with its lift door while it stands.
        // THE CABINET BUILD: the section is rendered by
        // checkinsPage (below) — the controls stand on their
        // own Settings page now, because they are preferences,
        // not records, and do not follow memory into the
        // cabinet. This page renders the same function, so
        // the two surfaces can never drift.
        checkinsPage(act, inner, refresh)
        renderPacks(act, inner, refresh)
        NovaScreens.section(act, inner, "Export")
        NovaScreens.mutedText(act, inner, "Writes the recovery export — her whole store as one JSON file, through the same export Settings › Data controls makes — into her private exports folder. Keep it private: it is your data, whole.")
        if (exportStatus.isNotEmpty()) NovaScreens.bodyText(act, inner, exportStatus)
        NovaScreens.secondaryButton(act, inner, "Export memory and chats") {
            try {
                val dir = File(act.filesDir, "exports")
                dir.mkdirs()
                val f = File(dir, "nova-export-${System.currentTimeMillis()}.json")
                f.writeText(NovaSettingsMore.exportBody(), Charsets.UTF_8)
                NovaJournal.logAction("Memory page export written to exports/${f.name} (${f.length()} bytes)", "done")
                exportStatus = "Export written: exports/${f.name} (${f.length()} bytes)."
                lastExportName = f.name
            } catch (e: Exception) {
                exportStatus = "Export failed: ${e.message} — nothing was written."
            }
            refresh()
        }
        if (lastExportName.isNotEmpty()) {
            // A3-7: the export lives in her private folder, which
            // the system document picker cannot browse — this
            // Share door (the NovaScreens2.sitePage idiom) is how
            // the file reaches anywhere the Import picker can
            // read it back from. The private-folder write above
            // is unchanged.
            NovaScreens.secondaryButton(act, inner, "Share the export file") {
                try {
                    val uri = android.net.Uri.parse("content://com.nova.agent.files/" + lastExportName)
                    val send = Intent(Intent.ACTION_SEND)
                    send.type = "application/json"
                    send.putExtra(Intent.EXTRA_STREAM, uri)
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    act.startActivity(Intent.createChooser(send, "Share the export file"))
                } catch (e: Exception) {
                    NovaChat.surfaceNote("Share failed: ${e.message}")
                }
            }
        }
        NovaScreens.section(act, inner, "Import")
        NovaScreens.mutedText(act, inner, "Import reads a Nova export file (the recovery export above). Before anything merges, a timestamped snapshot is taken — Settings › Rollback can undo an import. Only the slice you pick merges, only into this account; a file exported from a different account is refused by name.")
        if (importStatus.isNotEmpty()) NovaScreens.bodyText(act, inner, importStatus)
        NovaScreens.actionButton(act, inner, "Import memory") {
            act.startImportPick("memory")
        }
        NovaScreens.secondaryButton(act, inner, "Import chats") {
            act.startImportPick("chats")
        }
    }

    /**
     * LEARN (build 65 freeze) — Settings › Memory packs: her
     * knowledge packs and the notes in them, read fresh from
     * the vault on every render (an edit he made in the
     * vault is this page's truth too). Read opens a note's
     * body in place; Forget deletes the note through
     * NovaLearn.forgetNote — gone from the pack and from
     * her answers at once, and journalled. The packs
     * themselves are created only by his word in chat (the
     * point-and-learn law); this page lists, reads and
     * forgets, it does not create.
     */
    private fun renderPacks(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        NovaScreens.section(act, inner, "Memory packs")
        NovaScreens.mutedText(act, inner, "What she has learned from what you pointed her at, filed into packs in her vault. Point her at something in chat to add to a pack; forget a note here and she stops answering from it.")
        val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
        if (packsStatus.isNotEmpty()) NovaScreens.bodyText(act, inner, packsStatus)
        if (storeDir == null) {
            NovaScreens.mutedText(act, inner, "Her vault is not open yet — the packs stand once her memory's home is ready.")
            return
        }
        try {
            val notes = NovaLearn.allNotes(storeDir)
            val packs = NovaLearn.packs(storeDir)
            if (packs.isEmpty() && notes.isEmpty()) {
                NovaScreens.mutedText(act, inner, "No packs yet — name a subject in chat and approve her sources, or point her at a page, a file or a repo.")
                return
            }
            fun noteRow(note: NovaLearn.KnowledgeNote) {
                NovaScreens.bodyText(act, inner, note.l0)
                NovaScreens.mutedText(act, inner, "Learned from ${note.props["source"] ?: "a pointed source"}")
                if (readNoteId == note.id) {
                    NovaScreens.bodyText(act, inner, note.body)
                }
                NovaScreens.secondaryButton(act, inner, if (readNoteId == note.id) "Close the note" else "Read the note") {
                    readNoteId = if (readNoteId == note.id) "" else note.id
                    refresh()
                }
                NovaScreens.secondaryButton(act, inner, "Forget this note") {
                    val gone = NovaLearn.forgetNote(storeDir, note.id, System.currentTimeMillis())
                    if (gone != null) {
                        NovaJournal.write("learn", "forgotten", gone.relPath)
                        if (readNoteId == note.id) readNoteId = ""
                        packsStatus = "Forgotten — that note no longer answers."
                    } else {
                        packsStatus = "That note could not be forgotten — it may already be gone."
                    }
                    refresh()
                }
            }
            for ((slug, name) in packs.toSortedMap()) {
                NovaScreens.section(act, inner, name)
                val inPack = notes.filter { it.pack == slug }
                if (inPack.isEmpty()) {
                    NovaScreens.mutedText(act, inner, "No notes in this pack yet.")
                }
                for (n in inPack) noteRow(n)
            }
            val unpacked = notes.filter { it.pack == null }
            if (unpacked.isNotEmpty()) {
                NovaScreens.section(act, inner, "Knowledge (no pack)")
                for (n in unpacked) noteRow(n)
            }
        } catch (e: Exception) {
            NovaScreens.mutedText(act, inner, "The packs could not be read: ${e.message}")
        }
    }

    /** The import itself, called by the activity's pick-result
     *  leg with the picked file's text. Every outcome — success
     *  with counts, or the exact named failure — is surfaced in
     *  chat and re-rendered on this page. The snapshot is taken
     *  BEFORE the merge, always, and a failed snapshot refuses
     *  the import rather than merging unprotected. */
    fun runImport(act: NovaMainActivity, kind: String, text: String) {
        val parsed = NovaImport.parseExport(text)
        val root = parsed.root
        if (root == null) {
            // LD-2: a refused import file is held at the
            // quarantine seam with its reason — set aside as
            // evidence, never silently dropped.
            var surfaced = parsed.error
            val dir = NovaQuarantine.liveStoreDir()
            if (dir != null) {
                val id = NovaQuarantine.hold(
                    dir, "import", "import/$kind",
                    NovaImport.quarantineReasonForParseError(text),
                    text, System.currentTimeMillis(), "ANY"
                )
                surfaced += " The file was set aside in quarantine ($id)."
            }
            importStatus = surfaced
            NovaChat.surfaceNote(surfaced)
            act.show("setpage", "memory")
            return
        }
        val guard = NovaImport.accountGuard(root, NovaAccounts.sessionId())
        if (guard.isNotEmpty()) {
            importStatus = guard
            NovaChat.surfaceNote(guard)
            act.show("setpage", "memory")
            return
        }
        if (!NovaStore.snapshotBackupNow()) {
            val msg = "Import stopped: the pre-import snapshot could not be written, so nothing was imported — an import never merges without its rollback snapshot."
            importStatus = msg
            NovaChat.surfaceNote(msg)
            act.show("setpage", "memory")
            return
        }
        // LD-2: malformed rows are held at the quarantine
        // seam BEFORE the merge — set aside with their reason
        // and named in the report, instead of vanishing into
        // the merge's skip count. Duplicates are valid records
        // already here; they are never held, and the merge
        // still skips them exactly as before.
        var heldRows = 0
        val dir = NovaQuarantine.liveStoreDir()
        if (dir != null) {
            val invalid = if (kind == "chats") {
                NovaImport.invalidChatRows(root.optJSONArray("chats") ?: JSONArray())
            } else {
                NovaImport.invalidMemoryRows(root.optJSONArray("memories") ?: JSONArray())
            }
            val now = System.currentTimeMillis()
            for ((n, raw) in invalid.withIndex()) {
                NovaQuarantine.hold(
                    dir, "import", "import/$kind",
                    NovaQuarantine.REASON_RECORD_MISSING_SUBJECT,
                    raw, now + n, "RECORDS", journalIt = false
                )
            }
            if (invalid.isNotEmpty()) {
                heldRows = invalid.size
                try {
                    NovaJournal.write(
                        "quarantine", "input",
                        "Held $heldRows malformed row(s) from an import of $kind: ${NovaQuarantine.REASON_RECORD_MISSING_SUBJECT}. They are set aside in quarantine and were not imported."
                    )
                } catch (e: Exception) {
                }
            }
        }
        val store = NovaStore.store()
        val result = NovaStore.mutate {
            val merged = if (kind == "chats") {
                val current = store.optJSONArray("chats") ?: JSONArray().also { store.put("chats", it) }
                NovaImport.mergeChats(current, root.optJSONArray("chats") ?: JSONArray())
            } else {
                val current = store.optJSONArray("memories") ?: JSONArray().also { store.put("memories", it) }
                NovaImport.mergeMemories(current, root.optJSONArray("memories") ?: JSONArray())
            }
            NovaStore.saveNow()
            merged
        }
        var line = NovaImport.reportLine(if (kind == "chats") "chats" else "memories", result)
        if (heldRows > 0) {
            line += " $heldRows malformed row(s) were set aside in quarantine — not imported."
        }
        importStatus = line
        NovaJournal.logAction("Import ($kind): $line", "done")
        NovaChat.surfaceNote(line)
        act.show("setpage", "memory")
    }
}
