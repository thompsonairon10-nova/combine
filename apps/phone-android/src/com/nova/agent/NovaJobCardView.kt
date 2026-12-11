package com.nova.agent

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * vc87 piece 12 (JOB CARDS): the in-chat job-card renderer —
 * NovaCalendarCard's structure, NovaCards.askCard's
 * materials: a flatCard surface, NovaUi.text rows, direct
 * door calls on tap, flat fills only, every colour from
 * NovaTheme tokens (the primary is #0B6E63 by token, never a
 * literal).
 *
 * The card reads the LIVE draft by cardId from
 * NovaJobCards.draft; the rider's frozen snapshot is used
 * only when the draft is gone (chat restored from backup
 * etc.), in which case the card renders read-only and says
 * so — no silent dead buttons. Field order is
 * NovaJobCardParse.fieldSet's alone. After Set the same card
 * re-renders in its armed form (summary rows, no edit
 * affordance — post-Set editing is words-only in v1, riding
 * the cron door's pause/resume/delete).
 */
object NovaJobCardView {

    fun jobCard(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        val cardId = rider.optString("cardId")
        val draft = NovaJobCards.draft(cardId)
        val src = draft ?: rider.optJSONObject("snapshot")
        if (src == null) {
            wrap.addView(NovaUi.text(act, "Job card", 14f, NovaTheme.chatInk(), bold = true))
            wrap.addView(NovaUi.text(act, "This card's draft is gone — ask me again in words.", 12.5f, t.muted))
            return wrap
        }
        val type = src.optString("type")
        val name = src.optString("name")
        val state = if (draft == null) "gone" else src.optString("state", "draft")

        // Title row (the name field — tap edits it while drafting).
        // A3-14: the title gets the field-row floor — 40dp minimum
        // height + 6dp vertical padding, like the field rows below.
        val title = NovaUi.text(act, name.ifEmpty { "Job" }, 14f, NovaTheme.chatInk(), bold = true)
        title.minimumHeight = NovaUi.dp(act, 40)
        title.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 6))
        if (state == "draft") title.setOnClickListener { act.showJobCardEdit(cardId, "name") }
        wrap.addView(title)
        val typeLine = NovaUi.text(act, typeLabel(type), 11.5f, t.muted)
        val tlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tlp.topMargin = NovaUi.dp(act, 2)
        wrap.addView(typeLine, tlp)

        if (state == "gone") {
            wrap.addView(noteLine(act, "This card's draft is gone — ask me again in words."))
            return wrap
        }
        if (state == "words") {
            wrap.addView(noteLine(act, "Closed — tell me in words instead."))
            addSummaryRows(act, wrap, src)
            return wrap
        }
        if (state == "armed") {
            val job = NovaCron.jobById(src.optString("jobId"))
            val next = job?.optLong("nextRunTs", 0) ?: 0L
            val setLine = if (next > 0) "Set ✓ — first run ${NovaCronMath.formatTime(next)}"
                else "Set ✓"
            wrap.addView(noteLine(act, setLine))
            if (job != null) wrap.addView(noteLine(act, NovaCronDoor.armNote(job)))
            addSummaryRows(act, wrap, src)
            wrap.addView(noteLine(act, "Say “pause $name” or “delete $name” to change it."))
            return wrap
        }

        // Draft form: editable field rows in fieldSet order.
        val fields = NovaJobCardParse.fieldSet(type)
        for (i in 0 until fields.length()) {
            val f = fields.optJSONObject(i) ?: continue
            val key = f.optString("key")
            if (key == "name") continue // the title row above is the name field
            wrap.addView(fieldRow(act, src, cardId, key, f.optString("label"), f.optString("kind")))
        }
        if (type == "message") {
            wrap.addView(noteLine(act, "This job's send follows your Calls & texts setting — a job you set here carries your OK at run time, and Never still blocks it."))
        }
        val error = src.optString("error", "")
        if (error.isNotEmpty()) {
            val e = NovaUi.text(act, error, 12.5f, t.danger)
            val elp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            elp.topMargin = NovaUi.dp(act, 8)
            wrap.addView(e, elp)
        }
        // Actions: Set (primary) + Change in words (secondary),
        // 8dp gap (the vc70 ask-button gap law).
        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 10), 0, 0)
        val setLabel = if (type == "reminder") "Set reminder" else "Set job"
        btnRow.addView(NovaUi.button(act, setLabel, primary = true) {
            val result = NovaJobCards.armDraft(act, cardId)
            val after = NovaJobCards.draft(cardId)
            if (after != null && after.optString("state") == "armed") {
                NovaChat.appendMessage("note", result)
            } else {
                // Validation refusal: the reason is stored on the
                // draft as its error line — repaint so it shows.
                NovaChat.onTranscriptChanged?.invoke()
            }
        })
        val gapLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gapLp.leftMargin = NovaUi.dp(act, 8)
        btnRow.addView(NovaUi.button(act, "Change in words", primary = false) {
            if (NovaJobCards.closeForWords(cardId)) {
                NovaChat.appendMessage("note", "OK — say it the way you want it, and I'll set it straight from your words, no card.")
            }
        }, gapLp)
        wrap.addView(btnRow)
        return wrap
    }

    private fun typeLabel(type: String): String = when (type) {
        "email-check" -> "Email check"
        "reminder" -> "Reminder"
        "message" -> "Message job"
        else -> "Job"
    }

    private fun noteLine(act: NovaMainActivity, text: String): View {
        val v = NovaUi.text(act, text, 12.5f, act.theme.muted)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        v.layoutParams = lp
        return v
    }

    private fun fieldValue(draft: JSONObject, key: String): JSONObject? =
        draft.optJSONObject("fields")?.optJSONObject(key)

    /** One editable field row: label over value (the askCard
     *  rhythm), 40dp minimum touch height. Chips and toggles
     *  render their options inline and write immediately. */
    private fun fieldRow(act: NovaMainActivity, draft: JSONObject, cardId: String, key: String, label: String, kind: String): View {
        val t = act.theme
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.minimumHeight = NovaUi.dp(act, 40)
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.topMargin = NovaUi.dp(act, 8)
        col.layoutParams = clp
        col.addView(NovaUi.text(act, label, 11.5f, t.muted))
        val fv = fieldValue(draft, key)
        when (kind) {
            "chips" -> {
                val options = if (key == "repeat") listOf("Once", "Every day", "Weekdays", "Every week")
                    else listOf(NovaJobCardParse.MISSED_VALUE)
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                rlp.topMargin = NovaUi.dp(act, 4)
                for (opt in options) {
                    val chosen = fv?.optString("value") == opt
                    val chip = chip(act, opt, chosen) {
                        if (key == "repeat") {
                            NovaJobCards.setField(cardId, "repeat", opt)
                            NovaChat.onTranscriptChanged?.invoke()
                        } else {
                            // The missed field's one real value:
                            // its tap opens the explainer sheet.
                            act.showJobCardEdit(cardId, "missed")
                        }
                    }
                    val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp2.rightMargin = NovaUi.dp(act, 8)
                    row.addView(chip, lp2)
                }
                col.addView(row, rlp)
            }
            "toggle" -> {
                val on = draft.optBoolean("guard")
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                rlp.topMargin = NovaUi.dp(act, 4)
                for (opt in listOf("On", "Off")) {
                    val chosen = on == (opt == "On")
                    val chip = chip(act, opt, chosen) {
                        NovaJobCards.setField(cardId, "guard", opt)
                        NovaChat.onTranscriptChanged?.invoke()
                    }
                    val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp2.rightMargin = NovaUi.dp(act, 8)
                    row.addView(chip, lp2)
                }
                col.addView(row, rlp)
                col.addView(NovaUi.text(act, "Ask me before any job runs", 12.5f, NovaTheme.chatInk()))
                col.addView(NovaUi.text(act, "Sets a hook — it covers every job, not just this one.", 11.5f, t.muted))
            }
            else -> { // text / when
                val value = if (key == "when") {
                    draft.optJSONObject("schedule")?.let { NovaCronMath.describe(it) } ?: fv?.optString("value") ?: ""
                } else fv?.optString("value") ?: ""
                val line = LinearLayout(act)
                line.orientation = LinearLayout.HORIZONTAL
                line.addView(NovaUi.text(act, value, 14f, NovaTheme.chatInk()))
                if (fv?.optBoolean("defaulted") == true) {
                    val suffix = NovaUi.text(act, " (no ${defaultNoun(key)} given — my pick)", 12f, t.muted)
                    line.addView(suffix)
                }
                col.addView(line)
                subtextFor(act, key)?.let { col.addView(it) }
                col.setOnClickListener {
                    if (key == "when") act.showJobCardWhen(cardId) else act.showJobCardEdit(cardId, key)
                }
            }
        }
        return col
    }

    private fun defaultNoun(key: String): String = when (key) {
        "when" -> "time"
        "important" -> "list"
        "reports" -> "style"
        "message" -> "message"
        else -> "one"
    }

    /** Fixed honesty subtexts (§1.1/§1.6): the delivery rule is
     *  fixed, and a message job's send follows the Calls & texts
     *  setting at run time (the note lines in jobCard /
     *  addSummaryRows carry the owner's authored-OK form). */
    private fun subtextFor(act: NovaMainActivity, key: String): View? {
        val t = act.theme
        val text = when (key) {
            "reports" -> "Results land here in chat — a notification only when you're not in the app."
            else -> return null
        }
        val v = NovaUi.text(act, text, 11.5f, t.muted)
        return v
    }

    /** The message card's run-time honesty line, shown once
     *  under the MESSAGE field (§1.6). */
    private fun addSummaryRows(act: NovaMainActivity, wrap: LinearLayout, draft: JSONObject) {
        val t = act.theme
        val fields = NovaJobCardParse.fieldSet(draft.optString("type"))
        for (i in 0 until fields.length()) {
            val f = fields.optJSONObject(i) ?: continue
            val key = f.optString("key")
            if (key == "name") continue
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.topMargin = NovaUi.dp(act, 8)
            col.layoutParams = clp
            col.addView(NovaUi.text(act, f.optString("label"), 11.5f, t.muted))
            val value = if (key == "when") {
                draft.optJSONObject("schedule")?.let { NovaCronMath.describe(it) } ?: ""
            } else if (key == "guard") {
                if (draft.optBoolean("guard")) "On" else "Off"
            } else {
                fieldValue(draft, key)?.optString("value") ?: ""
            }
            col.addView(NovaUi.text(act, value, 14f, NovaTheme.chatInk()))
            wrap.addView(col)
        }
        if (draft.optString("type") == "message") {
            wrap.addView(noteLine(act, "This job's send follows your Calls & texts setting — a job you set here carries your OK at run time, and Never still blocks it."))
        }
    }

    private fun chip(act: NovaMainActivity, label: String, chosen: Boolean, onTap: () -> Unit): TextView {
        val c = NovaUi.text(act, label, 13f, if (chosen) NovaTheme.onPrimary() else NovaTheme.optChipInk())
        c.background = if (chosen) NovaUi.flatPrimary(act, 999) else NovaUi.flatChip(act, 999)
        // A3-14: chip vertical padding 8dp -> 12dp (≈41dp tall).
        c.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        c.setOnClickListener { onTap() }
        return c
    }
}
