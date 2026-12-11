package com.nova.agent

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Book's chat cards.
 *
 * NovaBookCardLines is the ONE line-shaping seam for the
 * book: the Book tab page and the chat card both consume
 * these lines and neither shapes a line privately, so a
 * card in chat and the tab can never disagree (the parity
 * gate pins exactly that). The seam is pure — org.json and
 * java.* only, no Android types — and deterministic: the
 * same store state shapes the same strings, every time.
 * All record reads go through NovaBook's seams over the
 * one store; there is no second copy of any record here.
 *
 * NovaBookCard is the renderer: it builds the card View at
 * render time from the LIVE store through the seam. The
 * rider on the message is a reference only —
 * {card: "customer"|"record"|"pipeline"|"due",
 *  customerId: String?} — never a snapshot, so a book
 * mutation re-renders an old card in the thread with the
 * record as it now stands.
 */
object NovaBookCardLines {

    // ---------- small pure helpers over the record shape ----------

    private fun stagesOf(record: JSONObject): List<String> = try {
        NovaBook.stages()
    } catch (e: Exception) {
        emptyList()
    }

    /** A deal is open when its stage is not the last stage
     *  (the Done-equivalent) — NovaBook.hasOpenDeal's own
     *  rule: with no stages defined, no deal reads open. */
    private fun isOpenDeal(deal: JSONObject, stages: List<String>): Boolean {
        if (stages.isEmpty()) return false
        return deal.optInt("stage", -1) in 0 until stages.size - 1
    }

    private fun firstOpenDeal(record: JSONObject, stages: List<String>): JSONObject? {
        val deals = record.optJSONArray("deals") ?: return null
        for (i in 0 until deals.length()) {
            val d = deals.optJSONObject(i) ?: continue
            if (isOpenDeal(d, stages)) return d
        }
        return null
    }

    private fun stageName(stages: List<String>, idx: Int): String =
        stages.getOrNull(idx) ?: "Unknown stage"

    private fun amountText(deal: JSONObject): String {
        val cents = try {
            NovaBook.dealAmountCents(deal)
        } catch (e: Exception) {
            null
        }
        return if (cents == null) "no amount yet" else NovaBook.formatCents(cents)
    }

    /** The timeline kinds that count as contact (the same
     *  set NovaBook.lastContactAt reads). */
    private val CONTACT_KINDS = setOf("call", "email_in", "email_out", "note", "payment")

    private fun hasContactEntry(record: JSONObject): Boolean {
        val timeline = record.optJSONArray("timeline") ?: return false
        for (i in 0 until timeline.length()) {
            val e = timeline.optJSONObject(i) ?: continue
            if (e.optString("kind", "") in CONTACT_KINDS) return true
        }
        return false
    }

    private fun timeText(ts: Long): String =
        NovaDueDate.formatDueDateDisplay(ts) + " " +
            SimpleDateFormat("h:mm a", Locale.US).format(Date(ts))

    private fun kindLabel(kind: String): String = when (kind) {
        "call" -> "Call"
        "email_out" -> "Email sent"
        "email_in" -> "Email"
        "note" -> "Note"
        "deal" -> "Deal"
        "task" -> "Task"
        "payment" -> "Payment"
        "system" -> "System"
        else -> kind.ifEmpty { "Entry" }
    }

    // ---------- the seams ----------

    /**
     * The customer card's lines: name; company; the stage
     * chip line (the first open deal's stage, or "No open
     * deal"); the last-contact line (from
     * NovaBook.lastContactAt, with the gone-quiet flag from
     * NovaBook.isQuiet naming itself on the line); and the
     * open-deal line (title + amount, or "no amount yet").
     */
    fun customerLines(record: JSONObject): List<String> {
        val stages = stagesOf(record)
        val open = firstOpenDeal(record, stages)
        val lines = mutableListOf<String>()
        lines.add(record.optString("name", "").ifEmpty { "Unnamed customer" })
        val company = record.optString("company", "")
        lines.add(company.ifEmpty { "No company on record" })
        lines.add(
            if (open == null) "No open deal"
            else "Stage: ${stageName(stages, open.optInt("stage", 0))}"
        )
        val now = System.currentTimeMillis()
        val last = try {
            NovaBook.lastContactAt(record)
        } catch (e: Exception) {
            0L
        }
        val quiet = try {
            NovaBook.isQuiet(record, now)
        } catch (e: Exception) {
            false
        }
        val lastLine = StringBuilder(
            if (last > 0L && hasContactEntry(record)) "Last contact: ${NovaDueDate.formatDueDateDisplay(last)}"
            else "Last contact: no contact yet"
        )
        if (quiet) lastLine.append(" — Gone quiet")
        lines.add(lastLine.toString())
        lines.add(
            if (open == null) "No open deal"
            else "${open.optString("title", "").ifEmpty { "Untitled deal" }} — ${amountText(open)}"
        )
        return lines
    }

    /**
     * The record card's lines: the name + company head,
     * every deal's line (title, stage name, amount), the
     * open tasks' lines (text + due line under NovaDueDate's
     * law), and the timeline's lines (kind label + text +
     * time). [full] = true gives ALL timeline lines (the
     * tab's record screen); [full] = false gives the LAST
     * THREE plus the foot line "Full record in the Book
     * tab" (the chat card is a window; the tab holds the
     * whole record — stated on the card, not hidden).
     */
    fun recordLines(record: JSONObject, full: Boolean): List<String> {
        val stages = stagesOf(record)
        val lines = mutableListOf<String>()
        lines.add(record.optString("name", "").ifEmpty { "Unnamed customer" })
        val company = record.optString("company", "")
        lines.add(company.ifEmpty { "No company on record" })
        // vc138: the form's two fields render when they
        // stand on the record (stated-or-absent, as stored).
        val address = record.optString("address", "")
        if (address.isNotEmpty()) lines.add("Address: $address")
        val notes = record.optString("notes", "")
        if (notes.isNotEmpty()) lines.add("Notes: $notes")

        val deals = record.optJSONArray("deals")
        if (deals == null || deals.length() == 0) {
            lines.add("No deals yet")
        } else {
            for (i in 0 until deals.length()) {
                val d = deals.optJSONObject(i) ?: continue
                lines.add(
                    "Deal: ${d.optString("title", "").ifEmpty { "Untitled deal" }} — " +
                        "${stageName(stages, d.optInt("stage", 0))} — ${amountText(d)}"
                )
            }
        }

        val tasks = record.optJSONArray("tasks")
        var openTasks = 0
        if (tasks != null) {
            for (i in 0 until tasks.length()) {
                val t = tasks.optJSONObject(i) ?: continue
                if (t.optBoolean("done", false)) continue
                openTasks++
                val due = NovaDueDate.readDueAt(t)
                lines.add(
                    if (due != null) "Task: ${t.optString("text", "")} — due ${NovaDueDate.formatDueDateDisplay(due)}"
                    else "Task: ${t.optString("text", "")} — no due date"
                )
            }
        }
        if (openTasks == 0) lines.add("No open tasks")

        val timeline = record.optJSONArray("timeline")
        val all = mutableListOf<String>()
        if (timeline != null) {
            for (i in 0 until timeline.length()) {
                val e = timeline.optJSONObject(i) ?: continue
                val ts = e.optLong("ts", 0L)
                val whenText = if (ts > 0L) " — ${timeText(ts)}" else ""
                all.add("${kindLabel(e.optString("kind", ""))}: ${e.optString("text", "")}$whenText")
            }
        }
        if (all.isEmpty()) {
            lines.add("Nothing on the timeline yet")
        } else if (full) {
            lines.addAll(all)
        } else {
            lines.addAll(all.takeLast(3))
        }
        if (!full) lines.add("Full record in the Book tab")
        return lines
    }

    /**
     * The pipeline card's lines: one line per stage (name,
     * deal count, stage total — a deal with no amount
     * counts in its stage and adds 0), then the worth line.
     * The worth is NovaBook.pipelineWorthCents — the sum
     * over every stage EXCEPT the last (money still in
     * play; the last stage's total is money won and shows
     * on its own line above).
     */
    fun pipelineLines(): List<String> {
        val strip = try {
            NovaBook.pipelineStripData()
        } catch (e: Exception) {
            emptyList()
        }
        val lines = mutableListOf<String>()
        for (s in strip) {
            lines.add("${s.name} — ${s.count} deal${if (s.count == 1) "" else "s"} — ${NovaBook.formatCents(s.totalCents)}")
        }
        val worth = try {
            NovaBook.pipelineWorthCents()
        } catch (e: Exception) {
            0L
        }
        lines.add("In play: ${NovaBook.formatCents(worth)}")
        return lines
    }

    /**
     * The duplicate card's lines for [record]: one line per
     * duplicate pair the record stands in (from
     * NovaBook.duplicatePairs — she flags, he decides),
     * naming both records, plus the decision line. A
     * record in no pair reads as settled.
     */
    fun duplicateLines(record: JSONObject): List<String> {
        val id = record.optString("id", "")
        val pairs = try {
            NovaBook.duplicatePairs()
        } catch (e: Exception) {
            emptyList()
        }
        val mine = pairs.filter {
            it.first.optString("id", "") == id || it.second.optString("id", "") == id
        }
        if (mine.isEmpty()) return listOf("No duplicate is flagged for this record any more")
        val lines = mutableListOf<String>()
        for ((a, b) in mine) {
            lines.add("Possible duplicate: ${displayName(a)} ↔ ${displayName(b)}")
        }
        lines.add("Merge them into one record, or keep both — your word decides")
        return lines
    }

    private fun displayName(record: JSONObject): String {
        val name = record.optString("name", "").ifEmpty { "Unnamed customer" }
        val company = record.optString("company", "")
        return if (company.isNotEmpty()) "$name ($company)" else name
    }

    /**
     * The due card's lines: today's tasks plus overdue
     * ones, each with its customer's name, overdue marked
     * "overdue". Reads NovaBook.dueTasks — the one due
     * seam the tab and the briefing also consume.
     */
    fun dueLines(now: Long): List<String> {
        val tasks = try {
            NovaBook.dueTasks(now)
        } catch (e: Exception) {
            emptyList()
        }
        if (tasks.isEmpty()) return listOf("Nothing due today")
        return tasks.map { t ->
            val sb = StringBuilder()
            sb.append(t.customer.optString("name", "").ifEmpty { "Unnamed customer" })
                .append(" — ").append(t.task.optString("text", ""))
            val due = NovaDueDate.readDueAt(t.task)
            if (due != null) sb.append(" — due ").append(NovaDueDate.formatDueDateDisplay(due))
            if (t.overdue) sb.append(" — overdue")
            sb.toString()
        }
    }
}

/**
 * The card renderer (the AgentMail / calendar card family
 * chrome: a flatCard surface, NovaUi.text rows). The card
 * is shaped AT RENDER TIME from the live store through
 * NovaBookCardLines — the rider carries only the reference
 * ({card, customerId?}), so the card can never disagree
 * with the tab. A rider naming a customer that no longer
 * exists renders one honest line — never a crash.
 */
object NovaBookCard {

    fun cardView(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        val card = rider.optString("card", "")
        val title = when (card) {
            "customer" -> "Book — Customer"
            "record" -> "Book — Record"
            "pipeline" -> "Book — Pipeline"
            "due" -> "Book — Due today"
            "duplicate" -> "Book — Possible duplicate"
            else -> "Book"
        }
        wrap.addView(NovaUi.text(act, title, 14f, NovaTheme.chatInk(), bold = true))

        val lines: List<String> = when (card) {
            "customer", "record", "duplicate" -> {
                val id = rider.optString("customerId", "")
                val record = if (id.isEmpty()) null else try {
                    NovaBook.customerById(id)
                } catch (e: Exception) {
                    null
                }
                if (record == null) {
                    listOf("That record is no longer in the book")
                } else if (card == "customer") {
                    NovaBookCardLines.customerLines(record)
                } else if (card == "duplicate") {
                    NovaBookCardLines.duplicateLines(record)
                } else {
                    NovaBookCardLines.recordLines(record, full = false)
                }
            }
            "pipeline" -> NovaBookCardLines.pipelineLines()
            "due" -> NovaBookCardLines.dueLines(System.currentTimeMillis())
            else -> listOf("That book card is no longer available")
        }
        for ((i, line) in lines.withIndex()) {
            val v = NovaUi.text(act, line, 12.5f, if (i == 0 && (card == "customer" || card == "record")) t.text else t.muted)
            v.setPadding(0, NovaUi.dp(act, 3), 0, 0)
            wrap.addView(v)
        }
        if (card == "duplicate") {
            // The decision buttons (design §3.3): Merge
            // folds the other record into this one through
            // NovaBook.mergeCustomers — his word, on the
            // card; Keep both leaves both records standing
            // and says so in the thread.
            val id = rider.optString("customerId", "")
            val pair = try {
                NovaBook.duplicatePairs().firstOrNull {
                    it.first.optString("id", "") == id || it.second.optString("id", "") == id
                }
            } catch (e: Exception) {
                null
            }
            if (pair != null) {
                val other = if (pair.first.optString("id", "") == id) pair.second else pair.first
                val otherId = other.optString("id", "")
                NovaScreens.actionButton(act, wrap, "Merge into this record") {
                    val ok = try {
                        NovaBook.mergeCustomers(id, otherId)
                    } catch (e: Exception) {
                        false
                    }
                    NovaChat.appendMessage(
                        "note",
                        if (ok) "Merged — that record was folded into this one, and the merge is named on its timeline."
                        else "That merge did not go through — both records stand as they were."
                    )
                }
                NovaScreens.secondaryButton(act, wrap, "Keep both") {
                    NovaChat.appendMessage("note", "Kept both — nothing was merged.")
                }
            }
        }
        return wrap
    }
}
