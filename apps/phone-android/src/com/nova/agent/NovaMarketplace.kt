package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NovaMarketplace — SISTER SET Lane B (owner word
 * 2026-11-29): HER MARKETPLACE SEARCH, the [search_marketplace]
 * tool. Sister's side of the family searches a marketplace
 * for new skills and tools; this is Nova's honest form of it.
 *
 * THE SOURCE, named (the lane's standing instruction: no
 * silent invention): **GitHub's repository search** — the
 * public index where MCP servers and agent skills/tools are
 * actually published, and a road Nova already walks (her
 * GitHub connector's transport and, when he has connected
 * it, its token for the higher rate limit). NOT a local
 * registry file — a file she carried would be invented
 * content with nothing behind it. NOT a second new network
 * road — one search home, the one her take-in road already
 * knows.
 *
 * THE POSTURE (his repo law, unchanged): a search is a READ.
 * What it returns is a list to look at — name, stars, what
 * the repo says it is, its address. Taking anything in goes
 * through the repo road he already set: the repo link is
 * cloned read-only, read, and reported with a verdict —
 * USE IT / TAKE THE KNOW / REJECT — and nothing from a clone
 * is ever run without his separate word. This tool cannot
 * install, clone, or run anything; it searches and reports.
 *
 * Failure honesty: GitHub's rate limit is named with its
 * reset when it bites; an HTTP failure is named with its
 * status; an empty result set says so plainly.
 *
 * Pure seams: [buildQuery] (the kind scoping), [parseHits],
 * [resultsText]; the HTTP edge is the injected [httpGet]
 * seam — fixtures stub it, so no fixture touches the live
 * internet.
 */
object NovaMarketplace {

    /** GitHub's repository search endpoint. */
    const val SEARCH_URL: String = "https://api.github.com/search/repositories"

    /** Hits returned per search. */
    const val MAX_RESULTS: Int = 10

    /** The standing tail of every search answer: what a hit
     *  is, and the only road one can travel in by. */
    const val READ_ONLY_TAIL: String =
        "Read-only: these are search results, nothing installed or run. Taking one in goes by the repo road — send me its link and I clone it read-only, read it, and give you a verdict; nothing runs without your word."

    const val SEARCH_DESC =
        "Search the marketplace for new skills and tools I could take in: GitHub's repository index, where MCP servers and agent skills are published. Kind scopes the search — mcp_server, skill, tool, or any. Results come back as a read-only list (name, stars, what it says it is, its address); taking one in goes by the repo road on his word — clone read-only, read, verdict — never installed or run from a search."

    /** One search hit: the repo's full name, its address,
     *  its star count, and what it says it is. */
    data class Hit(val fullName: String, val url: String, val stars: Int, val description: String)

    /** The HTTP seam: (url, bearer) -> (status, body); a
     *  thrown failure reads as null at the runner (no answer
     *  at all). */
    @Volatile
    var httpGetOverride: ((url: String, bearer: String?) -> Pair<Int, String>?)? = null

    private fun httpGet(url: String, bearer: String?): Pair<Int, String>? {
        httpGetOverride?.let { return it(url, bearer) }
        return try {
            ConnectorHttp.get(
                url, bearer,
                mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Her GitHub token when the connector is connected —
     *  the search rides it for the higher rate limit; without
     *  it the search still runs, unauthenticated. */
    private fun githubBearer(): String? = try {
        if (NovaSettingsGithub.doorState() == "CONNECTED") NovaSettingsGithub.liveRecord()?.at else null
    } catch (e: Exception) {
        null
    }

    /** The search query for a kind, pure: the owner's words
     *  plus the kind's scoping words, archived repos out. */
    fun buildQuery(query: String, kind: String): String {
        val base = query.trim()
        val scope = when (kind.trim().lowercase()) {
            "mcp_server", "mcp" -> "mcp server"
            "skill", "skills" -> "agent skill"
            "tool", "tools" -> "tool"
            else -> ""
        }
        val words = listOf(base, scope).filter { it.isNotEmpty() }.joinToString(" ")
        return (if (words.isEmpty()) "mcp server" else words) + " archived:false"
    }

    /** The full search URL for a query + kind. */
    fun searchUrl(query: String, kind: String): String {
        val q = URLEncoder.encode(buildQuery(query, kind), "UTF-8")
        return "$SEARCH_URL?q=$q&sort=stars&order=desc&per_page=$MAX_RESULTS"
    }

    /** The hits out of a search response body. Pure. */
    fun parseHits(body: String): List<Hit> {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val items = root.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<Hit>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val name = o.optString("full_name", "")
            val url = o.optString("html_url", "")
            if (name.isEmpty() || url.isEmpty()) continue
            out.add(
                Hit(
                    name, url,
                    o.optInt("stargazers_count", 0),
                    o.optString("description", "").trim()
                )
            )
        }
        return out
    }

    /** The hits as the answer's body: numbered name, stars,
     *  description, address. Pure. */
    fun resultsText(query: String, kind: String, hits: List<Hit>): String {
        val sb = StringBuilder()
        sb.append("Marketplace search — \"$query\" (${kind.ifEmpty { "any" }}), ${hits.size} found:")
        hits.forEachIndexed { idx, h ->
            sb.append("\n${idx + 1}. ${h.fullName} — ${h.stars} stars")
            if (h.description.isNotEmpty()) sb.append("\n   ${h.description}")
            sb.append("\n   ${h.url}")
        }
        sb.append("\n\n$READ_ONLY_TAIL")
        return sb.toString()
    }

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()

    fun toolOaSearchMarketplace(): JSONObject = NovaToolSchema.oaTool(
        "search_marketplace", SEARCH_DESC,
        JSONObject()
            .put("query", strOa("What to search for — a name, a job, a kind of tool."))
            .put(
                "kind", NovaToolSchema.oaEnum("mcp_server", "skill", "tool", "any")
                    .put("description", "Scope the search: an MCP server, a skill, a tool, or any of them.")
            ),
        listOf("query")
    )

    fun toolGSearchMarketplace(): JSONObject = NovaToolSchema.gTool(
        "search_marketplace", SEARCH_DESC,
        JSONObject()
            .put("query", strG())
            .put("kind", NovaToolSchema.gEnum("mcp_server", "skill", "tool", "any")),
        listOf("query")
    )

    /** search_marketplace: one search, honestly answered. */
    fun runSearchMarketplaceTool(args: JSONObject): String {
        val query = args.optString("query", "").trim()
        if (query.isEmpty()) {
            return "Name what to search the marketplace for — a name, a job, a kind of tool."
        }
        val kind = args.optString("kind", "any").trim().lowercase()
        val resp = httpGet(searchUrl(query, kind), githubBearer())
            ?: return "Marketplace search failed — GitHub gave no answer at all (no network, a refusal, or a timeout). Nothing was taken in."
        val (code, body) = resp
        if (code == 403 || code == 429) {
            val reset = ConnectorHttp.lastHeaders()["x-ratelimit-reset"]?.toLongOrNull()
            val whenText = if (reset != null) {
                val mins = maxOf(1L, (reset - System.currentTimeMillis() / 1000 + 59) / 60)
                " It resets in about $mins minute${if (mins == 1L) "" else "s"}."
            } else ""
            return "Marketplace search stopped — GitHub's rate limit for this road is spent.$whenText Nothing was taken in."
        }
        if (code !in 200..299) {
            val detail = try {
                JSONObject(body).optString("message", "")
            } catch (e: Exception) {
                ""
            }
            return "Marketplace search failed — GitHub answered HTTP $code${if (detail.isNotEmpty()) " — $detail" else ""}. Nothing was taken in."
        }
        val hits = parseHits(body)
        if (hits.isEmpty()) {
            return "Marketplace search found nothing for \"$query\" (${kind.ifEmpty { "any" }}). Nothing was taken in."
        }
        return resultsText(query, kind, hits)
    }
}
