package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * NovaSkills — the learning loop (vc84, Nova v15.4.7; design of
 * record: vc74 Track 9 REPORT §1.2, §2, §6, with the vc84 scope
 * trims: NO community-skills intake — catalog sources are
 * "learned" and "library" only; no vet/intake code, no fetch
 * code).
 *
 * FORMAT OF RECORD (owner order 2026-11-18 08:53 EST — the
 * EXACT Hermes way, per the hermes-agent-skill-authoring
 * walkthrough): a skill is a folder
 * <partition>/skills/<category>/<name>/SKILL.md whose
 * frontmatter is, in this order: name, description, version,
 * author, license, platforms, then a metadata: block holding a
 * single hermes: map with tags, related_skills and Nova's own
 * nova_* keys (nova_source, nova_stephash, nova_roster). The
 * category lives in the folder path (and, for library skills
 * that carry one, in metadata.hermes.category). Learned bodies
 * follow the Hermes modern section order: intro, ## When to
 * Use, ## Prerequisites (only when needed), ## Procedure,
 * ## Pitfalls, ## Verification — no ## Steps, no ## Revisions.
 *
 * What this is: Nova distils a completed job's procedure into a
 * reusable SKILL.md, consults the catalog at job start, refines
 * a skill when a similar job runs again (the skill_manage
 * "patch" action; creation is the skill_manage "create"
 * action), and attaches per-specialist learned skills to
 * roster picks.
 *
 * Shape (the NovaRoster house pattern): a pure, host-testable
 * core ([NovaSkills] — parse/validate/serialise, slug
 * derivation, token scoring, prompt-block assembly; no
 * android.* types in its signatures) plus the Android glue
 * ([NovaSkillsStore] — store index + on-disk bodies under the
 * account partition, journal writes, the settlement hook, the
 * roster attach, and the /skills doors' backend).
 *
 * Storage split: the index lives in the store root's "skills"
 * JSONArray (account-partitioned, snapshot- and
 * rollback-covered by construction); learned bodies are real
 * Hermes folders at <partition>/skills/<category>/<name>/
 * SKILL.md, where <partition> is NovaStore.currentFile()'s
 * parent — the self-repair partition precedent. Refines keep
 * the outgoing body beside the live file as
 * SKILL.v<previous-version>.md (last 3 kept). Library records
 * come from the app assets (skills/<category>/<name>/SKILL.md,
 * walked in the glue), are read-only, and are never rewritten;
 * a job that would refine one creates a learned skill instead
 * (the patch path only ever targets source == "learned").
 *
 * Journal law: every mutation writes NovaJournal ("skills",
 * stage, …) with labels and names only — never body text, never
 * secret values; the job snippet is userText.take(80). Stages:
 * create, patch, consult, roster-load, caution, refuse,
 * forget, export, tier2 (plus startup, from the re-index scan).
 */
object NovaSkills {

    /** Parsed SKILL.md: Hermes frontmatter + markdown body.
     *  [metadata] carries the nova_* keys only; [category] is
     *  the metadata.hermes.category value when the file carries
     *  one, "" otherwise (the folder path is authoritative in
     *  the glue). */
    data class SkillMeta(
        val name: String,
        val description: String,
        val version: String = "",
        val author: String = "",
        val license: String = "",
        val platforms: List<String> = emptyList(),
        val tags: List<String> = emptyList(),
        val relatedSkills: List<String> = emptyList(),
        val category: String = "",
        val metadata: Map<String, String> = emptyMap(),
        val body: String
    )

    /** One catalog index record (mirrors the store JSON keys). */
    data class Record(
        val name: String,
        val description: String,
        val source: String, // "learned" | "library"
        val category: String, // folder-path segment; "" if unknown
        val rosterSlug: String, // "" = general skill
        val version: String, // semver, "0.1.0" at create
        val uses: Int,
        val successes: Int,
        val createdAt: String,
        val updatedAt: String,
        val bodySha256: String,
        val bodyChars: Int
    )

    data class Scored(val record: Record, val score: Int)

    /** Consult gate: at least one name-word hit (the roster's
     *  gate value, reused deliberately — §2.5). */
    const val CONSULT_MIN_SCORE = 6

    /** Refine gate: deliberately above the consult gate, so
     *  near-misses create siblings instead of corrupting a good
     *  procedure (§2.6). */
    const val REFINE_MIN_SCORE = 10

    const val MAX_SKILLS = 200
    const val MAX_BODY_CHARS = 100000
    const val INDEX_CAP = 2400
    const val CONSULT_CAP = 6000
    const val ATTACH_CAP = 4000

    /** Authored-skill frontmatter constants (format shape B).
     *  vc118 (owner order 2026-11-20, Ruling R1 — the SPLIT
     *  stamp): the author of a skill Nova distils is Nova;
     *  her creator is recorded separately, as the
     *  [CREATOR_CREDIT] value in the skill's nova_creator
     *  metadata — a credit, never an author claim over the
     *  phone holder's own learned skills. */
    const val AUTHORED_AUTHOR = "Nova"

    /** The creator credit of record (vc118, Ruling R1):
     *  carried on every Nova-authored skill in its
     *  `nova_creator` metadata, beside nova_source. This
     *  constant is the literal's one seat in source; every
     *  other surface renders the value, never a fresh
     *  literal. */
    const val CREATOR_CREDIT = "Airon D Thompson"
    const val AUTHORED_LICENSE = "MIT"
    const val DEFAULT_VERSION = "0.1.0"

    /** The category vocabulary for learned skills (Hermes
     *  library categories + nova). The fallback for a tie or a
     *  no-score pick is "personal", which is deliberately NOT
     *  in this list. */
    val CATEGORIES: List<String> = listOf(
        "apple", "autonomous-ai-agents", "blockchain", "communication",
        "creative", "data-science", "devops", "dogfood", "email",
        "finance", "gaming", "health", "mcp", "media", "mlops",
        "note-taking", "payments", "productivity", "research",
        "security", "smart-home", "social-media",
        "software-development", "web", "web-development", "nova"
    )

    // ---------- hashing ----------

    /** SHA-256 hex (lowercase) of [text] as UTF-8. */
    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xff))
        return sb.toString()
    }

    /** The bytes twin of [sha256Hex] — the ONE body of record
     *  (cleanup Class 7, 2026-11-24): the per-file copies that
     *  stood in NovaAudit / NovaDeliver / NovaRecovery /
     *  NovaSkillShelf / NovaDeviceProofs / NovaSelfMaintain /
     *  NovaAttach now delegate here. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xff))
        return sb.toString()
    }

    /** Hash of a distilled step list — the refine path's
     *  "same procedure?" test (§2.6: identical re-runs bump
     *  counters only, no version churn). */
    fun stepHash(steps: List<String>): String = sha256Hex(steps.joinToString("\n"))

    // ---------- SKILL.md parse / validate / serialise ----------

    private fun stripQuotes(v: String): String {
        val t = v.trim()
        if (t.length >= 2 && t.first() == '"' && t.last() == '"') {
            return t.substring(1, t.length - 1)
                .replace("\\\"", "\"").replace("\\\\", "\\")
        }
        if (t.length >= 2 && t.first() == '\'' && t.last() == '\'') {
            return t.substring(1, t.length - 1)
        }
        return t
    }

    private fun quoteValue(v: String): String =
        "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** Parse a YAML flow list `[a, b, "c, d"]` (commas inside
     *  quotes do not split). A non-bracket value parses as a
     *  one-element list of its scalar. */
    private fun parseFlowList(v: String): List<String> {
        val t = v.trim()
        if (!t.startsWith("[")) {
            val s = stripQuotes(t)
            return if (s.isEmpty()) emptyList() else listOf(s)
        }
        val inner = t.substring(1).substringBeforeLast("]")
        if (inner.isBlank()) return emptyList()
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        for (c in inner) {
            val q = quote
            when {
                q != null -> {
                    cur.append(c)
                    if (c == q) quote = null
                }
                c == '"' || c == '\'' -> {
                    quote = c
                    cur.append(c)
                }
                c == ',' -> {
                    val item = stripQuotes(cur.toString())
                    if (item.isNotEmpty()) out.add(item)
                    cur.setLength(0)
                }
                else -> cur.append(c)
            }
        }
        val last = stripQuotes(cur.toString())
        if (last.isNotEmpty()) out.add(last)
        return out
    }

    private fun flowItem(v: String): String {
        val t = v.replace("\n", " ").trim()
        return if (t.any { it in ",:[]#\"'" }) quoteValue(t) else t
    }

    private fun flowList(values: List<String>): String =
        values.joinToString(", ", prefix = "[", postfix = "]") { flowItem(it) }

    /**
     * LENIENT catalog parse for the bundled library (and for
     * reading learned files back): extract the Hermes fields
     * from the frontmatter subset the library actually uses —
     * scalars with optional surrounding quotes, flow lists
     * `[a, b]` and block lists (`- a` lines) for platforms /
     * tags / related_skills at any level, the nested
     * metadata.hermes map (its category, plus any nova_* keys —
     * legacy hyphenated nova-* keys are normalised to
     * underscores). Unknown keys and unknown nested blocks are
     * skipped, never fatal. Returns null iff name or
     * description is missing/unreadable (no opening/closing
     * `---`, or an empty name/description).
     */
    fun parseCatalog(text: String): SkillMeta? {
        val norm = text.removePrefix("\uFEFF").replace("\r\n", "\n")
        val lines = norm.split("\n")
        if (lines.isEmpty() || lines[0].trim() != "---") return null
        var close = -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") { close = i; break }
        }
        if (close < 0) return null

        var name: String? = null
        var description: String? = null
        var version = ""
        var author = ""
        var license = ""
        var platforms: List<String> = emptyList()
        var tagsHermes: List<String> = emptyList()
        var tagsTop: List<String> = emptyList()
        var relatedHermes: List<String> = emptyList()
        var relatedTop: List<String> = emptyList()
        var categoryHermes = ""
        var categoryTop = ""
        val metadata = LinkedHashMap<String, String>()

        // Block stack of (indent, kind): 1 = metadata, 2 = the
        // hermes map, 3 = any other block (contents skipped).
        val stack = ArrayList<Pair<Int, Int>>()
        var listTarget: String? = null
        var flowBuf: String? = null
        var flowApply: ((List<String>) -> Unit)? = null

        fun applyList(target: String, values: List<String>) {
            when (target) {
                "platforms" -> platforms = values
                "tagsHermes" -> tagsHermes = values
                "tagsTop" -> tagsTop = values
                "relatedHermes" -> relatedHermes = values
                "relatedTop" -> relatedTop = values
            }
        }

        for (i in 1 until close) {
            val raw = lines[i]
            val trimmed = raw.trim()
            val pendingFlow = flowBuf
            if (pendingFlow != null) {
                val joined = pendingFlow + " " + trimmed
                if (joined.contains("]")) {
                    flowApply?.invoke(parseFlowList(joined))
                    flowBuf = null
                    flowApply = null
                } else {
                    flowBuf = joined
                }
                continue
            }
            if (trimmed.isEmpty()) continue
            val indent = raw.length - raw.trimStart().length
            if (trimmed.startsWith("- ") || trimmed == "-") {
                val item = stripQuotes(trimmed.removePrefix("-").trim())
                if (item.isNotEmpty()) {
                    when (listTarget) {
                        "platforms" -> platforms = platforms + item
                        "tagsHermes" -> tagsHermes = tagsHermes + item
                        "tagsTop" -> tagsTop = tagsTop + item
                        "relatedHermes" -> relatedHermes = relatedHermes + item
                        "relatedTop" -> relatedTop = relatedTop + item
                    }
                }
                continue
            }
            val m = Regex("""^([A-Za-z0-9_-]+):\s*(.*)$""").find(trimmed) ?: continue
            val key = m.groupValues[1]
            val value = m.groupValues[2].trim()
            listTarget = null
            while (stack.isNotEmpty() && stack[stack.size - 1].first >= indent) {
                stack.removeAt(stack.size - 1)
            }
            val container = if (stack.isEmpty()) 0 else stack[stack.size - 1].second

            fun captureList(target: String) {
                when {
                    value.isEmpty() -> listTarget = target
                    value.startsWith("[") && !value.contains("]") -> {
                        flowBuf = value
                        flowApply = { v -> applyList(target, v) }
                    }
                    value.startsWith("[") -> applyList(target, parseFlowList(value))
                    else -> applyList(target, listOf(stripQuotes(value)))
                }
            }

            fun captureNova(rawKey: String) {
                val nk = rawKey.replace('-', '_')
                metadata[nk] = stripQuotes(value)
            }

            when (container) {
                0 -> when (key) {
                    "name" -> name = stripQuotes(value)
                    "description" -> description = stripQuotes(value)
                    "version" -> version = stripQuotes(value)
                    "license" -> license = stripQuotes(value)
                    "author" -> author = if (value.startsWith("[")) {
                        parseFlowList(value).joinToString(", ")
                    } else {
                        stripQuotes(value)
                    }
                    "platforms" -> captureList("platforms")
                    "tags" -> captureList("tagsTop")
                    "related_skills" -> captureList("relatedTop")
                    "category" -> categoryTop = stripQuotes(value)
                    "metadata" -> if (value.isEmpty()) stack.add(indent to 1)
                    else -> if (value.isEmpty()) stack.add(indent to 3)
                }
                1 -> when {
                    (key == "nova" || key == "hermes") && value.isEmpty() -> stack.add(indent to 2) // vc92 Lane G: nova is her block; hermes read as intake fallback only
                    key.startsWith("nova_") || key.startsWith("nova-") -> captureNova(key)
                    value.isEmpty() -> stack.add(indent to 3)
                    else -> Unit
                }
                2 -> when (key) {
                    "tags" -> captureList("tagsHermes")
                    "related_skills" -> captureList("relatedHermes")
                    "category" -> categoryHermes = stripQuotes(value)
                    else -> when {
                        key.startsWith("nova_") || key.startsWith("nova-") -> captureNova(key)
                        value.isEmpty() -> stack.add(indent to 3)
                        else -> Unit
                    }
                }
                else -> if (value.isEmpty()) stack.add(indent to 3)
            }
        }
        val n = name?.takeIf { it.isNotEmpty() } ?: return null
        val d = description?.takeIf { it.isNotEmpty() } ?: return null
        val body = lines.subList(close + 1, lines.size).joinToString("\n").trim()
        return SkillMeta(
            name = n,
            description = d,
            version = version,
            author = author,
            license = license,
            platforms = platforms,
            tags = tagsHermes.ifEmpty { tagsTop },
            relatedSkills = relatedHermes.ifEmpty { relatedTop },
            category = categoryHermes.ifEmpty { categoryTop },
            metadata = metadata,
            body = body
        )
    }

    /** agentskills.io / Hermes name rule: 1–64 chars, lowercase
     *  alnum + hyphens, no leading/trailing hyphen, no
     *  consecutive hyphens. */
    fun nameValid(name: String): Boolean {
        if (name.isEmpty() || name.length > 64) return false
        if (name.first() == '-' || name.last() == '-') return false
        if (name.contains("--")) return false
        return name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
    }

    private val SEMVER_RE = Regex("""^\d+\.\d+\.\d+$""")

    private val MARKETING_WORDS = listOf("powerful", "comprehensive", "seamless", "advanced")

    /**
     * STRICT hardline for skills Nova writes (the Hermes
     * authoring standards): name rule as [nameValid];
     * description 1–60 chars, one sentence, ends with '.', no
     * marketing words; version semver-shaped; author, license,
     * platforms and body all non-empty. Returns the fault list
     * (empty = authored-valid).
     */
    fun validateAuthored(meta: SkillMeta): List<String> {
        val faults = ArrayList<String>()
        if (!nameValid(meta.name)) faults.add("name is invalid")
        val d = meta.description
        if (d.isEmpty()) {
            faults.add("description is empty")
        } else {
            if (d.length > 60) faults.add("description exceeds 60 characters")
            if (!d.endsWith(".")) faults.add("description must end with '.'")
            if (d.dropLast(1).any { it == '.' || it == '!' || it == '?' }) {
                faults.add("description must be one sentence")
            }
            val low = d.lowercase(Locale.US)
            for (w in MARKETING_WORDS) {
                if (Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(low)) {
                    faults.add("description contains marketing word '$w'")
                }
            }
        }
        if (!SEMVER_RE.matches(meta.version)) faults.add("version is not semver-shaped")
        if (meta.author.isEmpty()) faults.add("author is empty")
        if (meta.license.isEmpty()) faults.add("license is empty")
        if (meta.platforms.isEmpty()) faults.add("platforms is empty")
        if (meta.body.isEmpty()) faults.add("body is empty")
        return faults
    }

    /** The Hermes "keep SKILL.md under 500 lines" guidance, as
     *  a warning flag — never a rejection. */
    fun bodyLineWarning(meta: SkillMeta): Boolean =
        meta.body.isNotEmpty() && meta.body.split("\n").size > 500

    /**
     * Slugify [title] into a valid skill name: lowercase,
     * non-alnum → hyphen, collapsed, trimmed, ≤64 chars
     * (truncated without a trailing hyphen). Collisions against
     * [existing] get -2, -3, … (the base is cut first so the
     * suffixed name still fits 64).
     */
    fun deriveName(title: String, existing: Set<String>): String {
        var slug = title.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        if (slug.isEmpty()) slug = "skill"
        if (slug.length > 64) slug = slug.substring(0, 64).trimEnd('-')
        if (slug.isEmpty()) slug = "skill"
        if (slug !in existing) return slug
        var n = 2
        while (true) {
            val suffix = "-$n"
            val base = if (slug.length + suffix.length > 64) {
                slug.substring(0, 64 - suffix.length).trimEnd('-')
            } else slug
            val candidate = base + suffix
            if (candidate !in existing) return candidate
            n++
        }
    }

    /** Patch-bump a semver string: "0.1.0" → "0.1.1",
     *  "1.2.9" → "1.2.10". Anything not semver-core-shaped is
     *  unparsable and restarts at "0.1.1". */
    fun bumpPatch(v: String): String {
        val t = v.trim()
        if (!SEMVER_RE.matches(t)) return "0.1.1"
        val parts = t.split(".")
        val major = parts[0].toIntOrNull() ?: return "0.1.1"
        val minor = parts[1].toIntOrNull() ?: return "0.1.1"
        val patch = parts[2].toIntOrNull() ?: return "0.1.1"
        return "$major.$minor.${patch + 1}"
    }

    /**
     * The full SKILL.md text in the exact authored shape:
     * frontmatter keys in the order name, description (quoted
     * iff it contains ':'), version, author, license,
     * platforms (flow list), then metadata: → hermes: → tags,
     * related_skills, then the nova_* keys (nova_source,
     * nova_stephash, nova_roster first, in that order, any
     * further keys after; an empty nova_roster is never
     * emitted). The category is NOT a frontmatter field — it
     * is the folder path.
     */
    fun serialise(meta: SkillMeta): String {
        val sb = StringBuilder()
        sb.append("---\n")
        sb.append("name: ").append(meta.name.replace("\n", " ")).append("\n")
        val desc = meta.description.replace("\n", " ")
        sb.append("description: ")
        if (desc.contains(":")) sb.append(quoteValue(desc)) else sb.append(desc)
        sb.append("\n")
        sb.append("version: ").append(meta.version.replace("\n", " ")).append("\n")
        sb.append("author: ").append(meta.author.replace("\n", " ")).append("\n")
        sb.append("license: ").append(meta.license.replace("\n", " ")).append("\n")
        sb.append("platforms: ").append(flowList(meta.platforms)).append("\n")
        sb.append("metadata:\n")
        sb.append("  nova:\n") // vc92 Lane G: skills she writes carry her own metadata block
        sb.append("    tags: ").append(flowList(meta.tags)).append("\n")
        sb.append("    related_skills: ").append(flowList(meta.relatedSkills)).append("\n")
        val orderedKeys = ArrayList<String>()
        for (k in listOf("nova_source", "nova_stephash", "nova_roster")) {
            if (meta.metadata.containsKey(k)) orderedKeys.add(k)
        }
        for (k in meta.metadata.keys) if (k !in orderedKeys) orderedKeys.add(k)
        for (k in orderedKeys) {
            val v = meta.metadata[k] ?: continue
            if (k == "nova_roster" && v.isEmpty()) continue
            sb.append("    ").append(k).append(": ").append(v.replace("\n", " ")).append("\n")
        }
        sb.append("---\n\n")
        sb.append(meta.body.trim()).append("\n")
        return sb.toString()
    }

    /**
     * Derive an authored description from a job [title]: one
     * sentence, ≤60 chars, ends with '.', word-boundary
     * truncated to fit. Sentence punctuation inside the title
     * is stripped and the hardline marketing words are dropped,
     * so the result passes [validateAuthored]'s description
     * rules by construction. Longer trigger phrasing belongs
     * in the body's ## When to Use, not here.
     */
    fun deriveDescription(title: String): String {
        val words = title.replace(Regex("\\s+"), " ").trim()
            .split(" ")
            .map { it.replace(".", "").replace("!", "").replace("?", "").trim(',', ';') }
            .filter { it.isNotEmpty() && it.lowercase(Locale.US) !in MARKETING_WORDS }
        if (words.isEmpty()) return "Reusable procedure learned from a job."
        val sb = StringBuilder()
        for (w in words) {
            val next = if (sb.isEmpty()) w else sb.toString() + " " + w
            if (next.length + 1 <= 60) {
                sb.append(if (sb.isEmpty()) "" else " ").append(w)
            } else {
                break
            }
        }
        if (sb.isEmpty()) {
            // A single word longer than the cap: hard-truncate
            // it (there is no word boundary to honour).
            return words[0].substring(0, 59) + "."
        }
        val sentence = sb.toString().replaceFirstChar { c ->
            if (c.isLowerCase()) c.titlecase(Locale.US) else c.toString()
        }
        return sentence + "."
    }

    /** Tags for an authored skill: up to 5 title tokens,
     *  Title-Cased (the Hermes short/descriptive tag shape). */
    fun deriveTags(title: String): List<String> {
        val tags = tokens(title).take(5).map { w ->
            w.replaceFirstChar { c ->
                if (c.isLowerCase()) c.titlecase(Locale.US) else c.toString()
            }
        }
        return if (tags.isEmpty()) listOf("Learned") else tags
    }

    /** Platforms for an authored skill (format rule K):
     *  [android] normally; [android, linux] when the
     *  procedure's steps drive her Linux shell — detected by
     *  a step mentioning linux, terminal or shell. */
    fun platformsForSteps(steps: List<String>): List<String> {
        val text = steps.joinToString("\n").lowercase(Locale.US)
        return if (text.contains("linux") || text.contains("terminal") ||
            text.contains("shell")
        ) {
            listOf("android", "linux")
        } else {
            listOf("android")
        }
    }

    /** related_skills at write time: only names already in the
     *  catalog survive; unresolvable entries are dropped,
     *  order preserved, duplicates removed. */
    fun resolveRelated(names: List<String>, catalogNames: Set<String>): List<String> =
        names.filter { it in catalogNames }.distinct()

    /**
     * The distilled body in the Hermes modern section order:
     * "# <Title> Skill", a 2–3 sentence intro, ## When to Use
     * (bulleted triggers), ## Prerequisites ONLY when the
     * procedure needs specific tools/keys (detected from the
     * step text: a shell/Linux session, an API key), ##
     * Procedure (numbered steps), ## Pitfalls, ## Verification
     * (the expected result). No ## Steps, no ## Revisions.
     */
    fun distilBody(
        title: String,
        steps: List<String>,
        expected: String
    ): String {
        val cleanTitle = title.replace("\n", " ").replace("\"", "'").trim()
            .ifEmpty { "Untitled job" }
        val sb = StringBuilder()
        sb.append("# ").append(cleanTitle).append(" Skill\n\n")
        sb.append("This skill captures the procedure Nova used for '")
            .append(cleanTitle)
            .append("' so the same job can be repeated the same way. ")
        sb.append("It was distilled from a completed job, not written from theory. ")
        sb.append("Follow the procedure in order, then check the result against Verification.\n\n")
        sb.append("## When to Use\n")
        sb.append("- When the user asks for: ")
            .append(
                cleanTitle.replaceFirstChar { c ->
                    if (c.isUpperCase()) c.lowercase(Locale.US) else c.toString()
                }
            )
            .append("\n")
        val keys = tokens(cleanTitle).take(6)
        if (keys.isNotEmpty()) {
            sb.append("- When the job mentions: ").append(keys.joinToString(", ")).append("\n")
        }
        sb.append("- When a similar job has succeeded with this procedure before.\n")
        val stepText = steps.joinToString("\n").lowercase(Locale.US)
        val prereqs = ArrayList<String>()
        if (stepText.contains("linux")) {
            prereqs.add("Her Linux shell, set up inside Nova.")
        } else if (stepText.contains("terminal") || stepText.contains("shell")) {
            prereqs.add("A terminal or shell session on the device.")
        }
        if (stepText.contains("api key") || stepText.contains("api-key")) {
            prereqs.add("The API key the procedure calls for, entered in Settings.")
        }
        if (prereqs.isNotEmpty()) {
            sb.append("\n## Prerequisites\n")
            for (p in prereqs) sb.append("- ").append(p).append("\n")
        }
        sb.append("\n## Procedure\n")
        if (steps.isEmpty()) {
            sb.append("1. No tool steps were recorded for the original job — ")
                .append("reconstruct the procedure from the intro above and verify ")
                .append("against the expected result.\n")
        } else {
            steps.forEachIndexed { i, s ->
                sb.append(i + 1).append(". ").append(s.replace("\n", " ").trim()).append("\n")
            }
        }
        sb.append("\n## Pitfalls\n")
        sb.append("- Captured from one successful run: if the screen, site or files ")
            .append("have changed since, re-check each step before trusting it.\n")
        sb.append("\n## Verification\n")
        if (expected.isNotBlank()) {
            sb.append(expected.trim()).append("\n")
        } else {
            sb.append("The job's requested result is present and matches what the user asked for.\n")
        }
        return sb.toString().trim()
    }

    /** Append [line] as a bullet at the end of the body's
     *  ## Pitfalls section (the section is created at the end
     *  of the body when absent). The caution path's patch —
     *  no version bump. */
    fun appendPitfall(body: String, line: String): String {
        val idx = body.indexOf("## Pitfalls")
        if (idx < 0) {
            return body.trimEnd() + "\n\n## Pitfalls\n" + line + "\n"
        }
        val next = body.indexOf("\n## ", idx + 1)
        return if (next < 0) {
            body.trimEnd() + "\n" + line + "\n"
        } else {
            body.substring(0, next).trimEnd() + "\n" + line + "\n" + body.substring(next + 1)
        }.trim()
    }

    // ---------- scoring / selection (mirrors NovaRoster) ----------

    private val STOPWORDS = setOf(
        "a", "an", "the", "me", "my", "this", "that", "for", "to", "of",
        "in", "on", "and", "or", "with", "please", "can", "you", "i"
    )

    /** Lowercase word tokens, light-stemmed — mirrors
     *  NovaRoster.tokens exactly (same stopwords, same stem). */
    fun tokens(text: String): Set<String> =
        text.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && it !in STOPWORDS }
            .map { w -> if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w }
            .toSet()

    /** A job token hits a field word on equality or prefix
     *  (build ~ builder) — NovaRoster.hits, verbatim rule. */
    private fun hits(token: String, fieldWords: Set<String>): Boolean =
        fieldWords.any { it == token || (token.length >= 4 && it.startsWith(token)) }

    /**
     * Score [jobText] against each record's name + description
     * with the roster's weights: name word 6, description word
     * 2, full-name phrase bonus 12; ties by name. Score-0
     * records are dropped, as in NovaRoster.candidates.
     */
    fun candidates(jobText: String, records: List<Record>, limit: Int = 5): List<Scored> {
        val jobTokens = tokens(jobText)
        if (jobTokens.isEmpty() || records.isEmpty()) return emptyList()
        val jobLow = jobText.lowercase(Locale.US)
        val scored = records.map { r ->
            val nameWords = tokens(r.name)
            val descWords = tokens(r.description)
            var score = 0
            for (t in jobTokens) {
                if (hits(t, nameWords)) score += 6
                if (hits(t, descWords)) score += 2
            }
            val nameLow = r.name.lowercase(Locale.US)
            if (jobLow.contains(nameLow) || jobLow.contains(nameLow.replace('-', ' '))) {
                score += 12
            }
            Scored(r, score)
        }.filter { it.score > 0 }
        return scored.sortedWith(
            compareByDescending<Scored> { it.score }.thenBy { it.record.name }
        ).take(limit)
    }

    /**
     * Pick a learned skill's category: token-score the job
     * text + title against each category in [CATEGORIES] (the
     * category's hyphen-split words, the same stem/prefix hit
     * rule as scoring). Best score wins; a tie for best, or no
     * hit at all, falls back to "personal".
     */
    fun pickCategory(jobText: String, title: String): String {
        val jobTokens = tokens(jobText + " " + title)
        if (jobTokens.isEmpty()) return "personal"
        var best = 0
        var bestCat: String? = null
        var tied = false
        for (cat in CATEGORIES) {
            val catTokens = tokens(cat.replace('-', ' '))
            var score = 0
            for (t in jobTokens) {
                if (hits(t, catTokens)) score++
            }
            if (score > best) {
                best = score
                bestCat = cat
                tied = false
            } else if (score == best && score > 0) {
                tied = true
            }
        }
        return if (bestCat != null && !tied) bestCat else "personal"
    }

    // ---------- prompt blocks ----------

    /**
     * Level-1 index block: "Skills available:" then the
     * catalog grouped by category — for each category (sorted
     * A–Z) a "<category>:" line, then "  - <name>:
     * <description>" lines (records sorted by name within the
     * category; learned and library merged). A record with no
     * known category groups under "personal". Whole block
     * capped at [cap] with a counted overflow line — a skill
     * is never truncated mid-name, a category header is never
     * printed without at least one of its skills, and the
     * overflow counts skills only.
     */
    fun indexBlock(records: List<Record>, cap: Int = INDEX_CAP): String {
        if (records.isEmpty()) return ""
        val groups = records.groupBy { it.category.ifEmpty { "personal" } }
        val out = StringBuilder("Skills available:")
        var included = 0
        var pendingHeader: String? = null
        outer@ for (cat in groups.keys.sorted()) {
            pendingHeader = "$cat:"
            for (r in groups[cat]!!.sortedBy { it.name }) {
                val line = "  - ${r.name}: ${r.description.replace("\n", " ")}"
                val remainingAfter = records.size - included - 1
                val overflow = if (remainingAfter > 0) {
                    "\n… and $remainingAfter more skills on file"
                } else {
                    ""
                }
                val add = (if (pendingHeader != null) "\n$pendingHeader" else "") + "\n" + line
                if (out.length + add.length + overflow.length <= cap) {
                    out.append(add)
                    pendingHeader = null
                    included++
                } else {
                    break@outer
                }
            }
        }
        val overflow = records.size - included
        if (overflow > 0) {
            val tail = "\n… and $overflow more skills on file"
            if (out.length + tail.length <= cap || included == 0) out.append(tail)
        }
        return out.toString()
    }

    /**
     * Level-2 consult block: the skill's body under a header
     * stating it governs alongside her playbook and Nova
     * Systems outranks it on conflict. The body is capped at
     * [cap] with the roster-style in-text truncation notice —
     * never a silent trim.
     */
    fun consultBlock(rec: Record, body: String, cap: Int = CONSULT_CAP): String {
        val capped = if (body.length > cap) {
            body.substring(0, cap) +
                "\n[The skill continues past what this turn carries — the steps above are the working procedure.]"
        } else {
            body
        }
        return "SKILL — ${rec.name}: this procedure governs this job alongside your playbook. " +
            "If it disagrees with Nova Systems, Nova Systems wins — follow the book and note the disagreement. " +
            "Skill bookkeeping is internal machinery: never append a skills report — no 'Skills used' or 'Skills not used' list — to a reply.\n\n" +
            capped
    }
}

/**
 * NovaSkillsStore — the Android glue for the learning loop:
 * the store index, the on-disk Hermes folders, the settlement
 * hook, the consult/attach prompt legs, and the /skills doors'
 * backend. Android imports live here and in the file header
 * only; [NovaSkills] above never names an Android type.
 *
 * Degraded operation (the noteCtx law): every entry point works
 * when no Context was ever noted — learned-store paths run off
 * NovaStore alone, library bodies/index skip silently, and
 * Tier 2 polish skips. Nothing here throws at its caller.
 */
object NovaSkillsStore {

    @Volatile private var appCtx: Context? = null

    /** Note the live Context (application context kept). Called
     *  by the wiring at startup; safe to call again. */
    fun noteCtx(ctx: Context) {
        appCtx = ctx.applicationContext ?: ctx
    }

    /** The skill whose body rode the current/last job's prompt,
     *  consumed at settlement for the uses/successes counters. */
    @Volatile private var lastConsulted: String? = null

    /** One settled turn, stashed for the /skills learn door. */
    private data class Turn(
        val userText: String,
        val steps: List<String>,
        val replyText: String?,
        val completed: Boolean,
        val rosterSlug: String?
    )

    @Volatile private var lastTurn: Turn? = null
    @Volatile private var lastTurnDistilled: Boolean = false

    private val lock = Any()

    // ---------- time ----------

    private fun nowIso(): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    /** The yyyy-MM-dd (UTC) date part, for Pitfalls lines. */
    private fun today(): String = nowIso().substring(0, 10)

    private fun snippet(userText: String): String = userText.take(80)

    // ---------- paths ----------

    private fun partitionDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    private fun skillsDir(): File? = partitionDir()?.let { File(it, "skills") }
    private fun trashDir(): File? = partitionDir()?.let { File(it, "skills-trash") }

    /** The Hermes folder for a learned skill:
     *  skills/<category>/<name> (a blank category keeps the
     *  legacy flat skills/<name> shape). */
    private fun skillDir(category: String, name: String): File? =
        skillsDir()?.let { base ->
            if (category.isEmpty()) File(base, name) else File(File(base, category), name)
        }

    private fun skillFile(category: String, name: String): File? =
        skillDir(category, name)?.let { File(it, "SKILL.md") }

    /** Find a learned skill's folder by name alone, whatever
     *  category folder holds it (also finds legacy flat
     *  folders). Null when no folder with a SKILL.md exists. */
    private fun findSkillDir(name: String): File? {
        val base = skillsDir() ?: return null
        if (!base.exists()) return null
        val flat = File(base, name)
        if (File(flat, "SKILL.md").exists()) return flat
        val cats = base.listFiles { f -> f.isDirectory } ?: return null
        for (cat in cats) {
            val d = File(cat, name)
            if (File(d, "SKILL.md").exists()) return d
        }
        return null
    }

    /** The live SKILL.md file for [rec]: its category path
     *  when that file exists, else wherever the folder
     *  actually sits (records whose category was never
     *  recorded still resolve). */
    private fun skillFileFor(rec: NovaSkills.Record): File? {
        val byCategory = skillFile(rec.category, rec.name)
        if (byCategory != null && byCategory.exists()) return byCategory
        return findSkillDir(rec.name)?.let { File(it, "SKILL.md") } ?: byCategory
    }

    // ---------- index (store root "skills") ----------

    private fun recordToJson(r: NovaSkills.Record): JSONObject = JSONObject()
        .put("name", r.name)
        .put("description", r.description)
        .put("source", r.source)
        .put("category", r.category)
        .put("rosterSlug", r.rosterSlug)
        .put("version", r.version)
        .put("uses", r.uses)
        .put("successes", r.successes)
        .put("createdAt", r.createdAt)
        .put("updatedAt", r.updatedAt)
        .put("bodySha256", r.bodySha256)
        .put("bodyChars", r.bodyChars)

    private fun recordFromJson(o: JSONObject): NovaSkills.Record {
        // Legacy w1 records stored version as an Int; that
        // counter had no semver meaning, so it migrates to the
        // authored start version (its first patch bumps it).
        val version = when (val v = o.opt("version")) {
            is String -> v.ifEmpty { NovaSkills.DEFAULT_VERSION }
            else -> NovaSkills.DEFAULT_VERSION
        }
        return NovaSkills.Record(
            name = o.optString("name", ""),
            description = o.optString("description", ""),
            source = o.optString("source", "learned"),
            category = o.optString("category", ""),
            rosterSlug = o.optString("rosterSlug", ""),
            version = version,
            uses = o.optInt("uses", 0),
            successes = o.optInt("successes", 0),
            createdAt = o.optString("createdAt", ""),
            updatedAt = o.optString("updatedAt", ""),
            bodySha256 = o.optString("bodySha256", ""),
            bodyChars = o.optInt("bodyChars", 0)
        )
    }

    private fun indexArray(): JSONArray {
        val root = NovaStore.root()
        return root.optJSONArray("skills") ?: JSONArray().also { root.put("skills", it) }
    }

    /** Learned records only — everything the index holds (the
     *  library class is walked from assets, never indexed). */
    private fun learnedRecords(): List<NovaSkills.Record> {
        return try {
            val arr = indexArray()
            val out = ArrayList<NovaSkills.Record>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val r = recordFromJson(o)
                if (r.name.isNotEmpty()) out.add(r)
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeIndex(records: List<NovaSkills.Record>) {
        val arr = JSONArray()
        for (r in records) arr.put(recordToJson(r))
        NovaStore.root().put("skills", arr)
    }

    private fun upsertRecord(rec: NovaSkills.Record, saveNow: Boolean) {
        synchronized(lock) {
            val list = learnedRecords().toMutableList()
            val idx = list.indexOfFirst { it.name == rec.name }
            if (idx >= 0) list[idx] = rec else list.add(rec)
            writeIndex(list)
        }
        if (saveNow) NovaStore.saveNow() else NovaStore.saveSoon()
    }

    private fun removeRecord(name: String) {
        synchronized(lock) {
            writeIndex(learnedRecords().filter { it.name != name })
        }
        NovaStore.saveNow()
    }

    private fun bumpCounters(name: String, success: Boolean) {
        synchronized(lock) {
            val list = learnedRecords().toMutableList()
            val idx = list.indexOfFirst { it.name == name }
            if (idx < 0) return
            val r = list[idx]
            list[idx] = r.copy(
                uses = r.uses + 1,
                successes = r.successes + if (success) 1 else 0
            )
            writeIndex(list)
        }
        NovaStore.saveSoon()
    }

    // ---------- library (bundled assets) ----------

    private fun assetTextOrNull(path: String): String? {
        val ctx = appCtx ?: return null
        return try {
            ctx.assets.open(path).bufferedReader(Charsets.UTF_8).readText()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Library records from the app assets: walk
     * skills/<category>/<name>/SKILL.md via AssetManager.list,
     * parseCatalog each file; the record's category is the
     * path segment. Files that do not parse are skipped. On
     * host / no-assets this is empty — the catalog is then
     * learned-only (honest degrade).
     */
    private fun libraryRecords(): List<NovaSkills.Record> {
        val ctx = appCtx ?: return emptyList()
        return try {
            val out = ArrayList<NovaSkills.Record>()
            // vc87 UNION EXTENSION (recorded in the vc87 fence):
            // the shipped library lives under TWO asset roots —
            // the bundled categories at skills/<category>/<skill>
            // and the optional set at
            // optional-skills/<category>/<skill> (the Hermes
            // layout vc77 shipped byte-exact). The vc84 store's
            // original scan walked only the first root and would
            // have seen 51 of the 192 shipped skills; both roots
            // are scanned here, same record shape.
            // vc92 Lane G (owner disposition order 2026-11-19 01:06 EST): ONE library —
            // the optional-skills root is gone; every runnable skill ships under skills/.
            for (root in listOf("skills")) {
            val categories = ctx.assets.list(root) ?: continue
            for (category in categories) {
                val names = try {
                    ctx.assets.list("$root/$category")
                } catch (e: Exception) {
                    null
                } ?: continue
                for (skillName in names) {
                    val text = assetTextOrNull("$root/$category/$skillName/SKILL.md")
                        ?: continue
                    val meta = NovaSkills.parseCatalog(text) ?: continue
                    out.add(
                        NovaSkills.Record(
                            name = meta.name,
                            description = meta.description,
                            source = "library",
                            category = category,
                            rosterSlug = meta.metadata["nova_roster"] ?: "",
                            version = meta.version,
                            uses = 0,
                            successes = 0,
                            createdAt = "",
                            updatedAt = "",
                            bodySha256 = NovaSkills.sha256Hex(text),
                            bodyChars = text.length
                        )
                    )
                }
            }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------- catalog ----------

    /** The one catalog view: learned (index) + library
     *  (assets). A learned skill supersedes a library skill of
     *  the same name. */
    fun catalog(): List<NovaSkills.Record> {
        val learned = learnedRecords()
        val learnedNames = learned.map { it.name }.toSet()
        val library = libraryRecords().filter { it.name !in learnedNames }
        return learned + library
    }

    /** The markdown body of a full SKILL.md text: the parsed
     *  body when it parses, else the text past its frontmatter,
     *  else the text itself. */
    private fun bodyOf(fullText: String): String {
        NovaSkills.parseCatalog(fullText)?.let { return it.body }
        val norm = fullText.replace("\r\n", "\n")
        if (norm.startsWith("---")) {
            val end = norm.indexOf("\n---", 3)
            if (end >= 0) {
                val rest = norm.substring(end + 4)
                return rest.trim()
            }
        }
        return fullText
    }

    /** The asset path of a library record's SKILL.md. */
    private fun libraryPath(rec: NovaSkills.Record): String =
        "skills/${rec.category}/${rec.name}/SKILL.md"

    /** Full stored text (frontmatter + body), or null. */
    private fun fullTextOf(rec: NovaSkills.Record): String? {
        return if (rec.source == "library") {
            assetTextOrNull(libraryPath(rec))
        } else {
            try {
                skillFileFor(rec)?.takeIf { it.exists() }?.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Body text for a record: learned → the SKILL.md file's
     * body; library → the asset text via [loader] (falling
     * back to the noted Context's assets), body past its
     * frontmatter.
     */
    fun catalogBody(rec: NovaSkills.Record, loader: (String) -> String?): String? {
        return try {
            if (rec.source == "library") {
                val text = loader(libraryPath(rec))
                    ?: assetTextOrNull(libraryPath(rec)) ?: return null
                bodyOf(text)
            } else {
                val text = skillFileFor(rec)?.takeIf { it.exists() }
                    ?.readText(Charsets.UTF_8) ?: return null
                bodyOf(text)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Level-1 index block over the whole catalog. */
    fun indexBlock(): String = try {
        NovaSkills.indexBlock(catalog())
    } catch (e: Exception) {
        ""
    }

    // ---------- consult (Level 2, job start) ----------

    /**
     * The skills consult hook: score the job against the
     * catalog; the top skill at or above CONSULT_MIN_SCORE has
     * its body ride the prompt (capped by consultBlock), the
     * load is journalled and the name stashed for settlement's
     * counters. Any failure returns "" — a normal turn, never a
     * broken chat (the roster-hook degrade discipline).
     */
    fun consult(jobText: String): String {
        return try {
            val top = NovaSkills.candidates(jobText, catalog()).firstOrNull() ?: return ""
            if (top.score < NovaSkills.CONSULT_MIN_SCORE) return ""
            val body = catalogBody(top.record) { p -> assetTextOrNull(p) } ?: return ""
            if (body.isBlank()) return ""
            lastConsulted = top.record.name
            NovaJournal.write(
                "skills", "consult",
                "${top.record.name} for job \"${snippet(jobText)}\" (score ${top.score})"
            )
            NovaSkills.consultBlock(top.record, body)
        } catch (e: Exception) {
            ""
        }
    }

    // ---------- roster attach ----------

    /**
     * What specialist [slug] has learned, for the roster block:
     * its core skill's body first, then up to 2 topic skills
     * matched to [jobText], combined cap ATTACH_CAP under the
     * learned-from-your-jobs header. "" when the specialist has
     * learned nothing — no empty claim.
     */
    fun attachForRoster(slug: String, jobText: String): String {
        return try {
            val mine = catalog().filter { it.rosterSlug == slug }
            if (mine.isEmpty()) return ""
            val coreName = "$slug-learned-core"
            val core = mine.firstOrNull { it.name == coreName }
            val topics = NovaSkills.candidates(jobText, mine.filter { it.name != coreName }, limit = 2)
                .map { it.record }
            val ordered = listOfNotNull(core) + topics
            if (ordered.isEmpty()) return ""
            val header = "What you (this specialist) have learned from your earlier jobs:"
            val sb = StringBuilder(header)
            val loaded = ArrayList<String>()
            for (rec in ordered) {
                val body = catalogBody(rec) { p -> assetTextOrNull(p) } ?: continue
                if (body.isBlank()) continue
                val section = "\n\n--- ${rec.name} ---\n$body"
                if (sb.length + section.length <= NovaSkills.ATTACH_CAP) {
                    sb.append(section)
                } else {
                    val room = NovaSkills.ATTACH_CAP - sb.length -
                        "\n\n--- ${rec.name} ---\n".length
                    if (room > 200) {
                        sb.append("\n\n--- ${rec.name} ---\n")
                        sb.append(body.substring(0, room))
                        sb.append("\n[This learned skill continues past what this turn carries.]")
                    } else {
                        continue
                    }
                }
                loaded.add(rec.name)
            }
            if (loaded.isEmpty()) return ""
            NovaJournal.write(
                "skills", "roster-load",
                "$slug: ${loaded.joinToString(", ")} for job \"${snippet(jobText)}\""
            )
            sb.toString()
        } catch (e: Exception) {
            ""
        }
    }

    // ---------- settlement ----------

    /**
     * The settlement hook: called from the turn's finally
     * settlement with the turn's record. Stashes the turn for
     * the /skills learn door, settles the consulted skill's
     * counters, takes the caution path on a failed turn, and —
     * past the distil gate — distils on a daemon thread so
     * settlement is never delayed. Never throws.
     */
    fun onTurnSettled(
        userText: String,
        steps: List<String>,
        replyText: String?,
        completed: Boolean,
        rosterSlug: String?
    ) {
        try {
            val turn = Turn(userText, steps, replyText, completed, rosterSlug)
            lastTurn = turn
            lastTurnDistilled = false
            val consulted = lastConsulted
            lastConsulted = null
            val t = Thread {
                try {
                    synchronized(lock) {
                        if (consulted != null) bumpCounters(consulted, success = completed)
                        settleWork(turn, consulted)
                    }
                } catch (e: Exception) {
                    // Learning never takes a settled turn down.
                }
            }
            t.isDaemon = true
            t.name = "nova-skills-distil"
            t.start()
        } catch (e: Exception) {
            // Never throws.
        }
    }

    /** The daemon-thread half of settlement (already under
     *  [lock], counters already settled by the caller). */
    private fun settleWork(turn: Turn, consulted: String?) {
        // Caution path: a failed turn teaches no procedure; it
        // may warn one matched learned skill.
        if (!turn.completed && turn.steps.isNotEmpty()) {
            val best = NovaSkills.candidates(turn.userText, learnedRecords()).firstOrNull()
            if (best != null && best.score >= NovaSkills.REFINE_MIN_SCORE &&
                best.record.source == "learned"
            ) {
                appendCaution(best.record)
            }
            return
        }
        // Distil gate: completed AND (did work OR ran under a
        // specialist). Plain chat produces no skill.
        if (!(turn.completed && (turn.steps.isNotEmpty() || turn.rosterSlug != null))) return
        val outcome = distil(turn, force = false)
        if (outcome.attempted) lastTurnDistilled = true
    }

    /** The failure-caution patch: append a dated bullet under
     *  the body's ## Pitfalls section and rewrite the file in
     *  place — no version bump, no counter change beyond the
     *  body hash/chars refresh. */
    private fun appendCaution(rec: NovaSkills.Record) {
        try {
            val f = skillFileFor(rec) ?: return
            if (!f.exists()) return
            val text = f.readText(Charsets.UTF_8)
            val meta = NovaSkills.parseCatalog(text) ?: return
            val line = "- (${today()}): caution — a later attempt at a similar job " +
                "did not complete; check the journal before trusting every step."
            val newBody = NovaSkills.appendPitfall(meta.body, line)
            // Fallbacks keep a legacy (pre-Hermes) file writable
            // in the new shape rather than emitting empty fields.
            val newText = NovaSkills.serialise(
                meta.copy(
                    body = newBody,
                    version = meta.version.ifEmpty { rec.version },
                    author = meta.author.ifEmpty { NovaSkills.AUTHORED_AUTHOR },
                    license = meta.license.ifEmpty { NovaSkills.AUTHORED_LICENSE },
                    platforms = meta.platforms.ifEmpty { listOf("android") },
                    metadata = run {
                        val m = LinkedHashMap<String, String>()
                        if (meta.metadata.isEmpty()) {
                            m["nova_source"] = "learned"
                            if (rec.rosterSlug.isNotEmpty()) m["nova_roster"] = rec.rosterSlug
                        } else {
                            m.putAll(meta.metadata)
                        }
                        m["nova_creator"] = NovaSkills.CREATOR_CREDIT
                        m
                    }
                )
            )
            f.writeText(newText, Charsets.UTF_8)
            upsertRecord(
                rec.copy(
                    bodySha256 = NovaSkills.sha256Hex(newText),
                    bodyChars = newText.length
                ),
                saveNow = false
            )
            NovaJournal.write("skills", "caution", rec.name)
        } catch (e: Exception) {
            // A caution that cannot be written is skipped, never fatal.
        }
    }

    private fun titleOf(body: String, fallback: String): String {
        for (line in body.split("\n")) {
            val t = line.trim()
            if (t.startsWith("# ")) {
                return t.removePrefix("# ").removeSuffix(" Skill").trim()
                    .ifEmpty { fallback }
            }
        }
        return fallback
    }

    private data class DistilOutcome(val attempted: Boolean, val line: String)

    /**
     * Distil one settled turn into a create or a patch.
     * [force] (the /skills learn door) bypasses the settlement
     * gate only — the secret refusal, the catalogue cap and the
     * body cap always apply. Returns the outcome line the door
     * reports.
     */
    private fun distil(turn: Turn, force: Boolean): DistilOutcome {
        val jobSnippet = snippet(turn.userText)
        val expected = turn.replyText
            ?.trim()
            ?.split(Regex("\n\\s*\n"))
            ?.lastOrNull()?.trim()?.take(800) ?: ""
        val stepsText = turn.steps.joinToString("\n")

        // Secret refusal: a body containing a scanned secret is
        // refused and journalled, never stored.
        val scan = NovaSecrets.scan(stepsText + "\n" + expected)
        if (scan.findings.isNotEmpty()) {
            val detectors = scan.findings.joinToString(", ") { it.detector }
            NovaJournal.write(
                "skills", "refuse",
                "refused to distil job \"$jobSnippet\": secret-shaped content ($detectors)"
            )
            return DistilOutcome(
                true,
                "Refused: that job's steps look like they contain a secret, so I didn't store them as a skill."
            )
        }

        val allLearned = learnedRecords()
        val pool = if (turn.rosterSlug != null) {
            val scoped = allLearned.filter { it.rosterSlug == turn.rosterSlug }
            if (scoped.isNotEmpty()) scoped else allLearned
        } else {
            allLearned
        }
        val best = NovaSkills.candidates(turn.userText, pool).firstOrNull()

        if (best != null && best.score >= NovaSkills.REFINE_MIN_SCORE &&
            best.record.source == "learned"
        ) {
            return refine(turn, best.record, expected, jobSnippet)
        }
        return create(turn, expected, jobSnippet, allLearned)
    }

    /** The skill_manage "patch" action: rewrite the matched
     *  learned skill from the new run, patch-bumping its
     *  version; the outgoing file is preserved beside the live
     *  one as SKILL.v<previous-version>.md (last 3 kept). An
     *  identical procedure (same step hash) bumps counters
     *  only — no version churn. */
    private fun refine(
        turn: Turn,
        rec: NovaSkills.Record,
        expected: String,
        jobSnippet: String
    ): DistilOutcome {
        val f = skillFileFor(rec)
            ?: return DistilOutcome(true, "Refused: skill ${rec.name} has no readable body to refine.")
        val existingText = try {
            if (f.exists()) f.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            null
        } ?: return DistilOutcome(true, "Refused: skill ${rec.name} has no readable body to refine.")
        val meta = NovaSkills.parseCatalog(existingText)
            ?: return DistilOutcome(true, "Refused: skill ${rec.name} no longer parses, so I left it untouched.")

        val newHash = NovaSkills.stepHash(turn.steps)
        val oldHash = meta.metadata["nova_stephash"] ?: ""
        if (oldHash.isNotEmpty() && newHash == oldHash) {
            bumpCounters(rec.name, success = true)
            NovaJournal.write(
                "skills", "patch",
                "${rec.name}: same procedure re-run for job \"$jobSnippet\" (skill_manage patch) — counters only"
            )
            return DistilOutcome(true, "Skill ${rec.name} already covers this procedure — noted another success.")
        }

        val newVersion = NovaSkills.bumpPatch(rec.version.ifEmpty { meta.version })
        val specialistSuffix = if (turn.rosterSlug != null) {
            " — under specialist ${turn.rosterSlug}"
        } else {
            ""
        }
        val title = titleOf(
            meta.body,
            turn.userText.trim().split(Regex("\\s+")).take(8).joinToString(" ")
        )
        val newBody = NovaSkills.distilBody(title, turn.steps, expected)
        if (newBody.length > NovaSkills.MAX_BODY_CHARS) {
            NovaJournal.write(
                "skills", "refuse",
                "refused to patch ${rec.name}: distilled body over ${NovaSkills.MAX_BODY_CHARS} chars"
            )
            return DistilOutcome(true, "Refused: the refined ${rec.name} would be too large to store.")
        }
        // The description survives a patch only if it already
        // meets the authored hardline; a legacy long description
        // is re-derived from the title instead.
        val newDescription = meta.description.takeIf { desc ->
            NovaSkills.validateAuthored(meta.copy(description = desc))
                .none { it.startsWith("description") }
        } ?: NovaSkills.deriveDescription(title)
        val newMetadata = LinkedHashMap<String, String>()
        newMetadata["nova_source"] = "learned"
        newMetadata["nova_creator"] = NovaSkills.CREATOR_CREDIT
        newMetadata["nova_stephash"] = newHash
        val roster = rec.rosterSlug.ifEmpty { turn.rosterSlug ?: "" }
        if (roster.isNotEmpty()) newMetadata["nova_roster"] = roster
        val catalogNames = catalog().map { it.name }.toSet() - rec.name
        val newMeta = NovaSkills.SkillMeta(
            name = rec.name,
            description = newDescription,
            version = newVersion,
            author = meta.author.ifEmpty { NovaSkills.AUTHORED_AUTHOR },
            license = meta.license.ifEmpty { NovaSkills.AUTHORED_LICENSE },
            platforms = NovaSkills.platformsForSteps(turn.steps),
            tags = meta.tags,
            relatedSkills = NovaSkills.resolveRelated(meta.relatedSkills, catalogNames),
            category = rec.category,
            metadata = newMetadata,
            body = newBody
        )
        val faults = NovaSkills.validateAuthored(newMeta)
        if (faults.isNotEmpty()) {
            NovaJournal.write(
                "skills", "refuse",
                "refused to patch ${rec.name}: authored draft failed validation (${faults.joinToString("; ")})"
            )
            return DistilOutcome(true, "Refused: the refined ${rec.name} failed the authoring checks, so I left it untouched.")
        }

        // Preserve the outgoing body beside the live file; keep
        // the last 3 version files.
        try {
            val dir = f.parentFile
            if (dir != null) {
                val prevVersion = rec.version.ifEmpty { meta.version }
                    .ifEmpty { NovaSkills.DEFAULT_VERSION }
                File(dir, "SKILL.v$prevVersion.md").writeText(existingText, Charsets.UTF_8)
                val versions = dir.listFiles { file ->
                    file.name.startsWith("SKILL.v") && file.name.endsWith(".md") &&
                        file.name != "SKILL.md"
                }?.sortedWith { a, b ->
                    compareSemver(versionOfBackup(b.name), versionOfBackup(a.name))
                } ?: emptyList()
                for (extra in versions.drop(3)) extra.delete()
            }
        } catch (e: Exception) {
            // Preservation failing never blocks the patch; the
            // journal line below still records the version move.
        }

        val now = nowIso()
        val newText = NovaSkills.serialise(newMeta)
        try {
            f.writeText(newText, Charsets.UTF_8)
        } catch (e: Exception) {
            return DistilOutcome(true, "Refused: couldn't write skill ${rec.name} (${e.message}).")
        }
        var updated = rec.copy(
            description = newDescription,
            version = newVersion,
            updatedAt = now,
            bodySha256 = NovaSkills.sha256Hex(newText),
            bodyChars = newText.length
        )
        upsertRecord(updated, saveNow = true)
        NovaJournal.write(
            "skills", "patch",
            "${rec.name} v$newVersion from job \"$jobSnippet\" (skill_manage patch)$specialistSuffix"
        )
        NovaJournal.logAction("Skill refined: ${rec.name}", "done")
        updated = polishTier2(updated) ?: updated
        return DistilOutcome(true, "Refined skill ${rec.name} to v$newVersion.")
    }

    private fun versionOfBackup(fileName: String): String =
        fileName.removePrefix("SKILL.v").removeSuffix(".md")

    /** Lexicographic-by-component semver compare (numeric
     *  components compare numerically; unparsable components
     *  sort lowest). */
    private fun compareSemver(a: String, b: String): Int {
        val pa = a.split(".")
        val pb = b.split(".")
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i)?.toIntOrNull() ?: -1
            val y = pb.getOrNull(i)?.toIntOrNull() ?: -1
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    /** The skill_manage "create" action: write a brand-new
     *  learned skill under skills/<category>/<name>/. Refuses
     *  when the target folder already exists — a repeat job
     *  patches instead (an existing record for the name is
     *  handed to the patch path; an unparseable orphan folder
     *  is refused, never overwritten). */
    private fun create(
        turn: Turn,
        expected: String,
        jobSnippet: String,
        allLearned: List<NovaSkills.Record>
    ): DistilOutcome {
        if (allLearned.size >= NovaSkills.MAX_SKILLS) {
            NovaJournal.write(
                "skills", "refuse",
                "refused to distil job \"$jobSnippet\": catalogue full at ${NovaSkills.MAX_SKILLS} skills"
            )
            return DistilOutcome(
                true,
                "Refused: the skills catalogue is full (${NovaSkills.MAX_SKILLS}) — forget one with /skills forget <name> first."
            )
        }
        val title = turn.userText.trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }.take(8).joinToString(" ")
            .ifEmpty { "Untitled job" }
        val existingNames = catalog().map { it.name }.toSet()
        val slug = turn.rosterSlug
        val name: String = if (slug != null) {
            val coreName = "$slug-learned-core".let {
                if (it.length > 64) it.substring(0, 64).trimEnd('-') else it
            }
            val coreExists = allLearned.any { it.rosterSlug == slug && it.name == coreName }
            if (!coreExists) {
                if (coreName in existingNames) NovaSkills.deriveName(coreName, existingNames) else coreName
            } else {
                val prefix = "$slug-learned-"
                var topic = NovaSkills.deriveName(title, emptySet())
                val room = 64 - prefix.length
                if (topic.length > room) topic = topic.substring(0, room).trimEnd('-')
                if (topic.isEmpty()) topic = "job"
                NovaSkills.deriveName(prefix + topic, existingNames)
                    .let { if (it.length > 64) it.substring(0, 64).trimEnd('-') else it }
            }
        } else {
            NovaSkills.deriveName(title, existingNames)
        }
        val category = NovaSkills.pickCategory(turn.userText, title)

        // Create-action guard: the folder must not already exist.
        val dir = skillDir(category, name)
        val f = skillFile(category, name)
        if (dir == null || f == null) {
            return DistilOutcome(true, "Refused: no account partition is loaded, so there's nowhere to store a skill.")
        }
        val existingDir = if (dir.exists()) dir else findSkillDir(name)
        if (existingDir != null) {
            val existingRec = allLearned.firstOrNull { it.name == name }
            if (existingRec != null) {
                return refine(turn, existingRec, expected, jobSnippet)
            }
            NovaJournal.write(
                "skills", "refuse",
                "refused to create $name (skill_manage create): folder already exists"
            )
            return DistilOutcome(
                true,
                "Refused: a skill folder for $name already exists, so I didn't overwrite it."
            )
        }

        val specialistSuffix = if (slug != null) " — under specialist $slug" else ""
        val body = NovaSkills.distilBody(title, turn.steps, expected)
        if (body.length > NovaSkills.MAX_BODY_CHARS) {
            NovaJournal.write(
                "skills", "refuse",
                "refused to distil job \"$jobSnippet\": distilled body over ${NovaSkills.MAX_BODY_CHARS} chars"
            )
            return DistilOutcome(true, "Refused: that job's distilled procedure is too large to store as a skill.")
        }
        val description = NovaSkills.deriveDescription(title)
        val metadata = LinkedHashMap<String, String>()
        metadata["nova_source"] = "learned"
        metadata["nova_creator"] = NovaSkills.CREATOR_CREDIT
        metadata["nova_stephash"] = NovaSkills.stepHash(turn.steps)
        if (slug != null) metadata["nova_roster"] = slug
        val meta = NovaSkills.SkillMeta(
            name = name,
            description = description,
            version = NovaSkills.DEFAULT_VERSION,
            author = NovaSkills.AUTHORED_AUTHOR,
            license = NovaSkills.AUTHORED_LICENSE,
            platforms = NovaSkills.platformsForSteps(turn.steps),
            tags = NovaSkills.deriveTags(title),
            relatedSkills = NovaSkills.resolveRelated(emptyList(), existingNames),
            category = category,
            metadata = metadata,
            body = body
        )
        val faults = NovaSkills.validateAuthored(meta)
        if (faults.isNotEmpty()) {
            NovaJournal.write(
                "skills", "refuse",
                "refused to distil job \"$jobSnippet\": authored draft failed validation (${faults.joinToString("; ")})"
            )
            return DistilOutcome(true, "Refused: the distilled draft failed the authoring checks, so I didn't store it.")
        }
        val text = NovaSkills.serialise(meta)
        val now = nowIso()
        try {
            dir.mkdirs()
            f.writeText(text, Charsets.UTF_8)
        } catch (e: Exception) {
            return DistilOutcome(true, "Refused: couldn't write skill $name (${e.message}).")
        }
        var rec = NovaSkills.Record(
            name = name,
            description = description,
            source = "learned",
            category = category,
            rosterSlug = slug ?: "",
            version = NovaSkills.DEFAULT_VERSION,
            uses = 0,
            successes = 0,
            createdAt = now,
            updatedAt = now,
            bodySha256 = NovaSkills.sha256Hex(text),
            bodyChars = text.length
        )
        upsertRecord(rec, saveNow = true)
        NovaJournal.write(
            "skills", "create",
            "$name from job \"$jobSnippet\" (skill_manage create)$specialistSuffix"
        )
        NovaJournal.logAction("Skill learned: $name", "done")
        rec = polishTier2(rec) ?: rec
        return DistilOutcome(true, "Learned skill $name.")
    }

    /**
     * Tier 2 polish (enhancement): when a Context is noted, ask
     * the "learner" role for a cleaner description + body. ANY
     * failure or unparseable reply keeps the Tier-1 draft
     * silently in behaviour and journalled in fact. The name
     * never changes. A polished reply is accepted only if the
     * description meets the authored hardline (≤60 chars, ends
     * with '.') and the body is within MAX_BODY_CHARS and
     * contains ## Procedure and ## Verification (and neither
     * of the retired ## Steps / ## Revisions sections).
     * Returns the updated record on success, null when Tier 1
     * stands.
     */
    private fun polishTier2(rec: NovaSkills.Record): NovaSkills.Record? {
        val ctx = appCtx ?: return null
        return try {
            val f = skillFileFor(rec) ?: return null
            val currentText = f.readText(Charsets.UTF_8)
            val meta = NovaSkills.parseCatalog(currentText) ?: run {
                NovaJournal.write("skills", "tier2", "kept tier-1 draft for ${rec.name}: stored draft no longer parses")
                return null
            }
            val system = "You polish a learned skill draft for Nova. Keep every step and the " +
                "section order; make the wording clearer and the description one sentence of " +
                "at most 60 characters ending with a period that says what the skill does. " +
                "Reply with a single JSON object and nothing else: " +
                "{\"description\": \"...\", \"body\": \"...\"} where body is the full markdown " +
                "body including its ## When to Use, ## Procedure, ## Pitfalls and " +
                "## Verification sections."
            val prompt = "Skill name: ${rec.name}\nDescription: ${meta.description}\n\nBody:\n${meta.body}"
            val messages = JSONArray().put(
                JSONObject().put("role", "user").put("content", prompt)
            )
            val reply = NovaBrains.sendSyncForRole(ctx, "learner", system, messages, false)
            val replyError = reply.error
            if (replyError != null) {
                NovaJournal.write(
                    "skills", "tier2",
                    "kept tier-1 draft for ${rec.name}: learner call failed (${replyError.take(80)})"
                )
                return null
            }
            val raw = reply.text.trim()
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) {
                NovaJournal.write("skills", "tier2", "kept tier-1 draft for ${rec.name}: reply was not JSON")
                return null
            }
            val obj = try {
                JSONObject(raw.substring(start, end + 1))
            } catch (e: Exception) {
                NovaJournal.write("skills", "tier2", "kept tier-1 draft for ${rec.name}: reply did not parse")
                return null
            }
            val newDescription = obj.optString("description", "").trim()
            val newBody = obj.optString("body", "").trim()
            if (newDescription.isEmpty() || newDescription.length > 60 ||
                !newDescription.endsWith(".") ||
                newBody.isEmpty() || newBody.length > NovaSkills.MAX_BODY_CHARS ||
                !newBody.contains("## Procedure") || !newBody.contains("## Verification") ||
                newBody.contains("## Steps") || newBody.contains("## Revisions")
            ) {
                NovaJournal.write(
                    "skills", "tier2",
                    "kept tier-1 draft for ${rec.name}: polished reply failed validation"
                )
                return null
            }
            val newText = NovaSkills.serialise(
                meta.copy(description = newDescription, body = newBody)
            )
            f.writeText(newText, Charsets.UTF_8)
            val updated = rec.copy(
                description = newDescription,
                bodySha256 = NovaSkills.sha256Hex(newText),
                bodyChars = newText.length
            )
            upsertRecord(updated, saveNow = true)
            NovaJournal.write("skills", "tier2", "${rec.name} polished by the learner role")
            updated
        } catch (e: Exception) {
            try {
                NovaJournal.write(
                    "skills", "tier2",
                    "kept tier-1 draft for ${rec.name}: ${(e.message ?: e.javaClass.simpleName).take(80)}"
                )
            } catch (ignored: Exception) {
            }
            null
        }
    }

    // ---------- doors' backend ----------

    /** /skills learn: force-distil the last settled turn,
     *  synchronously, and report the outcome line. */
    fun learnFromLastTurn(): String {
        val turn = lastTurn
            ?: return "No turn to learn from yet — finish a job first, then ask me to learn from it."
        if (lastTurnDistilled) {
            return "I already distilled the last turn — /skills lists the skills I keep."
        }
        return try {
            val outcome = synchronized(lock) { distil(turn, force = true) }
            lastTurnDistilled = true
            outcome.line
        } catch (e: Exception) {
            "Learning from the last turn failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** /skills: the catalog, one line per skill. */
    fun listText(): String {
        val records = catalog()
        if (records.isEmpty()) {
            return "No skills on file yet — I learn one when a job completes."
        }
        return records.joinToString("\n") { r ->
            val forSlug = if (r.rosterSlug.isNotEmpty()) ", for ${r.rosterSlug}" else ""
            val desc = if (r.description.length > 90) {
                r.description.take(90) + "…"
            } else {
                r.description
            }
            "• ${r.name} (${r.source}$forSlug) v${r.version} · used ${r.uses}× — $desc"
        }
    }

    /** /skills show <name>: the full SKILL.md text. */
    fun showText(name: String): String {
        val rec = catalog().firstOrNull { it.name == name }
            ?: return "No skill named $name."
        return fullTextOf(rec)
            ?: "Skill $name is on file, but its text couldn't be read."
    }

    /** /skills forget <name>: learned only; the folder moves
     *  to skills-trash preserving its category path (never
     *  hard-deleted) and the index record is removed. */
    fun forget(name: String): String {
        val rec = learnedRecords().firstOrNull { it.name == name }
        if (rec == null) {
            return if (catalog().any { it.name == name }) {
                "$name is a library skill — it ships with the app and can't be forgotten."
            } else {
                "No skill named $name."
            }
        }
        val dir = skillFileFor(rec)?.parentFile
        val trash = trashDir()
        if (dir != null && dir.exists() && trash != null) {
            try {
                val destParent = if (rec.category.isEmpty()) {
                    trash
                } else {
                    File(trash, rec.category)
                }
                destParent.mkdirs()
                val dest = File(destParent, "$name-${System.currentTimeMillis()}")
                if (!dir.renameTo(dest)) {
                    return "Couldn't move skill $name to the trash — it is still on file."
                }
            } catch (e: Exception) {
                return "Couldn't forget skill $name: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        removeRecord(name)
        NovaJournal.write("skills", "forget", name)
        return "Forgot skill $name — its folder moved to skills-trash."
    }

    /** /skills export <name>: write the SKILL.md into shared
     *  Downloads, preserving the category path, so another
     *  consumer can read it. */
    fun export(name: String): String {
        val rec = catalog().firstOrNull { it.name == name }
            ?: return "No skill named $name."
        val text = fullTextOf(rec)
            ?: return "Skill $name is on file, but its text couldn't be read for export."
        return try {
            val dir = if (rec.category.isEmpty()) {
                File("/storage/emulated/0/Download/nova-skills/$name")
            } else {
                File("/storage/emulated/0/Download/nova-skills/${rec.category}/$name")
            }
            dir.mkdirs()
            File(dir, "SKILL.md").writeText(text, Charsets.UTF_8)
            NovaJournal.write("skills", "export", name)
            val shown = if (rec.category.isEmpty()) {
                "Download/nova-skills/$name/SKILL.md"
            } else {
                "Download/nova-skills/${rec.category}/$name/SKILL.md"
            }
            "Exported $name to $shown."
        } catch (e: Exception) {
            "Couldn't export $name: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ---------- startup scan ----------

    /**
     * Re-index bodies whose index record vanished (e.g. a store
     * rollback): every skills/<category>/<name>/SKILL.md folder
     * (legacy flat skills/<name>/ folders included) with a
     * parseable SKILL.md gains a record from its frontmatter —
     * the category from its folder path when the path carries
     * one, else the file's own category, else "personal"; an
     * unparseable folder is quarantined by rename to
     * <name>.bad-<ts> inside its category folder, journalled —
     * never deleted (the quarantine discipline).
     * Guarded; never throws.
     */
    fun startupScan() {
        try {
            val dir = skillsDir() ?: return
            if (!dir.exists()) return
            val known = learnedRecords().map { it.name }.toSet()
            var changed = false

            fun scanFolder(folder: File, pathCategory: String) {
                val name = folder.name
                if (name in known) return
                val f = File(folder, "SKILL.md")
                val text = try {
                    if (f.exists()) f.readText(Charsets.UTF_8) else null
                } catch (e: Exception) {
                    null
                }
                val meta = text?.let { NovaSkills.parseCatalog(it) }
                if (text == null || meta == null) {
                    val parent = folder.parentFile ?: return
                    val bad = File(parent, "$name.bad-${System.currentTimeMillis()}")
                    try {
                        if (folder.renameTo(bad)) {
                            NovaJournal.write(
                                "skills", "startup",
                                "quarantined unparseable skill folder $name"
                            )
                        }
                    } catch (e: Exception) {
                        // Quarantine failing leaves the folder
                        // untouched for the next scan.
                    }
                    return
                }
                val rec = NovaSkills.Record(
                    name = meta.name,
                    description = meta.description,
                    source = "learned",
                    category = pathCategory.ifEmpty {
                        meta.category.ifEmpty { "personal" }
                    },
                    rosterSlug = meta.metadata["nova_roster"] ?: "",
                    version = meta.version.ifEmpty { NovaSkills.DEFAULT_VERSION },
                    uses = 0,
                    successes = 0,
                    createdAt = nowIso(),
                    updatedAt = nowIso(),
                    bodySha256 = NovaSkills.sha256Hex(text),
                    bodyChars = text.length
                )
                upsertRecord(rec, saveNow = false)
                changed = true
                NovaJournal.write("skills", "startup", "re-indexed ${meta.name} from its SKILL.md")
            }

            val children = dir.listFiles { f -> f.isDirectory } ?: return
            for (child in children) {
                if (File(child, "SKILL.md").exists()) {
                    // Legacy flat layout: skills/<name>/SKILL.md.
                    scanFolder(child, "")
                } else {
                    val folders = child.listFiles { f -> f.isDirectory } ?: continue
                    for (folder in folders) scanFolder(folder, child.name)
                }
            }
            if (changed) NovaStore.saveNow()
        } catch (e: Exception) {
            // The scan must never take startup down.
        }
    }
}
