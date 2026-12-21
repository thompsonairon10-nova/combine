package com.nova.agent

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.LinearLayout

/**
 * NovaSecureEntry — the masked secure-entry surface shown while
 * NovaChatDoors has a pending key capture (a /key capture or a
 * burn-raised replacement). It is a live view over the pending
 * capture, not a chat message and never part of the transcript.
 *
 * The field is MASKED (password input type); its draft lives in
 * NovaChatDoors (in-memory only) so a re-render mid-typing keeps
 * what was typed. Save hands the field's value to
 * NovaChatDoors.secureTabSave; Dismiss drops the capture unsaved;
 * when the capture's provider already has a key saved, a third
 * action removes that saved key locally on tap.
 */
object NovaSecureEntry {

    fun view(act: NovaMainActivity, tab: NovaChatDoors.SecureTab): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        card.addView(NovaUi.text(act, "Secure entry — ${tab.label}", 14f, t.text, true))
        if (tab.fromBurn && tab.providerBurn) {
            card.addView(
                NovaUi.text(
                    act,
                    "That pasted ${tab.burnKind} is burned — I didn't save it or use it. My provider keys are built in, so there is no key to replace here — if that pasted key is your own, rotate it where it lives.",
                    12.5f, t.muted
                )
            )
        } else if (tab.fromBurn) {
            card.addView(
                NovaUi.text(
                    act,
                    "That pasted ${tab.burnKind} is burned — I didn't save it or use it. Rotate it where it lives, then enter the replacement here.",
                    12.5f, t.muted
                )
            )
        }
        if (!tab.providerBurn) {
            card.addView(
                NovaUi.text(
                    act,
                    "This field is masked and is not a chat message — what you enter goes straight to the encrypted vault and never enters the transcript.",
                    11.5f, t.muted
                )
            )
        }
        val field = NovaScreens.styledInput(act)
        field.hint = "Enter the ${tab.label} key"
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.setSingleLine(true)
        field.setText(NovaChatDoors.secureTabDraft())
        field.setSelection(field.text.length)
        field.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                NovaChatDoors.secureTabDraftSet(s?.toString() ?: "")
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        val fieldLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        fieldLp.topMargin = NovaUi.dp(act, 8)
        if (!tab.providerBurn) card.addView(field, fieldLp)
        if (tab.savedKeyPresent) {
            card.addView(
                NovaUi.text(
                    act,
                    "A ${tab.label} is already saved on this phone (••••${tab.savedKeyLast4}). Saving a different one asks first.",
                    11.5f, t.muted
                )
            )
        }
        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        fun btn(label: String, primary: Boolean, onTap: () -> Unit): Button {
            val b = Button(act)
            b.text = label
            b.isAllCaps = false
            if (primary) {
                b.setTextColor(t.onPrimary)
                b.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
            } else {
                b.setTextColor(t.secondaryText)
                b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
            }
            b.setOnClickListener { onTap() }
            b.stateListAnimator = null
            NovaUi.pressClean(b)
            return b
        }
        val secBtnLp = { first: Boolean ->
            val p = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            if (!first) p.leftMargin = NovaUi.dp(act, 8)
            p
        }
        if (!tab.providerBurn) btnRow.addView(btn("Save", true) { NovaChatDoors.secureTabSave(field.text.toString()) }, secBtnLp(true))
        btnRow.addView(btn("Dismiss", false) { NovaChatDoors.secureTabDismiss() }, secBtnLp(false))
        if (tab.savedKeyPresent) {
            btnRow.addView(btn("Remove saved key", false) { NovaChatDoors.secureTabRemoveSaved() }, secBtnLp(false))
        }
        card.addView(btnRow)
        return card
    }
}
