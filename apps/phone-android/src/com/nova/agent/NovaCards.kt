package com.nova.agent

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * NovaCards — the in-thread cards that are NOT steps
 * presentation: the gate ask card and the secure-tab card.
 * They lived inside the old steps renderer and move here
 * VERBATIM (same behaviour, same look) in vc91, when that
 * renderer is deleted root-and-branch and its steps /
 * thinking presentation is rebuilt as NovaStepsView.
 */
object NovaCards {

    /** Lift a newly surfaced action item from below the visible chat area. */
    fun raiseActionCard(act: NovaMainActivity, card: View) {
        card.animate().cancel()
        card.alpha = 0f
        card.translationY = (act.resources.displayMetrics.heightPixels * 0.72f).coerceAtLeast(NovaUi.dp(act, 240).toFloat())
        card.post {
            if (!card.isAttachedToWindow) {
                card.alpha = 1f
                card.translationY = 0f
                return@post
            }
            card.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(1_050L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }
    }

    /** Rise a bottom-sheet card from below the screen (slow, ~4.5s). */
    fun raiseSheetCard(act: NovaMainActivity, sheet: View) {
        sheet.animate().cancel()
        sheet.alpha = 0f
        sheet.translationY = act.resources.displayMetrics.heightPixels.toFloat()
        sheet.post {
            if (!sheet.isAttachedToWindow) {
                sheet.alpha = 1f
                sheet.translationY = 0f
                return@post
            }
            sheet.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(4_500L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }
    }

    /** Copy a card summary to the clipboard. */
    fun copyCardText(act: NovaMainActivity, label: String, text: String) {
        val cm = act.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        NovaChat.surfaceNote("Card copied.")
    }

    /** Save a card summary as a text file in Downloads. */
    fun downloadCardText(act: NovaMainActivity, name: String, text: String) {
        Thread {
            try {
                val dir = java.io.File(act.filesDir, "exports"); dir.mkdirs()
                val f = java.io.File(dir, name); f.writeText(text, Charsets.UTF_8)
                val mime = NovaDeliver.mimeFor(name)
                val receipt = NovaDeliver.MediaStoreVerifiedPublisher(act)
                    .publish(f, name, mime, NovaDeliver.storeFor(name, mime))
                act.runOnUiThread { NovaChat.surfaceNote(NovaDeliver.deliveryLine(receipt)) }
            } catch (e: Exception) {
                act.runOnUiThread { NovaChat.surfaceNote("Card download failed: ${e.message ?: "error"}") }
            }
        }.start()
    }

    fun askCard(act: NovaMainActivity, ask: NovaGate.PendingAsk): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatPanel(act, 16)
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        card.addView(NovaUi.text(act, ask.label, 14f, t.text))
        // The four answers say what they DO: Always and Never
        // change the standing permission for this kind of action
        // (except purchases, which always ask — calls and texts
        // follow the choice made here, vc88 Change 8/15) — the
        // card says so instead of leaving it to guesswork.
        card.addView(
            NovaUi.text(
                act,
                "Yes = this time only · Always = do freely from now on · Never = block from now on. Purchases always ask; calls and texts follow the choice you make here.",
                11.5f, t.muted
            )
        )
        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        fun btn(label: String, decision: String): Button {
            val b = Button(act)
            b.text = label
            b.isAllCaps = false
            // vc88 Change 15 (owner, 2026-11-18 14:56 EST, from
            // his v15.5.0 screenshot): the four answers share
            // the row equally (weight-1 params at the addView
            // sites below) and each word stays whole on one
            // line — single line, 13sp, no minimum width and
            // slim horizontal padding, so "Never" is never
            // crushed letter-by-letter again.
            b.maxLines = 1
            b.isSingleLine = true
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            b.minWidth = 0
            b.minimumWidth = 0
            b.setPadding(NovaUi.dp(act, 4), b.paddingTop, NovaUi.dp(act, 4), b.paddingBottom)
            if (label == "Yes") {
                // Primary (vc67 Professional): the mode primary
                // pill, onPrimary text — Yes on a permission ask
                // is an important action.
                b.setTextColor(t.onPrimary)
                b.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
            } else {
                // Secondary: the outlined treatment.
                b.setTextColor(t.secondaryText)
                b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
            }
            b.setOnClickListener {
                NovaGate.answer(ask.id, decision)
            }
            // Defect-fix lane, Track 5 §3 (2026-11-22): this local
            // builder does NOT come from NovaUi.button (verified in
            // the real source at integration), so it takes the same
            // treatment here — animator cleared + pressClean.
            b.stateListAnimator = null
            NovaUi.pressClean(b)
            return b
        }
        // vc88 Change 15: every button joins the row with
        // weight-1 params (width 0, weight 1f) so the four
        // share the row equally; vc70 LAYOUT-C AD-11's 8dp
        // gaps between them stand (leftMargin on all but the
        // first).
        val askBtnLp = { first: Boolean ->
            val lp = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            if (!first) lp.leftMargin = NovaUi.dp(act, 8)
            lp
        }
        btnRow.addView(btn("Yes", "once"), askBtnLp(true))
        btnRow.addView(btn("Always", "always"), askBtnLp(false))
        btnRow.addView(btn("No", "deny"), askBtnLp(false))
        btnRow.addView(btn("Never", "never"), askBtnLp(false))
        card.addView(btnRow)
        return card
    }

    /**
     * PHONE HANDS FREEZE (owner rider 2026-11-22 05:36 EST):
     * the manner card — the first-drive ask. It waits in the
     * thread like the gate's ask cards (NovaMainActivity
     * renders NovaPhoneHands.pendingManner beside them), but
     * its answers are a CHOICE, not a permission: Live or
     * Quiet, each writing the one manner setting through
     * NovaPhoneHands.answerManner. Buttons only — a typed
     * chat message is never taken as the card's answer (the
     * card-driven law, the size card's discipline).
     */
    /**
     * vc216 §STEPS-INFORMATION (§2.4): the links card — her
     * turn's found pages/repos as picture+link rows under her
     * words. One row per item (<=5): thumbnail 56dp (the
     * remote-image leg; the row renders text-only until /
     * unless it warms — never a placeholder) + title bold 14
     * + snippet muted (<=2 lines) + host muted 11.5. The
     * whole row taps to ACTION_VIEW on the item's URL. An
     * item carries its source thumbnail when available, with
     * a small host icon overlaid; plain web results use the
     * host icon as their only image.
     */
    fun linksCard(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatPanel(act, 16)
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        val items = rider.optJSONArray("items") ?: return card
        for (i in 0 until minOf(5, items.length())) {
            val item = items.optJSONObject(i) ?: continue
            val url = item.optString("url", "")
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 4))
            val image = item.optString("image", "")
            val icon = item.optString("icon", "")
            if (image.startsWith("https://")) {
                val frame = android.widget.FrameLayout(act)
                val size = NovaUi.dp(act, 56)
                val frameLp = LinearLayout.LayoutParams(size, size)
                frameLp.rightMargin = NovaUi.dp(act, 10)
                val thumb = android.widget.ImageView(act)
                thumb.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                act.cachedThreadImage("url:" + image)?.let { thumb.setImageBitmap(it) } ?: act.warmThreadImageUrl(image)
                frame.addView(thumb, android.widget.FrameLayout.LayoutParams(size, size))
                if (icon.startsWith("https://")) {
                    val badge = android.widget.ImageView(act)
                    badge.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    badge.background = NovaUi.rounded(t.surface, 4, act, t.borderStrong)
                    act.cachedThreadImage("url:" + icon)?.let { badge.setImageBitmap(it) } ?: act.warmThreadImageUrl(icon)
                    val badgeSize = NovaUi.dp(act, 20)
                    val badgeLp = android.widget.FrameLayout.LayoutParams(badgeSize, badgeSize, android.view.Gravity.BOTTOM or android.view.Gravity.END)
                    frame.addView(badge, badgeLp)
                }
                row.addView(frame, frameLp)
            } else if (icon.startsWith("https://")) {
                val badge = android.widget.ImageView(act)
                badge.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                badge.background = NovaUi.rounded(t.surface, 4, act, t.borderStrong)
                val iconSize = NovaUi.dp(act, 36)
                val iconLp = LinearLayout.LayoutParams(iconSize, iconSize)
                iconLp.rightMargin = NovaUi.dp(act, 10)
                row.addView(badge, iconLp)
                act.cachedThreadImage("url:" + icon)?.let { badge.setImageBitmap(it) } ?: act.warmThreadImageUrl(icon)
            }
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            col.addView(NovaUi.text(act, item.optString("title", ""), 14f, t.text, bold = true))
            val snippet = item.optString("snippet", "")
            if (snippet.isNotEmpty()) {
                val sn = NovaUi.text(act, snippet, 12.5f, t.muted)
                sn.maxLines = 2
                col.addView(sn)
            }
            val host = NovaWeb.hostOf(url)
            if (host.isNotEmpty()) col.addView(NovaUi.text(act, host, 11.5f, t.muted))
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (url.startsWith("http")) {
                row.setOnClickListener {
                    try {
                        act.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(url)
                            )
                        )
                    } catch (e: Exception) { }
                }
            }
            card.addView(row)
        }
        return card
    }

    fun mannerCard(act: NovaMainActivity, ask: NovaPhoneHands.MannerAsk): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        card.addView(NovaUi.text(act, NovaPhoneHands.MANNER_ASK_LABEL, 14f, t.text))
        card.addView(NovaUi.text(act, NovaPhoneHands.MANNER_ASK_BODY, 11.5f, t.muted))
        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        fun btn(label: String, live: Boolean, primary: Boolean): Button {
            val b = Button(act)
            b.text = label
            b.isAllCaps = false
            b.maxLines = 1
            b.isSingleLine = true
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            b.minWidth = 0
            b.minimumWidth = 0
            b.setPadding(NovaUi.dp(act, 4), b.paddingTop, NovaUi.dp(act, 4), b.paddingBottom)
            if (primary) {
                b.setTextColor(t.onPrimary)
                b.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
            } else {
                b.setTextColor(t.secondaryText)
                b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
            }
            b.setOnClickListener {
                NovaPhoneHands.answerManner(ask.id, live)
            }
            return b
        }
        val btnLp = { first: Boolean ->
            val p = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (!first) p.leftMargin = NovaUi.dp(act, 8)
            p
        }
        btnRow.addView(btn("Live — watch her do it", true, true), btnLp(true))
        btnRow.addView(btn("Quiet — just get it done", false, false), btnLp(false))
        card.addView(btnRow)
        return card
    }

    /**
     * DEFECT-FIX lane, Track 1 (2026-11-22; TRACK-1-DELIVERY
     * §3.3): the tap-to-install card. It rides a message as the
     * `installCard` rider — {apkName, packageName, versionName,
     * bytes, sha256, uri} — minted by NovaDeliver beside the
     * APK's VERIFIED Downloads receipt, and it arrives BY
     * DEFAULT when a build finishes (superseding the old
     * "waiting in my exports [[options: Install it | Not now]]"
     * note as the primary road; the typed "install it" door and
     * linuxLastApk stand unchanged). The card lives here, not
     * in a new NovaInstallCard.kt — this file is the card home
     * (design §4, integrator's call taken as recommended).
     *
     * One primary pill, "Install": its tap calls the EXISTING
     * NovaChatDoors.installDownloadedApk(name) unchanged — the
     * system installer prompt remains the owner's tap, exactly
     * as the road has always worked. The header's save line
     * reads the message's `deliver` receipt: a card never
     * claims a save the receipt does not carry.
     */
    fun installCard(act: NovaMainActivity, rider: JSONObject, deliver: JSONObject?): View {
        val t = act.theme
        val apkName = rider.optString("apkName", "app.apk")
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp

        card.addView(NovaUi.text(act, apkName, 14f, t.text, bold = true))
        val meta = listOf(
            rider.optString("packageName", ""),
            rider.optString("versionName", "").let { if (it.isEmpty()) "" else "v$it" },
            if (rider.has("bytes")) "${rider.optLong("bytes", 0)} bytes" else ""
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        if (meta.isNotEmpty()) card.addView(NovaUi.text(act, meta, 11.5f, t.muted))
        val sha = rider.optString("sha256", "")
        if (sha.isNotEmpty()) {
            card.addView(NovaUi.text(act, "SHA-256 ${sha.take(16)}…", 11f, t.muted))
        }
        val receipt = NovaDeliver.receiptFromJson(deliver)
        if (receipt != null && receipt.state == NovaDeliver.State.VERIFIED) {
            card.addView(
                NovaUi.text(act, "Saved to ${NovaDeliver.storeWord(receipt.store)} — verified", 12f, t.muted)
            )
        }

        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        val install = Button(act)
        install.text = "Install"
        install.isAllCaps = false
        install.setTextColor(t.onPrimary)
        install.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
        install.setOnClickListener {
            // The existing road, unchanged: it finds the APK
            // (exports first, Downloads second), validates the
            // package, stages it and opens the system installer.
            val line = NovaChatDoors.installDownloadedApk(apkName)
            if (line.isNotEmpty()) NovaChat.surfaceNote(line)
        }
        btnRow.addView(
            install,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(btnRow)
        return card
    }

    /**
     * vc80 SECURE TAB (pasted-secrets law): the secure entry
     * card, shown whenever NovaChatDoors.secureTab() is
     * non-null — a /key capture is open, or a burn raised it.
     * vc93 A2-4: the card is NO longer rendered inside the
     * rebuilt thread — NovaMainActivity hosts it in a stable
     * slot in the chat column above the composer, built once
     * per capture through this function and removed when the
     * capture closes, so thread re-renders never destroy the
     * masked field's focus, cursor or IME mid-entry.
     * It is NOT a chat message: nothing here is appended to
     * the transcript or the history store; the card is a live
     * view over NovaChatDoors' pending capture. The field is
     * MASKED (password input type); its draft lives in
     * NovaChatDoors (in-memory only) so a re-render mid-typing
     * keeps what he typed. Save hands the field's value to
     * NovaChatDoors.secureTabSave (→ NovaVault.storeKey,
     * overwrite-asks-first kept); Dismiss drops the capture
     * unsaved; when the capture's provider already has a key
     * saved, a third action removes that saved key locally
     * (NovaVault.removeKey, on his tap).
     */
    fun secureTabCard(act: NovaMainActivity, tab: NovaChatDoors.SecureTab): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        card.addView(NovaUi.text(act, "Secure entry — ${tab.label}", 14f, t.text, true))
        if (tab.fromBurn && tab.providerBurn) {
            // vc118-A: a provider-shaped burn offers NO
            // replacement entry — provider keys are built in.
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
            // Defect-fix lane, Track 5 §3 (2026-11-22): same local-
            // builder treatment as the approval card above.
            b.stateListAnimator = null
            NovaUi.pressClean(b)
            return b
        }
        // vc93 A2-14: the three buttons share the row equally —
        // weight-1 params (width 0, weight 1f), the ask card's
        // idiom above. The WRAP_CONTENT row this replaces could
        // push "Remove saved key" past the card's right edge on
        // a narrow screen whenever all three actions were
        // present (the only case the third button exists).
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

    /**
     * gate build: the device-proof decision card — the ONE
     * decision surface for the promotion family (gate design
     * section 5.3). It renders in the thread while a case
     * summary waits on him (NovaDeviceProofs.pending), in the
     * ask card's idiom: his three answers say what they DO.
     * Approve writes his approval for exactly the legs the
     * summary names, at the scope it names; Hold writes his
     * hold; Correct the record writes NO decision — it clears
     * the card and asks him what is wrong, and his correction
     * lands as case evidence before the case is re-presented.
     * The Settings surface is read-and-export only and never
     * carries these buttons. The card is a live view, never a
     * stored message; the record line his answer produces is
     * what lands in the thread.
     */
    fun deviceProofCard(act: NovaMainActivity, p: NovaDeviceProofs.PendingDecision): View {
        val t = act.theme
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = lp
        card.addView(NovaUi.text(act, "Device proof — your decision", 14f, t.text, true))
        card.addView(NovaUi.text(act, p.summary, 12.5f, t.muted))
        card.addView(
            NovaUi.text(
                act,
                "Approve records your approval for the named legs in the promotion ledger · Hold records the hold · Correct the record records nothing — it asks what is wrong.",
                11.5f, t.muted
            )
        )
        val btnRow = LinearLayout(act)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        fun btn(label: String, decision: String, primary: Boolean): Button {
            val b = Button(act)
            b.text = label
            b.isAllCaps = false
            b.maxLines = 1
            b.isSingleLine = true
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            b.minWidth = 0
            b.minimumWidth = 0
            b.setPadding(NovaUi.dp(act, 4), b.paddingTop, NovaUi.dp(act, 4), b.paddingBottom)
            if (primary) {
                b.setTextColor(t.onPrimary)
                b.background = NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
            } else {
                b.setTextColor(t.secondaryText)
                b.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
            }
            b.setOnClickListener { act.onDeviceProofDecision(decision) }
            return b
        }
        val dpBtnLp = { first: Boolean ->
            val p2 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (!first) p2.leftMargin = NovaUi.dp(act, 8)
            p2
        }
        val approveLabel = if (p.scope == "smoke") "Approve (smoke)" else "Approve legs"
        btnRow.addView(btn(approveLabel, "approve", true), dpBtnLp(true))
        btnRow.addView(btn("Hold", "hold", false), dpBtnLp(false))
        btnRow.addView(btn("Correct the record", "correct", false), dpBtnLp(false))
        card.addView(btnRow)
        return card
    }
}
