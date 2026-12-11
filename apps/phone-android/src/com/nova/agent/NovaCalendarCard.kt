package com.nova.agent

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaCalendarCard — the in-chat calendar CARD renderer
 * (vc83 item 2): draws the `calendarCard` rider payload
 * NovaCalendar.cardPayload builds (a month/week grid plus
 * the numbered event lines) inside the conversation.
 *
 * Built the NovaCards.askCard way — a flatCard surface,
 * NovaUi.text rows, direct door calls on tap — in the
 * STANDARD LOOK of record: flat fills only, no glass, no
 * gradients. A day-cell tap calls
 * NovaCalendarDoor.showDay (the askCard buttons →
 * NovaGate.answer precedent). The payload is a snapshot
 * at ask time; the card does not live-update, and its
 * message text never claims otherwise.
 */
object NovaCalendarCard {

    fun calendarCard(act: NovaMainActivity, card: JSONObject): View {
        val theme = NovaTheme.of(act)
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        val title = NovaUi.text(act, card.optString("title", "Calendar"), 14f, NovaTheme.chatInk(), bold = true)
        wrap.addView(title)

        val weekdays = card.optJSONArray("weekdays")
        val weeks = card.optJSONArray("weeks")
        if (weekdays != null && weeks != null && weeks.length() > 0) {
            val head = LinearLayout(act)
            head.orientation = LinearLayout.HORIZONTAL
            val headLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            headLp.topMargin = NovaUi.dp(act, 8)
            head.layoutParams = headLp
            for (i in 0 until weekdays.length()) {
                val d = NovaUi.text(act, weekdays.optString(i), 11f, theme.muted)
                d.gravity = Gravity.CENTER
                head.addView(d, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            wrap.addView(head)
            for (w in 0 until weeks.length()) {
                val rowArr = weeks.optJSONArray(w) ?: continue
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                for (c in 0 until rowArr.length()) {
                    val cell = rowArr.optJSONObject(c) ?: continue
                    row.addView(dayCell(act, cell, theme), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                wrap.addView(row)
            }
        }

        val events = card.optJSONArray("events")
        if (events == null || events.length() == 0) {
            val none = NovaUi.text(act, "Nothing on.", 12.5f, theme.muted)
            val nlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            nlp.topMargin = NovaUi.dp(act, 8)
            none.layoutParams = nlp
            wrap.addView(none)
        } else {
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                val line = NovaUi.text(
                    act,
                    "${e.optInt("n")}. ${e.optString("title")} — ${e.optString("when")}",
                    12.5f, theme.muted
                )
                val elp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                elp.topMargin = NovaUi.dp(act, 5)
                line.layoutParams = elp
                wrap.addView(line)
            }
        }
        return wrap
    }

    /** One day cell: the day number (today wears the
     *  primary fill), an event dot row under it, and a tap
     *  that opens that day's agenda card. */
    private fun dayCell(act: NovaMainActivity, cell: JSONObject, theme: NovaTheme.Tokens): View {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        // A3-15: 7dp vertical padding (≈42dp cell) + pressed-state
        // background via the shared NovaUi.rowPress helper
        // (Lane B3 contract; pressed = theme surfaceAlt).
        col.setPadding(0, NovaUi.dp(act, 7), 0, NovaUi.dp(act, 7))
        col.background = NovaUi.rowPress(act, NovaTheme.Radius.SMALL, theme.surfaceAlt)
        // Defect-fix lane, Track 5 §3 (2026-11-22): pressClean — no phantom pressed/focus visual on an untouched cell.
        NovaUi.pressClean(col)
        val today = cell.optBoolean("today", false)
        val inMonth = cell.optBoolean("inMonth", true)
        val num = NovaUi.text(
            act, cell.optInt("day").toString(), 13f,
            when {
                today -> NovaTheme.onPrimary()
                inMonth -> NovaTheme.chatInk()
                else -> theme.muted
            }
        )
        num.gravity = Gravity.CENTER
        if (today) {
            num.background = NovaUi.flatPrimary(act, 999)
            num.setPadding(NovaUi.dp(act, 6), NovaUi.dp(act, 1), NovaUi.dp(act, 6), NovaUi.dp(act, 1))
        }
        col.addView(num)
        val count = cell.optInt("count", 0)
        val dots = NovaUi.text(act, if (count > 0) "•".repeat(minOf(count, 3)) else " ", 10f, NovaTheme.accent())
        dots.gravity = Gravity.CENTER
        col.addView(dots)
        val dayStart = cell.optLong("dayStart", 0L)
        if (dayStart > 0L) {
            col.setOnClickListener { NovaCalendarDoor.showDay(dayStart) }
        }
        return col
    }
}
