package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * NovaSkillCore — the pure core of the vc77 skills marketplace &
 * blueprints build. NO android.* imports, no Context, no bridge:
 * the NovaRoster / NovaTermuxCore pattern, so the host fixtures
 * drive the shipped code directly.
 *
 * What lives here:
 *  - a YAML-subset parser for SKILL.md front matter (no YAML
 *    library exists on any classpath in this tree — the parser
 *    ships here and is fixture-proven against the real samples
 *    of record: the bundled arxiv SKILL.md header and the Hermes
 *    canonical template, both captured live 2026-11-18);
 *  - SkillMeta: the typed reading of a SKILL.md — the anatomy of
 *    record (owner spec 2026-11-18 08:25 EST): YAML metadata
 *    (name, description, required environment variables or
 *    config keys) + step-by-step instructions body, with the
 *    optional references/ templates/ scripts/ subdirectories;
 *  - the BLUEPRINT block (metadata.nova.blueprint — the
 *    schedule block of record, Hermes form): its presence marks
 *    a skill as a runnable automation;
 *  - schedule math: 5-field cron, "every <n><unit>" intervals,
 *    ISO one-shots — next-run computation over plain epoch ms;
 *  - anatomy validation for a skill folder;
 *  - the marketplace catalogue (the shelf of record, owner
 *    catalogue 2026-11-18 08:29 EST) parse + search;
 *  - deterministic installed-skill matching (the roster pattern).
 *
 * Everything Android (files, alarms, network, the store) lives
 * in NovaSkillShelf; this file only computes.
 */
object NovaSkillCore {

    // ------------------------------------------------------------------
    // Types
    // ------------------------------------------------------------------

    data class Blueprint(
        val schedule: String,
        val deliver: String,
        val prompt: String?,
        val noAgent: Boolean
    )

    data class RequiredEnv(
        val name: String,
        val prompt: String?,
        val help: String?,
        val requiredFor: String?
    )

    data class SkillMeta(
        val name: String,
        val description: String,
        val version: String?,
        val author: String?,
        val license: String?,
        val compatibility: String?,
        val platforms: List<String>,
        val tags: List<String>,
        val relatedSkills: List<String>,
        val category: String?,
        val homepage: String?,
        val requiredEnv: List<RequiredEnv>,
        val requiredConfigKeys: List<String>,
        val requiredCredentialFiles: List<String>,
        val blueprint: Blueprint?,
        val body: String,
        // vc118 (owner order 2026-11-20, Ruling R1): the
        // creator credit carried in the skill's nova_creator
        // metadata (metadata.nova.nova_creator), when present.
        // A credit about Nova's creator — never the author.
        val creator: String? = null
    )

    data class ShelfEntry(
        val name: String,
        val family: String,
        val tier: String,           // "bundled" | "optional"
        val group: String?,         // sub-group inside a family, when the catalogue has one
        val blurb: String?,         // verified one-liner; null = description lives in its SKILL.md
        val source: String?,        // verified repo-relative fetch path; null = not on record
        val flag: String?           // honesty flag (e.g. github-pr-workflow placement)
    )

    // ------------------------------------------------------------------
    // YAML subset parser
    //
    // Supports exactly what SKILL.md front matter uses in the
    // wild (agentskills spec + Hermes vocabulary):
    //  - block mappings by 2-space indentation
    //  - block sequences: "- scalar" and "- key: value" items whose
    //    remaining keys sit deeper-indented on following lines
    //  - flow sequences [a, b, c] and flow mappings {k: v}
    //  - scalars: plain, 'single', "double" (with \" and \\ escapes)
    //  - comments (# ...) outside quotes, blank lines
    // Values come back as String / List<Any?> / Map<String, Any?>.
    // Numbers and booleans stay strings; typed reads convert.
    // ------------------------------------------------------------------

    fun parseYaml(text: String): Map<String, Any?> {
        val lines = text.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
        if (lines.isEmpty()) return emptyMap()
        val (value, _) = parseBlock(lines, 0, indentOf(lines[0]))
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?> ?: emptyMap()
    }

    private fun indentOf(line: String): Int {
        var n = 0
        while (n < line.length && line[n] == ' ') n++
        return n
    }

    /** Parse the block starting at [start] whose entries sit at [indent].
     *  Returns the value and the index of the first unconsumed line. */
    private fun parseBlock(lines: List<String>, start: Int, indent: Int): Pair<Any?, Int> {
        if (start >= lines.size) return Pair(null, start)
        val first = lines[start].substring(indent)
        return if (first.startsWith("- ") || first == "-") {
            parseSequence(lines, start, indent)
        } else {
            parseMapping(lines, start, indent)
        }
    }

    private fun parseMapping(lines: List<String>, start: Int, indent: Int): Pair<Map<String, Any?>, Int> {
        val out = LinkedHashMap<String, Any?>()
        var i = start
        while (i < lines.size) {
            val line = lines[i]
            val ind = indentOf(line)
            if (ind < indent) break
            if (ind > indent) break // stray deeper line: belongs to a consumed value
            val content = line.substring(indent)
            if (content.startsWith("- ") || content == "-") break
            val kv = splitKeyValue(content) ?: break
            val key = unquote(kv.first.trim())
            val rest = kv.second.trim()
            i++
            if (rest.isNotEmpty()) {
                out[key] = parseScalarOrFlow(rest)
            } else {
                // Value is a nested block (deeper indent) or empty.
                if (i < lines.size && indentOf(lines[i]) > indent) {
                    val (v, ni) = parseBlock(lines, i, indentOf(lines[i]))
                    out[key] = v
                    i = ni
                } else if (i < lines.size && indentOf(lines[i]) == indent &&
                    (lines[i].substring(indent).startsWith("- ") || lines[i].substring(indent) == "-")
                ) {
                    // Sequence at the SAME indent as its key (YAML allows it).
                    val (v, ni) = parseSequence(lines, i, indent)
                    out[key] = v
                    i = ni
                } else {
                    out[key] = null
                }
            }
        }
        return Pair(out, i)
    }

    private fun parseSequence(lines: List<String>, start: Int, indent: Int): Pair<List<Any?>, Int> {
        val out = ArrayList<Any?>()
        var i = start
        while (i < lines.size) {
            val line = lines[i]
            val ind = indentOf(line)
            if (ind != indent) break
            val content = line.substring(indent)
            if (!content.startsWith("- ") && content != "-") break
            val itemText = if (content == "-") "" else content.substring(2)
            i++
            if (itemText.isBlank()) {
                // Nested block under the dash.
                if (i < lines.size && indentOf(lines[i]) > indent) {
                    val (v, ni) = parseBlock(lines, i, indentOf(lines[i]))
                    out.add(v)
                    i = ni
                } else {
                    out.add(null)
                }
                continue
            }
            val kv = splitKeyValue(itemText)
            if (kv != null && !itemText.startsWith("[") && !itemText.startsWith("{")) {
                // "- key: value" — a mapping item; its sibling keys sit
                // deeper than the dash (dash indent + 2 by convention).
                val itemIndent = indent + 2
                val synth = ArrayList<String>()
                synth.add(" ".repeat(itemIndent) + itemText)
                while (i < lines.size && indentOf(lines[i]) >= itemIndent &&
                    !isDashAt(lines[i], indent)
                ) {
                    synth.add(lines[i])
                    i++
                }
                val (m, _) = parseMapping(synth, 0, itemIndent)
                out.add(m)
            } else {
                out.add(parseScalarOrFlow(itemText.trim()))
            }
        }
        return Pair(out, i)
    }

    private fun isDashAt(line: String, indent: Int): Boolean {
        if (indentOf(line) != indent) return false
        val c = line.substring(indent)
        return c.startsWith("- ") || c == "-"
    }

    /** Split "key: value" at the first colon that ends the key
     *  (a colon followed by space or end-of-line, outside quotes). */
    private fun splitKeyValue(s: String): Pair<String, String>? {
        var inSingle = false
        var inDouble = false
        var j = 0
        while (j < s.length) {
            val c = s[j]
            if (c == '\'' && !inDouble) inSingle = !inSingle
            if (c == '"' && !inSingle && (j == 0 || s[j - 1] != '\\')) inDouble = !inDouble
            if (c == ':' && !inSingle && !inDouble) {
                if (j == s.length - 1) return Pair(s.substring(0, j), "")
                if (s[j + 1] == ' ') return Pair(s.substring(0, j), s.substring(j + 2))
            }
            j++
        }
        return null
    }

    private fun parseScalarOrFlow(s: String): Any? {
        val t = s.trim()
        if (t.startsWith("[")) {
            val inner = t.removePrefix("[").substringBeforeLast("]")
            if (inner.isBlank()) return emptyList<Any?>()
            return splitFlow(inner).map { parseScalarOrFlow(it) }
        }
        if (t.startsWith("{")) {
            val inner = t.removePrefix("{").substringBeforeLast("}")
            val out = LinkedHashMap<String, Any?>()
            if (inner.isBlank()) return out
            for (part in splitFlow(inner)) {
                val kv = splitKeyValue(part.trim()) ?: continue
                out[unquote(kv.first.trim())] = parseScalarOrFlow(kv.second.trim())
            }
            return out
        }
        return unquote(t)
    }

    private fun splitFlow(s: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var inSingle = false
        var inDouble = false
        var cur = StringBuilder()
        for (c in s) {
            if (c == '\'' && !inDouble) inSingle = !inSingle
            if (c == '"' && !inSingle) inDouble = !inDouble
            if (!inSingle && !inDouble) {
                if (c == '[' || c == '{') depth++
                if (c == ']' || c == '}') depth--
                if (c == ',' && depth == 0) {
                    out.add(cur.toString())
                    cur = StringBuilder()
                    continue
                }
            }
            cur.append(c)
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    private fun unquote(s: String): String {
        val t = s.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length - 1)
                .replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n")
        }
        if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) {
            return t.substring(1, t.length - 1).replace("''", "'")
        }
        // Plain scalar: a trailing " # comment" is not part of the value.
        val hash = t.indexOf(" #")
        return if (hash > 0) t.substring(0, hash).trim() else t
    }

    // ------------------------------------------------------------------
    // Typed reads over the parsed front matter
    // ------------------------------------------------------------------

    private fun Map<String, Any?>.str(key: String): String? =
        (this[key] as? String)?.takeIf { it.isNotBlank() }

    private fun Map<String, Any?>.map(key: String): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        return this[key] as? Map<String, Any?>
    }

    private fun Map<String, Any?>.list(key: String): List<Any?> =
        (this[key] as? List<*>)?.map { it as Any? } ?: emptyList()

    private fun Any?.asStringList(): List<String> = when (this) {
        is List<*> -> this.mapNotNull { (it as? String)?.takeIf { s -> s.isNotBlank() } }
        is String -> if (this.isBlank()) emptyList() else listOf(this)
        else -> emptyList()
    }

    /**
     * Parse a SKILL.md. Returns null when the file has no YAML
     * front matter or the front matter lacks the required name
     * or description (the anatomy of record requires both).
     */
    fun parseSkillMd(text: String): SkillMeta? {
        val fm = extractFrontMatter(text) ?: return null
        val root = parseYaml(fm.first)
        val name = root.str("name") ?: return null
        val description = root.str("description") ?: return null
        // vc92 Lane G (owner disposition order 2026-11-19 01:06 EST): her library
        // carries metadata.nova; the hermes spelling is read only as a fallback so a
        // foreign skill taken in by hand still parses — nothing shipped uses it.
        val hermes = root.map("metadata")?.let { it.map("nova") ?: it.map("hermes") }

        val requiredEnv = ArrayList<RequiredEnv>()
        for (item in root.list("required_environment_variables")) {
            if (item is Map<*, *>) {
                @Suppress("UNCHECKED_CAST")
                val m = item as Map<String, Any?>
                val n = m.str("name") ?: continue
                requiredEnv.add(RequiredEnv(n, m.str("prompt"), m.str("help"), m.str("required_for")))
            } else if (item is String && item.isNotBlank()) {
                requiredEnv.add(RequiredEnv(item, null, null, null))
            }
        }
        // Legacy alias: prerequisites.env_vars
        if (requiredEnv.isEmpty()) {
            val legacy = root.map("prerequisites")
            if (legacy != null) {
                for (item in legacy["env_vars"].asStringList()) {
                    requiredEnv.add(RequiredEnv(item, null, null, null))
                }
            }
        }

        val configKeys = ArrayList<String>()
        val configList = hermes?.list("config") ?: emptyList()
        for (item in configList) {
            if (item is Map<*, *>) {
                @Suppress("UNCHECKED_CAST")
                val k = (item as Map<String, Any?>).str("key")
                if (k != null) configKeys.add(k)
            }
        }
        // Owner-anatomy spelling: a plain top-level list of config keys.
        for (k in root["required_config_keys"].asStringList()) configKeys.add(k)

        val credFiles = ArrayList<String>()
        for (item in root.list("required_credential_files")) {
            if (item is Map<*, *>) {
                @Suppress("UNCHECKED_CAST")
                val p = (item as Map<String, Any?>).str("path")
                if (p != null) credFiles.add(p)
            } else if (item is String && item.isNotBlank()) {
                credFiles.add(item)
            }
        }

        val blueprint = hermes?.map("blueprint")?.let { bp ->
            val schedule = bp.str("schedule")
            if (schedule == null) null else Blueprint(
                schedule = schedule,
                deliver = bp.str("deliver") ?: "origin",
                prompt = bp.str("prompt"),
                noAgent = (bp["no_agent"] as? String)?.equals("true", ignoreCase = true) == true
            )
        }

        return SkillMeta(
            name = name,
            description = description,
            version = root.str("version"),
            author = root.str("author"),
            license = root.str("license"),
            compatibility = root.str("compatibility"),
            platforms = root["platforms"].asStringList(),
            tags = hermes?.get("tags").asStringList(),
            relatedSkills = hermes?.get("related_skills").asStringList(),
            category = hermes?.str("category") ?: root.str("category"),
            homepage = hermes?.str("homepage"),
            requiredEnv = requiredEnv,
            requiredConfigKeys = configKeys,
            requiredCredentialFiles = credFiles,
            blueprint = blueprint,
            body = fm.second,
            creator = hermes?.str("nova_creator")
        )
    }

    /** Split a markdown file into (front matter YAML, body). */
    fun extractFrontMatter(text: String): Pair<String, String>? {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return null
        val end = normalized.indexOf("\n---", startIndex = 4)
        if (end < 0) return null
        val yaml = normalized.substring(4, end)
        var bodyStart = end + 4
        if (bodyStart < normalized.length && normalized[bodyStart] == '\n') bodyStart++
        return Pair(yaml, normalized.substring(bodyStart))
    }

    // ------------------------------------------------------------------
    // Anatomy validation (owner spec 2026-11-18 08:25 + the open
    // agentskills spec, both of record)
    //
    // A skill folder arrives as a path->text map ("" folder root).
    // Returns the list of problems; empty means the folder follows
    // the anatomy of record. Unknown top-level entries are named
    // as notes at the END of the list, prefixed "note:" — they do
    // not make the skill invalid, but she reports them (intake).
    // ------------------------------------------------------------------

    fun validateAnatomy(folderName: String, files: Map<String, String>): List<String> {
        val problems = ArrayList<String>()
        val skillMd = files["SKILL.md"] ?: files["skill.md"]
        if (skillMd == null) {
            problems.add("no SKILL.md in the folder — the anatomy of record starts with SKILL.md")
            return problems
        }
        val meta = parseSkillMd(skillMd)
        if (meta == null) {
            problems.add("SKILL.md has no readable YAML front matter with the required name and description")
            return problems
        }
        if (meta.name != folderName) {
            problems.add("name/folder mismatch: SKILL.md says '${meta.name}' but the folder is '$folderName' (the spec requires them to match)")
        }
        if (!NAME_RULE.matches(meta.name)) {
            problems.add("name '${meta.name}' breaks the naming rule: lowercase letters, numbers and hyphens only, no leading/trailing or doubled hyphens, max 64 chars")
        }
        if (meta.description.length > 1024) {
            problems.add("description is ${meta.description.length} chars — the spec caps it at 1024")
        }
        val knownDirs = setOf("references", "templates", "scripts", "assets", "examples")
        val seenDirs = sortedSetOf<String>()
        for (path in files.keys) {
            val top = path.substringBefore('/', "")
            if (top.isNotEmpty() && path.contains('/')) seenDirs.add(top)
        }
        for (d in seenDirs) {
            if (d !in knownDirs) problems.add("note: extra folder '$d/' — not one of the anatomy's named subdirectories (references/, templates/, scripts/); it rides along but she names it")
        }
        return problems
    }

    private val NAME_RULE = Regex("^[a-z0-9]([a-z0-9-]{0,62}[a-z0-9])?$")

    fun nameRuleOk(name: String): Boolean =
        NAME_RULE.matches(name) && !name.contains("--") && name.length <= 64

    // ------------------------------------------------------------------
    // Schedules — the blueprint block's schedule string.
    //
    // Three forms (Hermes of record):
    //  - 5-field cron: "0 8 * * *" (minute hour day-of-month month
    //    day-of-week; dow 0 and 7 are both Sunday). Field syntax:
    //    *, */n, a, a-b, a-b/n, and comma lists of those.
    //    dom/dow rule (Vixie cron): when BOTH day-of-month and
    //    day-of-week are restricted, a day matches if EITHER does;
    //    otherwise both must match.
    //  - interval: "every 2h", "every 30m", "every 1d", "every 45s"
    //    — anchored: runs land at anchor + k*interval.
    //  - one-shot: an ISO-8601 timestamp ("2026-11-20T09:00:00",
    //    optional trailing Z or ±hh:mm offset; no offset = the
    //    phone's local time).
    // ------------------------------------------------------------------

    sealed class Schedule {
        data class Cron(val fields: List<CronField>, val raw: String) : Schedule()
        data class Every(val intervalMillis: Long, val raw: String) : Schedule()
        data class Once(val atMillis: Long, val raw: String) : Schedule()
    }

    data class CronField(val values: Set<Int>) {
        fun matches(v: Int): Boolean = values.contains(v)
    }

    fun parseSchedule(raw: String): Schedule? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val every = Regex("^every\\s+(\\d+)\\s*([smhd])$", RegexOption.IGNORE_CASE).matchEntire(t)
        if (every != null) {
            val n = every.groupValues[1].toLongOrNull() ?: return null
            if (n <= 0) return null
            val unit = when (every.groupValues[2].lowercase()) {
                "s" -> 1_000L
                "m" -> 60_000L
                "h" -> 3_600_000L
                else -> 86_400_000L
            }
            return Schedule.Every(n * unit, t)
        }
        val parts = t.split(Regex("\\s+"))
        if (parts.size == 5) {
            val ranges = listOf(0..59, 0..23, 1..31, 1..12, 0..7)
            val fields = ArrayList<CronField>()
            for (idx in 0..4) {
                val f = parseCronField(parts[idx], ranges[idx]) ?: return null
                fields.add(f)
            }
            // Normalise dow: 7 -> 0 (both are Sunday).
            val dow = fields[4].values.map { if (it == 7) 0 else it }.toSet()
            fields[4] = CronField(dow)
            return Schedule.Cron(fields, t)
        }
        // ISO one-shot.
        val iso = parseIsoMillis(t) ?: return null
        return Schedule.Once(iso, t)
    }

    private fun parseCronField(text: String, range: IntRange): CronField? {
        val values = sortedSetOf<Int>()
        for (part in text.split(',')) {
            val p = part.trim()
            if (p.isEmpty()) return null
            val stepSplit = p.split('/')
            if (stepSplit.size > 2) return null
            val step = if (stepSplit.size == 2) stepSplit[1].toIntOrNull() ?: return null else 1
            if (step <= 0) return null
            val base = stepSplit[0]
            val lo: Int
            val hi: Int
            when {
                base == "*" -> { lo = range.first; hi = range.last }
                base.contains('-') -> {
                    val ab = base.split('-')
                    if (ab.size != 2) return null
                    lo = ab[0].toIntOrNull() ?: return null
                    hi = ab[1].toIntOrNull() ?: return null
                }
                else -> {
                    val v = base.toIntOrNull() ?: return null
                    // "a/n" means a..max step n in cron; support it.
                    if (stepSplit.size == 2) { lo = v; hi = range.last } else { lo = v; hi = v }
                }
            }
            if (lo < range.first || hi > range.last || lo > hi) return null
            var v = lo
            while (v <= hi) {
                values.add(v)
                v += step
            }
        }
        return CronField(values)
    }

    private fun parseIsoMillis(t: String): Long? {
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm"
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.isLenient = false
                if (p.endsWith("'Z'")) fmt.timeZone = TimeZone.getTimeZone("UTC")
                return fmt.parse(t)?.time
            } catch (e: Exception) {
                // try the next pattern
            }
        }
        return null
    }

    /**
     * The next fire time strictly after [afterMillis], or null
     * when the schedule has none (a past one-shot, an impossible
     * cron). [anchorMillis] anchors interval schedules (the
     * time the blueprint was armed, or its last fire).
     * All math in the phone's local time (Calendar default zone),
     * matching how her reminders behave.
     */
    fun nextRun(schedule: Schedule, afterMillis: Long, anchorMillis: Long): Long? {
        return when (schedule) {
            is Schedule.Once -> if (schedule.atMillis > afterMillis) schedule.atMillis else null
            is Schedule.Every -> {
                val interval = schedule.intervalMillis
                if (interval <= 0) null
                else if (afterMillis < anchorMillis) anchorMillis
                else anchorMillis + ((afterMillis - anchorMillis) / interval + 1) * interval
            }
            is Schedule.Cron -> nextCron(schedule, afterMillis)
        }
    }

    private fun nextCron(schedule: Schedule.Cron, afterMillis: Long): Long? {
        val cal = Calendar.getInstance()
        cal.timeInMillis = afterMillis
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.MINUTE, 1)
        val deadline = afterMillis + 366L * 86_400_000L
        val domRestricted = schedule.fields[2].values.size < 31
        val dowRestricted = schedule.fields[4].values.size < 7
        while (cal.timeInMillis <= deadline) {
            val minute = cal.get(Calendar.MINUTE)
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val dom = cal.get(Calendar.DAY_OF_MONTH)
            val month = cal.get(Calendar.MONTH) + 1
            val dow = cal.get(Calendar.DAY_OF_WEEK) - 1 // 0 = Sunday
            val dayOk = when {
                domRestricted && dowRestricted ->
                    schedule.fields[2].matches(dom) || schedule.fields[4].matches(dow)
                domRestricted -> schedule.fields[2].matches(dom)
                dowRestricted -> schedule.fields[4].matches(dow)
                else -> true
            }
            if (schedule.fields[0].matches(minute) && schedule.fields[1].matches(hour) &&
                schedule.fields[3].matches(month) && dayOk
            ) {
                return cal.timeInMillis
            }
            cal.add(Calendar.MINUTE, 1)
        }
        return null
    }

    /** Human line for a schedule, for cards and reports. */
    fun describeSchedule(raw: String): String {
        return when (val s = parseSchedule(raw)) {
            null -> "schedule '$raw' — she cannot read this schedule"
            is Schedule.Cron -> "cron '$raw'"
            is Schedule.Every -> "every ${raw.removePrefix("every").trim()}"
            is Schedule.Once -> "once, at $raw"
        }
    }

    // ------------------------------------------------------------------
    // The catalogue (shelf of record)
    // ------------------------------------------------------------------

    fun parseCatalogue(jsonText: String): List<ShelfEntry> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("skills") ?: return emptyList()
        val out = ArrayList<ShelfEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "")
            if (name.isEmpty()) continue
            out.add(
                ShelfEntry(
                    name = name,
                    family = o.optString("family", ""),
                    tier = o.optString("tier", "optional"),
                    group = o.optString("group", "").ifEmpty { null },
                    blurb = o.optString("blurb", "").ifEmpty { null },
                    source = o.optString("source", "").ifEmpty { null },
                    flag = o.optString("flag", "").ifEmpty { null }
                )
            )
        }
        return out
    }

    fun searchCatalogue(entries: List<ShelfEntry>, query: String): List<ShelfEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter {
            it.name.lowercase().contains(q) || it.family.lowercase().contains(q) ||
                (it.group?.lowercase()?.contains(q) == true) ||
                (it.blurb?.lowercase()?.contains(q) == true)
        }
    }

    fun catalogueEntry(entries: List<ShelfEntry>, name: String): ShelfEntry? =
        entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    // ------------------------------------------------------------------
    // Installed-skill matching (the roster pattern): deterministic
    // scoring of a job text against installed skills' name /
    // description / tags, so a matching skill's full text rides
    // the turn that needs it.
    // ------------------------------------------------------------------

    data class InstalledSkill(
        val id: String,
        val meta: SkillMeta,
        val source: String
    )

    fun matchSkills(jobText: String, skills: List<InstalledSkill>, limit: Int = 2): List<InstalledSkill> {
        val words = jobText.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.length >= 3 }.toSet()
        if (words.isEmpty()) return emptyList()
        val scored = skills.map { skill ->
            var score = 0
            val nameParts = skill.meta.name.lowercase().split('-')
            for (w in words) {
                if (skill.meta.name.lowercase() == w) score += 10
                if (nameParts.contains(w)) score += 6
                if (skill.meta.tags.any { it.lowercase() == w }) score += 5
                if (skill.meta.description.lowercase().split(Regex("[^a-z0-9-]+")).contains(w)) score += 2
            }
            Pair(skill, score)
        }.filter { it.second > 0 }
        return scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** Intent categories for automatic skill selection. */
    enum class SkillIntent {
        BRIEFING("briefing"),
        TASK("task"),
        RESEARCH("research"),
        SCHEDULING("scheduling"),
        MANAGEMENT("management"),
        ANALYSIS("analysis"),
        UNKNOWN("unknown")
    }

    /** Resolve the user's intent from job text. */
    fun resolveIntent(jobText: String): SkillIntent {
        val lower = jobText.lowercase()
        return when {
            lower.contains("brief") || lower.contains("summary") || lower.contains("daily") || lower.contains("weekly") -> SkillIntent.BRIEFING
            lower.contains("task") || lower.contains("todo") || lower.contains("to-do") -> SkillIntent.TASK
            lower.contains("research") || lower.contains("investigate") || lower.contains("analyze") -> SkillIntent.RESEARCH
            lower.contains("schedule") || lower.contains("calendar") || lower.contains("reminder") || lower.contains("cron") -> SkillIntent.SCHEDULING
            lower.contains("manage") || lower.contains("priorit") || lower.contains("organize") -> SkillIntent.MANAGEMENT
            lower.contains("analy") || lower.contains("insight") || lower.contains("report") -> SkillIntent.ANALYSIS
            else -> SkillIntent.UNKNOWN
        }
    }

    /** Select skills based on user intent. */
    fun selectSkills(jobText: String, skills: List<InstalledSkill>, limit: Int = 3): List<InstalledSkill> {
        val intent = resolveIntent(jobText)
        if (limit <= 0) return emptyList()
        val words = jobText.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.length >= 3 }.toSet()
        if (words.isEmpty()) return emptyList()
        // Bounded multiplication using Long arithmetic, capped by available skill count.
        // Typical use: limit=2 → 4; Long prevents overflow; cap ensures we never examine more skills than exist.
        val safeLimit = if (limit > 0) kotlin.math.min(limit.toLong() * 2.toLong(), skills.size.toLong()).toInt() else Int.MAX_VALUE
        val baseSkills = matchSkills(jobText, skills, safeLimit)
        val scored = skills.map { skill ->
            var score = 0
            val nameParts = skill.meta.name.lowercase().split("-")
            for (w in words) {
                if (skill.meta.name.lowercase() == w) score += 10
                if (nameParts.contains(w)) score += 6
                if (skill.meta.tags.any { it.lowercase() == w }) score += 5
                if (skill.meta.description.lowercase().split(Regex("[^a-z0-9-]+")) contains w) score += 2
            }
            Pair(skill, score)
        }.filter { it.second > 0 }
        when (intent) {
            SkillIntent.BRIEFING -> {
                return baseSkills.filter { skill ->
                    skill.meta.blueprint != null ||
                        skill.meta.tags.any { it.lowercase().contains("daily") || it.lowercase().contains("weekly") || it.lowercase().contains("summary") }
                }.take(limit)
            }
            SkillIntent.TASK -> {
                return baseSkills.filter { skill ->
                    skill.meta.blueprint != null ||
                        skill.meta.tags.any { it.lowercase().contains("action") || it.lowercase().contains("todo") }
                }.take(limit)
            }
            SkillIntent.RESEARCH -> {
                return baseSkills.filter { skill ->
                    skill.meta.tags.any { it.lowercase().contains("research") || it.lowercase().contains("investigate") || it.lowercase().contains("analysis") }
                }.take(limit)
            }
            SkillIntent.SCHEDULING -> {
                return baseSkills.filter { skill ->
                    skill.meta.blueprint != null
                }.take(limit)
            }
            SkillIntent.MANAGEMENT -> {
                return baseSkills.filter { skill ->
                    skill.meta.tags.any { it.lowercase().contains("management") || it.lowercase().contains("organization") || it.lowercase().contains("priorit") }
                }.take(limit)
            }
            else -> {
                return baseSkills.take(limit)
            }
        }
    }

    /** Generate a briefing from installed skills. */
    fun generateBriefing(installed: List<InstalledSkill>, limit: Int = 5): String {
        val selected = selectSkills("", installed, limit)
        val lines = mutableListOf<String>()

        for (skill in selected) {
            val name = skill.meta.name
            val description = skill.meta.description
            val blueprint = skill.meta.blueprint

            lines.append("${name}: ${description}")

            if (blueprint != null) {
                lines.append("  Schedule: ${blueprint.schedule}")
                if (blueprint.deliver.isNotEmpty()) {
                    lines.append("  Deliver: ${blueprint.deliver}")
                }
                if (blueprint.prompt != null) {
                    lines.append("  Prompt: ${blueprint.prompt.substring(0, min(blueprint.prompt.length, 100))}...")
                }
            }

            if (skill.meta.tags.isNotEmpty()) {
                lines.append("  Tags: ${skill.meta.tags.joinToString(", ")}")
            }

            lines.append("")
        }

        return if (lines.isEmpty()) "No skills available for briefing." else lines.joinToString("\n")
    }

    /** Resolve a skill by name from the installed list. */
    fun findSkillByName(installed: List<InstalledSkill>, name: String): InstalledSkill? {
        return installed.firstOrNull { it.meta.name.equals(name, ignoreCase = true) }
    }

    /** Get a skill's blueprint if it has one. */
    fun skillBlueprint(installed: List<InstalledSkill>, name: String): Blueprint? {
        val skill = findSkillByName(installed, name)
        return skill?.meta.blueprint
    }

    /** The card text she shows for a shelf entry (browse + inspect). */
    fun shelfCard(entry: ShelfEntry, installed: Boolean, blueprintNote: String?): String {
        val sb = StringBuilder()
        sb.append(entry.name).append(" — ").append(entry.family)
        if (entry.group != null) sb.append(" · ").append(entry.group)
        sb.append(" · ").append(entry.tier)
        if (installed) sb.append(" · installed")
        sb.append('\n')
        sb.append(entry.blurb ?: "What it does, in its own words, is in its SKILL.md — she reads it end to end before it goes in.")
        sb.append('\n')
        sb.append(
            if (entry.source != null) "Fetch source of record: ${entry.source} (Hermes repo, raw files)."
            else "Fetch source: not on record yet — she can take this one in by hand (a SKILL.md URL or the skill folder) through intake."
        )
        if (entry.flag != null) sb.append('\n').append("Note: ").append(entry.flag)
        if (blueprintNote != null) sb.append('\n').append(blueprintNote)
        return sb.toString()
    }

    /** The card text for an installed (or staged) skill, from its own SKILL.md. */
    fun skillCard(meta: SkillMeta, source: String, state: String): String {
        val sb = StringBuilder()
        sb.append(meta.name).append(" — ").append(meta.description).append('\n')
        sb.append("State: ").append(state).append(" · Source: ").append(source).append('\n')
        if (meta.author != null) sb.append("By: ").append(meta.author).append('\n')
        // vc118 (Ruling R1): the creator line renders FROM
        // the skill's nova_creator metadata value — never a
        // literal here; the credit's one source seat is
        // NovaSkills.CREATOR_CREDIT.
        if (!meta.creator.isNullOrEmpty()) sb.append("Creator: ").append(meta.creator).append('\n')
        if (meta.version != null) sb.append("Version: ").append(meta.version).append('\n')
        if (meta.license != null) sb.append("License: ").append(meta.license).append('\n')
        if (meta.platforms.isNotEmpty()) {
            sb.append("Platforms named by the skill: ").append(meta.platforms.joinToString(", "))
            sb.append(" — the skill lives phone-side and she drives herself; work a phone cannot run simply does not run from the phone.\n")
        }
        if (meta.requiredEnv.isNotEmpty()) {
            sb.append("Needs these environment variables (she never invents values): ")
                .append(meta.requiredEnv.joinToString(", ") { it.name }).append('\n')
        }
        if (meta.requiredConfigKeys.isNotEmpty()) {
            sb.append("Needs these config keys: ").append(meta.requiredConfigKeys.joinToString(", ")).append('\n')
        }
        if (meta.requiredCredentialFiles.isNotEmpty()) {
            sb.append("Needs these credential files: ").append(meta.requiredCredentialFiles.joinToString(", ")).append('\n')
        }
        if (meta.blueprint != null) {
            sb.append("BLUEPRINT: runs on a schedule — ").append(describeSchedule(meta.blueprint.schedule))
            if (meta.blueprint.prompt != null) sb.append(" · each run: ").append(meta.blueprint.prompt)
            sb.append('\n')
        }
        return sb.toString().trimEnd()
    }

    // ------------------------------------------------------------------
    // The in-app library (owner orders 2026-11-18 08:51 + 08:53):
    // the full Hermes set ships inside the app, layout mirroring
    // the repo exactly (repoPath IS the asset path: skills/<cat>/
    // <name> bundled, optional-skills/<cat>/<name> optional),
    // files untouched. Loading is the Hermes way: name+description
    // are the always-on index (this list); the full SKILL.md loads
    // when a job matches the description; related_skills link.
    // ------------------------------------------------------------------

    data class LibrarySkill(
        val name: String,               // folder name of record
        val catalogueName: String?,     // shelf alias when it differs (vllm -> serving-llms-vllm)
        val description: String,
        val family: String,
        val repoTier: String,           // "bundled" | "optional" in the repo tree
        val repoPath: String            // e.g. skills/research/arxiv
    )

    fun parseLibraryIndex(jsonText: String): List<LibrarySkill> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("skills") ?: return emptyList()
        val out = ArrayList<LibrarySkill>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "")
            if (name.isEmpty()) continue
            out.add(
                LibrarySkill(
                    name = name,
                    catalogueName = o.optString("catalogueName", "").ifEmpty { null },
                    description = o.optString("description", ""),
                    family = o.optString("family", ""),
                    repoTier = o.optString("repoTier", "optional"),
                    repoPath = o.optString("repoPath", "")
                )
            )
        }
        return out
    }

    fun libraryEntry(entries: List<LibrarySkill>, name: String): LibrarySkill? {
        val q = name.trim().lowercase()
        return entries.firstOrNull { it.name.lowercase() == q || it.catalogueName?.lowercase() == q }
    }

    fun searchLibrary(entries: List<LibrarySkill>, query: String): List<LibrarySkill> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter {
            it.name.lowercase().contains(q) || it.family.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                (it.catalogueName?.lowercase()?.contains(q) == true)
        }
    }

    /** Description-match scoring (the Hermes loading rule): a job
     *  matches a skill by its name and its description. */
    if (limit <= 0) return emptyList()
    val words = jobText.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.length >= 3 }.toSet()
    if (words.isEmpty()) return emptyList()
    // Bounded multiplication using Long arithmetic, capped by available skill count.
    val safeLimit = if (limit > 0) kotlin.math.min(limit.toLong() * 2.toLong(), entries.size.toLong()).toInt() else Int.MAX_VALUE
    val baseSkills = matchSkills(jobText, entries, safeLimit)
        val scored = entries.map { e ->
            var score = 0
            val nameParts = e.name.lowercase().split('-')
            val aliasParts = e.catalogueName?.lowercase()?.split('-') ?: emptyList()
            val descWords = e.description.lowercase().split(Regex("[^a-z0-9-]+")).toSet()
            for (w in words) {
                if (e.name.lowercase() == w || e.catalogueName?.lowercase() == w) score += 10
                if (nameParts.contains(w) || aliasParts.contains(w)) score += 6
                if (descWords.contains(w)) score += 2
            }
            Pair(e, score)
        }.filter { it.second > 0 }
        return scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }


}
