package com.nova.agent

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * NovaHtmlCard — DEFECT-FIX lane, Track 1 (owner phone report
 * 2026-11-22; design of record: TRACK-1-DELIVERY.md §3.1).
 *
 * The in-chat interactive HTML preview card. A her-message (or
 * his, for symmetry) carrying an `htmlCard` rider —
 * {name, uri, bytes, sha256, sourceMsgId}, posted by
 * NovaDeliver.deliverTurnArtifacts beside its `deliver`
 * receipt — renders here as: a header (name + size + the
 * receipt's verified-save line), a bounded 320dp WebView
 * window the owner can actually USE (a calculator's buttons
 * tap), and its own pill row (Open full screen / Share /
 * View source / Copy / Reply / Delete).
 *
 * The WebView sandbox is COPIED from NovaScreens2.sitePage
 * (NovaScreens2.kt:569–604) — JS on, allowFileAccess /
 * allowContentAccess off, file-URL access off, themed
 * background. Two deliberate differences from sitePage, both
 * required by §3.1: content loads from the published file's
 * MediaStore URI (fallback: loadDataWithBaseURL from the
 * verified bytes), and the window scrolls ITSELF inside its
 * bound (sitePage consumes MOVE so the outer page scrolls; a
 * card in chat must be usable, and the bounded window
 * protects the thread's scroll-follow law).
 *
 * ENGINE (nova-html-engine lane, owner order 2026-11-25):
 * the card is now driven by NovaHtmlEngine. domStorage is
 * ON (a page's own storage is part of its state), the one
 * JavascriptInterface is the engine's PageBridge (page
 * state + height — nothing else), every load goes through
 * the engine's wrap (theme scheme + saved-state seed), the
 * window is sized to the page's reported height between
 * the engine's bounds, and a load failure swaps the window
 * for the engine's one plain fallback line instead of the
 * blank page the 67 card silently showed.
 *
 * The card renders only on settled messages — messageView
 * never sees the streaming preview (the actions-row rule).
 */
object NovaHtmlCard {

    /** The bounded in-chat window height (§3.1). */
    const val WINDOW_DP = 320

    /** One sandboxed WebView, configured by the sitePage
     *  recipe verbatim. [selfScroll] is the §3.1 inversion:
     *  true in chat (the window scrolls itself), the full-
     *  screen Dialog passes true as well (it owns the screen). */
    private fun sandboxedWebView(act: NovaMainActivity, selfScroll: Boolean): WebView {
        val wv = WebView(act)
        with(wv.settings) {
            javaScriptEnabled = true
            // ENGINE: domStorage ON — a page's own storage is
            // part of the state that must survive; the file
            // and content doors below stay shut.
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setAllowFileAccessFromFileURLs(false)
            setAllowUniversalAccessFromFileURLs(false)
        }
        // The ONLY JavascriptInterface ever added is the
        // engine's PageBridge (attachBridge at the call
        // sites): page state + height. The page can reach
        // nothing else of Nova's (sitePage discipline).
        wv.isVerticalScrollBarEnabled = selfScroll
        wv.isHorizontalScrollBarEnabled = selfScroll
        wv.setBackgroundColor(NovaTheme.bg())
        return wv
    }

    /** The message id a card's page state keys under: the
     *  host message's own id first, the rider's source id
     *  behind it. */
    private fun pageMessageId(m: JSONObject, rider: JSONObject): String {
        val id = m.optString("id", "")
        return if (id.isNotEmpty()) id else rider.optString("sourceMsgId", "")
    }

    /** The engine load: [html] wrapped with the theme scheme
     *  and the message's saved page state, so a re-render
     *  restores what the page had saved. */
    private fun loadEnginePage(wv: WebView, m: JSONObject, rider: JSONObject, html: String) {
        val key = NovaHtmlEngine.stateKey(pageMessageId(m, rider))
        val state = NovaPageState.load(key)
        wv.loadDataWithBaseURL(null, NovaHtmlEngine.wrap(html, NovaTheme.dark, state), "text/html", "UTF-8", null)
    }

    /** The failure swap: a main-frame load error or a dead
     *  render process hides the window and shows [failView]
     *  (the engine's one plain line) in its place. */
    private fun fallbackClient(wv: WebView, failView: View): WebViewClient {
        return object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    wv.visibility = View.GONE
                    failView.visibility = View.VISIBLE
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                wv.visibility = View.GONE
                failView.visibility = View.VISIBLE
                return true
            }
        }
    }

    /** Load the card's content: the published file's URI
     *  first; when the URI cannot be read, the page falls back
     *  to the wrapped message HTML or a plain fallback. Every
     *  path goes through NovaHtmlEngine's restrictive policy.
     *  BUILD 67: a DERIVED card (no rider —
     *  the message's own html block, [derivedCardFor]) loads
     *  the block itself: the page she wrote in the answer IS
     *  the preview. */
    private fun loadCardContent(act: NovaMainActivity, wv: WebView, m: JSONObject, rider: JSONObject) {
        val uriText = rider.optString("uri", "")
        if (uriText.isNotEmpty()) {
            try {
                val uri = Uri.parse(uriText)
                val bytes = act.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    loadEnginePage(wv, m, rider, String(bytes, Charsets.UTF_8))
                    return
                }
            } catch (e: Exception) { }
            // Never load the URI directly: doing so bypasses
            // NovaHtmlEngine.wrap and its content security policy.
        }
        try {
            // ENGINE: the page is whatever the engine's
            // extraction seam finds in her reply — the first
            // fenced html block (any count) or the whole
            // reply as one raw document. The 67 seam
            // (singleHtmlBlock: exactly one fence) is what
            // silently produced nothing on device.
            val page = NovaHtmlEngine.extractPage(m.optString("text", ""))
            if (page != null) {
                loadEnginePage(wv, m, rider, page.html)
                return
            }
        } catch (e: Exception) { }
        // The last resort is the engine's plain fallback
        // line as a page — never the 67 blank page.
        try {
            wv.loadDataWithBaseURL(
                null,
                NovaHtmlEngine.wrap("<p>" + NovaHtmlEngine.fallbackLine() + "</p>", NovaTheme.dark, ""),
                "text/html", "UTF-8", null
            )
        } catch (e: Exception) { }
    }

    /**
     * BUILD 67 — the derived card (charter
     * INTERACTIVE-HTML-AND-WEBAPP-LINKS item (a)): a settled
     * message carrying NO `htmlCard` rider but exactly one
     * html block in its text still raises the card — the
     * page renders live and working in the chat, never as a
     * code block and never as a file path. The rider shape
     * is the card's own: a name (the page's file name; a
     * page carrying drawn SVG reads "Diagram" — the
     * approved diagram card's plain label), the source
     * message id, and the derived mark. No URI, no receipt:
     * nothing claims the page is saved anywhere — the card
     * is the thing itself, in the chat. Pure.
     */
    fun derivedCardFor(m: JSONObject): JSONObject? {
        if (m.has("htmlCard")) return null
        // ENGINE: extraction is NovaHtmlEngine's seam now —
        // the first fenced html block (any count of blocks)
        // or the whole reply as one raw document. The 67
        // seam required exactly one fence and derived
        // nothing otherwise.
        val page = NovaHtmlEngine.extractPage(m.optString("text", "")) ?: return null
        val name = if (page.html.contains("<svg", ignoreCase = true)) {
            "Diagram"
        } else {
            NovaDeliver.htmlFileName(page.html, m.optLong("ts"))
        }
        return JSONObject()
            .put("name", name)
            .put("derived", true)
            .put("sourceMsgId", m.optString("id", ""))
    }

    /** The card's rider for [m]: the posted rider when one
     *  rides, else the derived card, else null (no card). */
    fun riderFor(m: JSONObject): JSONObject? =
        m.optJSONObject("htmlCard") ?: derivedCardFor(m)

    /** The card's raw source, when it can be had without new
     *  machinery: the host message's single html fence first
     *  (§3.1 case (ii) — the source IS the message text), else
     *  the published file's bytes read back through its URI. */
    private fun sourceText(act: NovaMainActivity, m: JSONObject, rider: JSONObject): String {
        try {
            val block = NovaDeliver.singleHtmlBlock(m.optString("text", ""))
            if (block != null) return block.text
        } catch (e: Exception) { }
        val uriText = rider.optString("uri", "")
        if (uriText.isNotEmpty()) {
            try {
                val bytes = act.contentResolver.openInputStream(Uri.parse(uriText))?.use { it.readBytes() }
                if (bytes != null) return String(bytes, Charsets.UTF_8)
            } catch (e: Exception) { }
        }
        return ""
    }

    /** A pill in the NovaCards idiom (primary = flatPrimary,
     *  secondary = flatSecondary, sentence-case, not all-caps). */
    private fun pill(act: NovaMainActivity, label: String, primary: Boolean, onTap: () -> Unit): Button {
        val t = act.theme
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
        return b
    }

    private fun pillLp(first: Boolean, act: NovaMainActivity): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        if (!first) lp.leftMargin = NovaUi.dp(act, 8)
        return lp
    }

    /**
     * The card view for message [m]'s `htmlCard` rider,
     * called from messageView's nova branch (and the user
     * branch for symmetry) exactly where artifactChip renders
     * today — below the bubble, inside the same wrap.
     */
    fun htmlCardView(act: NovaMainActivity, m: JSONObject): View {
        val t = act.theme
        val rider = riderFor(m) ?: JSONObject()
        val receipt = NovaDeliver.receiptFromJson(m.optJSONObject("deliver"))
        val name = rider.optString("name", "page.html")
        val bytes = rider.optLong("bytes", receipt?.bytes ?: 0)

        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.background = NovaUi.flatCard(act, 16)
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val cardLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        cardLp.topMargin = NovaUi.dp(act, 8)
        card.layoutParams = cardLp

        // Header: name + size, tappable to full screen.
        val head = NovaUi.text(act, if (bytes > 0) "$name · $bytes bytes" else name, 14f, t.text, bold = true)
        head.setOnClickListener { showFullScreen(act, m) }
        card.addView(head)

        // The verified-save line comes from the RECEIPT, never
        // from the card's own optimism: VERIFIED names the
        // folder; FAILED shows the retry line and never a
        // checkmark (§3.1).
        if (receipt != null && receipt.state == NovaDeliver.State.FAILED) {
            val fail = NovaUi.text(act, "Not saved — tap to retry", 12f, t.muted)
            fail.setPadding(0, NovaUi.dp(act, 4), 0, 0)
            fail.setOnClickListener {
                Thread {
                    val line = NovaDeliver.retryPublishByName(act, name)
                    act.runOnUiThread { NovaChat.surfaceNote(line) }
                }.start()
            }
            card.addView(fail)
        } else if (receipt != null) {
            val ok = NovaUi.text(
                act,
                "Saved to ${NovaDeliver.storeWord(receipt.store)} ✓ — verified",
                12f, t.muted
            )
            ok.setPadding(0, NovaUi.dp(act, 4), 0, 0)
            card.addView(ok)
        }

        // The bounded preview window — ENGINE form: the
        // bridge is attached before the load (state seed +
        // height report), the window starts at the standing
        // bound and then sizes to the page's own reported
        // height between the engine's min/max, and a failed
        // load swaps the window for the one plain line.
        val wv = sandboxedWebView(act, selfScroll = true)
        val wvLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, NovaUi.dp(act, WINDOW_DP))
        wvLp.topMargin = NovaUi.dp(act, 8)
        val failTv = NovaUi.text(act, NovaHtmlEngine.fallbackLine(), 13f, t.muted)
        failTv.visibility = View.GONE
        val failLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        failLp.topMargin = NovaUi.dp(act, 8)
        NovaHtmlEngine.attachBridge(wv, pageMessageId(m, rider)) { px ->
            act.runOnUiThread {
                val dp = px.coerceIn(NovaHtmlEngine.MIN_WINDOW_DP, NovaHtmlEngine.MAX_WINDOW_DP)
                val h = NovaUi.dp(act, dp)
                if (wvLp.height != h) {
                    wvLp.height = h
                    wv.requestLayout()
                }
            }
        }
        wv.webViewClient = fallbackClient(wv, failTv)
        card.addView(wv, wvLp)
        card.addView(failTv, failLp)
        loadCardContent(act, wv, m, rider)

        // Inline source view — hidden until "View source".
        val sourceScroll = ScrollView(act)
        sourceScroll.visibility = View.GONE
        val sourceTv = NovaUi.text(act, "", 12f, NovaTheme.chatInk())
        sourceTv.typeface = android.graphics.Typeface.MONOSPACE
        sourceTv.setTextIsSelectable(true)
        sourceScroll.addView(sourceTv)
        val srcLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 200))
        srcLp.topMargin = NovaUi.dp(act, 8)
        card.addView(sourceScroll, srcLp)

        // Pill row 1: Open full screen / Share / View source.
        val row1 = LinearLayout(act)
        row1.orientation = LinearLayout.HORIZONTAL
        row1.setPadding(0, NovaUi.dp(act, 10), 0, 0)
        row1.addView(pill(act, "Open full screen", primary = true) { showFullScreen(act, m) }, pillLp(true, act))
        row1.addView(pill(act, "Share", primary = false) { shareCard(act, rider) }, pillLp(false, act))
        row1.addView(pill(act, "View source", primary = false) {
            if (sourceScroll.visibility == View.VISIBLE) {
                sourceScroll.visibility = View.GONE
            } else {
                sourceTv.text = colouredSource(sourceText(act, m, rider))
                sourceScroll.visibility = View.VISIBLE
            }
        }, pillLp(false, act))
        card.addView(row1)

        // Pill row 2: Copy / Reply / Delete (§3.2 — the card
        // carries the host message's action family).
        val row2 = LinearLayout(act)
        row2.orientation = LinearLayout.HORIZONTAL
        row2.setPadding(0, NovaUi.dp(act, 8), 0, 0)
        row2.addView(pill(act, "Copy", primary = false) {
            // Copy copies the published file's locator + name
            // line — raw HTML is the View source → Copy path,
            // two taps, deliberate (§3.2).
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val locator = rider.optString("uri", "")
            cm.setPrimaryClip(ClipData.newPlainText("Nova file", "$name — $locator"))
            NovaChat.surfaceNote("Copied.")
        }, pillLp(true, act))
        row2.addView(pill(act, "Reply", primary = false) {
            // IMPL note D2, wired by the coordinator:
            // anchorReply is the same door the message actions
            // row uses, and the composer's reply chip refreshes
            // through the activity's shared helper.
            val quote = NovaChat.anchorReply(m.optString("id"))
            if (quote != null) act.showReplyChip(quote)
        }, pillLp(false, act))
        row2.addView(pill(act, "Delete", primary = false) {
            confirmDelete(act, m)
        }, pillLp(false, act))
        card.addView(row2)

        return card
    }

    /** Share the published file itself: ACTION_SEND with
     *  EXTRA_STREAM = the MediaStore URI + the read grant —
     *  the imageAttachmentView Share precedent (§3.2). */
    private fun shareCard(act: NovaMainActivity, rider: JSONObject) {
        val uriText = rider.optString("uri", "")
        if (uriText.isEmpty()) {
            NovaChat.surfaceNote("That file was not saved, so there is nothing to share yet.")
            return
        }
        val send = Intent(Intent.ACTION_SEND)
        send.type = rider.optString("mime", "text/html").ifEmpty { "text/html" }
        send.putExtra(Intent.EXTRA_STREAM, Uri.parse(uriText))
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        act.startActivity(Intent.createChooser(send, "Share ${rider.optString("name", "file")}"))
    }

    /** The source through NovaSyntax's colouring (html lang),
     *  in the diffLineView idiom. */
    private fun colouredSource(source: String): android.text.SpannableStringBuilder {
        val sb = android.text.SpannableStringBuilder(source)
        for (run in NovaSyntax.runs(source, "html")) {
            if (run.kind == NovaSyntax.Kind.PLAIN) continue
            sb.setSpan(
                android.text.style.ForegroundColorSpan(NovaTheme.syntaxColor(run.kind)),
                run.start, run.end,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return sb
    }

    /** Delete asks once, in the showEditHistory Dialog idiom
     *  (§3.2): "Delete this message?" — Delete / Keep. The
     *  delete itself is NovaChat.deleteMessage (coordinator
     *  seam, IMPL note B); a published file is never deleted
     *  with the message. */
    private fun confirmDelete(act: NovaMainActivity, m: JSONObject) {
        val dlg = Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 18), NovaUi.dp(act, 16), NovaUi.dp(act, 18), NovaUi.dp(act, 22))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, "Delete this message?", 17f, act.theme.text, bold = true))
        col.addView(NovaUi.text(act, "The message and its cards go. A file already saved to your phone stays saved.", 12.5f, act.theme.muted))
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(act, 12), 0, 0)
        row.addView(pill(act, "Delete", primary = true) {
            dlg.dismiss()
            // Coordinator seam (IMPL note B): NovaChat.deleteMessage(id).
            NovaChat.deleteMessage(m.optString("id"))
        }, pillLp(true, act))
        row.addView(pill(act, "Keep", primary = false) { dlg.dismiss() }, pillLp(false, act))
        col.addView(row)
        dlg.setContentView(col)
        dlg.show()
    }

    /**
     * Full screen: a Dialog (showEditHistory idiom — no new
     * screen routing, no dock/chrome changes, §3.1) holding
     * the same sandbox at MATCH_PARENT, with Close / Share /
     * View source.
     */
    fun showFullScreen(act: NovaMainActivity, m: JSONObject) {
        val rider = riderFor(m) ?: JSONObject()
        val name = rider.optString("name", "page.html")
        val dlg = Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 14), NovaUi.dp(act, 14), NovaUi.dp(act, 14), NovaUi.dp(act, 14))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, name, 16f, act.theme.text, bold = true))

        val wv = sandboxedWebView(act, selfScroll = true)
        val wvLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        wvLp.topMargin = NovaUi.dp(act, 10)
        // ENGINE: the full screen carries the same bridge
        // (state seed + save; height is the screen's own
        // here) and the same failure swap.
        val fsFailTv = NovaUi.text(act, NovaHtmlEngine.fallbackLine(), 13f, act.theme.muted)
        fsFailTv.visibility = View.GONE
        NovaHtmlEngine.attachBridge(wv, pageMessageId(m, rider)) { }
        wv.webViewClient = fallbackClient(wv, fsFailTv)
        col.addView(wv, wvLp)
        col.addView(fsFailTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        loadCardContent(act, wv, m, rider)

        val sourceScroll = ScrollView(act)
        sourceScroll.visibility = View.GONE
        val sourceTv = NovaUi.text(act, "", 12f, NovaTheme.chatInk())
        sourceTv.typeface = android.graphics.Typeface.MONOSPACE
        sourceTv.setTextIsSelectable(true)
        sourceScroll.addView(sourceTv)
        col.addView(sourceScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, NovaUi.dp(act, 12), 0, 0)
        row.addView(pill(act, "Close", primary = true) { dlg.dismiss() }, pillLp(true, act))
        row.addView(pill(act, "Share", primary = false) { shareCard(act, rider) }, pillLp(false, act))
        row.addView(pill(act, "View source", primary = false) {
            if (sourceScroll.visibility == View.VISIBLE) {
                sourceScroll.visibility = View.GONE
                wv.visibility = View.VISIBLE
            } else {
                sourceTv.text = colouredSource(sourceText(act, m, rider))
                sourceScroll.visibility = View.VISIBLE
                wv.visibility = View.GONE
            }
        }, pillLp(false, act))
        col.addView(row)

        dlg.setContentView(col)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.show()
    }
}
