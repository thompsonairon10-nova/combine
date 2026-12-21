package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * NovaToolGithub — vc118-B Track C1: the github tool over
 * the GitHub door (NovaSettingsGithub). ONE tool, an
 * operation enum — the messenger mould, and
 * Track D §2.3's ruled shape (per-operation tools are
 * arithmetically impossible against the seat budget).
 *
 * The surface began as Track E §1.4's 32 operations and is
 * widened by the GitHub full-power build to the full reach
 * of the owner's account: 40 operations, 19 read / 21 write
 * (the census is pinned by Vc118BGithubFixture over
 * [READ_OPS] / [WRITE_OPS]). The widening adds pull-request
 * merge, repository create / settings / delete, and
 * releases (list + get, create, update, delete).
 * Track E's R15 (list my gists / get a gist) is ONE op here
 * — `gists`, which gets a single gist when gist_id is
 * given — and R17 (gist comments / commits / forks) is
 * `gist_related`, kind-selected; `releases` follows the
 * same shape (list, or one release when release_id is
 * given). Every write op maps to the "github" capability —
 * GitHub's OWN switch in Settings › Permissions — in the
 * pure cap table ([capFor]).
 *
 * RUN DISCIPLINE (platform §2.4 + Track D §2.3):
 *  1. FIRST the door: not CONNECTED →
 *     NovaConnectorTools.notConnectedRefusal("github"),
 *     with ZERO network calls — before the gate, before
 *     anything.
 *  2. Every write gates NovaGate.awaitApproval("github",
 *     plain label) BEFORE any HTTP: Free proceeds, Never
 *     refuses plainly, Ask parks on the approval card.
 *  3. Calls ride ConnectorHttp with
 *     Authorization: Bearer + Accept:
 *     application/vnd.github+json + X-GitHub-Api-Version:
 *     2022-11-28, against the door's live record (the
 *     platform refreshes it first when it is expiring).
 *  4. X-RateLimit-Remaining: 0 → the plain wall naming the
 *     reset time from X-RateLimit-Reset; the call's result
 *     is not dressed as success.
 *  5. A 401 → the door re-verifies ONCE and the result
 *     reports that outcome; the failed call is never
 *     retried blind.
 *
 * Results are compact plain text/JSON summaries in the mail
 * tools' idiom: bodies capped at [BODY_CAP] with the cut
 * named; `contents` returns base64-decoded text for a file
 * (capped, cut named) and a listing for a directory.
 *
 * STEPPING: this executor emits NO NovaSteps step itself —
 * stepping belongs to the dispatch branch in
 * NovaChat.executeTool, which emits the step BEFORE calling
 * [runGithubTool] (the the former mail convention).
 *
 * Test seam (null in production): [transportOverride]
 * replaces the HTTP call, in the the former mail idiom.
 */
object NovaToolGithub {

    const val API_BASE = "https://api.github.com"
    const val BODY_CAP = 8_000
    const val LIST_CAP = 30

    /** The read census — Track E §1.4 R1–R18, plus the
     *  full-power build's `releases`. */
    val READ_OPS: List<String> = listOf(
        "user", "user_by_name", "my_repos", "user_repos", "repo", "contents",
        "my_issues", "repo_issues", "issue", "issue_comments",
        "pull_requests", "pull_request", "pull_files", "notifications",
        "gists", "search", "rate_limit", "gist_related", "releases"
    )

    /** The write census — Track E §1.4 W1–W14, plus the
     *  full-power build's merge / repository / release
     *  writes. */
    val WRITE_OPS: List<String> = listOf(
        "create_issue", "update_issue", "comment_issue",
        "create_pull", "update_pull", "comment_pull_review", "merge_pull",
        "write_file", "delete_file",
        "create_repo", "update_repo", "delete_repo",
        "create_release", "update_release", "delete_release",
        "create_gist", "edit_gist", "delete_gist", "comment_gist",
        "mark_notifications_read", "star_or_fork"
    )

    val ALL_OPS: List<String> = READ_OPS + WRITE_OPS

    /** The pure cap table: every write op gates under
     *  "github" — GitHub's own Permissions switch; reads
     *  gate under nothing (null). The fixture pins this
     *  table whole. */
    fun capFor(op: String): String? = if (op in WRITE_OPS) "github" else null

    fun isWrite(op: String): Boolean = op in WRITE_OPS

    const val GITHUB_DESC =
        "Work the user's connected GitHub account at its full reach. operation is one of the 40 in the enum. Reads: user, user_by_name (username), my_repos, user_repos (username), repo (owner+repo), contents (owner+repo+path; a file comes back as decoded text, a directory as a listing), my_issues, repo_issues, issue (number), issue_comments (number), pull_requests, pull_request (number), pull_files (number), notifications, gists (list; gist_id gets one gist), search (query + kind: repositories, issues, code, users or commits), rate_limit, gist_related (gist_id + kind: comments, commits or forks), releases (owner+repo; release_id gets one release). Writes (each governed by the GitHub switch in Settings > Permissions — Free acts, Ask first asks, Never refuses): create_issue, update_issue, comment_issue, create_pull, update_pull, comment_pull_review, merge_pull (number; kind: merge, squash or rebase — default merge; title/body are the merge commit's title and message), write_file (path + content + message; a commit), delete_file (path + message; a commit), create_repo (repo is the new repository's name; body is its description; kind: private makes it private, otherwise public), update_repo (owner+repo — the repository's settings: title renames it, body is the description, ref is the default branch, kind: private or public sets visibility; only the fields given change), delete_repo (owner+repo; permanent at GitHub except GitHub's own restore window), create_release (owner+repo; tag required; title is the release name, body the notes; kind: draft or prerelease), update_release (release_id; tag, title, body and kind as given), delete_release (release_id), create_gist, edit_gist, delete_gist, comment_gist, mark_notifications_read, star_or_fork (kind: star, fork or fork_gist). Refused plainly when GitHub is not connected."

    // ================= schema builders =================

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    private fun opPropOa(): JSONObject {
        val e = JSONArray()
        for (op in ALL_OPS) e.put(op)
        return JSONObject().put("type", "string")
            .put("description", "The GitHub operation to run.")
            .put("enum", e)
    }

    private fun opPropG(): JSONObject {
        val e = JSONArray()
        for (op in ALL_OPS) e.put(op)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    fun toolOaGithub(): JSONObject = oaTool(
        "github", GITHUB_DESC,
        JSONObject()
            .put("operation", opPropOa())
            .put("owner", strOa("Repository owner (a user or org login)."))
            .put("repo", strOa("Repository name."))
            .put("username", strOa("A GitHub login, for user_by_name and user_repos."))
            .put("number", intOa("Issue or pull-request number."))
            .put("path", strOa("File path in the repo (contents, write_file, delete_file); a gist's file name (create_gist, edit_gist)."))
            .put("title", strOa("Issue / pull-request title; a gist's description."))
            .put("body", strOa("Issue / PR / comment text."))
            .put("query", strOa("The search words (search)."))
            .put("kind", strOa("search: repositories, issues, code, users or commits. gist_related: comments, commits or forks. star_or_fork: star, fork or fork_gist. merge_pull: merge, squash or rebase. create_repo / update_repo: private or public. create_release / update_release: draft or prerelease."))
            .put("state", strOa("open, closed or all — issue / pull-request listing and update state."))
            .put("labels", strOa("Comma-separated label names (create_issue, update_issue)."))
            .put("gist_id", strOa("A gist id (gists get-one, gist_related, edit_gist, delete_gist, comment_gist, fork_gist)."))
            .put("content", strOa("File text (write_file) or gist file text (create_gist, edit_gist)."))
            .put("message", strOa("The commit message (write_file, delete_file)."))
            .put("sha", strOa("The file's current sha (write_file update, delete_file; delete_file fetches it when absent)."))
            .put("ref", strOa("Branch or ref (contents)."))
            .put("head", strOa("The head branch (create_pull)."))
            .put("base", strOa("The base branch (create_pull, update_pull)."))
            .put("commit_id", strOa("The commit a PR review comment anchors to (comment_pull_review, with path and position)."))
            .put("position", intOa("The diff position a PR review comment anchors to (comment_pull_review)."))
            .put("release_id", intOa("A release id (releases get-one, update_release, delete_release)."))
            .put("tag", strOa("A release's tag (create_release, update_release).")),
        listOf("operation")
    )

    fun toolGGithub(): JSONObject = gTool(
        "github", GITHUB_DESC,
        JSONObject()
            .put("operation", opPropG())
            .put("owner", strG())
            .put("repo", strG())
            .put("username", strG())
            .put("number", intG())
            .put("path", strG())
            .put("title", strG())
            .put("body", strG())
            .put("query", strG())
            .put("kind", strG())
            .put("state", strG())
            .put("labels", strG())
            .put("gist_id", strG())
            .put("content", strG())
            .put("message", strG())
            .put("sha", strG())
            .put("ref", strG())
            .put("head", strG())
            .put("base", strG())
            .put("commit_id", strG())
            .put("position", intG())
            .put("release_id", intG())
            .put("tag", strG()),
        listOf("operation")
    )

    // ================= transport =================

    /** One GitHub call's full answer: status, body, and the
     *  response headers (lower-cased names) the rate-limit
     *  rule reads. */
    data class GhResponse(val code: Int, val body: String, val headers: Map<String, String>)

    /** Replaces the HTTP call in host fixtures: (method, url, jsonBody) -> response. */
    @Volatile
    var transportOverride: ((method: String, url: String, jsonBody: String?) -> GhResponse)? = null

    private fun apiHeaders(): Map<String, String> = mapOf(
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28"
    )

    /** One call against the GitHub API through the platform
     *  transport (or the fixture seam). [path] starts at the
     *  API base. */
    private fun callApi(
        method: String, path: String, jsonBody: String?,
        record: TokenRecord
    ): GhResponse {
        val url = API_BASE + path
        transportOverride?.let { return it(method, url, jsonBody) }
        val headers = apiHeaders()
        val (code, body) = when (method) {
            "GET" -> ConnectorHttp.get(url, record.at, headers)
            "POST" -> ConnectorHttp.postJson(url, jsonBody ?: "{}", record.at, headers)
            else -> ConnectorHttp.request(method, url, jsonBody, record.at, headers)
        }
        return GhResponse(code, body, ConnectorHttp.lastHeaders())
    }

    // ================= pure helpers =================

    /** One URL path segment, percent-encoded. Pure. */
    fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** A query-string value (form encoding). Pure. */
    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** A body at the cap, or cut at the cap with the marker
     *  naming the full length (the the former mail shape). Pure. */
    fun capBody(body: String): String =
        if (body.length > BODY_CAP)
            body.substring(0, BODY_CAP) + "\n[… truncated at 8,000 of ${body.length} chars — the rest is not in this result]"
        else body

    /** The rate-limit wall, or null when the account still
     *  has room. Pure: [remaining] / [resetEpochSec] are the
     *  X-RateLimit-Remaining / X-RateLimit-Reset values. */
    fun rateLimitWall(remaining: String?, resetEpochSec: String?): String? {
        if (remaining != "0") return null
        val reset = resetEpochSec?.toLongOrNull()
        val whenText = if (reset != null && reset > 0) {
            SimpleDateFormat("yyyy-MM-dd HH:mm z", Locale.US).format(Date(reset * 1000L))
        } else {
            "the top of the hour"
        }
        return "GitHub's rate limit for your account is used up — it resets at $whenText."
    }

    private fun rateWallFrom(resp: GhResponse): String? =
        rateLimitWall(resp.headers["x-ratelimit-remaining"], resp.headers["x-ratelimit-reset"])

    /** GitHub's own plain failure message from a body, or "". */
    fun providerMessage(body: String): String = try {
        val root = JSONObject(body)
        val m = root.optString("message", "")
        if (m.isNotEmpty()) {
            m
        } else {
            val e = root.opt("error")
            if (e is String) e else ""
        }
    } catch (e: Exception) {
        ""
    }

    /** The shared failure reason for a non-2xx GitHub answer. Pure. */
    fun parseGithubError(code: Int, body: String): String {
        val base = when (code) {
            401 -> "GitHub refused the saved credential (HTTP 401)"
            403 -> "GitHub refused that call (HTTP 403) — the credential may lack permission for it, or a limit applies"
            404 -> "GitHub found nothing at that address (HTTP 404)"
            422 -> "GitHub refused the change as invalid (HTTP 422)"
            429 -> "GitHub rate limit (HTTP 429) — try again later"
            else -> "GitHub answered HTTP $code"
        }
        val msg = providerMessage(body)
        return if (msg.isNotEmpty()) "$base — $msg" else base
    }

    private fun labelsFrom(args: JSONObject): JSONArray? {
        val raw = args.optString("labels", "")
        if (raw.isEmpty()) return null
        val out = JSONArray()
        for (p in raw.split(',')) {
            val v = p.trim()
            if (v.isNotEmpty()) out.put(v)
        }
        return if (out.length() > 0) out else null
    }

    // ================= formatters (pure) =================

    private fun clipLine(s: String, n: Int = 200): String = if (s.length > n) s.substring(0, n) else s

    fun formatUser(o: JSONObject): String {
        val sb = StringBuilder("GitHub user ").append(o.optString("login", "(unknown)"))
        val name = o.optString("name", "")
        if (name.isNotEmpty()) sb.append(" — ").append(name)
        sb.append("\nType: ").append(o.optString("type", "User"))
        if (o.has("public_repos")) sb.append(" · public repos: ").append(o.optInt("public_repos", 0))
        if (o.has("followers")) sb.append(" · followers: ").append(o.optInt("followers", 0))
        val bio = o.optString("bio", "")
        if (bio.isNotEmpty()) sb.append("\n").append(clipLine(bio))
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    fun formatRepo(o: JSONObject): String {
        val sb = StringBuilder("Repository ").append(o.optString("full_name", "(unknown)"))
        val desc = o.optString("description", "")
        if (desc.isNotEmpty()) sb.append(" — ").append(clipLine(desc))
        sb.append("\nVisibility: ").append(if (o.optBoolean("private", false)) "private" else "public")
        val lang = o.optString("language", "")
        if (lang.isNotEmpty()) sb.append(" · language: ").append(lang)
        sb.append(" · stars: ").append(o.optInt("stargazers_count", 0))
        sb.append(" · forks: ").append(o.optInt("forks_count", 0))
        sb.append(" · open issues: ").append(o.optInt("open_issues_count", 0))
        val branch = o.optString("default_branch", "")
        if (branch.isNotEmpty()) sb.append("\nDefault branch: ").append(branch)
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    private fun issueLine(o: JSONObject): String {
        val sb = StringBuilder("#").append(o.optInt("number", 0)).append(" ").append(o.optString("title", "(no title)"))
        sb.append(" [").append(o.optString("state", "")).append("]")
        val user = o.optJSONObject("user")?.optString("login", "") ?: ""
        if (user.isNotEmpty()) sb.append(" by ").append(user)
        return sb.toString()
    }

    fun formatIssue(o: JSONObject): String {
        val sb = StringBuilder("Issue ").append(issueLine(o))
        val labels = o.optJSONArray("labels")
        if (labels != null && labels.length() > 0) {
            val names = mutableListOf<String>()
            for (i in 0 until labels.length()) {
                val l = labels.optJSONObject(i)
                val n = l?.optString("name", "") ?: labels.optString(i, "")
                if (n.isNotEmpty()) names.add(n)
            }
            if (names.isNotEmpty()) sb.append("\nlabels: ").append(names.joinToString(", "))
        }
        val body = o.optString("body", "")
        if (body.isNotEmpty()) sb.append("\n\n").append(capBody(body))
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    fun formatPull(o: JSONObject): String {
        val sb = StringBuilder("Pull request ").append(issueLine(o))
        val head = o.optJSONObject("head")?.optString("ref", "") ?: ""
        val base = o.optJSONObject("base")?.optString("ref", "") ?: ""
        if (head.isNotEmpty() || base.isNotEmpty()) sb.append("\n").append(head).append(" → ").append(base)
        if (o.optBoolean("merged", false)) sb.append("\nMerged.")
        val body = o.optString("body", "")
        if (body.isNotEmpty()) sb.append("\n\n").append(capBody(body))
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    fun formatGist(o: JSONObject): String {
        val sb = StringBuilder("Gist ").append(o.optString("id", "(unknown)"))
        val desc = o.optString("description", "")
        if (desc.isNotEmpty()) sb.append(" — ").append(clipLine(desc))
        sb.append("\nVisibility: ").append(if (o.optBoolean("public", false)) "public" else "secret")
        val files = o.optJSONObject("files")
        if (files != null && files.length() > 0) {
            val names = mutableListOf<String>()
            val it = files.keys()
            while (it.hasNext()) names.add(it.next())
            sb.append("\nFiles: ").append(names.joinToString(", "))
        }
        sb.append("\nComments: ").append(o.optInt("comments", 0))
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    fun formatRelease(o: JSONObject): String {
        val sb = StringBuilder("Release ").append(o.optString("tag_name", "(no tag)"))
        val name = o.optString("name", "")
        if (name.isNotEmpty()) sb.append(" — ").append(clipLine(name))
        sb.append(" (id ").append(o.optLong("id", 0)).append(")")
        if (o.optBoolean("draft", false)) sb.append(" [draft]")
        if (o.optBoolean("prerelease", false)) sb.append(" [prerelease]")
        val published = o.optString("published_at", "")
        if (published.isNotEmpty()) sb.append("\nPublished: ").append(published)
        val body = o.optString("body", "")
        if (body.isNotEmpty()) sb.append("\n\n").append(capBody(body))
        val url = o.optString("html_url", "")
        if (url.isNotEmpty()) sb.append("\n").append(url)
        return sb.toString()
    }

    /** A list answer as compact numbered lines, capped at
     *  [LIST_CAP] with the cut named. [line] renders one item. */
    fun formatList(header: String, arr: JSONArray, line: (JSONObject) -> String): String {
        if (arr.length() == 0) return "$header: none."
        val sb = StringBuilder("$header — ${arr.length()} shown:")
        val n = minOf(arr.length(), LIST_CAP)
        for (i in 0 until n) {
            val o = arr.optJSONObject(i) ?: continue
            sb.append("\n").append(i + 1).append(". ").append(line(o))
        }
        if (arr.length() > n) sb.append("\n[… and ${arr.length() - n} more — the rest is not in this result]")
        return sb.toString()
    }

    private fun parseArray(body: String): JSONArray? = try {
        if (body.trimStart().startsWith("[")) JSONArray(body)
        else JSONObject(body).let { it.optJSONArray("items") ?: it.optJSONArray("notifications") }
    } catch (e: Exception) {
        null
    }

    private fun parseObject(body: String): JSONObject? = try {
        JSONObject(body)
    } catch (e: Exception) {
        null
    }

    /** A `contents` answer: a file (type "file", base64
     *  content) decoded to text and capped; a directory (a
     *  JSON array) as a listing; anything else named. Pure. */
    fun formatContents(body: String): String {
        val trimmed = body.trimStart()
        if (trimmed.startsWith("[")) {
            val arr = try { JSONArray(body) } catch (e: Exception) { null }
                ?: return "GitHub contents could not be read."
            return formatList("Contents", arr) { o ->
                val type = o.optString("type", "")
                val size = if (o.has("size")) " (${o.optInt("size", 0)} bytes)" else ""
                "${o.optString("path", o.optString("name", ""))} [$type]$size"
            }
        }
        val o = parseObject(body) ?: return "GitHub contents could not be read."
        if (o.optString("type", "") == "file") {
            val encoded = o.optString("content", "").replace("\n", "").replace("\r", "")
            val text = try {
                String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8)
            } catch (e: Exception) {
                return "File ${o.optString("path", "")} is not readable text in this result (its content did not decode as text)."
            }
            val head = "File ${o.optString("path", "")} (${o.optInt("size", 0)} bytes):\n"
            return head + capBody(text)
        }
        return "Contents at ${o.optString("path", o.optString("name", ""))} [${o.optString("type", "")}] — not a file or directory listing."
    }

    fun formatRateLimit(body: String): String {
        val root = parseObject(body) ?: return "GitHub rate limit could not be read."
        val rate = root.optJSONObject("rate") ?: root.optJSONObject("resources")?.optJSONObject("core")
        if (rate == null) return capBody(body)
        val reset = rate.optLong("reset", 0)
        val resetText = if (reset > 0) {
            SimpleDateFormat("yyyy-MM-dd HH:mm z", Locale.US).format(Date(reset * 1000L))
        } else {
            ""
        }
        return "GitHub rate limit (core): ${rate.optInt("remaining", 0)} of ${rate.optInt("limit", 0)} requests remaining" +
            if (resetText.isNotEmpty()) "; resets at $resetText." else "."
    }

    // ================= the executor =================

    /** The plain gate label for a write op — what the
     *  approval card names. Pure. */
    fun gateLabel(op: String, args: JSONObject): String {
        val owner = args.optString("owner", "")
        val repo = args.optString("repo", "")
        val repoRef = if (owner.isNotEmpty() && repo.isNotEmpty()) "$owner/$repo" else repo
        val number = args.optInt("number", 0)
        return when (op) {
            "create_issue" -> "Create a GitHub issue in $repoRef: \"${args.optString("title", "")}\""
            "update_issue" -> "Update GitHub issue #$number in $repoRef"
            "comment_issue" -> "Comment on GitHub issue #$number in $repoRef: \"${args.optString("body", "").take(200)}\""
            "create_pull" -> "Create a GitHub pull request in $repoRef: \"${args.optString("title", "")}\""
            "update_pull" -> "Update GitHub pull request #$number in $repoRef"
            "comment_pull_review" -> "Comment in the GitHub pull-request review #$number in $repoRef: \"${args.optString("body", "").take(200)}\""
            "merge_pull" -> "Merge GitHub pull request #$number in $repoRef (${args.optString("kind", "merge").ifEmpty { "merge" }})"
            "write_file" -> "Write the file ${args.optString("path", "")} in $repoRef (a commit): \"${args.optString("message", "")}\""
            "delete_file" -> "Delete the file ${args.optString("path", "")} in $repoRef (a commit): \"${args.optString("message", "")}\""
            "create_repo" -> "Create a new GitHub repository named ${args.optString("repo", "")}"
            "update_repo" -> "Change the settings of the GitHub repository $repoRef"
            "delete_repo" -> "DELETE the GitHub repository $repoRef — this removes it at GitHub"
            "create_release" -> "Create a GitHub release in $repoRef (tag ${args.optString("tag", "")})"
            "update_release" -> "Update GitHub release ${args.optInt("release_id", 0)} in $repoRef"
            "delete_release" -> "Delete GitHub release ${args.optInt("release_id", 0)} in $repoRef"
            "create_gist" -> "Create a GitHub gist: \"${args.optString("title", "")}\""
            "edit_gist" -> "Edit GitHub gist ${args.optString("gist_id", "")}"
            "delete_gist" -> "Delete GitHub gist ${args.optString("gist_id", "")}"
            "comment_gist" -> "Comment on GitHub gist ${args.optString("gist_id", "")}: \"${args.optString("body", "").take(200)}\""
            "mark_notifications_read" -> "Mark all GitHub notifications as read"
            "star_or_fork" -> when (args.optString("kind", "star")) {
                "fork" -> "Fork the GitHub repository $repoRef"
                "fork_gist" -> "Fork GitHub gist ${args.optString("gist_id", "")}"
                else -> "Star the GitHub repository $repoRef"
            }
            else -> "Run the GitHub operation $op"
        }
    }

    private fun gateOrRefusal(label: String): String? {
        val verdict = try {
            NovaGate.awaitApproval("github", label)
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "GitHub change not made — ${NovaGate.refusalText(verdict, "GitHub")}."
    }

    /** LD-4: the prior-state read path for a write op, over
     *  this tool's own read paths — or null when the call is
     *  too malformed to name its target (execute() then
     *  refuses it with its shipped text before any write
     *  fires, so no write lands unrecorded). */
    fun priorPathFor(op: String, args: JSONObject): String? {
        val rp = repoPath(args)
        val number = args.optInt("number", 0)
        val gistId = args.optString("gist_id", "").trim()
        return when (op) {
            "create_issue", "create_pull", "create_repo", "update_repo", "delete_repo", "create_release" -> rp
            "update_issue", "comment_issue" -> rp?.let { "$it/issues/$number" }
            "update_pull", "comment_pull_review", "merge_pull" -> rp?.let { "$it/pulls/$number" }
            "update_release", "delete_release" -> rp?.let { "$it/releases/${args.optInt("release_id", 0)}" }
            "write_file", "delete_file" -> rp?.let {
                val p = args.optString("path", "").trim().trim('/')
                it + "/contents" + (if (p.isNotEmpty()) "/" + p.split('/').joinToString("/") { seg -> encodeSegment(seg) } else "")
            }
            "create_gist" -> "/user"
            "edit_gist", "delete_gist", "comment_gist" ->
                if (gistId.isEmpty()) null else "/gists/${encodeSegment(gistId)}"
            "mark_notifications_read" -> "/notifications"
            "star_or_fork" -> when (args.optString("kind", "star")) {
                "fork_gist" -> if (gistId.isEmpty()) null else "/gists/${encodeSegment(gistId)}"
                else -> rp
            }
            else -> null
        }
    }

    /** LD-4: perform the prior-state read over callApi. Null
     *  when the read could not be performed at all (transport
     *  failure) — the write then cannot land. Any returned
     *  body, including a 404 absence body, is a prior state. */
    private fun priorReadFor(op: String, args: JSONObject, record: TokenRecord): NovaPackets.PriorRead? {
        val path = priorPathFor(op, args) ?: return null
        return try {
            val resp = callApi("GET", path, null, record)
            NovaPackets.PriorRead(resp.body, resp.code)
        } catch (e: Exception) {
            null
        }
    }

    /** LD-4: the road back for a write op where the contract's
     *  own ops hold a true inverse (the prior state restored). */
    fun inverseFor(op: String): String? = when (op) {
        "update_issue" -> "re-apply the prior issue fields from the packet's prior state (update_issue)"
        "update_pull" -> "re-apply the prior pull fields from the packet's prior state (update_pull)"
        "create_repo" -> "delete the created repository (delete_repo)"
        "update_repo" -> "re-apply the prior repository settings from the packet's prior state (update_repo)"
        "create_release" -> "delete the created release (delete_release)"
        "update_release" -> "re-apply the prior release fields from the packet's prior state (update_release)"
        "delete_release" -> "re-create the release from the packet's prior state (create_release) — under a new id"
        "write_file" -> "restore the prior content from the packet's prior state (write_file); for a file the write created, delete_file"
        "delete_file" -> "re-create the file with the packet's prior content (write_file)"
        "create_gist" -> "delete the created gist (delete_gist)"
        "edit_gist" -> "re-apply the prior gist content from the packet's prior state (edit_gist)"
        "delete_gist" -> "re-create the gist from the packet's prior state (create_gist) — under a new id"
        else -> null
    }

    /** LD-4: the road back where no true inverse exists — a
     *  named compensating action, or the plain statement that
     *  none exists in her ops. */
    fun compensatingFor(op: String): String? = when (op) {
        "create_issue" -> "close the created issue (update_issue with state closed) — GitHub offers no issue delete"
        "create_pull" -> "close the created pull (update_pull with state closed)"
        "merge_pull" -> "revert the merge with a new pull request (create_pull from the merge's parent) — a merge cannot be unmerged through her ops"
        "delete_repo" -> "no inverse exists in her ops — the owner can restore a deleted repository only in GitHub's own settings, inside GitHub's restore window; the packet is the record"
        "comment_issue", "comment_pull_review", "comment_gist" ->
            "post a correction comment — no delete-comment operation exists in her GitHub ops"
        "mark_notifications_read" ->
            "no inverse and no compensating action exists — notifications cannot be marked unread through her ops; the packet is the record"
        "star_or_fork" ->
            "no unstar or delete-repository operation exists in her GitHub ops — the owner can unstar or delete the fork in GitHub itself"
        else -> null
    }

    private fun reached(e: Exception): String =
        "GitHub could not be reached: ${e.message ?: e.javaClass.simpleName}"

    private fun repoPath(args: JSONObject): String? {
        val owner = args.optString("owner", "").trim()
        val repo = args.optString("repo", "").trim()
        if (owner.isEmpty() || repo.isEmpty()) return null
        return "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}"
    }

    private fun needRepo(args: JSONObject): String =
        "GitHub operation failed: owner and repo are both required for this operation."

    // ---------- vc216 §STEPS-INFORMATION: the step-payload stash ----------
    //
    // The op handlers set the step payload at their format
    // seams (the structures are in hand there, before the
    // text flattens); the NovaChat github branch consumes it
    // in the same breath (the consumePublishedRecord idiom).

    private val stepPayloadStash = ThreadLocal<NovaStepPayload.Payload?>()

    /** Consume the step payload the last op composed (null
     *  when it composed none). Called by the NovaChat branch. */
    fun consumeStepPayload(): NovaStepPayload.Payload? {
        val v = stepPayloadStash.get()
        stepPayloadStash.remove()
        return v
    }

    private fun setStepPayload(p: NovaStepPayload.Payload) {
        stepPayloadStash.set(p)
    }

    /** vc217 §CLONE-TELL: the repo record for a clone of
     *  [ownerRepo] ("owner/repo"), fetched through this
     *  tool's own machinery — its live record, its
     *  transport (the fixture seam rides the same road).
     *  Null when the GitHub door has no live record or the
     *  repo cannot be read: the clone tell then carries no
     *  picture, and none is invented. */
    fun repoRecordForClone(ownerRepo: String): JSONObject? {
        val rec = try { NovaSettingsGithub.liveRecord() } catch (e: Exception) { null } ?: return null
        val resp = try { callApi("GET", "/repos/$ownerRepo", null, rec) } catch (e: Exception) { return null }
        if (resp.code !in 200..299) return null
        return parseObject(resp.body)
    }

    /** vc217 §CLONE-TELL: the Found link item for a repo
     *  record — the "repo" op's results stash, composed
     *  for the clone road. Null when the record names no
     *  repo URL. Pure over the API object. */
    fun repoResultItem(o: JSONObject): NovaStepPayload.ResultItem? {
        val p = repoStepPayload(o)
        val url = p.sites.firstOrNull() ?: return null
        return NovaStepPayload.ResultItem(
            o.optString("full_name", ""), url,
            o.optString("description", ""), p.pics.firstOrNull()?.image ?: "",
            NovaWeb.siteIconUrl(url)
        )
    }

    /** repo: found with ★ + description, sites=[html_url],
     *  pics=[owner.avatar_url]. Pure over the API object. */
    fun repoStepPayload(o: JSONObject): NovaStepPayload.Payload {
        val full = o.optString("full_name", "")
        val desc = o.optString("description", "")
        val stars = o.optInt("stargazers_count", 0)
        val url = o.optString("html_url", "")
        val avatar = o.optJSONObject("owner")?.optString("avatar_url", "") ?: ""
        val found = buildString {
            append(full).append(" — ★").append(stars)
            if (desc.isNotEmpty()) append(" — ").append(desc)
        }
        return NovaStepPayload.Payload(
            found = found,
            sites = if (url.isEmpty()) emptyList() else listOf(url),
            pics = if (avatar.isEmpty()) emptyList() else listOf(NovaSteps.Pic(avatar, url, full))
        )
    }

    /** search (repositories): found + first ≤5 sites/docs +
     *  the first item's avatar for the step payload. Pure over
     *  the search root; result cards carry each repo's avatar. */
    fun searchReposStepPayload(root: JSONObject): NovaStepPayload.Payload {
        val items = root.optJSONArray("items") ?: return NovaStepPayload.Payload()
        if (items.length() == 0) return NovaStepPayload.Payload()
        val total = root.optInt("total_count", items.length())
        val first = items.optJSONObject(0) ?: return NovaStepPayload.Payload()
        val sites = ArrayList<String>()
        val docs = ArrayList<String>()
        for (i in 0 until minOf(5, items.length())) {
            val it = items.optJSONObject(i) ?: continue
            val u = it.optString("html_url", "")
            if (u.isNotEmpty()) sites.add(u)
            val n = it.optString("full_name", "")
            if (n.isNotEmpty()) docs.add(n)
        }
        val avatar = first.optJSONObject("owner")?.optString("avatar_url", "") ?: ""
        return NovaStepPayload.Payload(
            found = "$total total — ${first.optString("full_name", "")} ★${first.optInt("stargazers_count", 0)}",
            sites = sites, docs = docs,
            pics = if (avatar.isEmpty()) emptyList()
                else listOf(NovaSteps.Pic(avatar, first.optString("html_url", ""), first.optString("full_name", "")))
        )
    }

    /** search (users): the first user's avatar rides pics. */
    fun searchUsersStepPayload(root: JSONObject): NovaStepPayload.Payload {
        val items = root.optJSONArray("items") ?: return NovaStepPayload.Payload()
        if (items.length() == 0) return NovaStepPayload.Payload()
        val total = root.optInt("total_count", items.length())
        val first = items.optJSONObject(0) ?: return NovaStepPayload.Payload()
        val avatar = first.optString("avatar_url", "")
        return NovaStepPayload.Payload(
            found = "$total total — ${first.optString("login", "")}",
            pics = if (avatar.isEmpty()) emptyList()
                else listOf(NovaSteps.Pic(avatar, first.optString("html_url", ""), first.optString("login", "")))
        )
    }

    /** contents (a file): as Read — the decoded text's
     *  excerpt + its first substance line. Pure over the
     *  formatted contents text. */
    fun contentsStepPayload(formatted: String): NovaStepPayload.Payload {
        if (!formatted.startsWith("File ")) return NovaStepPayload.Payload()
        val body = formatted.substringAfter("\n", "")
        return NovaStepPayload.Payload(
            found = NovaStepPayload.firstSubstanceLine(body),
            contentLines = NovaStepPayload.excerptLines(body)
        )
    }

    fun runGithubTool(args: JSONObject): String {
        val op = args.optString("operation", "").trim()
        if (op !in ALL_OPS) {
            return "Unknown github operation — use one of: ${ALL_OPS.joinToString(", ")}."
        }
        // FIRST: the door. Not connected → the platform
        // refusal, with zero network calls (and no gate).
        if (NovaSettingsGithub.doorState() != "CONNECTED") {
            return NovaConnectorTools.notConnectedRefusal("github")
        }
        // Writes gate BEFORE any HTTP.
        if (isWrite(op)) {
            gateOrRefusal(gateLabel(op, args))?.let { return it }
        }
        val record = NovaSettingsGithub.liveRecord()
            ?: return NovaConnectorTools.notConnectedRefusal("github")
        // LD-4: the prior-state packet — after the gate, the
        // write's target is read back over this tool's own
        // transport and filed under the call's packet before
        // execute() fires the write. No prior-state read, no
        // write.
        var packetGuard: NovaPackets.Guard? = null
        if (isWrite(op) && priorPathFor(op, args) != null) {
            val begin = NovaPackets.beginConnectorWrite(
                NovaPackets.loadedStoreDir(), "github", op, gateLabel(op, args),
                priorReadFor(op, args, record), inverseFor(op), compensatingFor(op)
            )
            if (begin is NovaPackets.Begin.Failed) {
                return "GitHub change not made — the prior state could not be read and filed first, so the write did not land."
            }
            packetGuard = (begin as? NovaPackets.Begin.Ready)?.guard
            if (packetGuard != null && !NovaPackets.writeAllowed(packetGuard)) {
                NovaPackets.settleConnectorWrite(packetGuard, fired = false, ok = false, resultText = null)
                return "GitHub change not made — the prior-state packet could not be verified, so the write did not land."
            }
        }
        val out = try {
            execute(op, args, record)
        } catch (e: Exception) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return "GitHub operation failed — ${reached(e)}."
        }
        if (packetGuard != null) {
            val ok = !out.startsWith("GitHub operation failed") && !out.startsWith("GitHub change not made") && !out.contains("could not be read")
            NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = ok, resultText = out)
        }
        return out
    }

    /** The 401 rule: re-verify once through the door, report
     *  the outcome, never retry the failed call. */
    private fun unauthorizedResult(op: String): String {
        val vr = try {
            NovaSettingsGithub.verifyAndRecord()
        } catch (e: Exception) {
            return "GitHub refused the saved credential (HTTP 401) for $op, and the connection could not be re-checked: ${e.message}."
        }
        return if (vr.ok) {
            "GitHub refused that call (HTTP 401) for $op, but the connection re-verified as ${vr.identity} — the credential may lack permission for that operation. The call was not retried."
        } else {
            "GitHub refused the saved credential (HTTP 401) for $op, and the re-check failed: ${vr.reason} Reconnect GitHub (say \"connect GitHub\") and try again."
        }
    }

    /** LD-2: the quarantine expectation this op's reply is
     *  examined under (NovaQuarantine — the general rules in
     *  contracts/connectors.md). List ops are record-checked;
     *  single-object ops are state; contents and gists are
     *  either shape. */
    private fun specFor(op: String): NovaQuarantine.Spec {
        val subjects = listOf("id", "full_name", "login", "name", "path", "filename", "sha")
        return when (op) {
            "my_repos", "user_repos", "my_issues", "repo_issues", "issue_comments",
            "pull_requests", "pull_files", "notifications", "gist_related" ->
                NovaQuarantine.Spec(NovaQuarantine.Expect.RECORDS, subjectKeys = subjects)
            "search" ->
                NovaQuarantine.Spec(
                    NovaQuarantine.Expect.RECORDS,
                    wrapperKeys = listOf("items"), subjectKeys = subjects
                )
            "contents", "gists", "releases" ->
                NovaQuarantine.Spec(NovaQuarantine.Expect.ANY, subjectKeys = subjects)
            else -> NovaQuarantine.Spec(NovaQuarantine.Expect.STATE)
        }
    }

    /** Shared answer handling: the rate-limit wall first,
     *  then 401's re-verify rule, then the shared error
     *  wording, then — LD-2 — the quarantine inspection of the
     *  2xx body, then the op's formatter on the CLEANED body.
     *  A payload that fails inspection never reaches the
     *  formatter: it is held in quarantine and the refusal
     *  line is the result. */
    private fun handle(op: String, resp: GhResponse, format: (String) -> String): String {
        rateWallFrom(resp)?.let { return it }
        if (resp.code == 401) return unauthorizedResult(op)
        if (resp.code !in 200..299) return "GitHub operation failed — ${parseGithubError(resp.code, resp.body)}."
        val clean = try {
            NovaQuarantine.inspectLive(
                "github", "github/$op", "GitHub operation failed", "GitHub",
                resp.body, specFor(op)
            )
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        return format(clean)
    }

    private fun execute(op: String, args: JSONObject, record: TokenRecord): String {
        val number = args.optInt("number", 0)
        val gistId = args.optString("gist_id", "").trim()
        val state = args.optString("state", "").trim()
        return when (op) {
            // ---------- reads ----------
            "user" -> handle(op, callApi("GET", "/user", null, record)) { b ->
                parseObject(b)?.let { formatUser(it) } ?: "GitHub user could not be read."
            }
            "user_by_name" -> {
                val username = args.optString("username", "").trim()
                if (username.isEmpty()) return "GitHub operation failed: username is required for user_by_name."
                handle(op, callApi("GET", "/users/${encodeSegment(username)}", null, record)) { b ->
                    parseObject(b)?.let { formatUser(it) } ?: "GitHub user could not be read."
                }
            }
            "my_repos" -> handle(op, callApi("GET", "/user/repos?per_page=30&sort=updated", null, record)) { b ->
                parseArray(b)?.let { formatList("Your repositories", it) { o -> formatRepoLine(o) } }
                    ?: "GitHub repositories could not be read."
            }
            "user_repos" -> {
                val username = args.optString("username", "").trim()
                if (username.isEmpty()) return "GitHub operation failed: username is required for user_repos."
                handle(op, callApi("GET", "/users/${encodeSegment(username)}/repos?per_page=30&sort=updated", null, record)) { b ->
                    parseArray(b)?.let { formatList("Repositories of $username", it) { o -> formatRepoLine(o) } }
                        ?: "GitHub repositories could not be read."
                }
            }
            "repo" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                handle(op, callApi("GET", rp, null, record)) { b ->
                    parseObject(b)?.let { o ->
                        val p = repoStepPayload(o)
                        setStepPayload(p)
                        if (p.sites.isNotEmpty()) {
                            NovaStepPayload.stashResults(listOf(NovaStepPayload.ResultItem(
                                o.optString("full_name", ""), p.sites.first(),
                                o.optString("description", ""), p.pics.firstOrNull()?.image ?: ""
                            )))
                        }
                        formatRepo(o)
                    } ?: "GitHub repository could not be read."
                }
            }
            "contents" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val path = args.optString("path", "").trim().trim('/')
                val ref = args.optString("ref", "").trim()
                val url = rp + "/contents" + (if (path.isNotEmpty()) "/" + path.split('/').joinToString("/") { encodeSegment(it) } else "") +
                    (if (ref.isNotEmpty()) "?ref=" + encodeQuery(ref) else "")
                handle(op, callApi("GET", url, null, record)) { b ->
                    val t = formatContents(b)
                    setStepPayload(contentsStepPayload(t))
                    t
                }
            }
            "my_issues" -> {
                val url = "/issues?per_page=30" + (if (state.isNotEmpty()) "&state=" + encodeQuery(state) else "")
                handle(op, callApi("GET", url, null, record)) { b ->
                    parseArray(b)?.let {
                        formatList("Issues assigned to you", it) { o ->
                            val repoUrl = o.optString("repository_url", "")
                            val repoName = repoUrl.substringAfterLast("/repos/").ifEmpty { "" }
                            issueLine(o) + if (repoName.isNotEmpty()) " ($repoName)" else ""
                        }
                    } ?: "GitHub issues could not be read."
                }
            }
            "repo_issues" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val url = rp + "/issues?per_page=30" + (if (state.isNotEmpty()) "&state=" + encodeQuery(state) else "")
                handle(op, callApi("GET", url, null, record)) { b ->
                    parseArray(b)?.let { formatList("Issues", it) { o -> issueLine(o) } }
                        ?: "GitHub issues could not be read."
                }
            }
            "issue" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub operation failed: number (the issue number) is required."
                handle(op, callApi("GET", "$rp/issues/$number", null, record)) { b ->
                    parseObject(b)?.let { formatIssue(it) } ?: "GitHub issue could not be read."
                }
            }
            "issue_comments" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub operation failed: number (the issue number) is required."
                handle(op, callApi("GET", "$rp/issues/$number/comments?per_page=30", null, record)) { b ->
                    parseArray(b)?.let { formatList("Comments on #$number", it) { o -> commentLine(o) } }
                        ?: "GitHub comments could not be read."
                }
            }
            "pull_requests" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val url = rp + "/pulls?per_page=30" + (if (state.isNotEmpty()) "&state=" + encodeQuery(state) else "")
                handle(op, callApi("GET", url, null, record)) { b ->
                    parseArray(b)?.let { formatList("Pull requests", it) { o -> issueLine(o) } }
                        ?: "GitHub pull requests could not be read."
                }
            }
            "pull_request" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub operation failed: number (the pull-request number) is required."
                handle(op, callApi("GET", "$rp/pulls/$number", null, record)) { b ->
                    parseObject(b)?.let { formatPull(it) } ?: "GitHub pull request could not be read."
                }
            }
            "pull_files" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub operation failed: number (the pull-request number) is required."
                handle(op, callApi("GET", "$rp/pulls/$number/files?per_page=30", null, record)) { b ->
                    parseArray(b)?.let {
                        formatList("Files in pull request #$number", it) { o ->
                            "${o.optString("filename", "")} [${o.optString("status", "")}] +${o.optInt("additions", 0)} −${o.optInt("deletions", 0)}"
                        }
                    } ?: "GitHub pull-request files could not be read."
                }
            }
            "notifications" -> handle(op, callApi("GET", "/notifications?per_page=30", null, record)) { b ->
                parseArray(b)?.let {
                    formatList("Notifications", it) { o ->
                        val subj = o.optJSONObject("subject")
                        val title = subj?.optString("title", "") ?: ""
                        val type = subj?.optString("type", "") ?: ""
                        val repoName = o.optJSONObject("repository")?.optString("full_name", "") ?: ""
                        "$title [$type]" + if (repoName.isNotEmpty()) " ($repoName)" else ""
                    }
                } ?: "GitHub notifications could not be read."
            }
            "gists" -> {
                if (gistId.isNotEmpty()) {
                    handle(op, callApi("GET", "/gists/${encodeSegment(gistId)}", null, record)) { b ->
                        parseObject(b)?.let { formatGist(it) + gistFilesText(it) } ?: "GitHub gist could not be read."
                    }
                } else {
                    handle(op, callApi("GET", "/gists?per_page=30", null, record)) { b ->
                        parseArray(b)?.let {
                            formatList("Your gists", it) { o ->
                                val desc = o.optString("description", "").ifEmpty { "(no description)" }
                                "${o.optString("id", "")} — ${clipLine(desc, 120)}"
                            }
                        } ?: "GitHub gists could not be read."
                    }
                }
            }
            "search" -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return "GitHub operation failed: query is required for search."
                val kind = args.optString("kind", "repositories").trim().ifEmpty { "repositories" }
                if (kind !in listOf("repositories", "issues", "code", "users", "commits")) {
                    return "GitHub search failed: kind must be repositories, issues, code, users or commits."
                }
                handle(op, callApi("GET", "/search/$kind?q=" + encodeQuery(query) + "&per_page=30", null, record)) { b ->
                    val root = parseObject(b)
                    val items = root?.optJSONArray("items")
                    when {
                        root == null || items == null -> "GitHub search results could not be read."
                        else -> {
                            if (kind == "repositories") {
                                val p = searchReposStepPayload(root)
                                setStepPayload(p)
                                val itemsList = ArrayList<NovaStepPayload.ResultItem>()
                                for (i in 0 until minOf(5, items.length())) {
                                    val it = items.optJSONObject(i) ?: continue
                                    val repoUrl = it.optString("html_url", "")
                                    val avatar = it.optJSONObject("owner")?.optString("avatar_url", "") ?: ""
                                    itemsList.add(NovaStepPayload.ResultItem(
                                        it.optString("full_name", ""), it.optString("html_url", ""),
                                        it.optString("description", ""),
                                        avatar,
                                        NovaWeb.siteIconUrl(repoUrl)
                                    ))
                                }
                                if (itemsList.isNotEmpty()) NovaStepPayload.stashResults(itemsList)
                            } else {
                                val itemsList = ArrayList<NovaStepPayload.ResultItem>()
                                for (i in 0 until minOf(5, items.length())) {
                                    val it = items.optJSONObject(i) ?: continue
                                    val url = it.optString("html_url", it.optString("url", ""))
                                    val repo = it.optJSONObject("repository")
                                    val owner = it.optJSONObject("owner") ?: repo?.optJSONObject("owner")
                                    val user = it.optJSONObject("user")
                                    val author = it.optJSONObject("author")
                                    val avatar = when (kind) {
                                        "users" -> it.optString("avatar_url", "")
                                        "commits" -> author?.optString("avatar_url", "") ?: ""
                                        else -> user?.optString("avatar_url", "") ?: owner?.optString("avatar_url", "") ?: ""
                                    }
                                    val title = when (kind) {
                                        "users" -> it.optString("login", "")
                                        "issues" -> it.optString("title", "")
                                        "code" -> it.optString("path", "")
                                        "commits" -> it.optJSONObject("commit")?.optString("message", "")?.substringBefore("\n") ?: ""
                                        else -> it.optString("name", "")
                                    }
                                    val snippet = when (kind) {
                                        "issues" -> it.optString("body", "")
                                        "code" -> repo?.optString("full_name", "") ?: ""
                                        "commits" -> it.optString("sha", "").take(7)
                                        else -> ""
                                    }
                                    if (title.isNotEmpty() && url.startsWith("https://")) {
                                        itemsList.add(NovaStepPayload.ResultItem(
                                            title, url, snippet, avatar,
                                            NovaWeb.siteIconUrl(url)
                                        ))
                                    }
                                }
                                if (kind == "users") setStepPayload(searchUsersStepPayload(root))
                                if (itemsList.isNotEmpty()) NovaStepPayload.stashResults(itemsList)
                            }
                            formatList("Search ($kind) for \"$query\" — ${root.optInt("total_count", items.length())} total", items) { o ->
                            when (kind) {
                                "repositories" -> formatRepoLine(o)
                                "issues" -> issueLine(o)
                                "users" -> o.optString("login", "")
                                "code" -> "${o.optString("path", "")} in ${o.optJSONObject("repository")?.optString("full_name", "") ?: ""}"
                                "commits" -> {
                                    val msg = o.optJSONObject("commit")?.optString("message", "") ?: ""
                                    "${o.optString("sha", "").take(7)} ${clipLine(msg.substringBefore("\n"), 120)}"
                                }
                                else -> o.optString("name", "")
                            }
                            }
                        }
                    }
                }
            }
            "rate_limit" -> handle(op, callApi("GET", "/rate_limit", null, record)) { b -> formatRateLimit(b) }
            "gist_related" -> {
                if (gistId.isEmpty()) return "GitHub operation failed: gist_id is required for gist_related."
                val kind = args.optString("kind", "comments").trim().ifEmpty { "comments" }
                if (kind !in listOf("comments", "commits", "forks")) {
                    return "GitHub operation failed: gist_related kind must be comments, commits or forks."
                }
                handle(op, callApi("GET", "/gists/${encodeSegment(gistId)}/$kind?per_page=30", null, record)) { b ->
                    parseArray(b)?.let {
                        formatList("Gist $gistId $kind", it) { o ->
                            when (kind) {
                                "comments" -> commentLine(o)
                                "commits" -> "${o.optString("version", "").take(10)} by ${o.optJSONObject("user")?.optString("login", "") ?: ""}"
                                else -> {
                                    val ownerLogin = o.optJSONObject("owner")?.optString("login", "") ?: ""
                                    "${o.optString("id", "")} by $ownerLogin"
                                }
                            }
                        }
                    } ?: "GitHub gist $kind could not be read."
                }
            }

            "releases" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val releaseId = args.optInt("release_id", 0)
                if (releaseId > 0) {
                    handle(op, callApi("GET", "$rp/releases/$releaseId", null, record)) { b ->
                        parseObject(b)?.let { formatRelease(it) } ?: "GitHub release could not be read."
                    }
                } else {
                    handle(op, callApi("GET", "$rp/releases?per_page=30", null, record)) { b ->
                        parseArray(b)?.let {
                            formatList("Releases", it) { o ->
                                "${o.optString("tag_name", "")} (id ${o.optLong("id", 0)})" +
                                    (if (o.optBoolean("draft", false)) " [draft]" else "") +
                                    (if (o.optBoolean("prerelease", false)) " [prerelease]" else "")
                            }
                        } ?: "GitHub releases could not be read."
                    }
                }
            }

            // ---------- writes (already gated in runGithubTool) ----------
            "create_issue" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val title = args.optString("title", "")
                if (title.isEmpty()) return "GitHub issue not created — no title was given."
                val body = JSONObject().put("title", title)
                val text = args.optString("body", "")
                if (text.isNotEmpty()) body.put("body", text)
                labelsFrom(args)?.let { body.put("labels", it) }
                handle(op, callApi("POST", "$rp/issues", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Issue created: " + formatIssue(it) } ?: "Issue created (GitHub named no details)."
                }
            }
            "update_issue" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub issue not updated — no number was given."
                val body = JSONObject()
                if (args.has("title")) body.put("title", args.optString("title", ""))
                if (args.has("body")) body.put("body", args.optString("body", ""))
                if (state.isNotEmpty()) body.put("state", state)
                labelsFrom(args)?.let { body.put("labels", it) }
                if (body.length() == 0) return "GitHub issue not updated — nothing to change was given (title, body, state or labels)."
                handle(op, callApi("PATCH", "$rp/issues/$number", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Issue updated: " + formatIssue(it) } ?: "Issue updated (GitHub named no details)."
                }
            }
            "comment_issue" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub comment not posted — no number was given."
                val text = args.optString("body", "")
                if (text.isEmpty()) return "GitHub comment not posted — no comment text was given."
                val body = JSONObject().put("body", text)
                handle(op, callApi("POST", "$rp/issues/$number/comments", body.toString(), record)) { b ->
                    val o = parseObject(b)
                    val url = o?.optString("html_url", "") ?: ""
                    "Comment posted on #$number." + if (url.isNotEmpty()) " $url" else ""
                }
            }
            "create_pull" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val title = args.optString("title", "")
                val head = args.optString("head", "").trim()
                val base = args.optString("base", "").trim()
                if (title.isEmpty()) return "GitHub pull request not created — no title was given."
                if (head.isEmpty() || base.isEmpty()) return "GitHub pull request not created — head and base branches are both required."
                val body = JSONObject().put("title", title).put("head", head).put("base", base)
                val text = args.optString("body", "")
                if (text.isNotEmpty()) body.put("body", text)
                handle(op, callApi("POST", "$rp/pulls", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Pull request created: " + formatPull(it) } ?: "Pull request created (GitHub named no details)."
                }
            }
            "update_pull" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub pull request not updated — no number was given."
                val body = JSONObject()
                if (args.has("title")) body.put("title", args.optString("title", ""))
                if (args.has("body")) body.put("body", args.optString("body", ""))
                if (state.isNotEmpty()) body.put("state", state)
                val base = args.optString("base", "").trim()
                if (base.isNotEmpty()) body.put("base", base)
                if (body.length() == 0) return "GitHub pull request not updated — nothing to change was given (title, body, state or base)."
                handle(op, callApi("PATCH", "$rp/pulls/$number", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Pull request updated: " + formatPull(it) } ?: "Pull request updated (GitHub named no details)."
                }
            }
            "comment_pull_review" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub review comment not posted — no number was given."
                val text = args.optString("body", "")
                if (text.isEmpty()) return "GitHub review comment not posted — no comment text was given."
                val body = JSONObject().put("body", text)
                val commitId = args.optString("commit_id", "").trim()
                val path = args.optString("path", "").trim()
                if (commitId.isNotEmpty()) body.put("commit_id", commitId)
                if (path.isNotEmpty()) body.put("path", path)
                if (args.has("position")) body.put("position", args.optInt("position", 0))
                handle(op, callApi("POST", "$rp/pulls/$number/comments", body.toString(), record)) { b ->
                    val o = parseObject(b)
                    val url = o?.optString("html_url", "") ?: ""
                    "Review comment posted on pull request #$number." + if (url.isNotEmpty()) " $url" else ""
                }
            }
            "write_file" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val path = args.optString("path", "").trim().trim('/')
                if (path.isEmpty()) return "GitHub file not written — no path was given."
                val message = args.optString("message", "")
                if (message.isEmpty()) return "GitHub file not written — no commit message was given."
                if (!args.has("content")) return "GitHub file not written — no content was given."
                val content = args.optString("content", "")
                val body = JSONObject()
                    .put("message", message)
                    .put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
                val sha = args.optString("sha", "").trim()
                if (sha.isNotEmpty()) body.put("sha", sha)
                val branch = args.optString("ref", "").trim()
                if (branch.isNotEmpty()) body.put("branch", branch)
                val url = rp + "/contents/" + path.split('/').joinToString("/") { encodeSegment(it) }
                handle(op, callApi("PUT", url, body.toString(), record)) { b ->
                    val o = parseObject(b)
                    val commitSha = o?.optJSONObject("commit")?.optString("sha", "") ?: ""
                    val line = "File $path written in ${args.optString("owner", "")}/${args.optString("repo", "")} (commit ${commitSha.take(7)})."
                    setStepPayload(NovaStepPayload.Payload(found = line))
                    line
                }
            }
            "delete_file" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val path = args.optString("path", "").trim().trim('/')
                if (path.isEmpty()) return "GitHub file not deleted — no path was given."
                val message = args.optString("message", "")
                if (message.isEmpty()) return "GitHub file not deleted — no commit message was given."
                var sha = args.optString("sha", "").trim()
                if (sha.isEmpty()) {
                    // Fetch the file's current sha first (a
                    // read in service of the gated write).
                    val getResp = callApi("GET", rp + "/contents/" + path.split('/').joinToString("/") { encodeSegment(it) }, null, record)
                    rateWallFrom(getResp)?.let { return it }
                    if (getResp.code == 401) return unauthorizedResult(op)
                    if (getResp.code !in 200..299) {
                        return "GitHub file not deleted — its current sha could not be read: ${parseGithubError(getResp.code, getResp.body)}."
                    }
                    sha = parseObject(getResp.body)?.optString("sha", "") ?: ""
                    if (sha.isEmpty()) return "GitHub file not deleted — GitHub named no sha for $path (it may be a directory)."
                }
                val body = JSONObject().put("message", message).put("sha", sha)
                val branch = args.optString("ref", "").trim()
                if (branch.isNotEmpty()) body.put("branch", branch)
                val url = rp + "/contents/" + path.split('/').joinToString("/") { encodeSegment(it) }
                handle(op, callApi("DELETE", url, body.toString(), record)) {
                    "File $path deleted from ${args.optString("owner", "")}/${args.optString("repo", "")} (commit: \"$message\")."
                }
            }
            "create_gist" -> {
                val content = args.optString("content", "")
                if (content.isEmpty()) return "GitHub gist not created — no content was given."
                val fileName = args.optString("path", "").trim().ifEmpty { "note.txt" }
                val files = JSONObject().put(fileName, JSONObject().put("content", content))
                val body = JSONObject().put("files", files).put("public", false)
                val desc = args.optString("title", "")
                if (desc.isNotEmpty()) body.put("description", desc)
                handle(op, callApi("POST", "/gists", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Gist created: " + formatGist(it) } ?: "Gist created (GitHub named no details)."
                }
            }
            "edit_gist" -> {
                if (gistId.isEmpty()) return "GitHub gist not edited — no gist_id was given."
                val body = JSONObject()
                if (args.has("title")) body.put("description", args.optString("title", ""))
                if (args.has("content")) {
                    val fileName = args.optString("path", "").trim().ifEmpty { "note.txt" }
                    body.put("files", JSONObject().put(fileName, JSONObject().put("content", args.optString("content", ""))))
                }
                if (body.length() == 0) return "GitHub gist not edited — nothing to change was given (title or content)."
                handle(op, callApi("PATCH", "/gists/${encodeSegment(gistId)}", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Gist updated: " + formatGist(it) } ?: "Gist updated (GitHub named no details)."
                }
            }
            "delete_gist" -> {
                if (gistId.isEmpty()) return "GitHub gist not deleted — no gist_id was given."
                handle(op, callApi("DELETE", "/gists/${encodeSegment(gistId)}", null, record)) {
                    "Gist $gistId deleted."
                }
            }
            "comment_gist" -> {
                if (gistId.isEmpty()) return "GitHub gist comment not posted — no gist_id was given."
                val text = args.optString("body", "")
                if (text.isEmpty()) return "GitHub gist comment not posted — no comment text was given."
                val body = JSONObject().put("body", text)
                handle(op, callApi("POST", "/gists/${encodeSegment(gistId)}/comments", body.toString(), record)) {
                    "Comment posted on gist $gistId."
                }
            }
            "mark_notifications_read" -> {
                val body = JSONObject().put("read", true)
                handle(op, callApi("PUT", "/notifications", body.toString(), record)) {
                    "GitHub notifications marked as read."
                }
            }
            "star_or_fork" -> {
                val kind = args.optString("kind", "star").trim().ifEmpty { "star" }
                when (kind) {
                    "star" -> {
                        val rp = repoPath(args) ?: return needRepo(args)
                        handle(op, callApi("PUT", "/user/starred" + rp.removePrefix("/repos"), null, record)) {
                            "Starred ${args.optString("owner", "")}/${args.optString("repo", "")}."
                        }
                    }
                    "fork" -> {
                        val rp = repoPath(args) ?: return needRepo(args)
                        handle(op, callApi("POST", "$rp/forks", JSONObject().toString(), record)) { b ->
                            parseObject(b)?.let { "Fork created: " + formatRepo(it) } ?: "Fork created (GitHub named no details)."
                        }
                    }
                    "fork_gist" -> {
                        if (gistId.isEmpty()) return "GitHub gist not forked — no gist_id was given."
                        handle(op, callApi("POST", "/gists/${encodeSegment(gistId)}/forks", JSONObject().toString(), record)) { b ->
                            parseObject(b)?.let { "Gist forked: " + formatGist(it) } ?: "Gist forked (GitHub named no details)."
                        }
                    }
                    else -> "GitHub operation failed: star_or_fork kind must be star, fork or fork_gist."
                }
            }
            "merge_pull" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                if (number <= 0) return "GitHub pull request not merged — no number was given."
                val method = args.optString("kind", "merge").trim().ifEmpty { "merge" }
                if (method !in listOf("merge", "squash", "rebase")) {
                    return "GitHub pull request not merged — kind must be merge, squash or rebase."
                }
                val body = JSONObject().put("merge_method", method)
                val commitTitle = args.optString("title", "")
                if (commitTitle.isNotEmpty()) body.put("commit_title", commitTitle)
                val commitMessage = args.optString("body", "")
                if (commitMessage.isNotEmpty()) body.put("commit_message", commitMessage)
                handle(op, callApi("PUT", "$rp/pulls/$number/merge", body.toString(), record)) { b ->
                    val o = parseObject(b)
                    if (o != null && o.optBoolean("merged", false)) {
                        "Pull request #$number merged in ${args.optString("owner", "")}/${args.optString("repo", "")} (merge commit ${o.optString("sha", "").take(7)})."
                    } else {
                        "GitHub answered the merge call for #$number without confirming the merge: ${o?.optString("message", "") ?: ""}".trim()
                    }
                }
            }
            "create_repo" -> {
                val name = args.optString("repo", "").trim()
                if (name.isEmpty()) return "GitHub repository not created — no name was given (repo)."
                val body = JSONObject().put("name", name)
                val desc = args.optString("body", "")
                if (desc.isNotEmpty()) body.put("description", desc)
                if (args.optString("kind", "").trim() == "private") body.put("private", true)
                handle(op, callApi("POST", "/user/repos", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Repository created: " + formatRepo(it) } ?: "Repository created (GitHub named no details)."
                }
            }
            "update_repo" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val body = JSONObject()
                if (args.has("title")) body.put("name", args.optString("title", ""))
                if (args.has("body")) body.put("description", args.optString("body", ""))
                val defaultBranch = args.optString("ref", "").trim()
                if (defaultBranch.isNotEmpty()) body.put("default_branch", defaultBranch)
                when (args.optString("kind", "").trim()) {
                    "private" -> body.put("private", true)
                    "public" -> body.put("private", false)
                }
                if (body.length() == 0) return "GitHub repository settings not changed — nothing to change was given (title for a rename, body for the description, ref for the default branch, kind private or public)."
                handle(op, callApi("PATCH", rp, body.toString(), record)) { b ->
                    parseObject(b)?.let { "Repository settings updated: " + formatRepo(it) } ?: "Repository settings updated (GitHub named no details)."
                }
            }
            "delete_repo" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                handle(op, callApi("DELETE", rp, null, record)) {
                    "Repository ${args.optString("owner", "")}/${args.optString("repo", "")} deleted at GitHub."
                }
            }
            "create_release" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val tag = args.optString("tag", "").trim()
                if (tag.isEmpty()) return "GitHub release not created — no tag was given."
                val body = JSONObject().put("tag_name", tag)
                val name = args.optString("title", "")
                if (name.isNotEmpty()) body.put("name", name)
                val notes = args.optString("body", "")
                if (notes.isNotEmpty()) body.put("body", notes)
                when (args.optString("kind", "").trim()) {
                    "draft" -> body.put("draft", true)
                    "prerelease" -> body.put("prerelease", true)
                }
                handle(op, callApi("POST", "$rp/releases", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Release created: " + formatRelease(it) } ?: "Release created (GitHub named no details)."
                }
            }
            "update_release" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val releaseId = args.optInt("release_id", 0)
                if (releaseId <= 0) return "GitHub release not updated — no release_id was given."
                val body = JSONObject()
                val tag = args.optString("tag", "").trim()
                if (tag.isNotEmpty()) body.put("tag_name", tag)
                if (args.has("title")) body.put("name", args.optString("title", ""))
                if (args.has("body")) body.put("body", args.optString("body", ""))
                when (args.optString("kind", "").trim()) {
                    "draft" -> body.put("draft", true)
                    "prerelease" -> body.put("prerelease", true)
                }
                if (body.length() == 0) return "GitHub release not updated — nothing to change was given (tag, title, body or kind)."
                handle(op, callApi("PATCH", "$rp/releases/$releaseId", body.toString(), record)) { b ->
                    parseObject(b)?.let { "Release updated: " + formatRelease(it) } ?: "Release updated (GitHub named no details)."
                }
            }
            "delete_release" -> {
                val rp = repoPath(args) ?: return needRepo(args)
                val releaseId = args.optInt("release_id", 0)
                if (releaseId <= 0) return "GitHub release not deleted — no release_id was given."
                handle(op, callApi("DELETE", "$rp/releases/$releaseId", null, record)) {
                    "Release $releaseId deleted from ${args.optString("owner", "")}/${args.optString("repo", "")}."
                }
            }
            else -> "Unknown github operation — use one of: ${ALL_OPS.joinToString(", ")}."
        }
    }

    private fun formatRepoLine(o: JSONObject): String {
        val sb = StringBuilder(o.optString("full_name", o.optString("name", "(unknown)")))
        val desc = o.optString("description", "")
        if (desc.isNotEmpty()) sb.append(" — ").append(clipLine(desc, 120))
        sb.append(" [").append(if (o.optBoolean("private", false)) "private" else "public")
        sb.append(", ★").append(o.optInt("stargazers_count", 0)).append("]")
        return sb.toString()
    }

    private fun commentLine(o: JSONObject): String {
        val user = o.optJSONObject("user")?.optString("login", "") ?: ""
        val body = o.optString("body", "")
        return (if (user.isNotEmpty()) "$user: " else "") + clipLine(body.replace("\n", " "), 240)
    }

    /** A single gist's file contents, appended to its summary
     *  (each file's content capped as one body). */
    private fun gistFilesText(o: JSONObject): String {
        val files = o.optJSONObject("files") ?: return ""
        if (files.length() == 0) return ""
        val sb = StringBuilder()
        val it = files.keys()
        while (it.hasNext()) {
            val name = it.next()
            val f = files.optJSONObject(name) ?: continue
            val content = f.optString("content", "")
            if (content.isNotEmpty()) {
                sb.append("\n\n--- ").append(name).append(" ---\n").append(capBody(content))
            }
        }
        return sb.toString()
    }
}
