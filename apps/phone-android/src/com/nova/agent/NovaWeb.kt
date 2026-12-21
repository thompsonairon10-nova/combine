package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * NovaWeb — vc92 Lane F (audit P-3 Blocker + the P-2 browser
 * leg): HER WEB TOOLS. Before this build Nova had no web tool
 * at all: the Browser connector doc said she "does not browse
 * or read pages on this phone herself", and the steps layer
 * could label a step "WEB SEARCH" with no tool behind the
 * label. What ships here:
 *
 *  - [web_search]: a keyless search against DuckDuckGo's HTML
 *    endpoint (https://html.duckduckgo.com/html/?q=…), fetched
 *    with HttpURLConnection and a browser user agent, results
 *    returned as numbered title + URL + snippet lines.
 *  - [web_fetch]: a direct HTTP(S) GET of a page from this
 *    phone — redirects followed, the HTML reduced to readable
 *    text by the pure [htmlToText] seam, capped at
 *    [MAX_TEXT_CHARS] with the cap named when it cuts.
 *    text/plain passes through; any other content type is
 *    named and refused in the result.
 *
 * Failure honesty (vc92 fix 10): an HTTP error, an unreachable
 * host and an empty result set are returned as the exact
 * failure — status, host, reason — never a generic line.
 * There is NO JavaScript rendering and NO login-wall bypass:
 * a page that needs JavaScript or a sign-in says so plainly
 * in the result.
 *
 * Both tools are declared in NovaBrains' tool arrays on every
 * provider route and dispatched in NovaChat's tool executor,
 * where each call wears its own step (web_search under the
 * steps layer's standing WEB SEARCH label; web_fetch under
 * the WEB FETCH label added beside it, vc92 Lane F).
 *
 * Pure seams (host-fixtureable, no Android, no network):
 * [parseSearchResults], [htmlToText], [decodeEntities],
 * [titleOf], [searchUrl], [hostOf], and the result composers
 * [searchText] / [fetchText] over an injected [Fetcher].
 * The production fetcher is [httpFetch]; fixtures inject a
 * stub, so no fixture touches the live internet.
 */
object NovaWeb {

    // ---------- bounds ----------

    /** Connect + read timeout for every web call, in ms. */
    const val TIMEOUT_MS: Int = 10_000

    /** Readable text returned to the brain is capped here;
     *  the truncation note names this cap when it cuts. */
    const val MAX_TEXT_CHARS: Int = 12_000

    /** Raw page bodies are read up to this many characters. */
    const val MAX_BODY_CHARS: Int = 1_000_000

    /** Search hits returned per search. */
    const val MAX_RESULTS: Int = 10

    /** The browser user agent every web call carries. */
    const val USER_AGENT: String =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** DuckDuckGo's keyless HTML results endpoint. */
    const val SEARCH_ENDPOINT: String = "https://html.duckduckgo.com/html/?q="

    // ---------- shapes ----------

    /** One fetched response: HTTP status, body (capped), the
     *  content type the server named, and the URL the fetch
     *  actually landed on after redirects. */
    data class Fetched(val code: Int, val body: String, val finalUrl: String, val contentType: String)

    /** One search hit: title, real URL, snippet. */
    data class SearchHit(val title: String, val url: String, val snippet: String)

    /** The fetch seam: a URL in, a [Fetched] out, null when
     *  the connection itself failed (no answer at all). */
    fun interface Fetcher {
        fun fetch(url: String): Fetched?
    }

    /** The production fetcher: her real network stack. */
    val liveFetcher: Fetcher = Fetcher { url -> httpFetch(url) }

    // ---------- the real fetcher ----------

    /**
     * A plain HTTP(S) GET with redirects followed, a browser
     * user agent and 10-second connect/read timeouts. Returns
     * the status, whatever body arrived (empty on a non-2xx),
     * the server's content type and the final URL; null only
     * when no response arrived at all (no network, a refusal,
     * a timeout). Never throws. Blocking — call from a worker
     * thread (the tool executor already runs there).
     */
    fun httpFetch(url: String): Fetched? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "text/html, text/plain, */*")
            val code = conn.responseCode
            val finalUrl = try {
                conn.url?.toString() ?: url
            } catch (e: Exception) {
                url
            }
            val contentType = try {
                conn.contentType ?: ""
            } catch (e: Exception) {
                ""
            }
            if (code !in 200..299) {
                Fetched(code, "", finalUrl, contentType)
            } else {
                val stream = conn.inputStream ?: return Fetched(code, "", finalUrl, contentType)
                val sb = StringBuilder()
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buf = CharArray(8192)
                    while (sb.length <= MAX_BODY_CHARS) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        sb.append(buf, 0, n)
                    }
                }
                Fetched(code, sb.toString(), finalUrl, contentType)
            }
        } catch (e: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (e: Exception) {
                // Disconnect is best-effort; the answer stands.
            }
        }
    }

    // ---------- pure seams: URLs ----------

    /** The search URL for a query (endpoint + encoded query). */
    fun searchUrl(query: String): String =
        SEARCH_ENDPOINT + URLEncoder.encode(query.trim(), "UTF-8")

    /** A URL's host for failure lines, or "" when the URL
     *  carries none. Pure (string surgery, no network). */
    fun hostOf(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isEmpty()) return ""
        return afterScheme.substringBefore('/').substringBefore('?')
            .substringBefore('#').substringAfter('@')
    }

    /** A host-only favicon URL for result cards. The search
     *  query and page path are never sent to the icon service. */
    fun siteIconUrl(url: String): String {
        val raw = hostOf(url).substringBefore(':').lowercase().trim('.')
        if (raw.isEmpty() || raw == "localhost" || !raw.contains('.') ||
            raw.matches(Regex("(?:\\d{1,3}\\.){3}\\d{1,3}"))
        ) return ""
        return "https://www.google.com/s2/favicons?domain=${URLEncoder.encode(raw, "UTF-8")}&sz=96"
    }

    // ---------- pure seams: HTML -> readable text ----------

    private val SCRIPT_STYLE_BLOCK = Regex(
        "<(script|style|noscript|svg)\\b[^>]*>.*?</\\1>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val COMMENT_BLOCK = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val TITLE_RE = Regex(
        "<title\\b[^>]*>(.*?)</title>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val BLOCK_TAG = Regex(
        "</?(p|div|br|li|ul|ol|tr|td|th|h1|h2|h3|h4|h5|h6|section|article|header|footer|table|blockquote|pre)\\b[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val ANY_TAG = Regex("<[^>]+>")

    /** HTML entities a real page actually uses: the named
     *  core plus numeric (decimal / hex) references. */
    fun decodeEntities(s: String): String {
        var out = s
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        out = Regex("&#(\\d+);").replace(out) { m ->
            val n = m.groupValues[1].toIntOrNull()
            if (n != null && n in 1..0x10FFFF) String(Character.toChars(n)) else m.value
        }
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            val n = m.groupValues[1].toIntOrNull(16)
            if (n != null && n in 1..0x10FFFF) String(Character.toChars(n)) else m.value
        }
        // &amp; LAST, so an escaped "&lt;" in the source is
        // decoded exactly once, to the literal text "&lt;".
        return out.replace("&amp;", "&")
    }

    /** A page's <title>, entities decoded, or "" when the
     *  page names none. */
    fun titleOf(html: String): String {
        val m = TITLE_RE.find(html) ?: return ""
        return decodeEntities(m.groupValues[1].replace(ANY_TAG, " "))
            .replace(Regex("\\s+"), " ").trim()
    }

    private val OG_IMAGE_RE = Regex(
        "<meta\\b[^>]*?(?:property|name)\\s*=\\s*\"(og:image|twitter:image)\"[^>]*?content\\s*=\\s*\"([^\"]+)\"[^>]*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val OG_IMAGE_RE_REV = Regex(
        "<meta\\b[^>]*?content\\s*=\\s*\"([^\"]+)\"[^>]*?(?:property|name)\\s*=\\s*\"(og:image|twitter:image)\"[^>]*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /**
     * vc216 §STEPS-INFORMATION: a page's own declared picture —
     * its <meta property="og:image"> (fallback twitter:image)
     * content, entities decoded, resolved against [baseUrl]
     * (the fetch's final URL) to an absolute URL. "" when the
     * page declares none. Pure — beside [titleOf].
     */
    fun ogImageOf(html: String, baseUrl: String = ""): String {
        var raw = ""
        val matches = OG_IMAGE_RE.findAll(html).toList()
        val og = matches.firstOrNull { it.groupValues[1].equals("og:image", ignoreCase = true) }
        val tw = matches.firstOrNull { it.groupValues[1].equals("twitter:image", ignoreCase = true) }
        if (og != null) raw = og.groupValues[2]
        if (raw.isEmpty() && tw != null) raw = tw.groupValues[2]
        if (raw.isEmpty()) {
            val rev = OG_IMAGE_RE_REV.findAll(html).toList()
            val rog = rev.firstOrNull { it.groupValues[2].equals("og:image", ignoreCase = true) }
            val rtw = rev.firstOrNull { it.groupValues[2].equals("twitter:image", ignoreCase = true) }
            if (rog != null) raw = rog.groupValues[1]
            if (raw.isEmpty() && rtw != null) raw = rtw.groupValues[1]
        }
        raw = decodeEntities(raw).trim()
        if (raw.isEmpty()) return ""
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        if (baseUrl.isEmpty()) return raw
        return try {
            java.net.URL(java.net.URL(baseUrl), raw).toString()
        } catch (e: Exception) {
            raw
        }
    }

    /**
     * HTML -> readable text (the web_fetch seam): script,
     * style, noscript and comment blocks removed whole, block
     * structure kept as line breaks, every remaining tag
     * stripped, entities decoded, whitespace collapsed (runs
     * of spaces/tabs to one space, 3+ newlines to a blank
     * line), blank edges trimmed. Pure.
     */
    fun htmlToText(html: String): String {
        var t = html.replace(COMMENT_BLOCK, " ")
        t = t.replace(SCRIPT_STYLE_BLOCK, " ")
        t = t.replace(BLOCK_TAG, "\n")
        t = t.replace(ANY_TAG, " ")
        t = decodeEntities(t)
        t = t.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        t = t.replace(Regex(" *\\n *"), "\n")
        t = t.replace(Regex("\\n{2,}"), "\n")
        return t.trim()
    }

    /** The readable-text cap, applied with its note: when
     *  [text] runs past [MAX_TEXT_CHARS] the result is cut
     *  at the cap and the note names the cap and the full
     *  length. Pure. */
    fun capText(text: String): String =
        if (text.length <= MAX_TEXT_CHARS) {
            text
        } else {
            text.substring(0, MAX_TEXT_CHARS) +
                "\n[Truncated: the readable text was ${text.length} characters; only the first $MAX_TEXT_CHARS are shown.]"
        }

    // ---------- pure seams: search-results parsing ----------

    private val RESULT_LINK = Regex(
        "<a\\b[^>]*?class\\s*=\\s*\"[^\"]*result__a[^\"]*\"[^>]*?href\\s*=\\s*\"([^\"]+)\"[^>]*>(.*?)</a>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val RESULT_SNIPPET = Regex(
        "class\\s*=\\s*\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** A DuckDuckGo result href -> the real URL: the endpoint
     *  wraps targets in a /l/?uddg=… redirect; unwrap and
     *  URL-decode it. A direct href passes through. */
    fun unwrapResultUrl(href: String): String {
        var h = decodeEntities(href.trim())
        if (h.startsWith("//")) h = "https:$h"
        val uddg = Regex("[?&]uddg=([^&]+)").find(h)?.groupValues?.get(1)
        if (uddg != null) {
            return try {
                URLDecoder.decode(uddg, "UTF-8")
            } catch (e: Exception) {
                uddg
            }
        }
        return h
    }

    /** LD-2: one parsed results page — the hits that passed,
     *  plus the raw records that did not (a result link with
     *  no usable URL or no title is a malformed record: it is
     *  quarantined by the seam, never silently dropped). */
    data class SearchParse(val hits: List<SearchHit>, val held: List<String>)

    /**
     * A DuckDuckGo HTML results page -> its hits, in page
     * order, capped at [MAX_RESULTS]: each result link's
     * title (tags stripped, entities decoded), its unwrapped
     * URL, and the snippet that follows it on the page (or ""
     * when the result carries none). Pure.
     */
    fun parseSearchResults(html: String): List<SearchHit> = parseSearchResultsDetailed(html).hits

    /** The detailed form of [parseSearchResults]: malformed
     *  result records are returned in [SearchParse.held] as
     *  raw JSON texts for the quarantine seam. Pure. */
    fun parseSearchResultsDetailed(html: String): SearchParse {
        val hits = mutableListOf<SearchHit>()
        val held = mutableListOf<String>()
        val links = RESULT_LINK.findAll(html).toList()
        for ((idx, m) in links.withIndex()) {
            if (hits.size >= MAX_RESULTS) break
            val url = unwrapResultUrl(m.groupValues[1])
            val title = decodeEntities(m.groupValues[2].replace(ANY_TAG, " "))
                .replace(Regex("\\s+"), " ").trim()
            if (url.isEmpty() || title.isEmpty()) {
                held.add(
                    org.json.JSONObject()
                        .put("title", title)
                        .put("url", url)
                        .put("href", m.groupValues[1])
                        .toString()
                )
                continue
            }
            val regionEnd = links.getOrNull(idx + 1)?.range?.first ?: html.length
            val region = html.substring(m.range.last + 1, minOf(regionEnd, html.length))
            val snip = RESULT_SNIPPET.find(region)?.groupValues?.get(1) ?: ""
            val snippet = decodeEntities(snip.replace(ANY_TAG, " "))
                .replace(Regex("\\s+"), " ").trim()
            hits.add(SearchHit(title, url, snippet))
        }
        return SearchParse(hits, held)
    }

    // ---------- result composers (over an injected fetcher) ----------

    /** web_fetch over an injected fetcher (the fixture seam). */
    fun fetchText(fetcher: Fetcher, url: String): String = fetchTextDetailed(fetcher, url).first

    /** vc216 §STEPS-INFORMATION: the detailed form of
     *  [fetchText] — the same text, plus the step payload
     *  composed from the structures the composer already
     *  holds (final URL, title, readable text, the page's
     *  declared og:image). A failed fetch's payload is empty. */
    fun fetchTextDetailed(fetcher: Fetcher, url: String): Pair<String, NovaStepPayload.Payload> {
        val u = url.trim()
        if (u.isEmpty()) return "web_fetch failed: no URL was given." to NovaStepPayload.Payload()
        val scheme = u.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") {
            return "web_fetch failed for $u: only http and https URLs can be fetched (scheme '${if (scheme.isEmpty()) "(none)" else scheme}' refused)." to NovaStepPayload.Payload()
        }
        val host = hostOf(u).ifEmpty { u }
        val f = fetcher.fetch(u)
            ?: return "web_fetch failed for $u: the host $host could not be reached (connection failed or timed out after ${TIMEOUT_MS / 1000} seconds) — no page was read." to NovaStepPayload.Payload()
        if (f.code !in 200..299) {
            return "web_fetch failed for $u: HTTP ${f.code} from $host — no page was read." to NovaStepPayload.Payload()
        }
        val type = f.contentType.lowercase().substringBefore(';').trim()
        if (type.isNotEmpty() && type != "text/html" && type != "text/plain" &&
            type != "application/xhtml+xml"
        ) {
            return "web_fetch refused $u: the page came back as ${f.contentType}, not readable text — only HTML and plain text are read, so nothing was read from it." to NovaStepPayload.Payload()
        }
        if (type == "text/plain") {
            val body = f.body.trim()
            if (body.isEmpty()) {
                return "web_fetch read ${f.finalUrl} but the plain-text page was empty — nothing was read from it." to NovaStepPayload.Payload()
            }
            val plainPayload = NovaStepPayload.Payload(
                found = NovaStepPayload.clipLine(NovaStepPayload.firstSubstanceLine(body)),
                sites = listOf(f.finalUrl),
                contentLines = NovaStepPayload.excerptLines(body)
            )
            NovaStepPayload.stashResults(listOf(NovaStepPayload.ResultItem(
                NovaStepPayload.firstSubstanceLine(body), f.finalUrl,
                NovaStepPayload.clipLine(NovaStepPayload.firstSubstanceLine(body), 240),
                icon = siteIconUrl(f.finalUrl))))
            return ("Page: ${f.finalUrl}\n\n" + capText(body)) to plainPayload
        }
        val text = htmlToText(f.body)
        if (text.isEmpty() || (text.length < 40 && f.body.contains("<script", ignoreCase = true))) {
            return "web_fetch read ${f.finalUrl} but found no readable text on the page — it may need JavaScript or a sign-in to show its content, and web_fetch does not run JavaScript or sign in. Nothing was read from it." to NovaStepPayload.Payload()
        }
        val title = titleOf(f.body)
        val head = if (title.isNotEmpty()) "Page: ${f.finalUrl}\nTitle: $title\n\n" else "Page: ${f.finalUrl}\n\n"
        val og = ogImageOf(f.body, f.finalUrl)
        val fetchPayload = NovaStepPayload.Payload(
            found = NovaStepPayload.clipLine(if (title.isNotEmpty()) title else NovaStepPayload.firstSubstanceLine(text)),
            sites = listOf(f.finalUrl),
            contentLines = NovaStepPayload.excerptLines(text),
            pics = if (og.isEmpty()) emptyList() else listOf(NovaSteps.Pic(og, f.finalUrl, title))
        )
        NovaStepPayload.stashResults(listOf(NovaStepPayload.ResultItem(
            if (title.isNotEmpty()) title else NovaStepPayload.firstSubstanceLine(text), f.finalUrl,
            NovaStepPayload.clipLine(NovaStepPayload.firstSubstanceLine(text), 240), og,
            siteIconUrl(f.finalUrl))))
        return (head + capText(text)) to fetchPayload
    }

    /** web_search over an injected fetcher (the fixture seam). */
    fun searchText(fetcher: Fetcher, query: String): String = searchTextDetailed(fetcher, query).first

    /** vc216 §STEPS-INFORMATION: the detailed form of
     *  [searchText] — the same text, plus the step payload
     *  composed from the parsed hits (sites/docs in result
     *  order, found = "N results — <first title>", pics EMPTY:
     *  the DuckDuckGo HTML source returns no per-result
     *  picture, DESIGN §2.1) and the turn's results set for
     *  the Found links note. A failed search's payload is empty. */
    fun searchTextDetailed(fetcher: Fetcher, query: String): Pair<String, NovaStepPayload.Payload> {
        val q = query.trim()
        if (q.isEmpty()) return "web_search failed: no query was given." to NovaStepPayload.Payload()
        val url = searchUrl(q)
        val host = hostOf(url)
        val f = fetcher.fetch(url)
            ?: return "web_search failed for \"$q\": the host $host could not be reached (connection failed or timed out after ${TIMEOUT_MS / 1000} seconds) — no results." to NovaStepPayload.Payload()
        if (f.code !in 200..299) {
            return "web_search failed for \"$q\": HTTP ${f.code} from $host — no results." to NovaStepPayload.Payload()
        }
        val parsed = parseSearchResultsDetailed(f.body)
        val hits = parsed.hits
        // LD-2: malformed result records are held at the
        // quarantine seam and the count is named in the
        // result — never silently dropped. (When no store is
        // loaded there is nowhere to hold them; the records
        // are still not used, and the note says only that.)
        var heldNote = ""
        if (parsed.held.isNotEmpty()) {
            val dir = NovaQuarantine.liveStoreDir()
            if (dir != null) {
                val now = System.currentTimeMillis()
                for ((n, raw) in parsed.held.withIndex()) {
                    NovaQuarantine.hold(
                        dir, "web", "web/search", NovaQuarantine.REASON_RECORD_MISSING_SUBJECT,
                        raw, now + n, "RECORDS", journalIt = false
                    )
                }
                try {
                    NovaJournal.write(
                        "quarantine", "input",
                        "Held ${parsed.held.size} malformed web-search record(s): ${NovaQuarantine.REASON_RECORD_MISSING_SUBJECT}. They are set aside in quarantine and have not been used."
                    )
                } catch (e: Exception) {
                }
                heldNote = "\nQuarantine: ${parsed.held.size} search result(s) didn't pass inspection and were set aside — not used."
            } else {
                heldNote = "\n${parsed.held.size} search result(s) were unreadable as records and were not used."
            }
        }
        if (hits.isEmpty()) {
            return ("web_search found no results for \"$q\": the DuckDuckGo results page carried no results (it may have rate-limited or blocked the request) — try different words." + heldNote) to NovaStepPayload.Payload()
        }
        val sb = StringBuilder("Search results for \"$q\" (via DuckDuckGo):")
        hits.forEachIndexed { i, h ->
            sb.append("\n").append(i + 1).append(". ").append(h.title)
            sb.append("\n   ").append(h.url)
            if (h.snippet.isNotEmpty()) sb.append("\n   ").append(h.snippet)
        }
        sb.append("\nThese are leads — read a page with web_fetch before relying on it.")
        sb.append(heldNote)
        val searchPayload = NovaStepPayload.Payload(
            found = NovaStepPayload.clipLine("${hits.size} results — ${hits.first().title}"),
            sites = hits.map { it.url },
            docs = hits.map { it.title }
        )
        NovaStepPayload.stashResults(hits.map { h ->
            NovaStepPayload.ResultItem(h.title, h.url, h.snippet, icon = siteIconUrl(h.url))
        })
        return sb.toString() to searchPayload
    }

    // ---------- tool executors (NovaChat dispatch) ----------

    /** The web_fetch tool's executor (NovaChat dispatch). */
    fun runFetchTool(args: JSONObject): String = fetchText(liveFetcher, args.optString("url", ""))

    /** The web_search tool's executor (NovaChat dispatch). */
    fun runSearchTool(args: JSONObject): String = searchText(liveFetcher, args.optString("query", ""))

    /** vc216 §STEPS-INFORMATION: the detailed executors the
     *  NovaChat branches consume (text + step payload). */
    fun runFetchToolDetailed(args: JSONObject): Pair<String, NovaStepPayload.Payload> =
        fetchTextDetailed(liveFetcher, args.optString("url", ""))

    fun runSearchToolDetailed(args: JSONObject): Pair<String, NovaStepPayload.Payload> =
        searchTextDetailed(liveFetcher, args.optString("query", ""))

    // ---------- tool declarations (NovaBrains arrays) ----------

    const val WEB_FETCH_DESC =
        "Fetch a web page from a URL and read it as text. Use web_search first to find pages, then web_fetch to read one — never present a search snippet as a read page. A direct HTTP(S) GET from this phone, redirects followed; HTML returns as readable text (capped at 12,000 characters, the cut named), plain text passes through, any other content type is named and refused. No JavaScript rendering, no sign-in: a page needing either says so in the result, as does one that cannot be fetched (its HTTP status or the connection failure) — never invent a page's contents."

    const val WEB_SEARCH_DESC =
        "Search the web and get back numbered results — title, URL and snippet — from keyless DuckDuckGo search fetched directly from this phone. Results are leads, not answers: read the promising page with web_fetch before relying on it. Check earlier results before searching again; do not repeat a query with only minor wording changes or keep searching when the same source is already in hand. If a page needs JavaScript, fetch it once and report that limit instead of searching that source repeatedly. An empty result set or a failed search says so exactly in the result."

    fun toolOaWebFetch(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "web_fetch")
                .put("description", WEB_FETCH_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("url", JSONObject().put("type", "string").put("description", "The page's URL (http or https)."))
                        )
                        .put("required", JSONArray().put("url"))
                )
        )

    fun toolGWebFetch(): JSONObject = JSONObject()
        .put("name", "web_fetch")
        .put("description", WEB_FETCH_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("url", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("url"))
        )

    fun toolOaWebSearch(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "web_search")
                .put("description", WEB_SEARCH_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("query", JSONObject().put("type", "string").put("description", "The search words."))
                        )
                        .put("required", JSONArray().put("query"))
                )
        )

    fun toolGWebSearch(): JSONObject = JSONObject()
        .put("name", "web_search")
        .put("description", WEB_SEARCH_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("query", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("query"))
        )
}
