package com.nova.agent

import java.security.MessageDigest

/**
 * NovaSelfKnowledge — SHE LEARNS HER SOURCE, HER FRAMEWORK
 * AND HER COMPONENTS (vc209, owner order 2026-11-30: "she
 * have to be able to learn her source code so she can know
 * what's the fix. I can come to u for fixing." / "She needs
 * to know her framework and all components.").
 *
 * The pure core of the study leg. The device shell
 * (NovaSelfHeal.checkSourceStudy, on the heal pass's quiet
 * cadence — never in the chat turn path) reads her carried
 * source library — the same library the source witness
 * installs and verifies — and this core distils it:
 *
 *  - one [FileStudy] per source file: the road its own
 *    header names, the declarations it holds, the heal and
 *    report stages it raises — filed into her cabinet as
 *    knowledge notes in her words through NovaLearn's
 *    filing door (fingerprint discipline is the door's
 *    own: a file is re-studied only when its fingerprint
 *    changes — [changedRels] is the pass's decision).
 *  - the COMPONENT ROSTER, derived from her actual shipped
 *    composition and nothing else: her tool census, her
 *    connector tiles, her Settings categories and her
 *    manifest components, each parsed from the carried
 *    texts by the parsers below, plus every source file.
 *    If a component stands in the binary, it stands in
 *    the roster; the fixture proves the parsed censuses
 *    equal the runtime ones.
 *  - the FRAMEWORK MAP: her files grouped into the areas
 *    they compose (her Linux and the build roads, the
 *    turn and her loop, her work service, the bus, the cabinet
 *    and vault, her brain and router, her connectors and
 *    settings, her self-watch and recovery) — how the
 *    parts fit and pass work to each other.
 *  - the DIAGNOSIS the self-heal legs append to a defect
 *    report no standing repair covers ([diagnosisAppendix]):
 *    the owning file and component, its connections, the
 *    likely cause and the fix, in plain words he can
 *    carry to the workshop.
 *
 * THE LINE, in code as in word: this knowledge is for
 * KNOWING. Nothing here — and nothing in the shell that
 * calls it — writes, edits, rebuilds or re-signs Nova
 * herself; this file holds no file-writing code at all.
 * Standing repairs still apply on the fly exactly as
 * shipped; this core only names what they cannot cover.
 */
object NovaSelfKnowledge {

    // ---------- one studied file ----------

    /** One source file, distilled: [rel] its path in the
     *  carried library, [name] its simple file name, [road]
     *  the road its own header doc names (its first
     *  sentences, distilled), [declarations] its top-level
     *  declaration names, [stages] the heal/report stage
     *  strings it raises. */
    data class FileStudy(
        val rel: String,
        val name: String,
        val road: String,
        val declarations: List<String>,
        val stages: List<String>
    )

    /** One component of her composition, known by name:
     *  what it does, and what it connects to (other roster
     *  names — source files by simple name). */
    data class Component(
        val name: String,
        val kind: String,
        val does: String,
        val connects: List<String>
    )

    /** A note ready for the cabinet filing door: the
     *  door's own source key, its L0/L1 lines, the body in
     *  her words, and the source text whose fingerprint
     *  the door files by. */
    data class StudyNote(
        val source: String,
        val l0: String,
        val l1: String,
        val body: String,
        val sourceText: String
    )

    /** SHA-256 of a text, bare lower-case hex — the
     *  fingerprint her in-hand discipline compares. */
    fun fingerprint(text: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private val TOP_DECL = Regex(
        """^(?:public\s+|internal\s+|private\s+|sealed\s+|data\s+|abstract\s+|open\s+|final\s+)*(?:class|object|interface|enum\s+class|fun|val|var|typealias)\s+(?:<[^>]+>\s+)?([A-Za-z_][\w]*)"""
    )
    private val STAGE_CALL = Regex("""(?:journal|notePassFailure|queueWatchReport)\("([a-z0-9][a-z0-9\-]*)"""")

    /** The road a file's own header names: the leading
     *  block comment's first sentences, comment marks
     *  stripped, whitespace folded, capped — the file's
     *  own summary of itself, distilled, never the whole
     *  header carried verbatim. */
    fun roadOf(text: String): String {
        val start = text.indexOf("/**")
        if (start < 0) return ""
        val end = text.indexOf("*/", start)
        if (end < 0) return ""
        val raw = text.substring(start + 3, end)
        val cleaned = raw.lines()
            .map { it.trim().removePrefix("*").trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return ""
        // The first two sentences carry the road; the rest
        // is detail the note points back to the file for.
        val sentences = cleaned.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotEmpty() }
        val road = sentences.take(2).joinToString(" ")
        return if (road.length > 340) road.substring(0, 337).trimEnd() + "…" else road
    }

    /** Distil one source file into its [FileStudy]. Pure
     *  over the file's text — the fixture drives this over
     *  synthetic and real files alike. */
    fun studyFile(rel: String, text: String): FileStudy {
        val name = rel.substringAfterLast('/')
        val declarations = ArrayList<String>()
        for (line in text.lines()) {
            if (line.isEmpty() || line[0].isWhitespace()) continue
            val m = TOP_DECL.find(line) ?: continue
            val d = m.groupValues[1]
            if (d.isNotEmpty() && d !in declarations) declarations.add(d)
        }
        val stages = STAGE_CALL.findAll(text).map { it.groupValues[1] }.distinct().sorted().toList()
        val road = roadOf(text)
        return FileStudy(
            rel = rel,
            name = name,
            road = if (road.isNotEmpty()) road else "One of her source files — its header carries no summary, so she knows it by its declarations and the stages it raises.",
            declarations = declarations,
            stages = stages
        )
    }

    /** The other source files a file works beside, by
     *  name: the roster files its text names outright.
     *  Sorted, capped — a connection is a name she can
     *  follow, not a guess. */
    fun connectionsFor(text: String, fileNames: List<String>, selfName: String): List<String> {
        val out = ArrayList<String>()
        for (other in fileNames) {
            if (other == selfName) continue
            val base = other.removeSuffix(".kt").removeSuffix(".java")
            if (base.length < 6) continue
            if (Regex("""\b""" + Regex.escape(base) + """\b""").containsMatchIn(text)) out.add(other)
        }
        return out.sorted().take(12)
    }

    /** The cabinet note for one studied file, in her
     *  words: what road it owns, what it holds, the
     *  stages its breaks surface under, what it works
     *  beside, and the standing truth about its fix. */
    fun noteFor(study: FileStudy, connections: List<String>): StudyNote {
        val body = StringBuilder()
        body.append(study.name).append(" — ").append(study.road).append("\n")
        body.append(
            "What it holds: " +
                if (study.declarations.isNotEmpty()) study.declarations.joinToString(", ") + "."
                else "no top-level declarations of its own — a body of small pieces under other names."
        ).append("\n")
        body.append(
            "Its reports and heals carry these stages: " +
                if (study.stages.isNotEmpty()) study.stages.joinToString(", ") + "."
                else "none — it raises no heal stage of its own."
        ).append("\n")
        body.append(
            "It works beside: " +
                if (connections.isNotEmpty()) connections.joinToString(", ") + "."
                else "nothing else in her source by name."
        ).append("\n")
        body.append("When it breaks: the break surfaces under the stages above, and the fix is a workshop build carrying this file as shipped — I know this file; I do not rewrite it.\n")
        body.append("Source: her carried source, ").append(study.rel).append(".")
        return StudyNote(
            source = "her carried source: " + study.rel,
            l0 = study.name,
            l1 = study.road,
            body = body.toString(),
            sourceText = ""
        )
    }

    /** The pass's incremental decision: the rels whose
     *  current fingerprint differs from the studied one
     *  (new files included), sorted. A file whose
     *  fingerprint stands is never re-studied. */
    fun changedRels(studied: Map<String, String>, current: Map<String, String>): List<String> =
        current.entries.filter { (rel, fp) -> studied[rel] != fp }.map { it.key }.sorted()

    /** One study pass over a source tree, pure: the
     *  notes to file (one per changed file, each carrying
     *  its file's text as the filing door's fingerprint
     *  source), the studies made, and the new fingerprint
     *  index. The shell runs this exact composition over
     *  the real library and files the notes through
     *  NovaLearn; the fixture runs it over a fixture tree
     *  and counts what a second pass re-studies. */
    data class PassResult(
        val notes: List<StudyNote>,
        val studied: List<FileStudy>,
        val newIndex: Map<String, String>
    )

    fun studyPass(files: Map<String, String>, studiedIndex: Map<String, String>): PassResult {
        val current = files.mapValues { (_, text) -> fingerprint(text) }
        val changed = changedRels(studiedIndex, current)
        val names = files.keys.map { it.substringAfterLast('/') }
        val studied = changed.map { rel -> studyFile(rel, files.getValue(rel)) }
        val notes = changed.map { rel ->
            val text = files.getValue(rel)
            val study = studyFile(rel, text)
            noteFor(study, connectionsFor(text, names, study.name)).copy(sourceText = text)
        }
        return PassResult(notes, studied, current)
    }

    // ---------- the censuses, parsed from her carried texts ----------

    /** Strip // line comments without touching string
     *  literals — the census blocks carry quoted words in
     *  their comments, and a census that counts comments
     *  is not a census. */
    fun stripLineComments(text: String): String {
        val sb = StringBuilder()
        var inString = false
        var escaped = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                sb.append(c)
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                i++
            } else if (c == '"') {
                inString = true
                sb.append(c)
                i++
            } else if (c == '/' && i + 1 < text.length && text[i + 1] == '/') {
                while (i < text.length && text[i] != '\n') i++
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** The listOf( ... ) block that follows [marker] in
     *  comment-stripped text, parens balanced, string
     *  literals respected; "" when it does not stand. */
    private fun listBlockAfter(text: String, marker: String): String {
        val clean = stripLineComments(text)
        val at = clean.indexOf(marker)
        if (at < 0) return ""
        val open = clean.indexOf("listOf(", at)
        if (open < 0) return ""
        var depth = 0
        var inString = false
        var escaped = false
        var i = open + "listOf".length
        val start = i + 1
        while (i < clean.length) {
            val c = clean[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == '(') {
                depth++
            } else if (c == ')') {
                depth--
                if (depth == 0) return clean.substring(start, i)
            }
            i++
        }
        return ""
    }

    private fun stringLiterals(block: String): List<String> {
        val out = ArrayList<String>()
        val re = Regex("""^"((?:[^"\\]|\\.)*)"""")
        var i = 0
        while (i < block.length) {
            if (block[i] == '"') {
                val m = re.find(block.substring(i))
                if (m != null) {
                    out.add(m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\"))
                    i += m.value.length
                    continue
                }
            }
            i++
        }
        return out
    }

    /** Her tool census, parsed from NovaBrains' own
     *  ALL_TOOL_NAMES block. */
    fun parseToolNames(brainsText: String): List<String> =
        stringLiterals(listBlockAfter(brainsText, "ALL_TOOL_NAMES"))

    /** Her connector tiles, parsed from NovaConnectors'
     *  TILES block: (id, display name, group) triples. */
    fun parseTiles(connectorsText: String): List<Triple<String, String, String>> {
        val block = listBlockAfter(connectorsText, "val TILES")
        if (block.isEmpty()) return emptyList()
        return Regex("""Tile\("([^"]+)",\s*"([^"]+)",\s*"([^"]+)"""")
            .findAll(block).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
    }

    /** Her Settings categories, parsed from NovaSettings'
     *  CATEGORIES block: the category ids, in order. */
    fun parseCategoryIds(settingsText: String): List<String> {
        val block = listBlockAfter(settingsText, "val CATEGORIES")
        if (block.isEmpty()) return emptyList()
        return Regex("""Category\("([^"]+)"""").findAll(block).map { it.groupValues[1] }.toList()
    }

    /** Her manifest components, parsed from the manifest
     *  she carries: (kind, class name) pairs for every
     *  activity, service, receiver and provider tag. */
    fun parseManifestComponents(manifestText: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val tagRe = Regex("""<(activity|activity-alias|service|receiver|provider)\b[^>]*?android:name="([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
        for (m in tagRe.findAll(manifestText)) {
            val kind = if (m.groupValues[1] == "activity-alias") "activity" else m.groupValues[1]
            out.add(kind to m.groupValues[2])
        }
        return out
    }

    // ---------- the roster + the framework map ----------

    /** The framework area a source file composes, by its
     *  name family — her architecture read off her own
     *  composition, with one honest remainder area. */
    fun areaOf(fileName: String): String = when {
        fileName.startsWith("NovaLinux") || fileName.startsWith("NovaApkRoad") ||
            fileName.startsWith("NovaAppBuild") || fileName.startsWith("NovaBuildLoop") ->
            "Her Linux and the build roads"
        fileName.startsWith("NovaChat") || fileName.startsWith("NovaContext") ||
            fileName.startsWith("NovaLoop") || fileName.startsWith("NovaSteps") ||
            fileName.startsWith("NovaTurn") ->
            "The turn and her loop"
        fileName.startsWith("NovaDaemon") || fileName.startsWith("NovaWork") ||
            fileName.startsWith("NovaSentinel") || fileName.startsWith("NovaCron") ||
            fileName.startsWith("NovaAutoRun") || fileName.startsWith("NovaAutoResume") ->
            "The daemon and her scheduled work"
        fileName.startsWith("NovaBus") ->
            "The bus between her parts"
        fileName.startsWith("NovaMemoryVault") || fileName.startsWith("NovaVault") ||
            fileName.startsWith("NovaCabinet") || fileName.startsWith("NovaLearn") ||
            fileName.startsWith("NovaInHand") ->
            "The cabinet and vault — her memory body"
        fileName.startsWith("NovaBrains") ->
            "Her brain and the router seats"
        fileName.startsWith("NovaConnectors") || fileName.startsWith("NovaSettings") ->
            "Her connectors and settings doors"
        fileName.startsWith("NovaSelfHeal") || fileName.startsWith("NovaSelfWatch") ||
            fileName.startsWith("NovaWatchdog") || fileName.startsWith("NovaRecovery") ||
            fileName.startsWith("NovaSnapshots") || fileName.startsWith("NovaSelfKnowledge") ->
            "Her self-watch and recovery"
        else -> "Her app — other roads"
    }

    /** The framework note's body: her areas, the files
     *  that compose each, and how work passes between
     *  them — composed from the studies alone. */
    fun frameworkText(studies: List<FileStudy>): String {
        val byArea = LinkedHashMap<String, MutableList<FileStudy>>()
        for (s in studies) byArea.getOrPut(areaOf(s.name)) { ArrayList() }.add(s)
        val sb = StringBuilder()
        sb.append("Her framework — how her parts fit, learned from her own carried source.\n")
        sb.append("A turn runs her unified loop: the chat takes his words in, her brain answers or calls a tool, the tool's road does the work, and the answer returns through the same loop. The daemon keeps her jobs, her rules and her schedule between turns; the bus carries word between her parts; her Linux is where her hands work; the cabinet and vault are her memory body; her self-watch and recovery keep the whole standing and say so when a part breaks.\n")
        for ((area, files) in byArea) {
            sb.append("\n").append(area).append(": ")
            sb.append(files.joinToString(", ") { it.name }).append(".")
        }
        return sb.toString()
    }

    /** The full roster, derived from her carried texts +
     *  her studied files. One entry per component that
     *  stands in her composition — tools, connector
     *  tiles, Settings categories, manifest components,
     *  and every source file as itself. */
    fun roster(
        brainsText: String,
        connectorsText: String,
        settingsText: String,
        manifestText: String,
        studies: List<FileStudy>,
        connectionsByFile: Map<String, List<String>>
    ): List<Component> {
        val out = ArrayList<Component>()
        for (tool in parseToolNames(brainsText)) {
            out.add(Component(tool, "tool", "a tool she calls in her loop", emptyList()))
        }
        for ((id, name, group) in parseTiles(connectorsText)) {
            out.add(Component(id, "connector", "her $name door (the $group group) — connect, state and disconnect through the one registry", listOf("NovaConnectors.kt")))
        }
        for (id in parseCategoryIds(settingsText)) {
            out.add(Component(id, "settings", "a Settings category — one of the tabs he steers her by", listOf("NovaSettings.kt")))
        }
        val fileNames = studies.map { it.name }
        for ((kind, cls) in parseManifestComponents(manifestText)) {
            val simple = cls.substringAfterLast('.')
            val file = fileNames.firstOrNull { it.removeSuffix(".kt").removeSuffix(".java") == simple }
            out.add(
                Component(
                    cls, "manifest:$kind",
                    "a $kind Android runs for her — declared in her manifest, alive outside her chat",
                    if (file != null) listOf(file) else emptyList()
                )
            )
        }
        for (s in studies) {
            out.add(Component(s.name, "source file", s.road, connectionsByFile[s.name] ?: emptyList()))
        }
        return out
    }

    /** The roster note's body: one line per component —
     *  its name, its kind, what it does, what it
     *  connects to. */
    fun rosterText(roster: List<Component>): String {
        val sb = StringBuilder()
        sb.append("Her components — every part she is made of, by name, learned from her own carried source.\n")
        for (c in roster) {
            sb.append("\n").append(c.name).append(" (").append(c.kind).append(") — ").append(c.does)
            if (c.connects.isNotEmpty()) {
                sb.append(" Connects to: ").append(c.connects.joinToString(", ")).append(".")
            }
        }
        return sb.toString()
    }

    /** The canonical learned-map text (framework +
     *  roster): the text whose fingerprint decides
     *  whether the derived notes re-file, and the text
     *  the diagnosis legs read back. */
    fun mapText(studies: List<FileStudy>, roster: List<Component>): String =
        frameworkText(studies) + "\n\n" + rosterText(roster)

    // ---------- the diagnosis ----------

    /** The cause + fix pair a break's own words point to,
     *  in plain words. Deterministic over the report
     *  text — a named shape for the shapes her wards
     *  actually report, one honest default for the rest. */
    fun causeAndFix(breakText: String): Pair<String, String> {
        val t = breakText.lowercase()
        return when {
            t.contains("checksum") || t.contains("does not match") || t.contains("sha-256") && t.contains("match") ->
                "the bytes on the phone are not the bytes this build shipped" to
                    "a fixed build whose carried bundle matches its pin, installed over this one"
            t.contains("exec") && t.contains("bit") ->
                "a tool lost the run-rights its extraction should have restored" to
                    "her standing repair restores the bits in place; if it keeps coming back, the workshop's extraction leg is the fix"
            t.contains("not been extracted") || t.contains("could not be opened") || t.contains("missing") || t.contains("no source") ->
                "a piece she carries never landed on the phone, or was taken off it" to
                    "a fixed build that carries the piece and extracts it again"
            t.contains("stale") ->
                "what stands on the phone is from an older build than the one running" to
                    "a fixed build that re-seeds it at this build's stamp"
            else ->
                "the break is inside this road as it shipped" to
                    "the workshop reads this road's source and ships the fix in a build"
        }
    }

    /** The diagnosis a defect report gains when the
     *  learned map can locate the break: the owning file
     *  or component, its connections, the likely cause
     *  and the fix — or "" when the map names nothing in
     *  the report (an unlocated break keeps its report
     *  exactly as the ward wrote it). Location order: a
     *  study whose heal stage the report carries; a
     *  roster component the report names; a study whose
     *  file or declaration the report names. */
    fun diagnosisAppendix(
        stage: String,
        breakText: String,
        studies: List<FileStudy>,
        roster: List<Component>
    ): String {
        var ownerName = ""
        var ownerDoes = ""
        var connects: List<String> = emptyList()
        val byStage = studies.firstOrNull { stage.isNotEmpty() && stage in it.stages }
        if (byStage != null) {
            ownerName = byStage.name
            ownerDoes = byStage.road
            val comp = roster.firstOrNull { it.name == byStage.name }
            connects = comp?.connects ?: emptyList()
        } else {
            val named = roster
                .filter { it.name.length >= 4 && breakText.contains(it.name, ignoreCase = true) }
                .maxByOrNull { it.name.length }
            if (named != null) {
                ownerName = named.name
                ownerDoes = named.does
                connects = named.connects
            } else {
                val byFile = studies.firstOrNull { s ->
                    breakText.contains(s.name, ignoreCase = true) ||
                        s.declarations.any { d -> d.length >= 6 && breakText.contains(d, ignoreCase = true) }
                }
                if (byFile != null) {
                    ownerName = byFile.name
                    ownerDoes = byFile.road
                    val comp = roster.firstOrNull { it.name == byFile.name }
                    connects = comp?.connects ?: emptyList()
                }
            }
        }
        if (ownerName.isEmpty()) return ""
        val (cause, fix) = causeAndFix(breakText)
        val sb = StringBuilder()
        sb.append("Diagnosis from my source knowledge: this break sits in ").append(ownerName)
        sb.append(" — ").append(ownerDoes)
        if (connects.isNotEmpty()) {
            sb.append(" It connects to ").append(connects.joinToString(", ")).append(".")
        }
        sb.append(" Likely cause: ").append(cause).append(".")
        sb.append(" The fix: ").append(fix).append(".")
        sb.append(" I can prepare a bounded source change and have the supported self-maintenance road compile-check it. My on-phone self-build can produce unsigned APKs. Her complete update goes through the trusted lineage-signing road, then I verify the returned package. I never claim a Nova rebuild without that evidence.")
        return sb.toString()
    }
}
