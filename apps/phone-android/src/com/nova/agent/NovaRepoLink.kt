package com.nova.agent

/**
 * NovaRepoLink — vc117: the PURE (Android-free) matcher for a
 * repo link sent as a whole chat message, plus the verdict
 * reader and the review-turn prompt for the repo door.
 *
 * The matcher is the whole grammar, and the grammar is
 * closed: a message matches only when, after trimming and
 * after stripping one optional legacy prefix (`repo:` or
 * `repo `, case-insensitive), the WHOLE remaining text is
 * one of the three forms below. Anything else is null —
 * a link buried in other text, two links, a bare domain
 * with no scheme, a sub-page address, a lookalike host —
 * and the message falls through the send path untouched,
 * exactly as before this door existed.
 *
 *  - WEB: `https?://` + a host in the closed set
 *    (github.com, gitlab.com, bitbucket.org, codeberg.org;
 *    host equality is exact, so github.com.evil.com is
 *    not github.com) + a path of segments
 *    `[A-Za-z0-9_.-]+` joined by `/` — exactly 2 segments
 *    for github/bitbucket/codeberg, 2 or more for
 *    gitlab.com (its subgroups nest). An optional `.git`
 *    suffix on the last segment and one optional trailing
 *    `/` are folded away from the path.
 *  - GIT_SUFFIX: `https?://` + any other host (charset
 *    `[A-Za-z0-9.-]+`, and it must contain a dot) + a path
 *    of 2 or more segments ending in `.git` — the suffix
 *    is the signal that the address names a repo and not
 *    a page. Closed-set hosts never land here; their
 *    `.git` addresses are WEB by the rule above.
 *  - SSH: `git@<host>:<path>` with the same host charset
 *    (any host) and 2 or more path segments, an optional
 *    `.git` folded. The match is ssh-only: it names the
 *    repo, and its clone address is still the canonical
 *    https form, but no anonymous https road is claimed
 *    for a link he sent in ssh form.
 *
 * No form carries a query, a fragment, userinfo, or a
 * port; any of those is null.
 *
 * Pure so the host fixture pins both directions exactly:
 * a whole repo link matches; everything else never does.
 */
object NovaRepoLink {

    enum class Form { WEB, GIT_SUFFIX, SSH }

    /** One match: [host] lowercased; [path] the repo path
     *  as sent (no leading slash, no trailing `.git` or
     *  `/`); [name] the display name, which is the path;
     *  [cloneUrl] the canonical https address, keeping a
     *  `.git` the sent form carried; [identity] the dedupe
     *  key, host + "/" + path, all lowercased; [sshOnly]
     *  true only for the SSH form. */
    data class Match(
        val host: String,
        val path: String,
        val name: String,
        val cloneUrl: String,
        val identity: String,
        val form: Form,
        val sshOnly: Boolean
    )

    private val CLOSED_HOSTS = setOf(
        "github.com", "gitlab.com", "bitbucket.org", "codeberg.org"
    )

    private val SEGMENT_RE = Regex("^[A-Za-z0-9_.-]+$")
    private val HOST_RE = Regex("^[A-Za-z0-9.-]+$")

    private val VERDICT_RE = Regex(
        """^\s*Verdict:\s*(USE IT|TAKE THE KNOW|REJECT)\b""",
        RegexOption.IGNORE_CASE
    )

    fun match(raw: String): Match? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        // One optional legacy prefix, stripped first.
        val lowered = s.lowercase()
        when {
            lowered.startsWith("repo:") -> s = s.substring(5).trim()
            lowered.startsWith("repo ") -> s = s.substring(5).trim()
        }
        if (s.isEmpty()) return null
        // The match is the whole message: any inner
        // whitespace is other text, a second link, or a
        // line break, and none of the forms carry it.
        if (s.any { it.isWhitespace() }) return null
        if (s.lowercase().startsWith("git@")) return matchSsh(s)
        return matchHttp(s)
    }

    private fun matchHttp(s: String): Match? {
        val lower = s.lowercase()
        val schemeLen = when {
            lower.startsWith("https://") -> 8
            lower.startsWith("http://") -> 7
            else -> return null
        }
        val rest = s.substring(schemeLen)
        if (rest.isEmpty()) return null
        if (rest.contains('?') || rest.contains('#')) return null
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val hostRaw = rest.substring(0, slash)
        // Userinfo and ports are no part of any form.
        if (hostRaw.contains('@') || hostRaw.contains(':')) return null
        val host = hostRaw.lowercase()
        if (!isHost(host)) return null
        val parsed = parsePath(rest.substring(slash + 1)) ?: return null
        val (segments, hasGit) = parsed
        if (host in CLOSED_HOSTS) {
            val countOk = if (host == "gitlab.com") {
                segments.size >= 2
            } else {
                segments.size == 2
            }
            if (!countOk) return null
            return buildMatch(host, segments, hasGit, Form.WEB)
        }
        // GIT_SUFFIX: the .git ending is the signal.
        if (!host.contains('.')) return null
        if (segments.size < 2) return null
        if (!hasGit) return null
        return buildMatch(host, segments, hasGit, Form.GIT_SUFFIX)
    }

    private fun matchSsh(s: String): Match? {
        val after = s.substring(4) // after "git@"
        val colon = after.indexOf(':')
        if (colon <= 0) return null
        val host = after.substring(0, colon).lowercase()
        if (!isHost(host)) return null
        val parsed = parsePath(after.substring(colon + 1)) ?: return null
        val (segments, hasGit) = parsed
        if (segments.size < 2) return null
        return buildMatch(host, segments, hasGit, Form.SSH)
    }

    /** A host as the grammar allows it: the host charset,
     *  no empty label, and no leading or trailing dot. */
    private fun isHost(host: String): Boolean {
        if (!HOST_RE.matches(host)) return false
        if (host.startsWith(".") || host.endsWith(".")) return false
        if (host.contains("..")) return false
        return true
    }

    /** Split a path as sent into its segments and whether
     *  it carried `.git`: one optional trailing `/` is
     *  folded first, then an optional `.git` suffix on the
     *  last segment. Null when any segment is empty or
     *  carries a character outside the segment charset. */
    private fun parsePath(pathRawIn: String): Pair<List<String>, Boolean>? {
        var pathRaw = pathRawIn
        if (pathRaw.isEmpty()) return null
        if (pathRaw.startsWith("/")) return null
        if (pathRaw.contains('?') || pathRaw.contains('#')) return null
        if (pathRaw.endsWith("/")) {
            pathRaw = pathRaw.dropLast(1)
            if (pathRaw.isEmpty() || pathRaw.endsWith("/")) return null
        }
        var segments = pathRaw.split('/')
        if (segments.any { it.isEmpty() || !SEGMENT_RE.matches(it) }) return null
        var hasGit = false
        val last = segments.last()
        if (last.lowercase().endsWith(".git")) {
            val stripped = last.dropLast(4)
            if (stripped.isEmpty()) return null
            hasGit = true
            segments = segments.dropLast(1) + stripped
        }
        return Pair(segments, hasGit)
    }

    private fun buildMatch(
        host: String,
        segments: List<String>,
        hasGit: Boolean,
        form: Form
    ): Match {
        val path = segments.joinToString("/")
        val cloneUrl = "https://" + host + "/" + path +
            if (hasGit) ".git" else ""
        return Match(
            host = host,
            path = path,
            name = path,
            cloneUrl = cloneUrl,
            identity = host + "/" + path.lowercase(),
            form = form,
            sshOnly = form == Form.SSH
        )
    }

    /**
     * The verdict a review reply carries, read from its
     * verdict line — a line of the form `Verdict: USE IT`,
     * `Verdict: TAKE THE KNOW`, or `Verdict: REJECT`
     * (case-insensitive, leading whitespace allowed).
     * Returns "use-it", "take-the-know", or "reject";
     * null when the reply carries no verdict line.
     */
    fun verdictOf(reply: String): String? {
        for (line in reply.lines()) {
            val found = VERDICT_RE.find(line) ?: continue
            return when (found.groupValues[1].uppercase()) {
                "USE IT" -> "use-it"
                "TAKE THE KNOW" -> "take-the-know"
                "REJECT" -> "reject"
                else -> null
            }
        }
        return null
    }

    /**
     * The review turn's instruction, deterministic: the
     * intake procedure, the clone's facts, the read-only
     * law, the read order, the safety labelling law, and
     * the fixed seven-part verdict shape. The wording here
     * is pinned by the host fixture — the labelling
     * literals and the verdict form ride verbatim.
     * (Build 97, cloning-engine amendments: the read order
     * covers the UI as fully as the code — the clone is
     * exact and complete, every file — and part 6 is the
     * improvement search: findings and proposals that ride
     * with the verdict, never edits to the clone.)
     */
    fun reviewPrompt(
        m: Match,
        targetDir: String,
        commit: String,
        bytes: Long,
        files: Int
    ): String {
        return """
            Run the intake skill's procedure on the repo I just cloned for you — a full read, in the order below, and then the verdict in the fixed shape below.
            Clone path: $targetDir
            Name: ${m.name}
            Host: ${m.host}
            Clone URL: ${m.cloneUrl}
            Commit: $commit
            Size: $bytes bytes
            Files: $files
            READ-ONLY law: read only — never run, install, build, or execute anything from the clone. Shell use is read-only commands only: listings, counts, grep, head/sed windows.
            The clone is EXACT and COMPLETE: the whole repo as it stands at that commit — every file, the UI and the source alike. Judge the whole thing, never a sample of it.
            Read in this order: inventory aggregates first; then the top-level listing; then README + licence; then the UI — layouts, screens, components, styles, themes and assets — read as fully as the code; then manifests, with their scripts/hooks always read; then install scripts + CI workflows; then entry points; then pattern scans for secrets/network/credential/destructive/eval patterns, counts first then hits.
            Safety labelling law: label every safety sentence exactly "Read in the source:" or "Not run — not known:" — no other label, and no safety claim without one of those two.
            Answer in exactly seven parts, in this order:
            1 What it is
            2 What it does
            3 If you ran or installed it
            4 Safety read
            5 What it's worth to you
            6 Ways to make it better: what you would change and why — the UI and the source — as findings and proposals only. The clone itself is never edited; an improved version is a separate build, on the owner's word.
            7 A line exactly of the form "Verdict: USE IT" / "Verdict: TAKE THE KNOW" / "Verdict: REJECT", followed by one sentence of why.
            Include a "Read:" coverage line naming files listed, files read, and what was sampled or skipped.
            If the default pass cannot finish, close instead with exactly: Review unfinished — stopped at <step>. No verdict yet. — and give no verdict line at all.
            Close with one suggestion offered, never started.
        """.trimIndent()
    }
}
