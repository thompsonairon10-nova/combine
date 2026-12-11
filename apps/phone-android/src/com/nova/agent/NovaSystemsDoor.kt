package com.nova.agent

import android.app.Dialog
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * NovaSystemsDoor — vc92 Lane F (audit P-20): the /systems
 * slash door. The rulebook's own access door was promised
 * ("/systems (alias /rules) shows it") but no handler existed
 * in the shipped chat — the slash dispatch carried /model,
 * /key, /compress, /skills and /egm only. This door is
 * READ-ONLY: it shows her Core — the live phone core,
 * NovaContext.coreText (assets/phone-core.txt, the text in
 * force from the first token of every turn) — in a bottom
 * sheet, and changes nothing.
 *
 * The sheet follows the tree's standing text-sheet furniture
 * (the NovaStepsView diff-index / NovaModelPicker sheet
 * pattern: a Dialog over a scrollable column, panel ground,
 * bottom gravity) — no new widget system. Like /model and
 * /key it is dispatched at the head of NovaChat.sendUser, so
 * it works with NO working model, no network and no provider
 * state (the vc73 slash law). When no activity is live the
 * same body is surfaced as a chat note instead.
 *
 * Pure seams (host-fixtureable): [isDoor] (the door's exact
 * shapes) and [sheetBody] (the body a sheet shows for a
 * given core text — the honest unavailable line when the
 * core could not be loaded, never a fabricated rule).
 */
object NovaSystemsDoor {

    /** The door's shapes: "/systems", and its promised alias
     *  "/rules" — trimmed, case-insensitive, exact. Anything
     *  else ("/systems please", "/system") is not the door
     *  and passes through as an ordinary message. */
    fun isDoor(trimmedText: String): Boolean {
        val t = trimmedText.trim().lowercase()
        return t == "/systems" || t == "/rules"
    }

    /** The body the sheet shows for [coreText]: the core
     *  itself, or — when the bundled core could not be loaded
     *  (empty) — the honest line naming that, in the
     *  rulebook's own missing-book words. Never invents a
     *  rule the file does not carry. */
    fun sheetBody(coreText: String): String =
        if (coreText.isNotBlank()) {
            coreText.trim()
        } else {
            "Her Core text could not be loaded on this phone — the full book file is unavailable while the Core stays active in her program. Nothing is shown here rather than a rule she cannot read."
        }

    /** Show the Core sheet over the chat (UI thread). */
    fun show(act: NovaMainActivity) {
        val t = act.theme
        val core = try {
            NovaContext.coreText(act)
        } catch (e: Exception) {
            ""
        }
        val dlg = Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 18), NovaUi.dp(act, 16), NovaUi.dp(act, 18), NovaUi.dp(act, 22))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, "Her Core — /systems", 17f, t.text, bold = true))
        val sub = NovaUi.text(
            act,
            "The rules she runs under, read-only — the same core text her turns open with.",
            12.5f, t.muted
        )
        sub.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 10))
        col.addView(sub)
        val body = NovaUi.text(act, sheetBody(core), 13f, t.text)
        body.setSingleLine(false)
        col.addView(body)
        val scroll = ScrollView(act)
        scroll.addView(col)
        dlg.setContentView(scroll)
        dlg.window?.setGravity(Gravity.BOTTOM)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.window?.attributes?.windowAnimations = android.R.style.Animation_InputMethod
        dlg.show()
        // A3-24: cap the sheet at 85% of the display height so
        // the long Core text can never push the sheet (and its
        // title) off-screen — the ScrollView scrolls inside it.
        val maxHeight = (act.resources.displayMetrics.heightPixels * 0.85).toInt()
        fun capHeight() {
            val currentHeight = dlg.window?.decorView?.height ?: 0
            if (currentHeight > maxHeight) {
                dlg.window?.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    maxHeight
                )
            }
        }
        capHeight()
        scroll.post { capHeight() }
    }
}
