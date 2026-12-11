package com.nova.agent

import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout

/**
 * NovaSettingsAgents — the Agents section and the Master law
 * book card inside Settings › Permissions (the owner's build
 * order of record, 2026-11-25: "Permissions — build it just
 * like this"; form ruling 2026-11-25 05:49 EST: "It should
 * have cards like this"). ADDED to the shipped page — every
 * card already on the page stands untouched; this file only
 * appends its two sections at the page's end.
 *
 * The form is the shipped page's own, element for element:
 * a section label, then one card per agent built exactly
 * like an approvals card — the name on the left, the current
 * state as a pill at the top right, and the plain-words
 * radio rows under it. Exactly two rows, the order's pair:
 *   Read-only — look and report, change nothing
 *   Edit      — change files, documents and rules in its job
 * A tap on a row is his hand flipping the state, followed by
 * saveSoon + refresh, so what the page shows is always the
 * stored state (NovaAgentPerms).
 *
 * The Master law book is ONE card for the whole book, in
 * the amber care form of the locked Purchases card. Its Edit
 * row never flips on a bare tap: it opens the PIN field
 * inside the card (typed hidden, the lock screen's own PIN
 * field form), and only the right PIN flips the book to
 * Edit, through NovaAgentPerms.openBookWithPin. Closing the
 * book (the Read-only row) needs no PIN. When no PIN stands
 * yet, the field sets it (typed twice). Money stays locked:
 * the card says so, and no row on it opens money.
 */
object NovaSettingsAgents {

    /** Render-pass state for the book card's PIN field: the
     *  field is open, and the note under it after a try. Both
     *  live only in this object (never stored); a page
     *  re-render keeps the field open until it succeeds or
     *  the owner taps Read-only. */
    @Volatile private var bookPinOpen: Boolean = false
    @Volatile private var bookNote: String = ""

    /** The pill tone for a state — the page's own gradient:
     *  Edit stands open (green), Read-only stands shut (red),
     *  as Free / Never read on the approvals cards. */
    private fun stateTone(state: String): NovaScreens.PillTone =
        if (state == NovaAgentPerms.STATE_EDIT) NovaScreens.PillTone.ON else NovaScreens.PillTone.NEVER

    /** The PIN field, in the lock screen's own form
     *  (NovaLogin.lockInput / lockPinInput): a flat input,
     *  centred, numbers only, the typed digits hidden, at
     *  most 6 — the machinery's own PIN cap. */
    private fun pinField(act: NovaMainActivity, hint: String): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f)
        e.setTextColor(act.theme.text)
        e.setHintTextColor(act.theme.muted)
        e.isSingleLine = true
        e.gravity = Gravity.CENTER
        e.letterSpacing = 0.3f
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        e.filters = arrayOf(InputFilter.LengthFilter(6))
        e.background = NovaUi.flatInput(act, 16)
        val pad = NovaUi.dp(act, 12)
        e.setPadding(pad, pad, pad, pad)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        e.layoutParams = lp
        return e
    }

    fun agentsSection(act: NovaMainActivity, inner: LinearLayout, refresh: () -> Unit) {
        val root = NovaStore.store()

        // ---------- Agents ----------
        NovaScreens.section(act, inner, "Agents")
        for (agent in NovaAgentPerms.AGENTS) {
            val current = NovaAgentPerms.standingState(root, agent.id)
            val card = NovaScreens.v14Card(act, inner)
            // The card head: the agent's name + its CURRENT
            // state as a pill, top right — the approvals form.
            val head = LinearLayout(act)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            val lt = NovaUi.text(act, agent.name, 15f, act.theme.text)
            head.addView(lt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(NovaScreens.pillView(act, NovaAgentPerms.stateName(current).uppercase(), stateTone(current)))
            card.addView(head)
            NovaScreens.radioRow(
                act, card,
                "Read-only", "Look and report, change nothing", "",
                checked = current == NovaAgentPerms.STATE_READONLY, enabled = true
            ) {
                NovaAgentPerms.setStateByOwner(root, agent.id, NovaAgentPerms.STATE_READONLY, System.currentTimeMillis())
                NovaStore.saveSoon()
                refresh()
            }
            NovaScreens.radioRow(
                act, card,
                "Edit", "Change files, documents and rules in its job", "",
                checked = current == NovaAgentPerms.STATE_EDIT, enabled = true
            ) {
                NovaAgentPerms.setStateByOwner(root, agent.id, NovaAgentPerms.STATE_EDIT, System.currentTimeMillis())
                NovaStore.saveSoon()
                refresh()
            }
        }

        // ---------- Master law book ----------
        NovaScreens.section(act, inner, "Master law book")
        val book = NovaAgentPerms.bookState(root)
        val card = NovaScreens.warnCard(act, inner)
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val bt = NovaUi.text(act, "Master law book", 15f, act.theme.text)
        head.addView(bt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(NovaScreens.pillView(act, NovaAgentPerms.stateName(book).uppercase(), stateTone(book)))
        card.addView(head)
        NovaScreens.radioRow(
            act, card,
            "Read-only", "", "",
            checked = book == NovaAgentPerms.STATE_READONLY, enabled = true
        ) {
            bookPinOpen = false
            bookNote = ""
            NovaAgentPerms.closeBookByOwner(root, System.currentTimeMillis())
            NovaStore.saveSoon()
            refresh()
        }
        NovaScreens.radioRow(
            act, card,
            "Edit", "", "",
            checked = book == NovaAgentPerms.STATE_EDIT, enabled = true
        ) {
            // Edit never flips on the bare tap — it opens the
            // PIN field inside this card.
            if (book != NovaAgentPerms.STATE_EDIT) {
                bookPinOpen = true
                bookNote = ""
                refresh()
            }
        }
        if (bookPinOpen && book != NovaAgentPerms.STATE_EDIT) {
            if (!NovaAgentPerms.bookPinSet(root)) {
                NovaScreens.mutedText(
                    act, card,
                    "Set the PIN for the laws. It is typed hidden — nobody can see it, not Nova, not her agents."
                )
                val pin1 = pinField(act, "New PIN")
                val pin2 = pinField(act, "Same PIN again")
                card.addView(pin1)
                card.addView(pin2)
                NovaScreens.actionButton(act, card, "Set the PIN and open the book") {
                    val p1 = pin1.text.toString()
                    val p2 = pin2.text.toString()
                    when {
                        p1.length < 4 -> {
                            bookNote = "The PIN needs at least 4 numbers."
                            refresh()
                        }
                        p1 != p2 -> {
                            bookNote = "The two PINs did not match — the book stays at Read-only."
                            refresh()
                        }
                        else -> {
                            NovaAgentPerms.setBookPin(root, p1, System.currentTimeMillis())
                            val opened = NovaAgentPerms.openBookWithPin(root, p1, System.currentTimeMillis())
                            bookPinOpen = !opened
                            bookNote = if (opened) "" else "The book did not open."
                            NovaStore.saveSoon()
                            refresh()
                        }
                    }
                }
            } else {
                NovaScreens.mutedText(
                    act, card,
                    "Type your PIN to open the book. It is typed hidden — nobody can see it, not Nova, not her agents."
                )
                val pin = pinField(act, "PIN")
                card.addView(pin)
                NovaScreens.actionButton(act, card, "Open the book") {
                    val opened = NovaAgentPerms.openBookWithPin(root, pin.text.toString(), System.currentTimeMillis())
                    bookPinOpen = !opened
                    bookNote = if (opened) "" else "That PIN did not open the book — it stays at Read-only."
                    NovaStore.saveSoon()
                    refresh()
                }
            }
        }
        if (bookNote.isNotEmpty()) {
            NovaScreens.mutedText(act, card, bookNote)
        }
        NovaScreens.mutedText(
            act, card,
            "Money stays locked — Edit never opens money."
        )
        NovaScreens.mutedText(
            act, card,
            "Changes save to the book stamped with the date, the time, and your hand, and the old words stay in the book's history. You make the changes in the Cabinet's laws registry."
        )
    }
}
