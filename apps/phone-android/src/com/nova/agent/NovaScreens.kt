package com.nova.agent

import android.content.Intent
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaPanelLogic — the left panel's pure behaviour (owner
 * correction 2026-11-16, fence F-I): tab order and the
 * side-chat listing rule, with NO Android view
 * code, so the gate fixtures can prove them host-side
 * (tests/fixtures/PanelFixture.kt). The panel UI in
 * [NovaScreens.chatsList] is a thin render over these functions.
 */
object NovaPanelLogic {

    /** The tab set, in default order — the SAME ids and order
     *  the panel tab order starts from.
     *  "chat" is the panel's "Main chat" row. There is NO "feed"
     *  id: Feed was removed by owner ruling (2026-11-14).
     *  V14 DP-3 (2026-11-16 ruling): the set is FOUR — "her" is
     *  dropped. Her page survives as the logo-tap sheet only
     *  (DP-11); it is not a tab anywhere the set is consumed,
     *  and a saved order still carrying "her" drops it here.
     *  vc87 UNION (owner laws, both stand): "library" is
     *  dropped (vc78 removal) AND "feeds" joins (vc79) — the
     *  set is FOUR (chat/ideas/goals/feeds), and a saved order
     *  still carrying "library" drops it here the same way.
     *  The id is "feeds", never the singular "feed": that id
     *  named the removed pre-vc69 machinery and stays banned.
     *  vc210 §B: "marketing" joins at the END of the default
     *  order (owner steer, 2026-11-30) — a new row in the
     *  restored TABS section; it never had a tab before.
     *  vc211 §J (owner order, 2026-11-30 20:57 EST):
     *  "marketing" is OUT again, whole — the row set returns
     *  to the six; a saved order still carrying it drops it
     *  here like every retired id. */
    val TAB_IDS = listOf("chat", "ideas", "goals", "feeds", "book", "video")

    /** vc88 CHANGE 10 (owner, 2026-11-18 14:18 EST): the
     *  panel's highlighted tab derives from the tab he is
     *  ACTUALLY on — the current screen when it is itself a
     *  tab; the remembered tab only when he is on a sub-page
     *  (a goal, a person) that lives under a tab; "chat"
     *  only when neither says anything. The highlight is
     *  never hard-coded to the first entry and never rides
     *  a stale relay: whatever door he used to get here,
     *  the render reads where he is. */
    fun currentTab(screen: String, remembered: String): String =
        if (screen in TAB_IDS) screen
        else if (remembered in TAB_IDS) remembered
        else "chat"

    /** vc96 Defect B: the panel's glow derives from the SELECTION
     *  record alone — the tab he last selected (written at every
     *  panel-row tap and every non-chat tab landing). The live
     *  screen is never an input: the dock — the only panel form
     *  reachable on device — is visible only while the host
     *  screen is "chat", so currentTab's live-screen leg pinned
     *  the dock's glow to Main chat no matter what he selected
     *  (the owner's device verdict on v15.5.7: "The glow is
     *  still there"). currentTab itself stands for the drawer /
     *  full-page derivations and the back-chevron landing. */
    fun selectedTab(remembered: String): String =
        if (remembered in TAB_IDS) remembered else "chat"

    /** vc93 A1-1: the docked panel's render policy as a pure
     *  seam — a render is due whenever the dock is visible and
     *  either it has never rendered or the tab it last rendered
     *  no longer matches the tab the derivation names now.
     *  Selection is an invalidation input in its own right, so
     *  a tab switch repaints the dock even when no visibility
     *  transition (or animator settle) ever fires.
     *  vc96 Defect B: the comparison runs through selectedTab —
     *  the selection record alone. The vc93 form compared
     *  through currentTab(screen, remembered); at every dock
     *  render the screen is "chat", so it compared "chat" to
     *  "chat" forever and the mismatch leg could never fire. */
    fun shouldRenderDock(visible: Boolean, rendered: Boolean, renderedTab: String, remembered: String): Boolean = visible && (!rendered || renderedTab != selectedTab(remembered))

    /** vc96 Defect D: the panel bottom row's fixed overhead —
     *  everything the Search label's width is NOT: row padding
     *  32 + pill margins 8 + the two 52dp circles 104 + pill
     *  padding 28 + search icon 20 + label margin 8 = 200dp.
     *  The label's available width is the panel's width minus
     *  this; pre-fix the overhead was 220dp and the label was
     *  the weighted leftover that absorbed any deficit (it
     *  stacked "Se/arc/h" on the owner's 271dp fitted dock).
     *  The fixture drives this seam over the host x font-scale
     *  matrix; production reads the same constant's geometry
     *  in panelBottomRow. */
    const val SEARCH_PILL_OVERHEAD_DP = 200
    fun searchLabelBudgetDp(panelWidthDp: Int): Int = panelWidthDp - SEARCH_PILL_OVERHEAD_DP

    /** Panel row labels: the tab-bar label, except "chat", which
     *  the screenshot of record names "Main chat". */
    fun tabLabel(id: String): String = when (id) {
        "chat" -> "Main chat"
        "ideas" -> "Ideas"
        "goals" -> "Goals"
        "feeds" -> "Feeds"
        "book" -> "Book"
        "video" -> "Video"
        "her" -> "Her"
        else -> id
    }

    /** Feather line icon per tab row (res/drawable names).
     *  vc62 J3: an unknown id maps to null — NO icon — never to
     *  the ic_step_spark star (the old catch-all fallback). The
     *  panel row renders nothing for a null icon. */
    fun tabIcon(id: String): String? = when (id) {
        "chat" -> "ic_tab_chat"
        "ideas" -> "ic_tab_ideas"
        "goals" -> "ic_tab_goals"
        "feeds" -> "ic_tab_feeds"
        "book" -> "ic_tab_book"
        "video" -> "ic_tab_video"
        "her" -> "ic_tab_her"
        else -> null
    }

    // ---------- vc233 §PANEL-LABELS (owner, 2026-12-04
    // 15:56 EST: the panel ships exactly like the
    // nova-panel-new-style preview — "I want it just like
    // that with the number count") ----------
    // vc230 LEG 6 (owner, 2026-12-05 — build 138: "Fix it
    // you took it out"): this block and its render roads
    // in NovaScreens below are RESTORED on this branch
    // from the vc233 lane's shipped 135 formation, where
    // the integration line had dropped them — the panel
    // stood as bare icons only on his phone.

    /** One-line description under each tab's label, the
     *  preview's form. Plain words, hers. */
    fun tabDescription(id: String): String = when (id) {
        "chat" -> "Her main conversation"
        "ideas" -> "Ideas she keeps for you"
        "goals" -> "What you are working toward"
        "feeds" -> "Stories from your sources"
        "book" -> "Customers, notes and money"
        "video" -> "Videos she makes for you"
        else -> ""
    }

    /** The Live row's description (the phone row — it is
     *  not a tab and takes no tab id). */
    const val LIVE_DESCRIPTION = "Talk with her, live"

    /** Each tab tile's colour (hex) — the preview's
     *  coloured icon tiles. Null for an unknown id: no
     *  tile colour, no tile. */
    fun tabTileHex(id: String): String? = when (id) {
        "chat" -> "#22D3EE"
        "ideas" -> "#A78BFA"
        "goals" -> "#22C55E"
        "feeds" -> "#F59E0B"
        "book" -> "#2DD4BF"
        "video" -> "#818CF8"
        else -> null
    }

    /** The Live tile's colour. */
    const val LIVE_TILE_HEX = "#38BDF8"

    /** A row's count: the number its real store holds,
     *  or null when the row has no countable store —
     *  null draws NO number, never an invented one.
     *  [counts] is built live at panel build by
     *  NovaScreens.panelCounts from the stores
     *  themselves; a tab id absent from the map has no
     *  count to show. */
    fun tabCount(id: String, counts: Map<String, Int>): Int? = counts[id]

    /** The panel's form: labeled rows unless he flipped
     *  the toggle to icons-only. An absent setting =
     *  labeled (the shipped form of this build). */
    fun labeledMode(stored: Boolean?): Boolean = stored ?: true

    /** A side chat's preview line: its last message's
     *  text, whitespace-collapsed and clipped — "" when
     *  the chat holds no message text. */
    fun sideChatPreview(chat: JSONObject): String {
        val msgs = chat.optJSONArray("messages") ?: return ""
        for (i in msgs.length() - 1 downTo 0) {
            val t = msgs.optJSONObject(i)?.optString("text", "")?.trim().orEmpty()
            if (t.isNotEmpty()) {
                val flat = t.replace(Regex("\\s+"), " ")
                return if (flat.length > 64) flat.substring(0, 64).trimEnd() + "…" else flat
            }
        }
        return ""
    }

    /** A side chat's time label from its last-activity
     *  epoch: "" when unknown; a clock time when the
     *  activity is today's, a short date before that. */
    fun sideChatTimeLabel(lastMs: Long, nowMs: Long): String {
        if (lastMs <= 0L) return ""
        val a = java.util.Calendar.getInstance().apply { timeInMillis = lastMs }
        val b = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        val sameDay = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
            a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        return if (sameDay) {
            java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(lastMs))
        } else {
            java.text.SimpleDateFormat("MMM d", java.util.Locale.US).format(java.util.Date(lastMs))
        }
    }

    /**
     * Resolve the display order from the saved settings.tabOrder
     * array (a saved order wins; unknown ids drop out;
     * duplicates collapse; any tab the saved order omits is
     * appended in default order). This panel logic is the only
     * tab-order contract: the bottom tab bar that once read the
     * same key through an activity-side copy is deleted in vc92
     * (owner fix-everything order 2026-11-19 + inspection §3).
     * vc210 §B: RESTORED whole with the TABS section (the
     * vc205 deletion of this contract is reversed by the
     * restoration; the text above is the vc203 form).
     */
    fun tabOrder(saved: JSONArray?): List<String> {
        val out = mutableListOf<String>()
        if (saved != null) {
            for (i in 0 until saved.length()) {
                val id = saved.optString(i)
                if (id in TAB_IDS && id !in out) out.add(id)
            }
        }
        for (id in TAB_IDS) if (id !in out) out.add(id)
        return out
    }

    /** One reorder step: swap [id] with its neighbour ([dir] -1
     *  = up, +1 = down). At an edge, or for an unknown id, the
     *  order comes back unchanged — a move never wraps or drops. */
    fun moved(order: List<String>, id: String, dir: Int): List<String> {
        val idx = order.indexOf(id)
        if (idx < 0) return order
        val swap = idx + dir
        if (swap !in order.indices) return order
        val out = order.toMutableList()
        val tmp = out[idx]
        out[idx] = out[swap]
        out[swap] = tmp
        return out
    }

    /** The persisted shape of an order: settings.tabOrder is a
     *  JSONArray of tab-id strings, nothing else. */
    fun tabOrderArray(order: List<String>): JSONArray {
        val arr = JSONArray()
        for (id in order) arr.put(id)
        return arr
    }

    /** vc205 (build 113 — owner, 2026-11-30 06:06 EST: "If
     *  I want to bring it out the panel I can swipe to the
     *  right it come out"): the chat-face swipe that brings
     *  the panel out, as a pure seam. The swipe qualifies
     *  when the rightward travel from the touch-down point
     *  reaches [minDxPx] (the caller converts
     *  [PANEL_SWIPE_MIN_DX_DP] to px) AND dominates the
     *  vertical travel at least [PANEL_SWIPE_DOMINANCE] to
     *  one — a vertical scroll, whose travel is
     *  vertical-first, can never qualify, and neither can a
     *  leftward drag or a short nudge. Judged on the live
     *  delta, so the door can fire mid-gesture the moment
     *  the shape is clear. No edge-start term: the swipe may
     *  begin anywhere on the chat face. */
    const val PANEL_SWIPE_MIN_DX_DP = 48
    const val PANEL_SWIPE_DOMINANCE = 2f
    fun panelOpenSwipe(dxPx: Float, dyPx: Float, minDxPx: Float): Boolean =
        dxPx >= minDxPx && dxPx > PANEL_SWIPE_DOMINANCE * kotlin.math.abs(dyPx)

    // ---------- side chats ----------

    /**
     * The main/side rule: NovaChat's model has NO main/side flag —
     * the chats array is append-ordered and NovaChat.activeChat()
     * itself falls back to chats[0], so chats[0] IS the main chat
     * and every later chat is a side chat.
     */
    fun mainChatId(chats: JSONArray): String =
        if (chats.length() > 0) chats.optJSONObject(0)?.optString("id", "") ?: "" else ""

    /** The side chats (all but chats[0]), newest first — the
     *  presentation order the previous chats page used. */
    fun sideChats(chats: JSONArray): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (i in chats.length() - 1 downTo 1) {
            chats.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

}

/** The face's non-chat screens, built from native views. */
object NovaScreens {

    private fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }

    fun section(act: NovaMainActivity, parent: LinearLayout, title: String) {
        val tv = NovaUi.text(act, title, 13f, act.theme.muted)
        tv.setPadding(0, NovaUi.dp(act, 16), 0, NovaUi.dp(act, 4))
        parent.addView(tv)
    }

    fun row(act: NovaMainActivity, parent: LinearLayout, title: String, sub: String, maxLines: Int = 1, onTap: () -> Unit) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.VERTICAL
        r.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 8), NovaUi.dp(act, 4), NovaUi.dp(act, 8))
        // vc93 A3-12: pressed-state feedback via the shared
        // NovaUi.rowPress helper (transparent by default,
        // surfaceAlt while pressed).
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
        NovaUi.pressClean(r)
        // vc70 (sweep S-17 reconciled with A-2): the padding snap
        // stands, and a title-only row still meets the touch
        // floor via minimum height. vc93 A3-11: that floor is
        // raised from 40dp to the 48dp platform guideline.
        r.minimumHeight = NovaUi.dp(act, 48)
        val t = NovaUi.text(act, title, 15f, act.theme.text)
        t.maxLines = maxLines
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        r.addView(t)
        if (sub.isNotEmpty()) {
            val s = NovaUi.text(act, sub, 12.5f, act.theme.muted)
            s.maxLines = 2
            s.ellipsize = android.text.TextUtils.TruncateAt.END
            r.addView(s)
        }
        r.setOnClickListener { onTap() }
        parent.addView(r)
    }

    // ---------- Logs & snapshots page (vc97 Item 3) ----------

    // The armed Restore confirm on the archive page, keyed by
    // snapshot id so a refresh re-render keeps the confirm
    // under its own row (the NovaSettingsRollback idiom).
    private var armedArchiveRestoreId: String = ""
    private var armedArchiveDetailsId: String = ""

    /**
     * vc97 Item 3 (owner order 2026-11-19 12:07 EST): the
     * "Logs & snapshots" Settings page (route setpage/archive,
     * wired at NovaMainActivity's setpage seam beside the
     * Memory/Rollback pages): her error journal's summary line,
     * the saved-snapshot list with per-snapshot Restore (the
     * Rollback page's confirm pattern; the owner's tap is the
     * restore warrant — NovaSnapshots.restore with
     * ownerRequested = true) and Export rows, a journal Export
     * row, the export index ("so it can still find them"), and
     * the near-cap banner when NovaArchive.nearCap trips.
     * vc98 (Lane W4): the journal section also carries one
     * statement line — settled chats export their original to
     * Download/Nova-Exports before summarizing (the automatic
     * chat-summary pass is export-first as of vc98).
     * Existing design language only (section / bodyText /
     * mutedText / styledButton helpers, theme tokens), so both
     * themes render it; no row truncates its text.
     */
    fun archivePage(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val storeDir = NovaStore.currentFile()?.parentFile
        if (storeDir == null) {
            bodyText(act, inner, "Her store is not loaded yet, so there is nothing to show here. Open the chat once and come back.")
            return
        }
        bodyText(act, inner, "Her error journal and her saved snapshots live inside the app, under one set of caps. Export either one out to your Download/Nova-Exports folder whenever you like — every export is indexed here, so she can still find it later.")
        val usage = NovaArchive.usage(storeDir)
        if (NovaArchive.nearCap(storeDir)) {
            section(act, inner, "Close to full")
            bodyText(act, inner, "Heads up: ${nearCapText(usage)} Export what you want to keep — when a cap is hit, snapshots are pruned oldest first, and every prune is recorded in her journal, never silent.")
        }
        section(act, inner, "Error journal")
        val summaryLine = try {
            NovaErrorJournal.summaryLine(storeDir)
        } catch (e: Exception) {
            ""
        }
        // NovaErrorJournal.summaryLine is empty when the
        // journal holds nothing — the page says so plainly.
        bodyText(act, inner, summaryLine.ifEmpty { "No failures logged yet." })
        mutedText(act, inner, "${usage.journal.count} distinct failures kept as summaries (cap ${usage.journal.capCount}) · ${NovaArchive.sizeLine(usage.journal.bytes)} of ${NovaArchive.sizeLine(usage.journal.capBytes)}")
        secondaryButton(act, inner, "Export error journal") {
            val result = NovaArchive.exportJournal(storeDir, NovaArchive.MediaStorePublisher(act))
            NovaChat.surfaceNote(
                if (result.ok) "Exported the error journal as ${result.displayName} — it's in your Download/Nova-Exports folder."
                else "Exporting the error journal hit a problem: ${result.error} — nothing was published."
            )
            refresh()
        }
        // vc98 (Lane W4): one owner-visible statement of the
        // chat export-before-conversion process — statement
        // only, no new controls.
        bodyText(act, inner, "Settled chats export their original to Download/Nova-Exports before summarizing.")
        section(act, inner, "Snapshots")
        mutedText(act, inner, "${usage.snapshots.count} of ${usage.snapshots.capCount} snapshots · ${NovaArchive.sizeLine(usage.snapshots.bytes)} of ${NovaArchive.sizeLine(usage.snapshots.capBytes)}")
        val snaps = NovaArchive.snapshotEntries(storeDir, newestFirst = true)
        if (snaps.isEmpty()) {
            mutedText(act, inner, "No snapshots stand right now. The ones she holds are listed here with what they hold — tap Details on any of them for its full form.")
        }
        for (entry in snaps) {
            val id = entry.optString("id", "")
            if (id.isEmpty()) continue
            val name = entry.optString("name", "").ifEmpty { id }
            bodyText(act, inner, name, 15f)
            val ts = entry.optLong("ts", 0)
            val datePart = if (ts > 0) "Saved ${NovaArchive.stampLine(ts)} · " else ""
            mutedText(act, inner, "$datePart${NovaArchive.sizeLine(entry.optLong("bytes", 0))}")
            val reason = entry.optString("reason", "")
            if (reason.isNotEmpty()) mutedText(act, inner, reason)
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            // The FULL-DETAILS form (owner order 2026-11-26,
            // approved form): the same eight fields as the
            // Rollback page's (NovaSaveDetails), from this
            // snapshot's own record.
            val detailsBtn = styledButton(act)
            detailsBtn.text = "Details"
            detailsBtn.setOnClickListener {
                armedArchiveDetailsId = if (armedArchiveDetailsId == id) "" else id
                refresh()
            }
            row.addView(detailsBtn)
            val restore = styledButton(act)
            restore.text = "Restore"
            restore.setOnClickListener {
                armedArchiveRestoreId = id
                refresh()
            }
            row.addView(restore, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            val export = styledButton(act)
            export.text = "Export"
            export.setOnClickListener {
                val result = NovaArchive.exportSnapshot(storeDir, id, NovaArchive.MediaStorePublisher(act))
                NovaChat.surfaceNote(
                    if (result.ok) "Exported \"$name\" as ${result.displayName} — it's in your Download/Nova-Exports folder."
                    else "Exporting \"$name\" hit a problem: ${result.error}"
                )
                refresh()
            }
            row.addView(export, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            inner.addView(row)
            if (armedArchiveDetailsId == id) {
                // The full-details form for this snapshot:
                // why from its recorded reason, belongs-to
                // derived from its name family, last-done
                // from the journal inside its stored store
                // copy (read only now that the form is open).
                val totalBytes = snaps.sumOf { it.optLong("bytes", 0) }
                val storedBody = NovaSnapshots.snapshotDir(storeDir, id)
                    ?.let { File(it, "store.json") }
                    ?.let { try { it.readText(Charsets.UTF_8) } catch (e: Exception) { null } }
                val fields = NovaSaveDetails.archiveFields(
                    why = reason.ifEmpty { null },
                    belongs = NovaSaveDetails.archiveBelongs(name, reason),
                    lastDone = NovaSaveDetails.lastDoneFromBody(storedBody),
                    savedLine = if (ts > 0) NovaArchive.stampLine(ts) else NovaSaveDetails.NOT_RECORDED,
                    sizeLine = NovaArchive.sizeLine(entry.optLong("bytes", 0)),
                    totalLine = NovaArchive.sizeLine(totalBytes),
                    count = snaps.size
                )
                for ((label, value) in NovaSaveDetails.lines(fields)) {
                    mutedText(act, inner, "$label — $value")
                }
            }
            if (armedArchiveRestoreId == id) {
                bodyText(act, inner, "Restore \"$name\"? Where she is right now is snapshotted first, so this can be undone — and the restore is recorded in her journal.")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = styledButton(act)
                yes.text = "Yes, restore"
                yes.setOnClickListener {
                    armedArchiveRestoreId = ""
                    val outcome = try {
                        NovaSnapshots.restore(storeDir, id, ownerRequested = true)
                    } catch (e: Exception) {
                        null
                    }
                    NovaChat.surfaceNote(
                        when (outcome) {
                            NovaSnapshots.Outcome.RESTORED ->
                                "Restored \"$name\". Where she was just now was snapshotted first, so you can come back from this same list."
                            NovaSnapshots.Outcome.REFUSED_HEALTHY ->
                                "That restore was refused: her current state is healthy and settled, and nothing was changed."
                            NovaSnapshots.Outcome.DEFERRED_MOVING ->
                                "That restore is held for a moment: her state is mid-write right now. Nothing was changed — try again in a few seconds."
                            NovaSnapshots.Outcome.NOT_FOUND ->
                                "That snapshot could not be found, so nothing was restored."
                            else ->
                                "That restore could not be carried out, so nothing was changed."
                        }
                    )
                    refresh()
                }
                confirmRow.addView(yes)
                val no = styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    armedArchiveRestoreId = ""
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                inner.addView(confirmRow)
            }
        }
        // gate build: the device-proof family — READ AND
        // EXPORT ONLY (gate design section 5.3). Decisions
        // are made on the case-summary card in chat and
        // nowhere else; this section shows the gate tool's
        // state, the cases on disk with their derived
        // states, and exports a case on his tap. Nothing
        // here promotes anything.
        section(act, inner, "Device proofs")
        bodyText(act, inner, "This page can display and export device-proof cases and the promotion ledger. This build does not create verification cases or submit them to the checker yet; no build is promoted from this page.")
        mutedText(act, inner, "Promotion gate tool: ${NovaLinux.gateToolState(act)} (tool version ${NovaLinuxCore.GATE_TOOL_VERSION})")
        val chain = NovaDeviceProofs.readLedger(storeDir)
        mutedText(
            act, inner,
            "Promotion ledger: ${chain.entries.size} entries" +
                if (chain.problems.isEmpty()) " · chain verified"
                else " · CHAIN PROBLEM: ${chain.problems.joinToString(", ")} — affected legs derive HOLD"
        )
        val proofCases = NovaDeviceProofs.caseDirs(storeDir)
        if (proofCases.isEmpty()) {
            mutedText(act, inner, "No verification cases are stored. The app has no shipped producer for these cases, so a build cannot enter the device-proof promotion flow yet.")
        }
        for (caseDir in proofCases) {
            val buildName = caseDir.parentFile?.name ?: ""
            val reportId = caseDir.name
            bodyText(act, inner, "Case $reportId", 15f)
            val report = NovaPromotionGate.readCaseReport(caseDir)
            val gateResult = report?.optJSONObject("gate_result")
            val reportLine = when {
                report == null -> "no report yet — the case stays HOLD"
                gateResult == null -> "report exists; audit checker did not run — the case stays HOLD"
                gateResult.optBoolean("promotable", false) ->
                    "audit record passed; report decision remains ${report.optString("decision", "HOLD_DO_NOT_PROMOTE")}"
                else -> "audit checker HOLD (${gateResult.optJSONArray("violations")?.length() ?: 0} violation(s))"
            }
            val index = NovaDeviceProofs.derivedIndex(storeDir, NovaDeviceProofs.caseManifest(caseDir))
            mutedText(
                act, inner,
                "Build $buildName · derived state ${index.optString("build_state", "PENDING")}" +
                    " · $reportLine"
            )
            val parts = buildName.split("-", limit = 2)
            val caseVc = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val caseVn = parts.getOrNull(1) ?: ""
            val exportProof = styledButton(act)
            exportProof.text = "Export case"
            exportProof.setOnClickListener {
                val result = NovaArchive.exportDeviceProofCase(
                    storeDir, caseVc, caseVn, reportId, NovaArchive.MediaStorePublisher(act)
                )
                NovaChat.surfaceNote(
                    if (result.ok) "Exported the device-proof case as ${result.displayName} — it's in your Download/Nova-Exports folder."
                    else "Exporting the case hit a problem: ${result.error} — nothing was published."
                )
                refresh()
            }
            inner.addView(exportProof)
        }
        val exported = NovaArchive.exports(storeDir)
        if (exported.isNotEmpty()) {
            section(act, inner, "Exported")
            mutedText(act, inner, "Files she has exported to Download/Nova-Exports, and what each one holds — her search checks this index before it ever looks through phone storage.")
            for (e in exported) {
                val ts = e.optLong("ts", 0)
                val whenPart = if (ts > 0) "${NovaArchive.stampLine(ts)} · " else ""
                mutedText(act, inner, "$whenPart${e.optString("displayName", "")} — ${e.optString("holds", "")}")
            }
        }
    }

    /** Which store(s) tripped the near-cap line, in plain
     *  words for the banner. Pure over the usage snapshot. */
    private fun nearCapText(usage: NovaArchive.Usage): String = when {
        usage.journal.nearCap && usage.snapshots.nearCap ->
            "her error journal and her snapshots are both close to their caps."
        usage.journal.nearCap ->
            "her error journal is close to its cap (${usage.journal.count} distinct failures, ${NovaArchive.sizeLine(usage.journal.bytes)} kept)."
        else ->
            "her snapshots are close to their cap (${usage.snapshots.count} saved, ${NovaArchive.sizeLine(usage.snapshots.bytes)} kept)."
    }

    fun bodyText(act: NovaMainActivity, parent: LinearLayout, text: String, size: Float = 13.5f) {
        val tv = NovaUi.text(act, text, size, act.theme.text)
        tv.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
        parent.addView(tv)
    }

    fun mutedText(act: NovaMainActivity, parent: LinearLayout, text: String) {
        val tv = NovaUi.text(act, text, 12.5f, act.theme.muted)
        tv.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
        parent.addView(tv)
    }

    /** vc93 A3-31: the shared markdown-lite document renderer
     *  (Help / Legal docs, connector notes). The raw text is
     *  split on blank lines into paragraphs, each rendered via
     *  the [bodyText] idiom; a line starting "# " / "## "
     *  becomes a bold heading (16f / 14f) with its marker
     *  stripped, and "**" pairs are stripped everywhere else.
     *  No new dependency — plain text surgery only. */
    fun docText(act: NovaMainActivity, parent: LinearLayout, raw: String) {
        val blocks = raw.replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        for (block in blocks) {
            val text = block.trim()
            if (text.isEmpty()) continue
            when {
                text.startsWith("## ") -> {
                    val tv = NovaUi.text(act, text.removePrefix("## ").replace("**", ""), 14f, act.theme.text, bold = true)
                    tv.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
                    parent.addView(tv)
                }
                text.startsWith("# ") -> {
                    val tv = NovaUi.text(act, text.removePrefix("# ").replace("**", ""), 16f, act.theme.text, bold = true)
                    tv.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
                    parent.addView(tv)
                }
                else -> bodyText(act, parent, text.replace("**", ""))
            }
        }
    }

    fun actionButton(act: NovaMainActivity, parent: LinearLayout, label: String, onTap: () -> Unit) {
        // vc67: the PRIMARY button — the mode primary fill
        // (NovaTheme.primary(); the vc67 palette values this
        // note once carried are superseded — vc99 re-based
        // every token on the premium themes), onPrimary ink,
        // radius from the scale. RESERVED for important
        // actions; every
        // lesser action rides secondaryButton / dangerButton
        // below (audit: Vc67ThemeFixture's button census).
        // vc70 (§2 root fix): every helper button carries a
        // default 8dp bottom margin (Spacing.SM) in its layout
        // params, so stacked buttons never touch — spacing is
        // no longer each caller's job.
        val b = Button(act)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        b.setTextColor(NovaTheme.onPrimary())
        b.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
        b.setOnClickListener { onTap() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        parent.addView(b, lp)
    }

    /**
     * vc67: the SECONDARY button — outlined treatment from the
     * Professional spec: secondary fill, hairline border,
     * secondary ink. The default for every action that is not
     * an important commit (open / load / test / export / back…).
     */
    fun secondaryButton(act: NovaMainActivity, parent: LinearLayout, label: String, onTap: () -> Unit) {
        val b = Button(act)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        b.setTextColor(NovaTheme.secondaryText())
        b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        b.setOnClickListener { onTap() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        parent.addView(b, lp)
    }

    /**
     * vc67: the DANGER-SECONDARY button — outlined, danger ink
     * (White spec: soft-red delete actions). For remove /
     * disconnect / delete / forget class actions: destructive
     * but not primary-filled.
     */
    fun dangerButton(act: NovaMainActivity, parent: LinearLayout, label: String, onTap: () -> Unit) {
        val b = Button(act)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        b.setTextColor(NovaTheme.danger())
        b.background = NovaUi.flatDanger(act, NovaTheme.Radius.MEDIUM)
        b.setOnClickListener { onTap() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        parent.addView(b, lp)
    }

    /**
     * A hand-rolled button in Nova's look (Muse-look restyle,
     * 2026-11-16): the NovaUi.button treatment — rounded
     * surfaceAlt fill, hairline stroke, text colour, no all-caps —
     * for sites that need the Button handle itself (dynamic text,
     * visibility or enabled state changed after creation). The
     * caller sets label and listener exactly as before.
     */
    fun styledButton(act: NovaMainActivity): Button {
        // vc67: the hand-rolled button IS the secondary
        // treatment (outlined, secondary fill/ink, scale radius).
        val b = Button(act)
        b.isAllCaps = false
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        b.setTextColor(NovaTheme.secondaryText())
        b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        return b
    }

    /**
     * A hand-rolled input in Nova's look (Muse-look restyle,
     * 2026-11-16): the NovaUi.input treatment — white surface
     * fill, hairline stroke, radius 14, 12dp padding, text colour
     * with a muted hint — for sites that need the EditText handle
     * itself. Input type, lines and content stay exactly as the
     * caller sets them; only the styling is applied here.
     */
    fun styledInput(act: NovaMainActivity): EditText {
        // vc67: inputs wear the INPUT ground token
        // (NovaTheme.inputBg(); the vc67 palette values this
        // note once carried are superseded by vc99), scale
        // radius and scale padding.
        val e = EditText(act)
        // vc93 A3-25: pin the text size at 15sp, matching NovaUi.input.
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        e.setTextColor(act.theme.text)
        e.setHintTextColor(act.theme.muted)
        e.background = NovaUi.flatInput(act, NovaTheme.Radius.MEDIUM)
        val pad = NovaUi.dp(act, NovaTheme.Spacing.MD)
        e.setPadding(pad, pad, pad, pad)
        return e
    }

    /**
     * The Muse-language tint for platform RadioButton /
     * CheckBox controls (UI build, W-TABS, P-2/R-6): without an
     * explicit tint those controls render in the PLATFORM
     * theme's accent — not a NovaTheme token in either theme.
     * Checked = ink (the toggle-ON colour), unchecked = muted.
     * Apply as `buttonTintList = NovaScreens.inkToggleTint(act)`
     * on every radio/check a page builds.
     */
    fun inkToggleTint(act: NovaMainActivity): android.content.res.ColorStateList =
        android.content.res.ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            ),
            intArrayOf(act.theme.text, act.theme.muted)
        )

    /**
     * vc99: platform AlertDialog chrome wears the theme —
     * the same platform-leak class as [inkToggleTint]. A
     * dialog built by the platform otherwise keeps the
     * platform's own window ground and button colours in
     * both modes, while only its content rows are Nova's.
     * Call AFTER show(): the window gets a rounded drawable
     * filled with the elevated-surface token (hairline rim,
     * the flat idiom), and the buttons take token inks —
     * the positive button in the main text ink (or the
     * danger ink when the caller marks that button as the
     * site's destructive action), the negative and neutral
     * buttons muted (or danger when marked destructive).
     * A button the dialog does not have is simply skipped.
     */
    fun paintDialog(
        act: NovaMainActivity,
        dialog: android.app.AlertDialog,
        destructiveButton: Int = 0
    ) {
        dialog.window?.setBackgroundDrawable(
            NovaUi.rounded(
                NovaTheme.surfaceElevated(), NovaTheme.Radius.MEDIUM, act,
                NovaTheme.hairline()
            )
        )
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setTextColor(
            if (destructiveButton == android.app.AlertDialog.BUTTON_POSITIVE) {
                NovaTheme.danger()
            } else {
                NovaTheme.text()
            }
        )
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setTextColor(
            if (destructiveButton == android.app.AlertDialog.BUTTON_NEGATIVE) {
                NovaTheme.danger()
            } else {
                NovaTheme.muted()
            }
        )
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setTextColor(
            if (destructiveButton == android.app.AlertDialog.BUTTON_NEUTRAL) {
                NovaTheme.danger()
            } else {
                NovaTheme.muted()
            }
        )
        // BUILD 33 §MOTIONSITES (leg D): the dialog rises
        // in — the same tokens as every sheet in the family.
        // This seam serves the side panel's dialogs (rename
        // / clear / compact / delete / list); the dialog's
        // paint, buttons and behaviour stand as painted.
        dialog.window?.decorView?.let { NovaMotion.riseIn(it) }
    }

    // ---------- V14 values (W4 screens) ----------
    // The v14 values for the surfaces in this file, named for
    // the INTERFACE-V14 contract tokens they carry (W1 owns
    // NovaTheme; at W4 build time the new token functions —
    // panelCard / glassFill / glassStroke / careAmber — were
    // not yet in NovaTheme.kt, so the values live here as
    // literals of record from the v14 sheets and the
    // coordinator can re-point them at the tokens when W1
    // lands, with no value change). Page values follow
    // NovaTheme.dark; chat/panel/monitor glass values are the
    // constant space-dark set (DP-19 hybrid).


    // ---------- vc130: the shared Settings-look components ----------
    //
    // The walkthrough's approved Settings form (the whole-
    // Settings assembly, approved 2026-11-20 16:13 EST)
    // needs three components the tree did not have: a state
    // pill, a working switch row, and shared fold/radio
    // builders (the picker and the settings pages each kept
    // private twins). They live here, once, and every
    // Settings surface consumes them.

    /** The pill tones, named for the state they state. */
    enum class PillTone { ON, OFF, WARN, INFO, NEVER }

    /** One state pill: 10sp bold on its tone's ground, full-round. */
    fun pillView(act: NovaMainActivity, text: String, tone: PillTone): TextView {
        val (bg, fg) = when (tone) {
            PillTone.ON -> NovaTheme.okBg() to NovaTheme.ok()
            PillTone.OFF -> NovaTheme.surfaceAlt() to NovaTheme.muted()
            PillTone.WARN -> NovaTheme.warnBg() to NovaTheme.warn()
            PillTone.INFO -> NovaTheme.infoBg() to NovaTheme.info()
            PillTone.NEVER -> NovaTheme.dangerBg() to NovaTheme.danger()
        }
        val tv = NovaUi.text(act, text, 10f, fg, bold = true)
        tv.background = NovaUi.rounded(bg, NovaTheme.Radius.PILL, act)
        tv.setPadding(NovaUi.dp(act, 8), NovaUi.dp(act, 3), NovaUi.dp(act, 8), NovaUi.dp(act, 3))
        return tv
    }

    /** Add a state pill to [parent]. */
    fun pill(act: NovaMainActivity, parent: LinearLayout, text: String, tone: PillTone) {
        parent.addView(pillView(act, text, tone))
    }

    /**
     * A real switch row: title + sub on the left, a working
     * switch on the right; tapping anywhere on the row flips
     * it and reports the NEW state. The tree had no Switch
     * widget — this is built from the same rounded drawables
     * as every other control: green track + knob right when
     * on, grey track + knob left when off.
     */
    fun switchRow(
        act: NovaMainActivity, parent: LinearLayout,
        title: String, sub: String, on: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 6))
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(NovaUi.text(act, title, 14.5f, NovaTheme.text(), bold = true))
        if (sub.isNotEmpty()) texts.addView(NovaUi.text(act, sub, 12f, NovaTheme.muted()))
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val track = FrameLayout(act)
        track.background = NovaUi.rounded(
            if (on) NovaTheme.okBg() else NovaTheme.surfaceAlt(),
            NovaTheme.Radius.PILL, act,
            if (on) NovaTheme.ok() else NovaTheme.hairline()
        )
        val knob = View(act)
        val knobLp = FrameLayout.LayoutParams(NovaUi.dp(act, 21), NovaUi.dp(act, 21))
        knobLp.gravity = Gravity.CENTER_VERTICAL or (if (on) Gravity.END else Gravity.START)
        knobLp.leftMargin = NovaUi.dp(act, 3)
        knobLp.rightMargin = NovaUi.dp(act, 3)
        knob.background = NovaUi.circle(act, if (on) NovaTheme.ok() else NovaTheme.muted())
        track.addView(knob, knobLp)
        r.addView(track, LinearLayout.LayoutParams(NovaUi.dp(act, 46), NovaUi.dp(act, 27)))
        // BUILD 33 §MOTIONSITES (leg D): the switch springs
        // on the tap — a small scale pulse on the track, on
        // the shared tokens, before the toggle reports. The
        // knob's rest position and the row's look stand.
        r.setOnClickListener { NovaMotion.springToggle(track); onToggle(!on) }
        parent.addView(r)
    }

    /** The shared fold head: a tappable hairline box naming a fold and its open state. */
    fun foldHead(act: NovaMainActivity, parent: LinearLayout, label: String, open: Boolean, onTap: () -> Unit) {
        val tv = NovaUi.text(act, (if (open) "▾  " else "▸  ") + label, 13f, NovaTheme.text(), bold = true)
        tv.background = NovaUi.flatCard(act, NovaTheme.Radius.SMALL)
        tv.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 10))
        // BUILD 33 §MOTIONSITES (leg D): the fold head's
        // press eases — the shared tokens' press spring.
        NovaMotion.springPress(tv)
        tv.setOnClickListener { onTap() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        parent.addView(tv, lp)
    }

    /**
     * The shared radio row: a radio dot, a name, a sub line,
     * an optional badge after the name, and an optional
     * full-width note under the row (the dead-provider
     * reasons ride it). A disabled row renders muted and
     * does not take taps.
     */
    fun radioRow(
        act: NovaMainActivity, parent: LinearLayout,
        label: String, sub: String, badge: String,
        checked: Boolean, enabled: Boolean, note: String = "",
        onTap: () -> Unit
    ) {
        val outer = LinearLayout(act)
        outer.orientation = LinearLayout.VERTICAL
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        // A3-11: the row helpers' floor is 48dp — carried
        // here from the two private radioRows this shared
        // one succeeds (vc130 fix: the floor was lost in the
        // consolidation; restored at the root).
        r.minimumHeight = NovaUi.dp(act, 48)
        r.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 7), NovaUi.dp(act, 4), NovaUi.dp(act, 7))
        if (enabled) {
            r.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, NovaTheme.surfaceAlt())
            // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
            NovaUi.pressClean(r)
            // BUILD 33 §MOTIONSITES (leg D): the radio row's
            // press eases — the shared tokens' press spring.
            NovaMotion.springPress(r)
            r.setOnClickListener { onTap() }
        }
        val ink = if (enabled) NovaTheme.text() else NovaTheme.muted()
        val dot = NovaUi.text(act, if (checked) "◉" else "○", 15f, ink)
        dot.setPadding(0, 0, NovaUi.dp(act, 10), 0)
        r.addView(dot)
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val nameRow = LinearLayout(act)
        nameRow.orientation = LinearLayout.HORIZONTAL
        nameRow.gravity = Gravity.CENTER_VERTICAL
        nameRow.addView(NovaUi.text(act, label, 14f, ink, bold = checked))
        if (badge.isNotEmpty()) {
            val b = NovaUi.text(act, badge, 10f, NovaTheme.muted(), bold = true)
            b.setPadding(NovaUi.dp(act, 8), 0, 0, 0)
            nameRow.addView(b)
        }
        texts.addView(nameRow)
        if (sub.isNotEmpty()) texts.addView(NovaUi.text(act, sub, 11.5f, NovaTheme.muted()))
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        outer.addView(r)
        if (note.isNotEmpty()) {
            val n = NovaUi.text(act, note, 12f, NovaTheme.warn())
            n.setPadding(NovaUi.dp(act, 29), 0, NovaUi.dp(act, 4), NovaUi.dp(act, 6))
            outer.addView(n)
        }
        parent.addView(outer)
    }

    /** A page card with the amber care border — the walked pages' locked / blocked cards. */
    fun warnCard(act: NovaMainActivity, parent: LinearLayout): LinearLayout {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.rounded(NovaTheme.card(), NovaTheme.Radius.MEDIUM, act, NovaTheme.warn())
        val pad = NovaUi.dp(act, NovaTheme.Spacing.LG)
        card.setPadding(pad, pad, pad, pad)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.MD)
        parent.addView(card, lp)
        return card
    }

    /** vc67: the ACCESS WITH CARE amber = the mode warning. */
    fun v14CareAmber(): Int = NovaTheme.warn()


    /** A page card container — vc67: radius and spacing from
     *  the Professional scale (16 radius, 16 padding, 12 below)
     *  — the feature-per-card surface every settings page uses. */
    fun v14Card(act: NovaMainActivity, parent: LinearLayout): LinearLayout {
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.premiumCard(act) // owner 2026-12-13: AAA premium card surface
        val pad = NovaUi.dp(act, 16) // skill grid: card padding 16dp (app-ui-layout-design)
        card.setPadding(pad, pad, pad, pad)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = NovaUi.dp(act, NovaTheme.Spacing.MD)
        parent.addView(card, lp)
        return card
    }


    fun drawerInk(act: NovaMainActivity): Int = NovaTheme.text()
    fun drawerMuted(act: NovaMainActivity): Int = NovaTheme.muted()
    fun drawerSectionInk(act: NovaMainActivity): Int = NovaTheme.muted()

    fun drawerHairlineColor(act: NovaMainActivity): Int = NovaTheme.hairline()

    // Her-page pills/rows: vc71 (GLASS) retires the vc66
    // translucent accent-tint mechanism (pillGlassFill /
    // glassStroke(active) — argb(46/140) washes are exactly
    // what the opacity law forbids). Her seg pills and chat
    // rows now wear real glass at their sites: the active seg
    // pill is glassPrimary, rows are glassPanel (the active
    // row's rim is the solid accent). The helpers are deleted
    // (F-3 hygiene idiom — dead translucent paint is how a
    // retired fill comes back).
    // (These are HER-PAGE surfaces on the mode sheet — not
    // Monitor chrome; the mon* set below stays constant-dark
    // because it floats on the PC's streamed screen.)
    // The mon* set is Monitor chrome — CONSTANT Midnight under
    // both themes (stay-dark exception): it floats on the PC's
    // streamed screen, never on interface ground. vc71
    // (GLASS): every translucent mon* fill becomes the adopted
    // preview's SOLID stay-dark material — the pill ground
    // #0A0E1E (NovaTheme.glassFill), the idle-button fill
    // monBtnBg, the window tile (glassWin at the sites). The
    // DRIVING state (vc70 E-2: constant in BOTH modes — it
    // must NOT mode-flip) becomes the preview's green glass
    // (NovaUi.flatDrive + driveInk at the repaint sites).
    // vc71: the mon* FILL helpers (monGlassBorder / monExitFill /
    // monStatusFill / monPillFill / monBtnFill / monPasteFill /
    // monDrivingFill) are DELETED — every Monitor site now
    // builds its glass directly (NovaUi.flatMonPill /
    // glassMonBtn / glassWin / glassDrive / glassCircle), and
    // dead fill helpers are how a retired translucent fill
    // comes back (F-3 idiom). The ink helpers stay.
    // vc73 Amendment 8: the Monitor inks re-base on the NEW
    // dark ink #ECEEF0 (monStatusInk on monPillBg = 15.86:1,
    // monBtnInk on monBtnBg = 13.04:1 — track5 report).

    // ---------- chats list (the drawer / side panel) ----------
    //
    // Rebuilt 2026-11-16 to the owner's screenshot of record
    // (the real Muse app's left panel; fence F-I): serif "Nova"
    // title → TABS → SIDE CHATS → bottom row
    // (gear / Search pill / pencil). Every element FUNCTIONS:
    // the behaviour lives in NovaPanelLogic + NovaChat and is
    // fixture-proved host-side (PanelFixture).
    // vc210 §B (owner steer, 2026-11-30): the TABS section
    // is RESTORED whole, in its vc203 form (the vc205
    // removal reversed) — heading, reorder hint, the tab
    // rows and their long-press reorder stand again.
    // vc211 §J: the Marketing row the vc210 section gained
    // is OUT with the marketing capability whole.

    /** The panel's reorder mode: entered by a tab row's long
     *  press, left by the section's "Done reordering" door.
     *  vc210 §B: restored with the TABS section (vc203 form). */
    var panelReorder: Boolean = false

    /** The panel's selected tab (the glow's tab), derived on
     *  every panel render from the selection record. vc210
     *  §B: restored with the TABS section (vc203 form). */
    var panelTab: String = "chat"

    private fun panelCaption(act: NovaMainActivity, parent: LinearLayout, title: String) {
        // V14 DP-15 (.dr-sec): 13sp / 700, section grey
        // (#8A8F9C dark / #7A8194 light), letter-spacing .06em.
        val tv = NovaUi.text(act, title, 13f, drawerSectionInk(act), bold = true)
        try { tv.letterSpacing = 0.06f } catch (e: Exception) { }
        tv.setPadding(0, NovaUi.dp(act, 16), 0, NovaUi.dp(act, 8))
        parent.addView(tv)
    }

    private fun drawerHairline(act: NovaMainActivity, parent: LinearLayout) {
        val v = View(act)
        v.setBackgroundColor(drawerHairlineColor(act))
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 1))
        parent.addView(v)
    }

    /** vc233 §PANEL-LABELS: the panel rows' counts, read
     *  LIVE from the stores themselves at panel build —
     *  chats (NovaChat.chats), ideas + goals (the store's
     *  own seeded arrays), feeds (the feeds cache's
     *  items), book (the book's customers), video (the
     *  video jobs list). A store that cannot be read
     *  contributes NO entry — its row draws no number,
     *  never an invented one. The Live row has no
     *  countable store: it carries its call door, not a
     *  count, exactly as previewed. */
    fun panelCounts(): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        try { out["chat"] = NovaChat.chats().length() } catch (e: Exception) { }
        try { NovaStore.store().optJSONArray("ideas")?.let { out["ideas"] = it.length() } } catch (e: Exception) { }
        try { NovaStore.store().optJSONArray("goals")?.let { out["goals"] = it.length() } } catch (e: Exception) { }
        try { NovaFeedsDevice.loadCache()?.let { out["feeds"] = it.items.size } } catch (e: Exception) { }
        try { out["book"] = NovaBook.customers().length() } catch (e: Exception) { }
        try { out["video"] = NovaVideoJobs.jobs().size } catch (e: Exception) { }
        return out
    }

    /**
     * The drawer / left panel (V14 DP-15). One rendering serves
     * both forms: the slide-over drawer (default) and the
     * DOCKED left panel on the chat screen (the layout
     * amendment: navigation lives in the left panel; W2 re-homes
     * this call into leftDock with [docked] = true — the rows,
     * the hidden-name idiom and every control are identical;
     * only the in-panel back chevron is omitted when docked,
     * because W2 draws the dock's own header strip with its
     * in/out icon). The slide-over's width (84%, max 340dp) and
     * scrim are the container's (NovaMainActivity.openPanel —
     * W2's file; the container's width there is the same 84%,
     * max 340dp, on both open and close).
     */
    fun chatsList(act: NovaMainActivity, box: LinearLayout, docked: Boolean = false) {
        // vc88 CHANGE 10: the highlight derives from the tab
        // he is actually on (NovaPanelLogic.currentTab over
        // the live screen; lastTabScreen is only the
        // sub-page fallback). The F-K relay alone left the
        // glow stuck on Main chat whenever the remembered
        // tab had not been refreshed by the door he used.
        // vc89 CHANGE 4: the remembered tab IS refreshed by
        // every door now — NovaMainActivity.show() records it
        // at every tab landing and panelTabRow's tap records
        // it at the switch — so this fallback carries the tab
        // he is actually on (on v15.5.1 it was written only
        // at panel-open time and stayed "chat" through every
        // tab switch: the glow stuck on the first tab).
        // vc96 Defect B: the derivation now reads the SELECTION
        // record alone (selectedTab). vc88/vc89 read it through
        // currentTab over the live screen — sound for the
        // drawer and the full-page form, but the dock renders
        // only while the host screen is "chat", so the live
        // leg outvoted the selection at every dock render and
        // the glow stayed on Main chat (owner's v15.5.7 device
        // verdict). For the drawer/page forms the record equals
        // the tab he is on, so their behaviour is unchanged.
        // vc210 §B: this derivation is RESTORED with the TABS
        // section (vc203 form; vc205 had deleted it with the
        // section).
        panelTab = NovaPanelLogic.selectedTab(act.lastTabScreen)
        // V14 DP-15 ground: black (light: white) on the whole
        // panel surface — container, scroller and content.
        // vc66 F5 note: v14's #drawer also carries a box-shadow
        // separator (0 0 40px rgba(0,0,0,.6)) against the chat.
        // The native flat-face elevation census (UiFlatFixture
        // §9.1 — every .elevation in src parses to 0) forbids
        // re-adding it as elevation, so the separator stays the
        // one the shell already paints: the slide-over's scrim
        // (NovaMainActivity.openPanel) and the docked form's
        // separator, which is visual only — the left handle
        // was removed in vc94. The drawer's own grounds are one v14
        // family per mode (white/#ECEEF2 light, black/#26262B
        // dark) — the coherence this site owns.
        box.background = NovaUi.panelGround(act)
        val inner = scrollBox(act, box)
        (inner.parent as? View)?.background = NovaUi.panelGround(act)
        inner.background = NovaUi.panelGround(act)
        if (!docked) {
            // vc60 G5 step 4: the slide-over panel has no topBar,
            // so its back control lives IN-panel — a top row above
            // the title: the same chevron disc as Her page's ✕
            // (46dp surface circle), glyph ic_line_chevron_left,
            // returning to the furniture tab the panel covers
            // (lastTabScreen — the field that already records
            // exactly that). No stack involvement: the panel is
            // an overlay, not a navigation step. The DOCKED form
            // omits it — W2's dock header strip carries the
            // panel's own in/out icon there.
            val panelBackRow = LinearLayout(act)
            panelBackRow.orientation = LinearLayout.HORIZONTAL
            val panelBack = LinearLayout(act)
            panelBack.orientation = LinearLayout.HORIZONTAL
            panelBack.gravity = Gravity.CENTER
            panelBack.background = NovaUi.flatCircleCard(act)
            panelBack.elevation = NovaUi.dp(act, 0).toFloat()
            panelBack.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
            val panelBackIcon = NovaUi.lineIcon(act, "ic_line_chevron_left", 22, act.theme.text)
            if (panelBackIcon != null) panelBack.addView(panelBackIcon) else panelBack.addView(NovaUi.text(act, "‹", 19f, act.theme.text))
            panelBack.contentDescription = "Back"
            // vc62 J6: in the drawer this chevron just dismisses
            // the drawer (the page underneath never left); on the
            // legacy page path it lands on the remembered tab.
            panelBack.setOnClickListener { if (act.isPanelOpen()) act.closePanel() else act.show(act.lastTabScreen) }
            panelBackRow.addView(panelBack)
            inner.addView(panelBackRow)
        }
        // Head (V14 DP-15, #drawer .dr-title): her name at
        // 30sp / 700 (settings.novaName, default Nova). The
        // DOCKED form omits the head too (W2 integration note,
        // 2026-11-16): W2's dock header strip carries the
        // panel's identity + in/out icon on the chat screen.
        if (!docked) {
            val title = NovaUi.text(
                act, NovaStore.settings().optString("novaName", "Nova").ifEmpty { "Nova" }, 30f, drawerInk(act), bold = true
            )
            title.setPadding(0, NovaUi.dp(act, 8), 0, NovaUi.dp(act, 2))
            inner.addView(title)
        }

        // ---- TABS (vc210 §B: RESTORED whole, vc203 form) ----
        panelCaption(act, inner, "TABS")
        val hint = NovaUi.text(
            act,
            if (panelReorder) "Reorder mode — tap ↑ or ↓ to move a tab."
            else "You can reorder with a long press",
            16f, drawerMuted(act)
        )
        inner.addView(hint)
        // vc233 §PANEL-LABELS: the form toggle, exactly as
        // previewed — Labeled rows (tile + label +
        // description + real count) or Icons-only (the
        // vc224 glyph-alone rows). The setting persists;
        // the panel rebuilds on the flip. The counts are
        // read live from the stores at this build
        // (panelCounts) — a store that cannot be read
        // gives its row no number, never an invented one.
        val labeled = NovaPanelLogic.labeledMode(
            if (NovaStore.settings().has("panelLabeled")) NovaStore.settings().optBoolean("panelLabeled") else null
        )
        switchRow(act, inner, "Labeled rows", "Labels, details and counts — off gives icons only", labeled) { on ->
            NovaStore.settings().put("panelLabeled", on)
            NovaStore.saveNow()
            act.show("chats")
        }
        val counts = if (labeled) panelCounts() else emptyMap()
        val order = NovaPanelLogic.tabOrder(NovaStore.settings().optJSONArray("tabOrder"))
        for (id in order) inner.addView(panelTabRow(act, id, order, labeled, counts))
        // vc225 §PANEL-PHONE-ICON (owner, 2026-12-03 08:48
        // EST: "Make a phone icon inside the left panel"):
        // the phone row stands HERE, after the TABS rows,
        // on the deleted Call row's own site (vc66 F9 /
        // vc90 Change 3a — the panel's Call row was deleted
        // with the in-chat voice call entire). It is NOT a
        // tab: it is not in TAB_IDS, it takes no part in
        // tabOrder / lastTabScreen / panelTab, and it
        // navigates nowhere — it opens the call pill over
        // the flow. Its form is the panel's settled form
        // from build 33 (§TABS-ICONS): the glyph alone,
        // bare — no label drawn, no bubble/chip/halo behind
        // it — 26dp, pressClean, the name only in its
        // contentDescription. Every other row, word and
        // destination is unchanged.
        // vc233 §PANEL-LABELS: in the panel's labeled form
        // the phone row becomes the preview's Live row
        // (tile + label + description, panelPhoneRow's
        // labeled branch); in icons-only form it keeps the
        // vc225 form above, word for word. Its tap, its
        // non-tab standing and its destination never move.
        inner.addView(panelPhoneRow(act, labeled))
        if (panelReorder) {
            secondaryButton(act, inner, "Done reordering") {
                panelReorder = false
                act.show("chats")
            }
        }

        // vc66 F9 (bare-face ruling, 2026-11-17 03:17 EST):
        // the header call pill's doors were re-homed as
        // labeled panel rows — Share chat + Call lived here,
        // one tap from the face. (Search + Settings are the
        // panel's bottom row, per F8.)
        // vc90 Change 3a: the panel's Call row is DELETED with
        // the in-chat voice call entire — no call entry point
        // remains in the panel.
        // vc94 Order 8 (owner, 2026-11-19 07:41 EST): the
        // panel's Share chat row is DELETED too — "Remove the
        // share button inside the left panel keep the know."
        // The panel keeps its tabs, its chats list, Rename
        // and Delete; sharing a chat lives on in the chat
        // screen's own menu and the per-message Share, which
        // this order does not touch. panelActionRow is
        // deleted with its last caller.

        inner.addView(NovaUi.spacer(act, 8))
        drawerHairline(act, inner)
        inner.addView(NovaUi.spacer(act, 4))

        // ---- SIDE CHATS ----
        panelCaption(act, inner, "SIDE CHATS")
        // Main-chat doors (owner 2026-12-14): the main/active chat
        // gets the same clear/delete rights as every side chat.
        val mainChatId = NovaPanelLogic.mainChatId(NovaChat.chats())
        if (mainChatId.isNotEmpty()) {
            secondaryButton(act, inner, "Clear main chat") {
                val d = android.app.AlertDialog.Builder(act)
                    .setTitle("Clear main chat?")
                    .setMessage("Every message in the main chat is emptied — the chat stays. Her long-term memories are a separate system and are not touched.")
                    .setPositiveButton("Clear main chat") { _, _ ->
                        if (NovaChat.clearMessages(mainChatId)) {
                            NovaLink.sendPcJob("[ctrl] session-clear $mainChatId", mainChatId) { }
                            NovaJournal.logAction("Main chat messages cleared from the panel", "done")
                            act.show("chats")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                paintDialog(act, d, android.app.AlertDialog.BUTTON_POSITIVE)
            }
            secondaryButton(act, inner, "Delete main chat") {
                val d = android.app.AlertDialog.Builder(act)
                    .setTitle("Delete main chat?")
                    .setMessage("The main chat and all its messages will be removed. A fresh main chat starts next time you open Chat.")
                    .setPositiveButton("Delete") { _, _ ->
                        if (NovaChat.deleteChat(mainChatId)) {
                            NovaLink.sendPcJob("[ctrl] session-delete $mainChatId", mainChatId) { }
                            NovaJournal.logAction("Main chat deleted from the panel", "done")
                            act.show("chats")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                paintDialog(act, d, android.app.AlertDialog.BUTTON_POSITIVE)
            }
        }
        val side = NovaPanelLogic.sideChats(NovaChat.chats())
        if (side.isEmpty()) {
            val emptyHint = NovaUi.text(act, "Will appear here if you start one.", 16f, drawerMuted(act))
            emptyHint.setPadding(NovaUi.dp(act, 12), 0, NovaUi.dp(act, 12), 0)
            inner.addView(emptyHint)
        }
        for (c in side) inner.addView(panelSideChatRow(act, c))
        inner.addView(NovaUi.spacer(act, 8))
        drawerHairline(act, inner)

        // vc58 (D8): no identity row — his panel picture ends
        // the list at the bottom row, and his panel spec of
        // record carries no identity row. His account doors
        // (Edit profile / Switch account / Sign out) live on
        // the Her page's Identity pane and the account gate
        // (the Settings › Nova Account page that also carried
        // them is deleted, vc73 Amendment 13).

        // ---- Bottom row, pinned under the scroll (the
        // screenshot's Search pill / pencil row) ----
        box.addView(panelBottomRow(act))
    }

    /** One TABS row — vc66 F8 (owner ruling 2026-11-17 03:15
     *  EST): a FULL LABELED ROW, Muse side-panel style: 26dp
     *  glyph + name, ALWAYS visible (Main chat / Ideas / Goals
     *  — the four TAB_IDS (vc87 union); the Feeds row is
     *  the new vc79 surface, not the removed pre-vc69 Feed;
     *  there is no Library row, his removal law stands, and
     *  no "her" row, DP-3). This
     *  supersedes DP-15's hidden-name/hold-to-reveal idiom and
     *  DP-5's colour-only state FOR THE PANEL TAB ROWS: the
     *  selected row wears the GLOW halo (vc82, tabGlowHalo);
     *  glyph + name wear the full ink on EVERY row — vc88
     *  Change 10 struck the muted treatment for unselected
     *  rows (owner, 2026-11-18 14:22 EST: the three middle
     *  tabs get the same colour as the other rows; the halo
     *  is the only difference). Glyph artwork is the
     *  v14-ported set (Goals the checkbox-and-check); the
     *  current row uses its filled variant where the set
     *  has one (chat, ideas). Tap navigates; long-press
     *  enters reorder mode (unchanged), where ↑/↓ controls
     *  move the row (persisted to the SAME settings.tabOrder
     *  every consumer reads).
     *  vc210 §B: RESTORED whole with the TABS section (vc203
     *  form; vc205 had deleted it with the section).
     *  vc211 §J: the "marketing" landing branch the vc210
     *  restoration added is OUT with the capability — no
     *  marketing row stands to land anywhere.
     *  vc224 §TABS-ICONS (owner, 2026-12-03 05:52 EST: "the
     *  tabs underneath the messages, make them icons" +
     *  "No Bubble around it the icons.."): the row now
     *  renders its GLYPH ALONE, BARE — no text label is
     *  drawn, and NO bubble, chip, disc, pill or any other
     *  background shape stands behind the glyph: the icon
     *  itself is the whole tab, and the SELECTED state is
     *  carried by the glyph alone — lit at full ink (with
     *  its filled variant where the set has one, chat /
     *  ideas) against the unselected glyphs' dim ink. The
     *  vc82 glow halo is REMOVED with the label: a halo
     *  behind the row is a background behind the glyph,
     *  and his word bars it. (This supersedes vc88 Change
     *  10's same-colour rule for these rows — that rule
     *  stood because the halo was the only state carrier;
     *  with the state on the glyph, lit-vs-dim is the
     *  carrier, exactly as his refinement names it.) The
     *  tab's name survives only as the row's spoken
     *  identity — its contentDescription (and the
     *  self-drive's tap name) — never as drawn text.
     *  Everything else is exactly as shipped: the same six
     *  destinations in the same order, the same full-row
     *  tap target, the same navigation, the same
     *  long-press reorder with its ↑/↓ controls. */
    private fun panelTabRow(act: NovaMainActivity, id: String, order: List<String>, labeled: Boolean = false, counts: Map<String, Int> = emptyMap()): LinearLayout {
        val current = panelTab == id
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        // vc224 §TABS-ICONS: NO background stands on the row
        // in any state — the vc82 glow halo that stood here
        // for the current row is removed (a halo behind the
        // row is a background behind the glyph, and his word
        // bars any bubble/shape behind the icons). The row
        // is bare panel ground; the glyph alone carries the
        // tab and its state.
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched row.
        NovaUi.pressClean(r)
        r.contentDescription = NovaPanelLogic.tabLabel(id)
        // vc224 §TABS-ICONS: the glyph carries the selected
        // state — the current row's glyph stands LIT at the
        // full drawer ink, every unselected glyph DIM at the
        // drawer muted ink (lit vs dim, his refinement's own
        // terms). This supersedes vc88 Change 10's
        // same-colour rule for these rows: that rule stood
        // because the (now removed) halo was the only state
        // carrier; the carrier is the glyph now.
        val rowTint = if (current) drawerInk(act) else drawerMuted(act)
        val rowIcon: String? = when (id) {
            // One icon treatment for every row: the filled
            // variant only on the current row (the ideas rule,
            // now the chat rule too — the chat row wore its
            // filled bubble unconditionally before vc88).
            "chat" -> if (current) "ic_tab_chat_filled" else NovaPanelLogic.tabIcon(id)
            "ideas" -> if (current) "ic_tab_ideas_filled" else NovaPanelLogic.tabIcon(id)
            "goals" -> "ic_line_goals_check"
            else -> NovaPanelLogic.tabIcon(id)
        }
        if (labeled) {
            // vc233 §PANEL-LABELS (owner, 2026-12-04: the
            // panel exactly like the nova-panel-new-style
            // preview, "just like that with the number
            // count"): the preview's row — a COLOURED ICON
            // TILE (the tab's own colour, the glyph on it
            // in white), the LABEL beside it, a one-line
            // DESCRIPTION under the label, and the row's
            // REAL COUNT at the right where its store
            // counts one (NovaPanelLogic.tabCount over the
            // live panelCounts map — no entry, no number).
            // The selected row's label stands bold; every
            // row keeps the same full-row tap target, the
            // same navigation, the same long-press reorder
            // with its ↑/↓ controls below.
            val tile = LinearLayout(act)
            tile.orientation = LinearLayout.HORIZONTAL
            tile.gravity = Gravity.CENTER
            val tileHex = NovaPanelLogic.tabTileHex(id)
            if (tileHex != null) {
                tile.background = NovaUi.rounded(NovaTheme.parseHexColor(tileHex), 10, act)
            }
            tile.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, 40), NovaUi.dp(act, 40))
            if (rowIcon != null) {
                NovaUi.lineIcon(act, rowIcon, 22, NovaTheme.iconOnAccent())?.let { tile.addView(it) }
            }
            r.addView(tile)
            val texts = LinearLayout(act)
            texts.orientation = LinearLayout.VERTICAL
            val textsLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            textsLp.leftMargin = NovaUi.dp(act, 12)
            texts.addView(NovaUi.text(act, NovaPanelLogic.tabLabel(id), 16f, drawerInk(act), bold = current))
            val desc = NovaPanelLogic.tabDescription(id)
            if (desc.isNotEmpty()) {
                val d = NovaUi.text(act, desc, 12.5f, drawerMuted(act))
                d.maxLines = 1
                d.ellipsize = android.text.TextUtils.TruncateAt.END
                texts.addView(d)
            }
            r.addView(texts, textsLp)
            val count = NovaPanelLogic.tabCount(id, counts)
            if (count != null) {
                r.addView(NovaUi.text(act, count.toString(), 15f, drawerMuted(act)))
            }
        } else {
            // vc62 J3: a null row icon (unknown tab id) renders no
            // icon view at all. vc224: with the label gone, such a
            // row stands empty but keeps its tap target — every
            // one of the six real tabs carries a glyph, so this
            // is the unknown-id road only, exactly as before.
            if (rowIcon != null) {
                val iv = NovaUi.lineIcon(act, rowIcon, 26, rowTint)
                if (iv != null) {
                    iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, 26), NovaUi.dp(act, 26))
                    r.addView(iv)
                }
            }
            // vc224 §TABS-ICONS: NO label is built in the
            // icons-only form — the tab is its glyph alone.
            // The name stands only in the contentDescription
            // above (the row's spoken identity; the
            // self-drive's tap reads the same name), never
            // as drawn text on the row.
        }
        if (panelReorder) {
            for ((dir, iconName) in listOf(-1 to "ic_line_chevron_up", 1 to "ic_line_chevron_down")) {
                val btn = LinearLayout(act)
                btn.orientation = LinearLayout.HORIZONTAL
                btn.gravity = Gravity.CENTER
                btn.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
                // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean on the reorder control too.
                NovaUi.pressClean(btn)
                NovaUi.lineIcon(act, iconName, 18, drawerInk(act))?.let { btn.addView(it) }
                btn.setOnClickListener {
                    val newOrder = NovaPanelLogic.moved(order, id, dir)
                    if (newOrder != order) {
                        NovaStore.settings().put("tabOrder", NovaPanelLogic.tabOrderArray(newOrder))
                        NovaStore.saveNow()
                        NovaJournal.logAction("Tabs reordered from the panel: ${newOrder.joinToString(",")}", "done")
                        act.show("chats")
                    }
                }
                r.addView(btn)
            }
        }
        // vc66 F8: no wireNameReveal on tab rows — the name is
        // always visible; there is nothing to reveal.
        r.setOnClickListener {
            if (panelReorder) return@setOnClickListener
            panelTab = id
            // vc89 CHANGE 4: the tap IS a tab switch — record
            // it in the panel's actual selection state (the
            // activity's remembered tab) at the switch itself,
            // beside the local field. show(id) below records
            // the same landing (NovaMainActivity.show), so the
            // next panel build — drawer, dock or full page —
            // derives its glow from this tab, never from the
            // stale value the vc88 build left behind.
            act.lastTabScreen = id
            if (id == "chat") {
                // Main chat = chats[0] (NovaPanelLogic's rule):
                // open THAT chat, not whatever was last active.
                val mainId = NovaPanelLogic.mainChatId(NovaChat.chats())
                if (mainId.isNotEmpty()) NovaChat.switchChat(mainId)
                act.show("chat")
            } else {
                act.show(id)
            }
        }
        r.setOnLongClickListener {
            if (!panelReorder) {
                panelReorder = true
                act.show("chats")
                true
            } else false
        }
        return r
    }

    /** vc225 §PANEL-PHONE-ICON — the phone row (owner,
     *  2026-12-03 08:48 EST: "Make a phone icon inside the
     *  left panel"). It is NOT a tab row: it is not in
     *  TAB_IDS, it never writes lastTabScreen / panelTab,
     *  and it navigates nowhere. Its tap opens the call
     *  pill over the flow (NovaMainActivity.toggleCallPill)
     *  and starts the live session behind it — the live
     *  conversation itself stays in the ORIGINAL chat
     *  interface (no new screen). Form: the panel's settled
     *  form from build 33 (§TABS-ICONS) — the glyph alone,
     *  bare, 26dp, no label drawn, no bubble/chip/halo
     *  behind it; the name lives only in the
     *  contentDescription. The glyph is ic_line_phone, the
     *  feather handset the tree already carries. */
    private fun panelPhoneRow(act: NovaMainActivity, labeled: Boolean = false): LinearLayout {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        // vc224 §TABS-ICONS, same rule as the tab rows: no
        // background stands on the row in any state.
        NovaUi.pressClean(r)
        r.contentDescription = "Phone"
        if (labeled) {
            // vc233 §PANEL-LABELS: the preview's Live row —
            // its coloured tile, the "Live" label beside
            // it, its one-line description. It carries NO
            // count (Live has no countable store — its
            // door is the call itself). The tap is build
            // 34's settled behaviour, unchanged: it opens
            // the call pill over the flow (hang up + mute
            // only, on the pill).
            val tile = LinearLayout(act)
            tile.orientation = LinearLayout.HORIZONTAL
            tile.gravity = Gravity.CENTER
            tile.background = NovaUi.rounded(NovaTheme.parseHexColor(NovaPanelLogic.LIVE_TILE_HEX), 10, act)
            tile.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, 40), NovaUi.dp(act, 40))
            NovaUi.lineIcon(act, "ic_line_phone", 22, NovaTheme.iconOnAccent())?.let { tile.addView(it) }
            r.addView(tile)
            val texts = LinearLayout(act)
            texts.orientation = LinearLayout.VERTICAL
            val textsLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            textsLp.leftMargin = NovaUi.dp(act, 12)
            texts.addView(NovaUi.text(act, "Live", 16f, drawerInk(act)))
            val d = NovaUi.text(act, NovaPanelLogic.LIVE_DESCRIPTION, 12.5f, drawerMuted(act))
            d.maxLines = 1
            d.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(d)
            r.addView(texts, textsLp)
        } else {
            val iv = NovaUi.lineIcon(act, "ic_line_phone", 26, drawerMuted(act))
            if (iv != null) {
                iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, 26), NovaUi.dp(act, 26))
                r.addView(iv)
            }
        }
        r.setOnClickListener {
            act.toggleCallPill()
        }
        return r
    }

    /** One SIDE CHATS row: chat icon + title ALWAYS VISIBLE
     *  (vc66 F8 — the v14 hidden-name/hold-reveal idiom is
     *  struck; the clone's drawer lists chats by title at rest).
     *  The active chat's row wears the selected fill.
     *  Tap opens the chat; long-press offers Rename /
     *  Delete (the owner's 2026-11-14 chat controls; the
     *  Share item is removed by vc94 Order 8, 2026-11-19)
     *  plus — vc90 Change 8 (owner order 2026-11-18 20:59
     *  EST) — Clear messages and Compact, through
     *  NovaChat's operations. (Branch is NOT a panel
     *  action: it lives in the chat screen's Open menu —
     *  vc94 Order 11 as corrected, 2026-11-19 07:49 EST.) */
    private fun panelSideChatRow(act: NovaMainActivity, c: JSONObject): LinearLayout {
        val id = c.optString("id")
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val titleText = c.optString("title", "Chat").ifEmpty { "Chat" }
        r.contentDescription = titleText
        if (id.isNotEmpty() && id == NovaStore.store().optString("activeChatId", "")) {
            r.background = NovaUi.flatPanel(act, 16)
        }
        var iconView: View? = null
        val iv = NovaUi.lineIcon(act, "ic_tab_chat", 26, drawerInk(act))
        if (iv != null) {
            iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, 26), NovaUi.dp(act, 26))
            r.addView(iv)
            iconView = iv
        }
        // vc233 §PANEL-LABELS: the preview's side-chat row —
        // the title, its PREVIEW (the chat's last message,
        // NovaPanelLogic.sideChatPreview) under it, and its
        // TIME (the chat's last activity, sideChatTimeLabel)
        // at the right. Preview and time draw only when the
        // record holds them — an empty chat shows its title
        // alone, exactly as before.
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        val title = NovaUi.text(act, titleText, 20f, drawerInk(act))
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        texts.addView(title)
        val preview = NovaPanelLogic.sideChatPreview(c)
        if (preview.isNotEmpty()) {
            val p = NovaUi.text(act, preview, 13f, drawerMuted(act))
            p.maxLines = 1
            p.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(p)
        }
        val textsLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        textsLp.leftMargin = NovaUi.dp(act, 12)
        r.addView(texts, textsLp)
        val timeLabel = NovaPanelLogic.sideChatTimeLabel(
            NovaChatSummaries.lastActivityMs(c), System.currentTimeMillis()
        )
        if (timeLabel.isNotEmpty()) {
            r.addView(NovaUi.text(act, timeLabel, 12f, drawerMuted(act)))
        }
        // Visible delete door (owner 2026-12-14): the long-press
        // menu keeps its Delete item; this row-end button is the
        // same confirm, one tap away.
        val delBtn = NovaUi.text(act, "Delete", 13f, drawerInk(act), bold = true)
        delBtn.setPadding(NovaUi.dp(act, 10), NovaUi.dp(act, 6), NovaUi.dp(act, 2), NovaUi.dp(act, 6))
        delBtn.contentDescription = "Delete chat"
        r.addView(delBtn)
        r.setOnClickListener {
            NovaChat.switchChat(id)
            panelTab = "chat"
            // vc96 Defect B: a side-chat tap IS a Main-chat
            // selection — write the selection record too, so
            // the panel's glow follows it like any row tap.
            act.lastTabScreen = "chat"
            act.show("chat")
        }
        val confirmDelete: () -> Unit = {
            val deleteDialog = android.app.AlertDialog.Builder(act)
                .setTitle("Delete this chat?")
                .setMessage("“${c.optString("title", "Chat")}” and its messages will be removed from this phone; a removal note is also sent to the PC when linked.")
                .setPositiveButton("Delete") { _, _ ->
                    if (NovaChat.deleteChat(id)) {
                        NovaLink.sendPcJob("[ctrl] session-delete $id", id) { }
                        NovaJournal.logAction("Chat deleted from the panel: ${c.optString("title", "")}", "done")
                        act.show("chats")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            paintDialog(act, deleteDialog, android.app.AlertDialog.BUTTON_POSITIVE)
        }
        delBtn.setOnClickListener { confirmDelete() }
        r.setOnLongClickListener {
            val listDialog = android.app.AlertDialog.Builder(act)
                .setTitle(c.optString("title", "Chat").ifEmpty { "Chat" })
                .setItems(arrayOf("Rename", "Clear messages", "Compact", "Delete")) { _, which ->
                    when (which) {
                        0 -> {
                            val input = styledInput(act)
                            input.setText(c.optString("title", ""))
                            input.setTextColor(act.theme.text)
                            val renameDialog = android.app.AlertDialog.Builder(act)
                                .setTitle("Rename chat")
                                .setView(input)
                                .setPositiveButton("Save") { _, _ ->
                                    if (NovaChat.renameChat(id, input.text.toString())) act.show("chats")
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                            paintDialog(act, renameDialog)
                        }
                        1 -> {
                            val clearDialog = android.app.AlertDialog.Builder(act)
                                .setTitle("Clear this chat's messages?")
                                .setMessage("Every message in “${c.optString("title", "Chat")}” is emptied — the chat itself and its title stay. Her long-term memories are a separate system and are not touched.")
                                .setPositiveButton("Clear messages") { _, _ ->
                                    if (NovaChat.clearMessages(id)) {
                                        NovaLink.sendPcJob("[ctrl] session-clear $id", id) { }
                                        NovaJournal.logAction("Chat messages cleared from the panel: ${c.optString("title", "")}", "done")
                                        act.show("chats")
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                            paintDialog(act, clearDialog, android.app.AlertDialog.BUTTON_POSITIVE)
                        }
                        2 -> {
                            val compactDialog = android.app.AlertDialog.Builder(act)
                                .setTitle("Compact this chat?")
                                .setMessage("“${c.optString("title", "Chat")}” is folded: the oldest ~70% becomes a short brief that stays in the chat, the newest messages stay live, and her turns then carry a fraction of the tokens. The finished line in the chat states exactly what was folded. Her long-term memories are a separate system and are not touched.")
                                .setPositiveButton("Compact") { _, _ ->
                                    if (NovaChat.compactChat(id)) {
                                        NovaJournal.logAction("Chat compacted from the panel: ${c.optString("title", "")}", "done")
                                        act.show("chats")
                                    } else {
                                        NovaChat.surfaceNote("There is nothing to compact in that chat yet.")
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                            paintDialog(act, compactDialog)
                        }
                        3 -> confirmDelete()
                    }
                }
                .show()
            paintDialog(act, listDialog)
            true
        }
        return r
    }

    /**
     * Nova's mark (F-W + the owner's 2026-11-16 05:07
     * correction): the owner's logo with its black background
     * knocked out — transparent, glow preserved — on NO tile,
     * disc or background of its own; it floats on whatever
     * surface carries it. The pixels come from the shared
     * loader, NovaUi.logoBitmap, decoding the shipped cleared
     * asset (project/assets/nova-logo.png, F-X); the untouched
     * original stays in the record outside the build. This
     * is NOVA's mark only — a person's account avatar is
     * [profileAvatar], never this.
     */
    fun novaLogoMark(act: NovaMainActivity, sizeDp: Int): ImageView {
        val iv = ImageView(act)
        iv.setImageBitmap(NovaUi.logoBitmap(act))
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return iv
    }

    /** The signed-in user's avatar tile (registry account:
     *  his colour, his initial) — the same tile the login
     *  surface and the Her page carry. Appearance build:
     *  when he has set a photo icon, the photo stands here
     *  instead (one icon, one source — NovaUserIcon). */
    fun profileAvatar(act: NovaMainActivity, acct: JSONObject, sizeDp: Int): View {
        NovaUserIcon.photoViewOrNull(act, acct, sizeDp)?.let { return it }
        val tv = NovaUi.text(
            act, NovaLoginLogic.initialOf(acct.optString("name", "")),
            if (sizeDp >= 52) 22f else 15f,
            NovaLoginLogic.glyphInk(NovaLoginLogic.avatarColorOf(acct), NovaTheme.onPrimary()), bold = true
        )
        tv.gravity = Gravity.CENTER
        tv.background = NovaUi.circle(act, NovaLoginLogic.avatarColorOf(acct))
        tv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return tv
    }

    /** The panel's bottom row (V14 DP-15, .dr-bottom):
     *  the Search pill → the full search page, pencil-in-circle
     *  → a new chat (NovaChat.newChat() + chat screen). Circles
     *  are 52dp on #2A2A2E (light #ECEEF2); the Search pill is
     *  52dp tall on the same fill. vc73 Amendment 13: the
     *  gear-in-circle → Settings door is REMOVED with Settings
     *  itself — the gear leaves the face, no dead button left
     *  behind. */
    private fun panelBottomRow(act: NovaMainActivity): LinearLayout {
        val r = LinearLayout(act)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        // UI S-3 (W-CHAT, authorized cross-file site): the
        // bottom row consumes its own taps, so gaps between
        // the Search pill / pencil (and the row's padding)
        // cannot fall through the drawer to the scrim and
        // close it from inside its own footprint.
        r.isClickable = true
        r.background = NovaUi.panelGround(act)
        r.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 8), NovaUi.dp(act, 16), NovaUi.dp(act, 12))
        val pill = LinearLayout(act)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.background = NovaUi.flatPanel(act, 999)
        // vc96 Defect D: right padding 16 -> 12 (inset reclaim,
        // below) — the label's budget is the row's scarcest
        // resource; the pill's left inset stays 16.
        pill.setPadding(NovaUi.dp(act, 16), 0, NovaUi.dp(act, 12), 0)
        NovaUi.lineIcon(act, "ic_step_search", 20, drawerMuted(act))?.let { pill.addView(it) }
        val searchLabel = NovaUi.text(act, "Search", 17f, drawerMuted(act))
        // vc96 Defect D (owner's v15.5.7 screenshot: "Search"
        // stacked Se/arc/h inside its pill): the label was a
        // 0dp+weight leftover inside a weighted pill, so it
        // absorbed the whole width deficit of the row (fixed
        // overhead 220dp against a 271dp fitted dock) and,
        // carrying no single-line guard, word-broke mid-word.
        // Now the label takes its intrinsic width and can never
        // wrap — the same guard the tab-row and side-chat
        // labels already carry (maxLines 1 + ellipsize END);
        // the pill keeps its shipped stretch (weight 1) and
        // absorbs any deficit in its empty right side instead.
        searchLabel.maxLines = 1
        searchLabel.isSingleLine = true
        searchLabel.ellipsize = android.text.TextUtils.TruncateAt.END
        val searchLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        searchLp.leftMargin = NovaUi.dp(act, 8)
        pill.addView(searchLabel, searchLp)
        pill.setOnClickListener { act.show("search") }
        val pillLp = LinearLayout.LayoutParams(0, NovaUi.dp(act, 52), 1f)
        // vc96 Defect D inset reclaim: the row already pads
        // 16dp on both sides; the pill's own 12dp left margin
        // double-counted the inset. Left 12 -> 0, right 12 -> 8:
        // 16dp back to the label's budget (with the 4dp of pill
        // padding above, the fixed overhead drops 220 -> 200dp;
        // see NovaPanelLogic.SEARCH_PILL_OVERHEAD_DP).
        pillLp.leftMargin = 0
        pillLp.rightMargin = NovaUi.dp(act, 8)
        r.addView(pill, pillLp)
        r.addView(panelCircleButton(act, "ic_line_edit_box") {
            NovaChat.newChat()
            panelTab = "chat"
            // vc96 Defect B: the new-chat pencil IS a Main-chat
            // selection — write the selection record too.
            act.lastTabScreen = "chat"
            act.show("chat")
        })
        // vc80: the Settings door in the drawer's bottom row
        // (restored with the Settings index; ic_step_wrench is
        // an existing drawable — panelCircleButton has no glyph
        // fallback, so the deleted gear drawable is not named).
        r.addView(panelCircleButton(act, "ic_step_wrench") {
            act.show("settings")
        })
        return r
    }

    /** A line icon centred in a 52dp circle (V14 DP-15:
     *  the drawer's bottom-row pencil button). */
    private fun panelCircleButton(act: NovaMainActivity, iconName: String, onTap: () -> Unit): LinearLayout {
        val b = LinearLayout(act)
        b.orientation = LinearLayout.HORIZONTAL
        b.gravity = Gravity.CENTER
        b.background = NovaUi.flatCirclePanel(act)
        val size = NovaUi.dp(act, 52)
        b.layoutParams = LinearLayout.LayoutParams(size, size)
        NovaUi.lineIcon(act, iconName, 24, drawerInk(act))?.let { b.addView(it) }
        b.setOnClickListener { onTap() }
        return b
    }

    // ---------- her page — REMOVED (owner rider 2026-11-21) ----------
    //
    // The logo page/panel (herPage: the Identity pane with
    // her name/character card and its inline Edit, the SOUL
    // card, the Your profile / Edit profile door, and the
    // chats list on the page) is DELETED entire, with every
    // door into it (the floating logo's tap in
    // NovaMainActivity, the Settings account page's "Open
    // her page" button) and its helpers (herIdentityPane,
    // herProfileEdit, herChatsList, shareIdentity, herName,
    // herStatus, soulCardTs, herCardDate, careTag and the
    // herPane / herEditing / herEditingProfile / herPageGen
    // state). No emptied page stands: the surface and its
    // tap handler are gone, and the logo is a display mark
    // only. Where what it carried lives now is recorded in
    // the loop lane's fence — in short: her SOUL.md stands
    // in her documents with a new door in the chat Open
    // menu; the chats list stands in the panel; sign-out
    // stands in Settings; her name/character edit and the
    // profile edit had their only door here and have no
    // other door in this build.


    // vc71: herGradient (a private two-colour gradient helper)
    // is DELETED — it had zero call sites (the F-3 hygiene
    // idiom: dead paint is how a retired fill comes back); her
    // page ground is NovaUi.herGround now.

    /**
     * Share the CURRENT chat (v14 herpage-share → shareChat):
     * the active chat's transcript as plain text through the
     * system share sheet, key-hiding scanned first (the shipped
     * credential law — a pasted key never leaves in a share).
     */
    fun shareCurrentChat(act: NovaMainActivity) {
        shareChat(act, NovaChat.activeChat())
    }

    /**
     * Share ONE chat (the current chat, or a side chat from the
     * panel's long-press controls): its transcript as plain text
     * through the system share sheet, key-hiding scanned first.
     */
    fun shareChat(act: NovaMainActivity, chat: JSONObject) {
        val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
        val msgs = chat.optJSONArray("messages") ?: JSONArray()
        val sb = StringBuilder()
        sb.append(title).append(" — Nova chat\n\n")
        for (j in 0 until msgs.length()) {
            val m = msgs.optJSONObject(j) ?: continue
            val text = m.optString("text", "")
            if (text.isEmpty()) continue
            when (m.optString("kind")) {
                "user" -> sb.append("You: ").append(text).append("\n\n")
                "nova" -> sb.append("Nova: ").append(text).append("\n\n")
            }
        }
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        send.putExtra(Intent.EXTRA_TEXT, NovaSecrets.scan(sb.toString()).redacted)
        act.startActivity(Intent.createChooser(send, "Share current chat"))
    }




    // ---------- furniture (goals / ideas / people) ----------
    // vc88 CHANGE 6: the "tasks" kind and the "tracked"
    // fallthrough are REMOVED with the tasks layer — an
    // unknown kind now falls back to "people" rather than
    // resurrecting a removed store.

    /** vc93 A3-6: the furniture list's armed-delete state,
     *  held on NovaScreens so it survives the act.show(kind)
     *  re-render — the renderMemories armed-confirm idiom.
     *  Keyed "<kind>:<item id>" (falling back to the store
     *  index for a record with no id), never by render order. */
    var furnitureArmedDelete: String = ""

    private fun storeArray(key: String): JSONArray {
        val store = NovaStore.store()
        return store.optJSONArray(key) ?: JSONArray().also { store.put(key, it) }
    }

    fun furniture(act: NovaMainActivity, box: LinearLayout, kind: String) {
        val inner = scrollBox(act, box)
        val key = when (kind) {
            "goals" -> "goals"
            "ideas" -> "ideas"
            else -> "people"
        }
        val editable = kind in listOf("goals", "ideas")
        if (editable) {
            val input = styledInput(act)
            input.hint = "Add to your ${kind.replaceFirstChar { it.uppercase() }}"
            input.setTextColor(act.theme.text)
            input.setHintTextColor(act.theme.muted)
            inner.addView(input)
            actionButton(act, inner, "Add") {
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) {
                    val entry = JSONObject().put("id", novaNewId()).put("text", t)
                        .put("ts", System.currentTimeMillis()).put("done", false)
                        .put("links", JSONArray().put(NovaGrowthNotes.searchLinkFor(t)))
                    storeArray(key).put(
                        entry
                    )
                    NovaStore.saveNow()
                    act.show(kind)
                }
            }
        }
        val arr = storeArray(key)
        if (arr.length() == 0) {
            mutedText(act, inner, "Nothing here yet.")
            return
        }
        for (i in arr.length() - 1 downTo 0) {
            val item = arr.optJSONObject(i) ?: continue
            val itemId = item.optString("id", "")
            val armKey = kind + ":" + if (itemId.isNotEmpty()) itemId else "idx:$i"
            val title = item.optString("title", item.optString("text", item.optString("name", "(untitled)")))
            val done = item.optBoolean("done", false)
            val sub = buildString {
                if (done) append("done · ")
                // vc68 P3: a dated goal names its date in
                // the subtitle; undated items are unchanged.
                // vc83 item 3: ideas carry due dates too.
                if (kind == "goals" || kind == "ideas") {
                    val due = NovaDueDate.readDueAt(item)
                    if (due != null) append("due ${NovaDueDate.formatDueDateText(due)} · ")
                }
                val body = item.optString("body", item.optString("detail", ""))
                if (body.isNotEmpty()) append(body.take(110))
            }
            val r = LinearLayout(act)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            val texts = LinearLayout(act)
            texts.orientation = LinearLayout.VERTICAL
            val t = NovaUi.text(act, title, 14.5f, if (done) act.theme.muted else act.theme.text)
            texts.addView(t)
            if (sub.isNotEmpty()) texts.addView(NovaUi.text(act, sub, 12f, act.theme.muted))
            if (kind == "ideas" || kind == "goals") {
                val links = item.optJSONArray("links") ?: JSONArray().put(NovaGrowthNotes.searchLinkFor(title))
                for (linkIndex in 0 until minOf(3, links.length())) {
                    val link = links.optJSONObject(linkIndex) ?: continue
                    val url = link.optString("url")
                    if (!url.startsWith("https://")) continue
                    val linkRow = LinearLayout(act)
                    linkRow.orientation = LinearLayout.HORIZONTAL
                    linkRow.gravity = Gravity.CENTER_VERTICAL
                    linkRow.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 2))
                    val imageUrl = link.optString("image")
                    if (imageUrl.startsWith("https://")) {
                        val imageKey = "url:" + imageUrl
                        val bmp = act.cachedThreadImage(imageKey)
                        if (bmp != null) {
                            val thumb = ImageView(act)
                            thumb.setImageBitmap(bmp)
                            thumb.scaleType = ImageView.ScaleType.CENTER_CROP
                            val thumbLp = LinearLayout.LayoutParams(NovaUi.dp(act, 42), NovaUi.dp(act, 42))
                            thumbLp.rightMargin = NovaUi.dp(act, 9)
                            linkRow.addView(thumb, thumbLp)
                        } else {
                            act.warmThreadImageUrl(imageUrl) {
                                if (act.screen == kind) act.show(kind)
                            }
                        }
                    }
                    val linkText = LinearLayout(act)
                    linkText.orientation = LinearLayout.VERTICAL
                    val linkTitle = link.optString("title").ifEmpty { NovaWeb.hostOf(url) }
                    linkText.addView(NovaUi.text(act, linkTitle, 12f, NovaTheme.vsLink(), bold = true))
                    linkText.addView(NovaUi.text(act, NovaWeb.hostOf(url), 10.5f, act.theme.muted))
                    linkRow.addView(linkText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    linkRow.setOnClickListener {
                        try { act.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (_: Exception) { }
                    }
                    texts.addView(linkRow)
                }
            }
            r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (editable) {
                val toggle = NovaUi.text(act, if (done) "↩" else "✓", 16f, act.theme.text)
                toggle.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
                toggle.setOnClickListener {
                    item.put("done", !done)
                    NovaStore.saveNow()
                    act.show(kind)
                }
                r.addView(toggle)
            }
            val del = NovaUi.text(act, "✕", 14f, act.theme.muted)
            del.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
            // vc93 A3-6: the ✕ is only the DOOR — the first tap
            // arms the confirm row under this item's card (the
            // renderMemories idiom); nothing deletes here.
            del.setOnClickListener {
                furnitureArmedDelete = armKey
                act.show(kind)
            }
            r.addView(del)
            // V14 repaint: each furniture item sits on a page
            // card (#1C1C1E + #26262B border dark; light white +
            // #DFE3EA).
            val card = v14Card(act, inner)
            card.addView(r)
            // vc68 P3: the due-date editor for goal records.
            // vc83 item 3: ideas carry due dates too (the
            // planner reminds him about a dated idea like any
            // dated record). A plain yyyy-MM-dd entry
            // in the item's own card — the same styledInput
            // pattern as every other field on these surfaces:
            // Save sets/changes it (an emptied field clears it),
            // Clear removes it. The value persists on the record
            // as `dueAt` via NovaDueDate (absent = undated).
            // Every save also re-runs the due-date planner, so
            // the reminder exists from the moment the date does.
            if (kind == "goals" || kind == "ideas") {
                val dueNow = NovaDueDate.readDueAt(item)
                val dueInput = styledInput(act)
                dueInput.hint = "Due date (yyyy-MM-dd)"
                dueInput.setText(NovaDueDate.formatDueDateText(dueNow))
                dueInput.setTextColor(act.theme.text)
                dueInput.setHintTextColor(act.theme.muted)
                card.addView(dueInput)
                val dueRow = LinearLayout(act)
                dueRow.orientation = LinearLayout.HORIZONTAL
                val saveDue = styledButton(act)
                saveDue.text = "Save due date"
                saveDue.setOnClickListener {
                    val raw = dueInput.text.toString().trim()
                    if (raw.isEmpty()) {
                        NovaDueDate.writeDueAt(item, null)
                        NovaStore.saveNow()
                        NovaChat.syncPlannedReminders()
                        act.show(kind)
                    } else {
                        val parsed = NovaDueDate.parseDueDateText(raw)
                        if (parsed == null) {
                            NovaChat.surfaceNote("That date didn't read — use yyyy-MM-dd, like 2026-11-20. Nothing was changed.")
                        } else {
                            NovaDueDate.writeDueAt(item, parsed)
                            NovaStore.saveNow()
                            NovaChat.syncPlannedReminders()
                            act.show(kind)
                        }
                    }
                }
                dueRow.addView(saveDue)
                if (dueNow != null) {
                    val clearDue = styledButton(act)
                    clearDue.text = "Clear"
                    clearDue.setOnClickListener {
                        NovaDueDate.writeDueAt(item, null)
                        NovaStore.saveNow()
                        NovaChat.syncPlannedReminders()
                        act.show(kind)
                    }
                    val clearDueLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    clearDueLp.leftMargin = NovaUi.dp(act, 8)
                    dueRow.addView(clearDue, clearDueLp)
                }
                card.addView(dueRow)
            }
            // vc93 A3-6: the armed confirm, rendered directly
            // under this item's card. "Yes, delete" removes
            // exactly this item (found again by its own id, so
            // a shifted index can never take a neighbour);
            // "Cancel" disarms and restores the list as-was.
            if (furnitureArmedDelete == armKey) {
                val noun = when (kind) {
                    "goals" -> "goal"
                    "ideas" -> "idea"
                    else -> "person"
                }
                bodyText(act, inner, "Delete this $noun?")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = styledButton(act)
                yes.text = "Yes, delete"
                yes.setOnClickListener {
                    val live = storeArray(key)
                    var idx = -1
                    if (itemId.isNotEmpty()) {
                        for (j in 0 until live.length()) {
                            if (live.optJSONObject(j)?.optString("id", "") == itemId) { idx = j; break }
                        }
                    } else if (i in 0 until live.length()) {
                        idx = i
                    }
                    if (idx >= 0) live.remove(idx)
                    NovaStore.saveNow()
                    furnitureArmedDelete = ""
                    act.show(kind)
                }
                confirmRow.addView(yes)
                val no = styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    furnitureArmedDelete = ""
                    act.show(kind)
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                inner.addView(confirmRow)
            }
        }
    }

    // ---------- connectors ----------
    //
    // vc73 Amendment 13: the NovaScreens.connectors surface
    // that stood here is DELETED. It had no live caller (the
    // "connectors" screen routes to NovaConnectors.home),
    // and its key rows routed to the Secure credentials
    // Settings page, which is deleted with Settings — key entry
    // now lives in chat (/key → NovaChatDoors.beginKeyCapture)
    // and the live Connectors pages carry their own re-homed
    // key rows. Nothing here may route to a Settings page again.






    /**
     * The automation live view (INV-335/336/337): the current
     * run's progress and last action, the capture-consent tap
     * (an owner tap is the only road to consent), and the
     * one-tap capture stop — which never stops the run itself.
     * Polls while the screen is showing.
     */
    fun autoLive(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val stateText = NovaUi.text(act, "", 13.5f, act.theme.text)
        inner.addView(stateText)
        val consentBtn = styledButton(act)
        consentBtn.text = "Allow screen capture for this run"
        val stopBtn = styledButton(act)
        stopBtn.text = "Stop capture (the run continues)"
        consentBtn.setOnClickListener {
            val run = NovaAutoRun.currentRun()
            if (run != null) NovaAutoRun.grantCaptureConsent(run, ownerTap = true)
        }
        stopBtn.setOnClickListener {
            val run = NovaAutoRun.currentRun()
            if (run != null) NovaAutoRun.stopCapture(run)
        }
        // vc93 A3-26: full-width buttons, like every other page's actions.
        inner.addView(consentBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        inner.addView(stopBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // vc235 (build 143) §LIVE-DISPLAY: the live phone
        // display's standing on this page — its state in the
        // machine's exact words, and the door to its card:
        // the display itself lives in the chat as a card
        // (the owner's placement direction, 2026-12-06);
        // this page is its second home, the live-work card
        // the handoff names as a reachability road.
        val displayLine = NovaUi.text(act, "", 13.5f, act.theme.text)
        val displayLineLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        displayLineLp.topMargin = NovaUi.dp(act, 14)
        inner.addView(displayLine, displayLineLp)
        val openDisplayBtn = styledButton(act)
        openDisplayBtn.text = "Open the live display card"
        openDisplayBtn.setOnClickListener {
            NovaLiveDisplayCard.postCard()
            act.show("chat")
        }
        inner.addView(openDisplayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun render() {
            displayLine.text = "Live phone display: ${NovaLiveDisplay.stateLabel()}"
            val lv = NovaAutoRun.liveViewJson()
            if (!lv.optBoolean("active") && lv.optString("note", "").isNotEmpty()) {
                stateText.text = "No automation run right now. When Nova works on this phone, its live progress shows here."
                consentBtn.visibility = View.GONE
                stopBtn.visibility = View.GONE
                return
            }
            val sb = StringBuilder()
            sb.append(lv.optString("title")).append('\n')
            sb.append("State: ").append(lv.optString("state"))
                .append(" · ").append(lv.optInt("actionsSettled")).append(" of ")
                .append(lv.optInt("actionsTotal")).append(" actions settled")
            if (lv.optString("lastAction").isNotEmpty()) {
                sb.append("\nLast: ").append(lv.optString("lastAction"))
                    .append(" — ").append(lv.optString("lastOutcome"))
                if (lv.optString("lastDiff").isNotEmpty()) sb.append("\n").append(lv.optString("lastDiff"))
            }
            sb.append("\nScreen capture: ")
                .append(
                    when {
                        lv.optBoolean("capturing") -> "on (you allowed it for this run)"
                        lv.optBoolean("captureConsent") -> "allowed, not capturing now"
                        else -> "not allowed for this run"
                    }
                )
            stateText.text = sb.toString()
            consentBtn.visibility = if (lv.optBoolean("active") && !lv.optBoolean("captureConsent")) View.VISIBLE else View.GONE
            stopBtn.visibility = if (lv.optBoolean("capturing")) View.VISIBLE else View.GONE
        }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val loop = object : Runnable {
            override fun run() {
                if (act.screen != "autolive") return
                render()
                handler.postDelayed(this, 1500)
            }
        }
        NovaAutoRun.onLiveChanged = {
            act.runOnUiThread { if (act.screen == "autolive") render() }
        }
        render()
        handler.postDelayed(loop, 1500)
    }

    // ---------- global search (INV-023) ----------

    /**
     * One search over everything Nova has saved on this phone:
     * chats (titles + message text), her .md docs,
     * people, goals, reminders — plus ideas
     * and memories, as the v14 page's search scanned. Live as
     * you type; tapping a result goes to that thing's own page.
     * (vc88 Change 6: tracked items and tasks left the scan
     * set with their layer; reminders joined it.)
     */
    fun searchPage(act: NovaMainActivity, box: LinearLayout, arg: String) {
        val inner = scrollBox(act, box)
        mutedText(act, inner, "Searches everything Nova has saved on this phone: chats, her documents, people, goals, reminders, ideas and memories.")
        val input = styledInput(act)
        // P-6: the Muse search pill — composerFill ground, radius 999
        // (overrides styledInput's surface/14dp card language at this site only).
        input.background = NovaUi.flatInput(act, 999)
        input.hint = "Type to search…"
        input.setTextColor(act.theme.text)
        input.setHintTextColor(act.theme.muted)
        if (arg.isNotEmpty()) {
            input.setText(arg)
            input.setSelection(arg.length)
        }
        inner.addView(input)
        val results = LinearLayout(act)
        results.orientation = LinearLayout.VERTICAL
        inner.addView(results)
        fun render(q: String) {
            results.removeAllViews()
            searchInto(act, results, q)
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                render(s?.toString() ?: "")
            }
        })
        // vc93 A3-35: render once up front even for an empty arg,
        // so the empty-state line is on the page from the start.
        render(arg)
    }

    private fun searchInto(act: NovaMainActivity, results: LinearLayout, query: String) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            // vc93 A3-35: the empty state names what can be found,
            // where the eye lands — the page is no longer a void.
            mutedText(act, results, "Chats, documents, people, goals, reminders, ideas and memories — start typing.")
            return
        }
        if (q.length < 2) {
            mutedText(act, results, "Type at least two letters.")
            return
        }
        fun hit(vararg fields: String): Boolean = fields.any { it.lowercase().contains(q) }
        var total = 0
        // Chats — title, then message text (newest 200 scanned).
        val chatHits = mutableListOf<Pair<String, JSONObject>>()
        val chats = NovaChat.chats()
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            var label: String? = null
            if (hit(c.optString("title", ""))) {
                label = c.optString("title", "Chat")
            } else {
                val msgs = c.optJSONArray("messages") ?: JSONArray()
                val from = maxOf(0, msgs.length() - 200)
                for (j in msgs.length() - 1 downTo from) {
                    val m = msgs.optJSONObject(j) ?: continue
                    val t = m.optString("text", "")
                    if (t.isNotEmpty() && hit(t)) {
                        label = t.take(110)
                        break
                    }
                }
            }
            if (label != null) chatHits.add(label to c)
            if (chatHits.size >= 10) break
        }
        if (chatHits.isNotEmpty()) {
            section(act, results, "Chats")
            for ((label, c) in chatHits) {
                // vc93 A3-35: chat-hit titles (message excerpts) get
                // two lines at this call site only.
                row(act, results, label, "Chat · ${c.optString("title", "")}", maxLines = 2) {
                    NovaChat.switchChat(c.optString("id"))
                    act.show("chat")
                }
                total++
            }
        }
        // Her documents — the .md docs (name + body).
        val docHits = mutableListOf<JSONObject>()
        val docs = NovaScreens2.mdDocs()
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            if (hit(d.optString("name", ""), d.optString("body", ""))) docHits.add(d)
            if (docHits.size >= 10) break
        }
        if (docHits.isNotEmpty()) {
            section(act, results, "Documents")
            for (d in docHits) {
                val body = d.optString("body", "")
                val sub = if (hit(d.optString("name", ""))) "Her .md files" else body.lowercase().let {
                    val idx = it.indexOf(q)
                    if (idx >= 0) "…" + body.substring(maxOf(0, idx - 20), minOf(body.length, idx + q.length + 60)).replace("\n", " ") + "…" else "Her .md files"
                }
                row(act, results, d.optString("name", "Doc"), sub) { act.show("mddocs", d.optString("name")) }
                total++
            }
        }
        // People.
        val people = storeArray("people")
        val peopleHits = mutableListOf<JSONObject>()
        for (i in 0 until people.length()) {
            val p = people.optJSONObject(i) ?: continue
            if (hit(p.optString("name", ""), p.optString("relation", ""), p.optString("notes", ""))) peopleHits.add(p)
            if (peopleHits.size >= 10) break
        }
        if (peopleHits.isNotEmpty()) {
            section(act, results, "People")
            for (p in peopleHits) {
                row(act, results, p.optString("name", "Person"), p.optString("relation", "")) {
                    act.show("person", p.optString("id").ifEmpty { p.optString("name") })
                }
                total++
            }
        }
        // Goals.
        val goals = storeArray("goals")
        val goalHits = mutableListOf<JSONObject>()
        for (i in 0 until goals.length()) {
            val g = goals.optJSONObject(i) ?: continue
            if (hit(g.optString("text", ""), g.optString("title", ""), g.optString("notes", ""))) goalHits.add(g)
            if (goalHits.size >= 10) break
        }
        if (goalHits.isNotEmpty()) {
            section(act, results, "Goals")
            for (g in goalHits) {
                row(act, results, g.optString("text", g.optString("title", "Goal")), if (g.optBoolean("done", false)) "done" else "open") {
                    act.show("goal", g.optString("id"))
                }
                total++
            }
        }
        // Reminders (vc88 Change 6: this block searched the
        // removed tracked array; reminders are managed in
        // chat, so a hit lands there).
        val tracked = storeArray("reminders")
        val trackedHits = mutableListOf<JSONObject>()
        for (i in 0 until tracked.length()) {
            val t = tracked.optJSONObject(i) ?: continue
            if (hit(t.optString("text", ""), t.optString("type", ""), t.optString("status", ""))) trackedHits.add(t)
            if (trackedHits.size >= 10) break
        }
        if (trackedHits.isNotEmpty()) {
            section(act, results, "Reminders")
            for (t in trackedHits) {
                row(act, results, t.optString("text", "Reminder"), "${t.optString("type", "")} · ${t.optString("status", "open")}") {
                    act.show("chat")
                }
                total++
            }
        }
        // Ideas / memories (the v14 scan set).
        for ((key, label, target) in listOf(
            Triple("ideas", "Ideas", "ideas")
        )) {
            val arr = storeArray(key)
            val hits = mutableListOf<JSONObject>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (hit(item.optString("text", ""), item.optString("title", ""))) hits.add(item)
                if (hits.size >= 5) break
            }
            if (hits.isNotEmpty()) {
                section(act, results, label)
                for (item in hits) {
                    row(act, results, item.optString("text", item.optString("title", "(untitled)")), label) { act.show(target) }
                    total++
                }
            }
        }
        val memories = storeArray("memories")
        val memHits = mutableListOf<JSONObject>()
        for (i in 0 until memories.length()) {
            val m = memories.optJSONObject(i) ?: continue
            if (hit(m.optString("text", ""))) memHits.add(m)
            if (memHits.size >= 5) break
        }
        if (memHits.isNotEmpty()) {
            section(act, results, "Memories")
            for (m in memHits) {
                // Re-pointed (owner rider 2026-11-21): this row
                // landed on her page's Memory card — the card
                // was removed in vc94 and the page itself is
                // removed by the rider. A memory hit now lands
                // on the memory's standing home, Settings ›
                // Memory.
                row(act, results, m.optString("text", "").take(110), "Memory") { act.show("setpage", "memory") }
                total++
            }
        }
        if (total == 0) {
            mutedText(act, results, "No matches — nothing saved matches “$query” yet.")
        }
    }

    // ---------- notifications inbox (G22, vc60) ----------
    //
    // The captured record's screen: every notification Nova has
    // received from OTHER apps (NovaNotificationListener's
    // `notifInbox`, in the active account's partition), newest
    // first — app, title, text, time. Reached via the
    // show("notifinbox") dispatch (its doors are the chat
    // doors and this view's own refresh; the Settings ›
    // Notifications › "Captured notifications" row that also
    // landed here is gone with Settings, vc73 Amendment 13 —
    // the inbox itself was never Settings machinery).
    // Background-quiet by design:
    // nothing arrived here through chat; this page is where the
    // silent record is read.
    //
    // Actions on this page: Dismiss only. It goes through the
    // listener's existing dismiss surface, emits a step like any
    // other work (universal trigger — NovaSteps.emit + settle,
    // carried into the thread by NovaChat.noteWithIdleSteps, the
    // one-off-work pattern), and journals the action. Reply is
    // deliberately NOT offered here: replies pass the messages
    // approval gate, which lives in the chat doors
    // ("reply to notification N: …") — this page names that door
    // instead of bypassing it.

    fun notificationsInbox(act: NovaMainActivity, box: LinearLayout) {
        val inner = scrollBox(act, box)
        val granted = NovaNotificationListener.accessGrantedNow(act)
        section(act, inner, "Notification access")
        bodyText(act, inner, NovaNotificationListener.accessStatusText(granted))
        secondaryButton(act, inner, "Open notification access settings") {
            try {
                act.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                NovaChat.surfaceNote("Could not open notification access settings: ${e.message}")
            }
        }
        section(act, inner, "Captured notifications")
        mutedText(act, inner, "Everything Nova has received from other apps, newest first, kept in this account only. Nothing here was posted to chat as it arrived. To answer one, say \u201creply to notification N: \u2026\u201d in chat — replies ask under your approvals, as always.")
        val inbox = NovaStore.store().optJSONArray(NovaNotificationListener.INBOX_KEY) ?: JSONArray()
        if (inbox.length() == 0) {
            mutedText(
                act, inner,
                if (granted) "Nothing captured yet — new notifications from other apps will appear here as they arrive."
                else "Nothing captured — notification access is not granted, so Nova receives nothing. She will not claim otherwise."
            )
            return
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val showMax = 50
        var shown = 0
        for (i in inbox.length() - 1 downTo 0) {
            if (shown >= showMax) break
            val e = inbox.optJSONObject(i) ?: continue
            shown++
            val app = e.optString("app", "").ifEmpty { e.optString("pkg", "") }
            val title = e.optString("title", "")
            val text = e.optString("text", "")
            val whenTs = if (e.optLong("when", 0) > 0) e.optLong("when", 0) else e.optLong("capturedAt", 0)
            val gone = e.optBoolean("gone", false)
            bodyText(act, inner, (if (app.isNotEmpty()) "$app — " else "") + title.ifEmpty { "(no title)" })
            val sub = StringBuilder()
            if (whenTs > 0) sub.append(fmt.format(Date(whenTs)))
            if (text.isNotEmpty()) {
                if (sub.isNotEmpty()) sub.append(" · ")
                sub.append(text.take(200))
            }
            if (gone) {
                if (sub.isNotEmpty()) sub.append(" · ")
                sub.append("gone from the shade")
            }
            if (sub.isNotEmpty()) mutedText(act, inner, sub.toString())
            val key = e.optString("key", "")
            if (key.isNotEmpty() && !gone && e.optBoolean("canDismiss", false)) {
                dangerButton(act, inner, "Dismiss this notification") {
                    val step = NovaSteps.emit("tool", "mail", "Dismiss notification", "", tell = "I'm dismissing that notification${if (app.isNotEmpty()) " from $app" else ""} for you now, so it is off your shade.", doing = "Dismissing that notification")
                    val r = NovaNotificationListener.dismiss(key)
                    if (r.startsWith("OK")) {
                        step.done(r)
                        e.put("gone", true)
                        NovaStore.saveSoon()
                    } else {
                        step.fail(r)
                    }
                    NovaJournal.logAction("Dismissed a captured notification from the Notifications view", if (r.startsWith("OK")) "done" else "failed")
                    NovaChat.noteWithIdleSteps("Dismiss: $r")
                    act.show("notifinbox")
                }
            }
        }
        if (inbox.length() > showMax) {
            mutedText(act, inner, "Showing the newest $showMax of ${inbox.length()} captured — the record keeps the newest ${NovaNotificationListener.INBOX_CAP}.")
        }
        section(act, inner, "The record")
        mutedText(act, inner, "The captured record lives on this phone, in this account only, and holds the newest ${NovaNotificationListener.INBOX_CAP} notifications. Clearing it removes the record here — notifications already in the shade are untouched.")
        dangerButton(act, inner, "Clear the captured record") {
            NovaStore.store().put(NovaNotificationListener.INBOX_KEY, JSONArray())
            NovaStore.saveNow()
            NovaJournal.logAction("Captured-notification record cleared from the Notifications view", "done")
            act.show("notifinbox")
        }
    }
}
