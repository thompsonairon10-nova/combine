package com.nova.agent

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaHtmlEngine — the interactive-HTML engine (owner order
 * 2026-11-25: "build the engine into her — its own build
 * after 72"; lane nova-html-engine).
 *
 * Why this exists beside NovaHtmlCard (the BUILD 67 card):
 * the 67 surface could not produce on his phone. Inspect of
 * the shipped tree (vc163) found four root causes:
 *  1. The derived card required NovaDeliver.singleHtmlBlock
 *     — EXACTLY ONE fenced html block in her reply. Zero
 *     blocks, two blocks, or a page written unfenced all
 *     derived nothing, and the only inducement to emit that
 *     exact shape was a prompt line added solely when his
 *     cue phrases matched.
 *  2. The card's WebView ran with domStorage OFF and was
 *     rebuilt + reloaded from scratch on every message
 *     bind, so no page state (a tap, a count, a form) could
 *     survive a re-render.
 *  3. Every load failure was swallowed into an EMPTY page
 *     ("<html><body></body></html>") — a failed page looked
 *     exactly like nothing at all. No fallback line existed.
 *  4. The 67 fixture (Vc159ShowMeFixture D1–D5) proved only
 *     pure seams and source substrings on the host — no leg
 *     ever rendered, tapped, or re-rendered a page.
 *
 * The engine is the lawful road for her pages: she emits a
 * page, the chat renders it live in the message, and the
 * raw HTML never reaches the chat face as text (the bubble
 * elides html blocks — NovaMainActivity's render seam —
 * and the watchdog guard's raw-code stop is never tripped
 * because the code is rendered, not quoted).
 *
 * Parts:
 *  - [extractPage] — the extraction seam: the FIRST fenced
 *    html block in her reply (any count), or the whole
 *    reply when it is itself one raw HTML document.
 *  - [wrap] — the document actually loaded: her page plus
 *    the engine shim (theme scheme, the state seed, the
 *    height report). Pure string work.
 *  - [NovaPageState] — per-message page state, persisted in
 *    her store, seeded back into the page on every render:
 *    a tap survives the chat re-rendering around it.
 *  - [PageBridge] — the ONLY JavascriptInterface the page
 *    gets: saveState + reportHeight. No file, no system, no
 *    Nova capability rides it; anything a page wants from
 *    Nova goes through her normal tools and gates, in her
 *    own turn, never from page script.
 *  - [fallbackLine] — the one plain line a failed page
 *    degrades to (wall discipline: one line, no code dump).
 */
object NovaHtmlEngine {

    /** A page pulled out of her reply: the page's own HTML. */
    data class Page(val html: String)

    /** The bridge's JS name — the page's whole reach. */
    const val BRIDGE_NAME = "NovaPageBridge"

    /** The shim marker — the fixture pins its presence in
     *  every wrapped document. */
    const val SHIM_MARKER = "nova-engine-shim"

    /** Window bounds for the in-chat card (dp): the card
     *  grows to the page's own height between these. */
    const val MIN_WINDOW_DP = 120
    const val MAX_WINDOW_DP = 520
    /** Bound page-controlled JSON persisted through the WebView bridge. */
    const val MAX_STATE_CHARS = 16_384

    /**
     * The extraction seam. A page is:
     *  - the first fenced block NovaDeliver calls an html
     *    block (lang html/htm, or an untagged fence opening
     *    with a doctype/html tag) — ANY number of blocks may
     *    ride the reply; the first page is the shown one; or
     *  - an unfenced raw HTML document opening with a doctype
     *    or <html and closing with </html>, with a short prose
     *    lead-in/outro allowed.
     * Anything else is not a page and derives no card.
     * Pure.
     */
    fun extractPage(text: String): Page? {
        if (text.isBlank()) return null
        val blocks = NovaMark.codeBlocks(text).filter { NovaDeliver.isHtmlBlock(it) }
        if (blocks.isNotEmpty()) return Page(blocks[0].text)
        val range = rawDocumentRange(text) ?: rawFragmentRange(text) ?: return null
        return Page(text.substring(range.first, range.last + 1).trim())
    }

    /** True when [text] carries a page the engine renders. */
    fun hasPage(text: String): Boolean = extractPage(text) != null

    /**
     * The chat-face text for a reply carrying a page: her
     * words with every html block elided (other blocks keep
     * their standing treatment). The raw HTML never stands
     * on the chat face. Pure.
     */
    fun visibleText(text: String): String {
        val fenced = NovaMark.visibleTextExcluding(text) { NovaDeliver.isHtmlBlock(it) }
        if (fenced != text) return fenced
        // A whole-document page is also a preview, even when
        // the model omitted Markdown fences. Keep its source
        // out of the settled chat bubble; NovaHtmlCard renders
        // the extracted page below it.
        val rawDocument = rawDocumentRange(text)
        if (rawDocument != null) {
            val before = text.substring(0, rawDocument.first).trimEnd()
            val after = text.substring(rawDocument.last + 1).trimStart()
            return listOf(before, after).filter { it.isNotEmpty() }.joinToString("\n\n")
        }
        val fragment = rawFragmentRange(text) ?: return text
        return text.substring(0, fragment.first).trimEnd()
    }

    /** The live chat text while a page is still arriving.
     *  HTML source is replaced with a short status so an
     *  unfenced document cannot spill into the conversation
     *  before the settled message's preview card is built. */
    fun streamingDisplayText(text: String): String {
        if (text.isBlank()) return text
        val blocks = NovaMark.codeBlocks(text).filter { NovaDeliver.isHtmlBlock(it) }
        if (blocks.isNotEmpty()) {
            val prefix = NovaMark.visibleTextExcluding(text) { NovaDeliver.isHtmlBlock(it) }.trim()
            return if (prefix.isEmpty()) "Building your preview…" else "$prefix\n\nBuilding your preview…"
        }
        val marker = RAW_HTML_OPEN.find(text)
        val partial = pendingHtmlTagStart(text)
        val start = listOfNotNull(marker?.range?.first, partial).minOrNull() ?: return text
        val lead = text.substring(0, start).trim()
        return if (lead.isEmpty()) "Building your preview…" else "$lead\n\nBuilding your preview…"
    }

    private val RAW_HTML_OPEN = Regex(
        "(?i)<!doctype\\s+html\\b|<(?:html|head|body|div|main|section|article|nav|header|footer|button|form|label|input|span|svg|style|script|table|ul|ol|li|p|h[1-6])\\b"
    )
    private val HTML_TAG = Regex("(?is)</?[a-z][a-z0-9:-]*(?:\\s[^<>]*?)?/?>")

    private fun pendingHtmlTagStart(text: String): Int? {
        val start = text.lastIndexOf('<')
        if (start < 0) return null
        val partial = text.substring(start + 1)
        if (partial.isEmpty() || partial.length > 12) return null
        val tags = listOf("doctype", "html", "head", "body", "div", "main", "section", "article", "nav", "header", "footer", "button", "form", "label", "input", "span", "svg", "style", "script", "table", "ul", "ol", "li", "p")
        return if (tags.any { it.startsWith(partial, ignoreCase = true) }) start else null
    }

    /** Whole HTML documents preserve a short lead and outro for the chat bubble. */
    private fun rawDocumentRange(text: String): IntRange? {
        val start = Regex("(?i)<!doctype\\s+html\\b|<html\\b").find(text)?.range?.first ?: return null
        val closeStart = text.indexOf("</html>", start, ignoreCase = true)
        if (closeStart < 0) return null
        return start until (closeStart + "</html>".length)
    }

    /** Raw HTML fragments are preview content too; a multi-tag check avoids hiding
     *  a lone inline tag mentioned in ordinary prose. */
    private fun rawFragmentRange(text: String): IntRange? {
        val start = RAW_HTML_OPEN.find(text)?.range?.first ?: return null
        if (HTML_TAG.findAll(text.substring(start)).take(2).count() < 2) return null
        return start until text.length
    }

    /** The one plain line a failed page degrades to. */
    fun fallbackLine(): String =
        "That page didn't open — ask me and I'll describe it instead."

    /** The persisted-state key for one message's page. */
    fun stateKey(messageId: String): String = "htmlpage:$messageId"

    /**
     * The document actually loaded into the card's WebView.
     *
     * A full document (carrying <html) keeps its own head
     * and body; the shim is injected at the head. A fragment
     * is wrapped in the engine's template (theme scheme,
     * transparent ground so the card's own colour shows,
     * theme ink for bare text).
     *
     * The shim:
     *  - seeds window.__novaSeed with the message's saved
     *    state (the state JSON with '<' escaped so a state
     *    value can never break out of the script element);
     *  - exposes window.novaState — get/set/all over the
     *    seed; set() persists through the bridge;
     *  - on load, hands the state to the page's own
     *    window.__novaRestore(state) when it defines one;
     *  - reports the document's height through the bridge
     *    on load and on DOM change, so the card window is
     *    sized to the page.
     * Pure.
     */
    fun wrap(rawHtml: String, dark: Boolean, stateJson: String): String {
        val seed = sanitizeSeed(stateJson)
        val scheme = if (dark) "dark" else "light"
        val shim = StringBuilder()
        shim.append("<script data-").append(SHIM_MARKER).append("=\"1\">")
        shim.append("window.__novaSeed=").append(seed).append(";")
        shim.append("(function(){var S=window.__novaSeed||{};")
        shim.append("window.novaState={get:function(k){return S[k];},all:function(){return S;},")
        shim.append("set:function(k,v){S[k]=v;try{").append(BRIDGE_NAME)
        shim.append(".saveState(JSON.stringify(S));}catch(e){}}};")
        shim.append("function H(){try{").append(BRIDGE_NAME)
        shim.append(".reportHeight(Math.max(document.documentElement?document.documentElement.scrollHeight:0,document.body?document.body.scrollHeight:0));}catch(e){}}")
        shim.append("window.addEventListener('load',function(){")
        shim.append("if(typeof window.__novaRestore==='function'){try{window.__novaRestore(S);}catch(e){}}")
        shim.append("H();")
        shim.append("try{new MutationObserver(function(){H();}).observe(document.documentElement,{childList:true,subtree:true,attributes:true});}catch(e){}")
        shim.append("});})();")
        shim.append("</script>")
        val style = "<style data-" + SHIM_MARKER + "-style=\"1\">:root{color-scheme:" + scheme + ";}</style>"
        // Cards contain model- or user-authored HTML. Keep the interactive
        // inline page working while preventing it from making network calls,
        // submitting forms, embedding frames, or changing its base URL.
        val policy = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'\">"

        val lower = rawHtml.lowercase()
        return if (lower.contains("<html")) {
            val headEnd = findTagEnd(rawHtml, "<head")
            val htmlEnd = findTagEnd(rawHtml, "<html")
            when {
                headEnd >= 0 -> rawHtml.substring(0, headEnd) + policy + style + shim + rawHtml.substring(headEnd)
                htmlEnd >= 0 -> rawHtml.substring(0, htmlEnd) + "<head>" + policy + style + shim + "</head>" + rawHtml.substring(htmlEnd)
                else -> policy + style + shim + rawHtml
            }
        } else {
            val ink = if (dark) "#E8E8E8" else "#1B1B1B"
            "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                policy + style +
                "<style>html,body{margin:0;padding:0;background:transparent;color:" + ink +
                ";font-family:sans-serif;}</style>" +
                shim +
                "</head><body>" + rawHtml + "</body></html>"
        }
    }

    /** Index just past the '>' of the first [tag] open tag,
     *  or -1. Pure. */
    private fun findTagEnd(html: String, tag: String): Int {
        val i = html.lowercase().indexOf(tag)
        if (i < 0) return -1
        val gt = html.indexOf('>', i)
        return if (gt < 0) -1 else gt + 1
    }

    /** A state JSON safe to embed in a script element: an
     *  object literal, '<' escaped. Anything unparsable or
     *  non-object seeds an empty state. Pure. */
    private fun sanitizeSeed(stateJson: String): String {
        val t = stateJson.trim()
        if (t.isEmpty() || t.length > MAX_STATE_CHARS) return "{}"
        return try {
            JSONObject(t)
            t.replace("<", "\\u003c")
        } catch (e: Exception) {
            "{}"
        }
    }

    /**
     * Attach the engine's one bridge to [wv]: page state +
     * height, nothing else. [onHeight] receives the page's
     * CSS-pixel height (== dp on her WebView) and runs on
     * the bridge's thread — the caller posts to the UI
     * thread. Device-side only.
     */
    fun attachBridge(wv: WebView, messageId: String, onHeight: (Int) -> Unit) {
        wv.addJavascriptInterface(PageBridge(stateKey(messageId), onHeight), BRIDGE_NAME)
    }

    /**
     * The page's whole reach into Nova: two methods.
     * saveState persists the page's state JSON under its
     * message's key; reportHeight sizes the card window.
     * There is deliberately nothing else here — no file, no
     * system, no tool door.
     */
    class PageBridge(
        private val key: String,
        private val onHeight: (Int) -> Unit
    ) {
        @JavascriptInterface
        fun saveState(json: String) {
            NovaPageState.save(key, json)
        }

        @JavascriptInterface
        fun reportHeight(px: Int) {
            if (px > 0) onHeight(px)
        }
    }
}

/**
 * NovaPageState — per-message page state, persisted in her
 * store (root key "htmlPageStates", with an insertion-order
 * list "htmlPageStateOrder" capped at [MAX_ENTRIES]: the
 * oldest page's state falls off first). A page's taps write
 * here through the bridge; every re-render of the card
 * seeds the saved state back in — the state survives the
 * chat settling, scrolling, and re-binding around it.
 */
object NovaPageState {

    const val MAX_ENTRIES = 60

    private const val STATES_KEY = "htmlPageStates"
    private const val ORDER_KEY = "htmlPageStateOrder"

    /** The saved state JSON for [key], or "" when none. */
    fun load(key: String): String {
        return try {
            if (!NovaStore.isLoaded()) return ""
            val all = NovaStore.root().optJSONObject(STATES_KEY) ?: return ""
            all.optString(key, "")
        } catch (e: Exception) {
            ""
        }
    }

    /** Persist [json] as [key]'s state (object JSON only;
     *  anything else is refused silently — a page's bug
     *  never becomes her store's problem). */
    fun save(key: String, json: String) {
        if (key.isBlank() || key.length > 256 || json.length > NovaHtmlEngine.MAX_STATE_CHARS) return
        try {
            JSONObject(json)
        } catch (e: Exception) {
            return
        }
        try {
            if (!NovaStore.isLoaded()) return
            NovaStore.mutate {
                val root = NovaStore.root()
                val all = root.optJSONObject(STATES_KEY) ?: JSONObject().also { root.put(STATES_KEY, it) }
                val order = root.optJSONArray(ORDER_KEY) ?: JSONArray().also { root.put(ORDER_KEY, it) }
                all.put(key, json)
                // Move the key to the newest end of the order.
                val kept = ArrayList<String>()
                for (i in 0 until order.length()) {
                    val k = order.optString(i)
                    if (k != key && k.isNotEmpty()) kept.add(k)
                }
                kept.add(key)
                while (kept.size > MAX_ENTRIES) {
                    val oldest = kept.removeAt(0)
                    all.remove(oldest)
                }
                val next = JSONArray()
                for (k in kept) next.put(k)
                root.put(ORDER_KEY, next)
            }
            NovaStore.saveNow()
        } catch (e: Exception) { }
    }

    /** How many pages hold saved state (the fixture's cap
     *  leg reads it). */
    fun size(): Int {
        return try {
            if (!NovaStore.isLoaded()) 0
            else NovaStore.root().optJSONObject(STATES_KEY)?.length() ?: 0
        } catch (e: Exception) {
            0
        }
    }
}
