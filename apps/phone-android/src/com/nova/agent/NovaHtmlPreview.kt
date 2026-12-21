package com.nova.agent

import android.app.Dialog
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
 * NovaHtmlPreview — the full-screen preview for a page Nova wrote
 * in a message (the HTML engine extracts the page from the
 * message text). The chat carries a plain "Open preview" action
 * under that message; tapping it opens this screen. No inline
 * card, no sheet: the page renders in the same sandboxed WebView
 * with the same engine state bridge and failure line.
 */
object NovaHtmlPreview {

    const val ACTION_LABEL = "Open preview"

    /** True when this message carries a page the preview can show. */
    fun hasPreview(m: JSONObject): Boolean = try {
        NovaHtmlEngine.hasPage(m.optString("text", ""))
    } catch (e: Exception) {
        false
    }

    private fun pageName(m: JSONObject, html: String): String {
        return if (html.contains("<svg", ignoreCase = true)) {
            "Diagram"
        } else {
            NovaDeliver.htmlFileName(html, m.optLong("ts"))
        }
    }

    private fun sandboxedWebView(act: NovaMainActivity): WebView {
        val wv = WebView(act)
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setAllowFileAccessFromFileURLs(false)
            setAllowUniversalAccessFromFileURLs(false)
        }
        wv.isVerticalScrollBarEnabled = true
        wv.isHorizontalScrollBarEnabled = true
        wv.setBackgroundColor(NovaTheme.bg())
        return wv
    }

    private fun loadPage(wv: WebView, m: JSONObject, html: String) {
        val key = NovaHtmlEngine.stateKey(m.optString("id", ""))
        val state = NovaPageState.load(key)
        wv.loadDataWithBaseURL(null, NovaHtmlEngine.wrap(html, NovaTheme.dark, state), "text/html", "UTF-8", null)
    }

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

    private fun saveAsFile(act: NovaMainActivity, name: String, html: String) {
        Thread {
            try {
                val dir = java.io.File(act.filesDir, "exports")
                dir.mkdirs()
                val f = java.io.File(dir, name)
                f.writeText(html, Charsets.UTF_8)
                val mime = NovaDeliver.mimeFor(name)
                val receipt = NovaDeliver.MediaStoreVerifiedPublisher(act)
                    .publish(f, name, mime, NovaDeliver.storeFor(name, mime))
                act.runOnUiThread { NovaChat.surfaceNote(NovaDeliver.deliveryLine(receipt)) }
            } catch (e: Exception) {
                act.runOnUiThread { NovaChat.surfaceNote("Save failed: ${e.message ?: "error"}") }
            }
        }.start()
    }

    /** Open the full-screen preview for [m]'s page. */
    fun open(act: NovaMainActivity, m: JSONObject) {
        val page = NovaHtmlEngine.extractPage(m.optString("text", ""))
        if (page == null) {
            NovaChat.surfaceNote("There is no page to preview in that message.")
            return
        }
        val html = page.html
        val name = pageName(m, html)
        val dlg = Dialog(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(NovaUi.dp(act, 14), NovaUi.dp(act, 14), NovaUi.dp(act, 14), NovaUi.dp(act, 14))
        col.background = NovaUi.panelGround(act)
        col.addView(NovaUi.text(act, name, 16f, act.theme.text, bold = true))

        val wv = sandboxedWebView(act)
        val wvLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        wvLp.topMargin = NovaUi.dp(act, 10)
        val failTv = NovaUi.text(act, NovaHtmlEngine.fallbackLine(), 13f, act.theme.muted)
        failTv.visibility = View.GONE
        NovaHtmlEngine.attachBridge(wv, m.optString("id", "")) { }
        wv.webViewClient = fallbackClient(wv, failTv)
        col.addView(wv, wvLp)
        col.addView(failTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        loadPage(wv, m, html)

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
        row.addView(pill(act, "Save", primary = false) { saveAsFile(act, name, html) }, pillLp(false, act))
        row.addView(pill(act, "Share", primary = false) {
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/html"
            send.putExtra(Intent.EXTRA_TEXT, html)
            act.startActivity(Intent.createChooser(send, "Share $name"))
        }, pillLp(false, act))
        row.addView(pill(act, "View source", primary = false) {
            if (sourceScroll.visibility == View.VISIBLE) {
                sourceScroll.visibility = View.GONE
                wv.visibility = View.VISIBLE
            } else {
                sourceTv.text = colouredSource(html)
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
