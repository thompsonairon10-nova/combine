package com.nova.agent

import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaSettings2 — what survives of the old Settings furniture
 * after vc73 Amendment 13 (owner order 2026-11-18: "Delete
 * everything inside the settings").
 *
 * Every Settings page that lived here is DELETED with the
 * Settings index itself: the Settings-side Memory page,
 * Rollback, Account, App lock, Voice & avatar, Assistant,
 * Notifications, Home screen, Wallet, Report an issue,
 * Help & support, App updates, Legal info, Shell privilege
 * and Deepening. Their page routes are gone tree-wide;
 * nothing may point here for a page again.
 *
 * The ONE survivor is [renderMemories] — the shared memory
 * surface over the one store (NovaStore "memories"),
 * rendered today by Settings › Memory
 * (NovaSettingsMemory.memoryPage, with its per-memory Edit
 * / Delete hand controls). (The Her page's Identity ›
 * Memory card that once also rendered it was removed in
 * vc94, and her page itself by the owner rider of
 * 2026-11-21; neither is a call site any longer.) The
 * object keeps its shipped name because the memory
 * fixtures name it; it carries no page, no index
 * and no door.
 */
object NovaSettings2 {

    private fun fmtTs(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

    // ---------- Memory (the shared renderer: Settings › Memory) ----------

    // Inline-control state for renderMemories (G14): held on the
    // object so it survives the refresh() re-render. Edit and
    // delete are keyed by the memory's id, never its render
    // index, and their follow-up UI is drawn DURING the render
    // directly under that memory's row — the old handlers
    // appended the editor / confirm to the END of the whole
    // scroll page, which is why the taps looked dead on device.
    private var editingId: String = ""
    private var armedDeleteId: String = ""
    private var armedDeleteDay: String = ""
    private var forgetAllArmed: Boolean = false

    fun renderMemories(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val mems = NovaStore.store().optJSONArray("memories") ?: JSONArray()
        if (mems.length() == 0) {
            NovaScreens.mutedText(act, inner, "Nothing saved yet. Say \u201cremember \u2026\u201d in chat, or add one here.")
        }
        // Memory build 52 (owner's delete flows, 2026-11-22
        // 20:38 EST): memories render grouped under DATE TABS
        // — one header per day she saved them (the record's
        // ts day, NovaMemoryVault.memoryDayKey), newest day
        // first, undated last — and each day carries its own
        // Delete-this-day, armed and confirmed in the Forget
        // zone's idiom. Every deletion on this page routes
        // through the vault seam (NovaMemoryVault), so the
        // notes go with the records and nothing is adopted
        // back at the next startup.
        val storeDir = try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }
        val byDay = LinkedHashMap<String, MutableList<JSONObject>>()
        for (i in 0 until mems.length()) {
            val rec = mems.optJSONObject(i) ?: continue
            val day = NovaMemoryVault.memoryDayKey(rec.optLong("ts", 0))
            (byDay[day] ?: ArrayList<JSONObject>().also { byDay[day] = it }).add(rec)
        }
        val days = byDay.keys.sortedWith(compareByDescending<String> { it != "undated" }.thenByDescending { it })
        for (day in days) {
            val dayRecords = byDay[day] ?: continue
            NovaScreens.section(act, inner, if (day == "undated") "Undated" else day)
            if (armedDeleteDay != day) {
                NovaScreens.dangerButton(act, inner, "Delete this day") {
                    armedDeleteDay = day
                    armedDeleteId = ""
                    refresh()
                }
            } else {
                NovaScreens.bodyText(act, inner, "Delete all ${dayRecords.size} memories from ${if (day == "undated") "the undated tab" else day}? This cannot be undone from here.")
                val dayRow = LinearLayout(act)
                dayRow.orientation = LinearLayout.HORIZONTAL
                val yesDay = NovaScreens.styledButton(act)
                yesDay.text = "Yes, delete this day"
                yesDay.setOnClickListener {
                    NovaStore.mutate {
                        if (storeDir != null) {
                            NovaMemoryVault.deleteMemories(storeDir, NovaStore.store(), day)
                        } else {
                            val arr = NovaStore.store().optJSONArray("memories") ?: JSONArray()
                            val kept = JSONArray()
                            for (j in 0 until arr.length()) {
                                val cand = arr.optJSONObject(j) ?: continue
                                if (NovaMemoryVault.memoryDayKey(cand.optLong("ts", 0)) != day) kept.put(cand)
                            }
                            NovaStore.store().put("memories", kept)
                        }
                        NovaStore.saveNow()
                    }
                    try { NovaScreens2.scrubMemoryDoc(day) } catch (e: Exception) { }
                    NovaJournal.logAction("Deleted the $day day tab of memories", "done")
                    armedDeleteDay = ""
                    refresh()
                }
                dayRow.addView(yesDay)
                val noDay = NovaScreens.styledButton(act)
                noDay.text = "Cancel"
                noDay.setOnClickListener {
                    armedDeleteDay = ""
                    refresh()
                }
                dayRow.addView(noDay, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                inner.addView(dayRow)
            }
            for (m in dayRecords) {
            val text = m.optString("text", "")
            val id = m.optString("id", "")
            NovaScreens.bodyText(act, inner, text)
            val updated = m.optLong("updated", 0)
            NovaScreens.mutedText(
                act, inner,
                if (updated > 0) "${fmtTs(m.optLong("ts"))} · edited ${fmtTs(updated)}" else fmtTs(m.optLong("ts"))
            )
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val edit = NovaScreens.styledButton(act)
            edit.text = "Edit"
            edit.setOnClickListener {
                editingId = id
                armedDeleteId = ""
                refresh()
            }
            row.addView(edit)
            val del = NovaScreens.styledButton(act)
            del.text = "Delete"
            del.setOnClickListener {
                armedDeleteId = id
                editingId = ""
                refresh()
            }
            row.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            inner.addView(row)
            if (id.isNotEmpty() && editingId == id) {
                val editor = NovaScreens.styledInput(act)
                editor.setText(text)
                editor.setTextColor(act.theme.text)
                inner.addView(editor)
                val editRow = LinearLayout(act)
                editRow.orientation = LinearLayout.HORIZONTAL
                val save = NovaScreens.styledButton(act)
                save.text = "Save memory"
                save.setOnClickListener {
                    val t = editor.text.toString().trim()
                    if (t.isEmpty()) return@setOnClickListener
                    val scan = NovaSecrets.scan(t)
                    val edited = NovaStore.mutate {
                        val arr = NovaStore.store().optJSONArray("memories") ?: JSONArray()
                        var target: JSONObject? = null
                        for (j in 0 until arr.length()) {
                            val cand = arr.optJSONObject(j) ?: continue
                            if (cand.optString("id", "") == id) { target = cand; break }
                        }
                        val mem = target
                        if (mem != null) {
                            mem.put("text", scan.redacted)
                            mem.put("updated", System.currentTimeMillis())
                            NovaStore.saveNow()
                        }
                        mem != null
                    }
                    if (!edited) return@setOnClickListener
                    NovaJournal.logAction("Edited a memory", "done")
                    if (scan.findings.isNotEmpty()) NovaChat.surfaceNote(NovaSecrets.noteLine(scan.findings))
                    editingId = ""
                    refresh()
                }
                editRow.addView(save)
                val cancelEdit = NovaScreens.styledButton(act)
                cancelEdit.text = "Cancel"
                cancelEdit.setOnClickListener {
                    editingId = ""
                    refresh()
                }
                editRow.addView(cancelEdit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                inner.addView(editRow)
            }
            if (id.isNotEmpty() && armedDeleteId == id) {
                NovaScreens.bodyText(act, inner, "Delete this memory?")
                val confirmRow = LinearLayout(act)
                confirmRow.orientation = LinearLayout.HORIZONTAL
                val yes = NovaScreens.styledButton(act)
                yes.text = "Yes, delete"
                yes.setOnClickListener {
                    NovaStore.mutate {
                        // Memory build 52: through the vault
                        // seam, so the note goes with the
                        // record (a store-only removal would
                        // be adopted back at startup).
                        val gone = if (storeDir != null) {
                            NovaMemoryVault.deleteMemoryById(storeDir, NovaStore.store(), armedDeleteId)
                        } else {
                            val arr = NovaStore.store().optJSONArray("memories") ?: JSONArray()
                            var idx = -1
                            for (j in 0 until arr.length()) {
                                if (arr.optJSONObject(j)?.optString("id", "") == armedDeleteId) { idx = j; break }
                            }
                            if (idx >= 0) { arr.remove(idx); true } else false
                        }
                        if (gone) NovaStore.saveNow()
                    }
                    NovaJournal.logAction("Deleted a memory", "done")
                    armedDeleteId = ""
                    refresh()
                }
                confirmRow.addView(yes)
                val no = NovaScreens.styledButton(act)
                no.text = "Cancel"
                no.setOnClickListener {
                    armedDeleteId = ""
                    refresh()
                }
                confirmRow.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
                inner.addView(confirmRow)
            }
            }
        }
        NovaScreens.section(act, inner, "Add a memory")
        val input = NovaScreens.styledInput(act)
        input.hint = "Something worth remembering"
        input.setTextColor(act.theme.text)
        input.setHintTextColor(act.theme.muted)
        inner.addView(input)
        NovaScreens.actionButton(act, inner, "Save memory") {
            val t = input.text.toString().trim()
            if (t.isEmpty()) return@actionButton
            val scan = NovaSecrets.scan(t)
            NovaStore.mutate {
                val arr = NovaStore.store().optJSONArray("memories") ?: JSONArray().also { NovaStore.store().put("memories", it) }
                arr.put(JSONObject().put("id", novaNewId()).put("text", scan.redacted).put("ts", System.currentTimeMillis()))
                NovaStore.saveNow()
            }
            NovaJournal.logAction("Saved a memory", "done")
            if (scan.findings.isNotEmpty()) NovaChat.surfaceNote(NovaSecrets.noteLine(scan.findings))
            refresh()
        }
        NovaScreens.section(act, inner, "Forget zone")
        NovaScreens.mutedText(act, inner, "Wipe every memory (chats, settings and keys stay). This asks once, then it is done.")
        if (!forgetAllArmed) {
            NovaScreens.dangerButton(act, inner, "Forget all memories") {
                forgetAllArmed = true
                refresh()
            }
        } else {
            NovaScreens.bodyText(act, inner, "Forget all memories? This cannot be undone from here.")
            val forgetRow = LinearLayout(act)
            forgetRow.orientation = LinearLayout.HORIZONTAL
            val yesForget = NovaScreens.styledButton(act)
            yesForget.text = "Yes, forget all"
            yesForget.setOnClickListener {
                NovaStore.mutate {
                    // Memory build 52: through the vault seam
                    // (records + notes + index together), and
                    // the MEMORY.md document copy is scrubbed
                    // of its dated memory lines.
                    if (storeDir != null) {
                        NovaMemoryVault.deleteMemories(storeDir, NovaStore.store(), null)
                    } else {
                        NovaStore.store().put("memories", JSONArray())
                    }
                    NovaStore.saveNow()
                }
                try { NovaScreens2.scrubMemoryDoc(null) } catch (e: Exception) { }
                NovaJournal.logAction("Forgot all memories", "done")
                forgetAllArmed = false
                refresh()
            }
            forgetRow.addView(yesForget)
            val noForget = NovaScreens.styledButton(act)
            noForget.text = "Cancel"
            noForget.setOnClickListener {
                forgetAllArmed = false
                refresh()
            }
            forgetRow.addView(noForget, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = NovaUi.dp(act, 8) })
            inner.addView(forgetRow)
        }
    }
}
