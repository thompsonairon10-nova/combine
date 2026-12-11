package com.nova.agent

import org.json.JSONObject
import java.io.File

/**
 * NovaVaultLibrary — the vault becomes the COMPLETE,
 * ORGANIZED library of Nova (owner, voice call 2026-11-23
 * 07:47 EST: "I need everything in that vault. Every piece
 * of information of Nova I need in that vault… And you need
 * to organize it right"; refined 07:48: "Each piece of
 * information in there need to have its own node").
 *
 * Before this build the vault held her memories, goals,
 * people, chats, her standing documents, the repos index,
 * and ONE aggregate distilled record of her carried source
 * census. Not in the vault as knowledge: her 61 shipped
 * documents (app-side only), her skills (machinery only),
 * her Linux tool inventory (never distilled), her codebase
 * per file, her UI layout, her languages.
 *
 * This file files ALL of it, one node per piece, in wings
 * under `vault/library/`, through NovaVaultNotes'
 * disciplined filing (idempotent, path-stable, his edits
 * win). The pinpoint rule (build 58) sends her agents to
 * the vault FIRST — this is what makes the first stop
 * complete.
 *
 * Wings:
 *  - documents/<section>/ — every shipped document in full,
 *    one note each, + a section index note per section;
 *  - framework/ — the unified loop as a first-class node
 *    (its full text) + the framework index node (the layers,
 *    the router, the roster, the state — linking the
 *    architecture document notes);
 *  - skills/<family>/ — every skill, one note each (its own
 *    SKILL.md body is the knowledge), + a family index note;
 *  - tools/ — every invocable Linux tool name (420 payload
 *    files + 261 dedupe aliases = 681), one note each,
 *    carrying its dependencies BOTH ways (owner, 07:45 EST:
 *    install-time AND runtime, sourced from the payload's
 *    reality — the shipped binary's own DT_NEEDED table,
 *    script shebangs, the dedupe map, payload support
 *    paths), + a family index note per tool family;
 *  - code/ — the codebase wing: one note per source area
 *    (her source library's own system families), every
 *    carried file listed with its header line and its L2
 *    pointer into files/linux/source/. The full text stays
 *    in the carried library — the vault indexes and reads
 *    it; no 6+ MB of raw files duplicated as loose notes;
 *  - languages/ — one node per programming language she
 *    knows, with the evidence and where her material lives;
 *  - layout/ — one note per documented screen/area, from
 *    her product documents;
 *  - knowledge — pointed-material nodes (the point-and-learn
 *    filing): one node per distilled piece, filed under its
 *    family (tools/ or skills/) with its source named in the
 *    body; first resident Appium (owner rider, 2026-11-23),
 *    learned at levels 1-2 — the know is hers, nothing from
 *    the source runs in her.
 *
 * Facts that exist only at build time (the payload's ELF
 * tables, the language evidence, the layout set) are mined
 * by gates/gen_vault_library.py into the committed asset
 * assets/vault-library-facts.json; everything else is read
 * live at ingest (her docs, her skills, the extracted
 * source library's INDEX.md). Re-running the generator is
 * freeze-owed whenever the payload, skills, docs or
 * indexes change.
 *
 * The dir-seam core ([ingestAt]) takes plain facts, so the
 * host fixture drives it with the real tree's facts.
 * Nothing here throws into a caller.
 */
object NovaVaultLibrary {

    const val FOLDER = "library"
    const val LEDGER = "libraryLedger"
    private const val FACTS_ASSET = "vault-library-facts.json"

    // ---------- facts (plain data; the seams gather them) ----------

    data class DocFact(val section: String, val name: String, val text: String)
    data class SkillFact(val name: String, val family: String, val familySlug: String, val description: String, val body: String)
    data class ToolFact(
        val name: String, val kind: String, val interp: String, val size: Long,
        val needed: List<String>, val canonical: String, val support: List<String>
    )
    data class LangFact(val name: String, val slug: String, val evidence: List<String>, val pointers: List<String>)
    data class LayoutFact(val name: String, val slug: String, val doc: String, val lead: String)
    data class KnowFact(val title: String, val slug: String, val family: String, val l0: String, val body: String, val source: String)
    data class CodeFileFact(val path: String, val header: String)
    data class CodeAreaFact(val area: String, val files: List<CodeFileFact>)

    data class Facts(
        val documents: List<DocFact>,
        val skills: List<SkillFact>,
        val tools: List<ToolFact>,
        val languages: List<LangFact>,
        val layouts: List<LayoutFact>,
        val codeAreas: List<CodeAreaFact>?,
        val payloadVersion: String,
        val payloadSha: String,
        val knowledge: List<KnowFact> = emptyList()
    )

    data class Report(
        val created: Int, val updated: Int, val unchanged: Int,
        val editKept: Int, val notes: Int
    )

    // ---------- small helpers ----------

    private fun sha8(text: String): String = NovaVaultNotes.sha(text).take(8)

    private fun firstHeading(text: String): String {
        for (line in text.lines()) {
            val t = line.trim()
            if (t.startsWith("# ")) return t.removePrefix("# ").trim()
            if (t.isNotEmpty() && !t.startsWith("#")) break
        }
        return ""
    }

    private fun firstProse(text: String): String {
        var inFence = false
        for (line in text.lines()) {
            val t = line.trim()
            if (t.startsWith("```")) { inFence = !inFence; continue }
            if (inFence || t.isEmpty() || t.startsWith("#") || t.startsWith("|") || t.startsWith("---")) continue
            return t
        }
        return ""
    }

    /** Tool families from the payload's own shape: a dedupe
     *  alias of the coreutils multicall binary IS a coreutil
     *  (the payload says so); the rest by name, curated. */
    fun familyOf(t: ToolFact): String {
        val n = t.name
        return when {
            n == "git" || n.startsWith("git-") || n.startsWith("git") && n.length <= 5 -> "git"
            n.startsWith("clang") || n.startsWith("llvm-") || n.startsWith("aarch64-linux-android-") ||
                n in setOf("lld", "ld.lld", "ld64.lld", "analyze-build", "scan-build", "wasm-ld") -> "clang-llvm"
            n.startsWith("python") || n.startsWith("pip") -> "python"
            n == "node" || n == "corepack" -> "node"
            n in setOf("curl", "wget", "ssh", "scp", "sftp", "slogin", "sshd", "openssl", "rsync", "nc", "ftp", "telnet") -> "network"
            n in setOf("am", "pm", "cmd", "app_process", "dalvikvm") -> "android"
            n in setOf("make", "cmake", "ninja", "cc", "gcc", "g++", "cpp", "ld", "ar", "ranlib", "strip", "objcopy", "readelf", "nm", "objdump", "size", "strings", "elfedit") -> "build"
            n in setOf("vi", "vim", "nvim", "nano", "ed", "ex", "view") -> "editors"
            n == "tar" || n.startsWith("gz") || n.startsWith("bz") || n.startsWith("xz") ||
                n in setOf("zip", "unzip", "zstd", "unzstd", "7z", "unrar", "cpio") -> "archive"
            t.kind == "alias" && t.canonical == "usr/bin/[" -> "coreutils"
            n in setOf("bash", "sh", "[", "test") -> "shell"
            else -> "general"
        }
    }

    private val FAMILY_TITLES = mapOf(
        "git" to "Git family", "clang-llvm" to "Clang / LLVM toolchain", "python" to "Python",
        "node" to "Node", "network" to "Network tools", "android" to "Android shell tools",
        "build" to "Build tools", "editors" to "Editors", "archive" to "Archive & compression",
        "coreutils" to "Coreutils (multicall)", "shell" to "Shell", "general" to "General utilities"
    )

    // ---------- note bodies ----------

    private fun toolBody(t: ToolFact, facts: Facts): String {
        val sb = StringBuilder()
        sb.append("# ").append(t.name).append('\n')
        val fam = FAMILY_TITLES[familyOf(t)] ?: "General utilities"
        sb.append('\n')
        when (t.kind) {
            "elf" -> sb.append("A compiled tool in her Linux (an ELF binary), in the $fam. ")
            "script" -> sb.append("A script tool in her Linux, in the $fam. ")
            "alias" -> sb.append("An invocable name in her Linux, in the $fam: the payload stores its bytes once, as ${t.canonical}, and this name resolves to it (her dedupe map, dedupe.idx). ")
            else -> sb.append("A tool in her Linux, in the $fam. ")
        }
        sb.append("It lives at usr/bin/${t.name} in her Linux payload and runs from files/linux/usr/bin/${t.name} once her Linux has settled.\n")
        sb.append("\n## Install-time dependencies\n")
        sb.append("- The baked payload itself: assets/linux-payload.zip (version ${facts.payloadVersion}, sha256 ${facts.payloadSha.take(16)}…) — this tool ships inside it; there is no separate install step and no other road in.\n")
        sb.append("- Her Linux settles (extracts) the payload into files/linux/usr before any tool runs; this tool's own footprint in the payload is ${t.size} bytes")
        if (t.kind == "alias") sb.append(", carried by its canonical file ${t.canonical}")
        sb.append(".\n")
        if (t.canonical.isNotEmpty() && t.kind != "alias") {
            sb.append("- Dedupe: the payload's dedupe.idx maps this file's content — its bytes are stored once and shared.\n")
        }
        if (t.support.isNotEmpty()) {
            sb.append("- Support paths that ship with it in the payload: ${t.support.joinToString(", ")}.\n")
        }
        sb.append("\n## Runtime dependencies\n")
        when (t.kind) {
            "elf", "alias" -> {
                if (t.needed.isNotEmpty()) {
                    sb.append("- Libraries the shipped binary itself names (its DT_NEEDED table, read from the binary in her payload): ${t.needed.joinToString(", ")} — each resolves from usr/lib in her prefix at run time.\n")
                } else {
                    sb.append("- No DT_NEEDED libraries were read from the shipped binary.\n")
                }
                if (t.kind == "alias") sb.append("- The code that runs is ${t.canonical}'s; this name is its alias.\n")
            }
            "script" -> {
                sb.append("- Interpreter, from the script's own first line as shipped: ${t.interp} — the interpreter must stand in her Linux for this tool to run.\n")
            }
            else -> sb.append("- No runtime dependencies were read from the payload for this tool.\n")
        }
        return sb.toString()
    }

    // ---------- the ingest ----------

    /**
     * File the whole library from [facts]. Returns counts;
     * journals one summary line (+ one line per kept edit,
     * capped). Never throws.
     */
    fun ingestAt(storeDir: File, facts: Facts, now: Long): Report {
        var created = 0; var updated = 0; var unchanged = 0; var editKept = 0
        val keptEdits = ArrayList<String>()
        try {
            if (!NovaMemoryVault.isMigrated(storeDir)) return Report(0, 0, 0, 0, 0)
            val state = NovaVaultNotes.stateJson(storeDir)
            val prescanned = NovaVaultNotes.scanFolder(storeDir, FOLDER).associateBy { it.id }
            fun file(
                subDir: String, id: String, label: String, l0: String, l1: String,
                source: String, body: String
            ): NovaVaultNotes.Filed {
                val r = NovaVaultNotes.fileNote(
                    storeDir, state, LEDGER, FOLDER, subDir, id, "library",
                    label, l0, l1, source, body, now, prescanned
                )
                when (r.outcome) {
                    NovaVaultNotes.Outcome.CREATED -> created++
                    NovaVaultNotes.Outcome.UPDATED -> updated++
                    NovaVaultNotes.Outcome.UNCHANGED -> unchanged++
                    NovaVaultNotes.Outcome.EDIT_KEPT -> { editKept++; if (keptEdits.size < 12) keptEdits.add(r.relPath) }
                }
                return r
            }
            fun link(relPath: String): String = "[[${relPath.removeSuffix(".md")}]]"

            // ---- documents wing (members, then section indexes) ----
            val docLinks = HashMap<String, String>()
            for (d in facts.documents) {
                val slug = NovaMemoryVault.slugOf(d.name.removeSuffix(".md"))
                val id = "lib-doc-${d.section}-$slug"
                val title = firstHeading(d.text).ifEmpty { d.name }
                val r = file(
                    "documents/${d.section}", id, title,
                    "$title — her document (${d.section})",
                    firstProse(d.text), "library/documents/${d.section}", d.text
                )
                docLinks[id] = r.relPath
            }
            for ((section, docs) in facts.documents.groupBy { it.section }) {
                val body = StringBuilder("# Her documents — $section\n\nOne node per document, in full.\n")
                for (d in docs.sortedBy { it.name }) {
                    val slug = NovaMemoryVault.slugOf(d.name.removeSuffix(".md"))
                    val id = "lib-doc-$section-$slug"
                    val title = firstHeading(d.text).ifEmpty { d.name }
                    body.append("\n- ").append(link(docLinks[id] ?: "")).append(" — ").append(title)
                }
                file(
                    "documents", "lib-docindex-$section", "Documents — $section",
                    "Her documents, $section: ${docs.size} documents, one node each",
                    "", "library/documents", body.toString()
                )
            }

            // ---- framework wing: the loop first-class + the framework index ----
            val loopDoc = facts.documents.firstOrNull { it.name == "unified-loop.md" }
            var loopRel = ""
            if (loopDoc != null) {
                val r = file(
                    "framework", "lib-loop", "The unified loop",
                    "The unified loop — her one loop for coding and debugging",
                    firstProse(loopDoc.text), "library/framework", loopDoc.text
                )
                loopRel = r.relPath
            }
            run {
                val body = StringBuilder()
                body.append("# Her framework\n\nThe organized map of how she is built: the loop, the layers, and the documents that carry them.\n")
                if (loopRel.isNotEmpty()) body.append("\n- ").append(link(loopRel)).append(" — the unified loop, first-class")
                val arch = facts.documents.filter { it.section == "architecture" || it.section == "quality" }
                for (d in arch.sortedBy { it.name }) {
                    val slug = NovaMemoryVault.slugOf(d.name.removeSuffix(".md"))
                    val rel = docLinks["lib-doc-${d.section}-$slug"] ?: continue
                    body.append("\n- ").append(link(rel)).append(" — ").append(firstHeading(d.text).ifEmpty { d.name })
                }
                file(
                    "framework", "lib-framework", "Her framework",
                    "Her framework: the loop, the layers, the architecture + quality documents",
                    "", "library/framework", body.toString()
                )
            }

            // ---- skills wing ----
            val skillLinks = HashMap<String, String>()
            for (s in facts.skills) {
                val id = "lib-skill-${s.familySlug}-${NovaMemoryVault.slugOf(s.name)}-${sha8(s.name)}"
                val body = "# ${s.name}\n\n${s.description}\n\n${s.body}"
                val r = file(
                    "skills/${s.familySlug}", id, s.name,
                    "${s.name} — skill (${s.family}): ${s.description}",
                    s.description, "library/skills/${s.familySlug}", body
                )
                skillLinks[id] = r.relPath
            }
            for ((famSlug, skills) in facts.skills.groupBy { it.familySlug }) {
                val famName = skills.first().family
                val body = StringBuilder("# Skills — $famName\n\nOne node per skill.\n")
                for (s in skills.sortedBy { it.name }) {
                    val id = "lib-skill-$famSlug-${NovaMemoryVault.slugOf(s.name)}-${sha8(s.name)}"
                    body.append("\n- ").append(link(skillLinks[id] ?: "")).append(" — ").append(s.description)
                }
                file(
                    "skills", "lib-skillindex-$famSlug", "Skills — $famName",
                    "Her skills, $famName: ${skills.size} skills, one node each",
                    "", "library/skills", body.toString()
                )
            }

            // ---- tools wing ----
            val toolLinks = HashMap<String, String>()
            for (t in facts.tools) {
                val id = "lib-tool-${NovaMemoryVault.slugOf(t.name)}-${sha8(t.name)}"
                val body = toolBody(t, facts)
                val kindLine = when (t.kind) {
                    "elf" -> "compiled (ELF)"
                    "script" -> "script (${t.interp})"
                    "alias" -> "alias of ${t.canonical}"
                    else -> t.kind
                }
                val r = file(
                    "tools", id, t.name,
                    "${t.name} — Linux tool, $kindLine: deps both ways in the note",
                    firstProse(body), "library/tools/${familyOf(t)}", body
                )
                toolLinks[id] = r.relPath
            }
            for ((fam, tools) in facts.tools.groupBy { familyOf(it) }) {
                val title = FAMILY_TITLES[fam] ?: fam
                val body = StringBuilder("# Linux tools — $title\n\nOne node per tool; every tool note carries its install-time and runtime dependencies.\n")
                for (t in tools.sortedBy { it.name }) {
                    val id = "lib-tool-${NovaMemoryVault.slugOf(t.name)}-${sha8(t.name)}"
                    body.append("\n- ").append(link(toolLinks[id] ?: "")).append(" — ${t.name} (${t.kind})")
                }
                file(
                    "tools", "lib-toolindex-$fam", "Tools — $title",
                    "Her Linux tools, $title: ${tools.size} tools, one node each",
                    "", "library/tools", body.toString()
                )
            }

            // ---- languages wing ----
            for (l in facts.languages) {
                val body = StringBuilder("# ${l.name}\n\nWhat she knows of it, from her own carried material:\n")
                for (e in l.evidence) body.append("\n- ").append(e)
                body.append("\n\n## Where her material lives (L2)\n")
                for (p in l.pointers) body.append("\n- ").append(p)
                body.append("\n\nHer patterns and hard-won lessons in this language are the failure indexes and source above — distilled knowledge, filed under the point-and-learn law; his corrections in this vault override them.\n")
                file(
                    "languages", "lib-lang-${l.slug}", l.name,
                    "${l.name} — a language she knows: evidence + her material's pointers",
                    l.evidence.firstOrNull() ?: "", "library/languages", body.toString()
                )
            }

            // ---- knowledge nodes (pointed material, the
            // point-and-learn filing; first resident: Appium,
            // owner rider 2026-11-23) ----
            // One node per distilled piece, filed under its
            // family — tools/ for knowledge about a system,
            // skills/ for a transferable way of working — with
            // its source named in the body. Learned at levels
            // 1-2 of his law: the know is hers to use; nothing
            // from the source runs in her.
            for (k in facts.knowledge) {
                val fam = if (k.family == "skills") "skills" else "tools"
                val body = StringBuilder()
                body.append("# ").append(k.title).append("\n\n")
                body.append(k.l0).append("\n\n")
                body.append(k.body).append("\n\n")
                body.append("Source: ").append(k.source)
                    .append(" — filed under the point-and-learn law: learned and usable as know; nothing from the source was run.\n")
                file(
                    fam, "lib-know-${k.slug}", k.title,
                    "${k.title} — pointed knowledge ($fam): ${k.l0}",
                    k.l0, "library/$fam", body.toString()
                )
            }

            // ---- layout wing ----
            for (l in facts.layouts) {
                val docId = "lib-doc-product-${l.slug}"
                val docRel = docLinks[docId]
                val body = StringBuilder("# ${l.name}\n\n${l.lead}\n")
                body.append("\nDocumented in full at ${l.doc} (assets/${l.doc})")
                if (docRel != null) body.append(" — its document node: ").append(link(docRel))
                body.append(".\n")
                file(
                    "layout", "lib-layout-${l.slug}", l.name,
                    "${l.name} — her layout: what this screen/area holds",
                    l.lead, "library/layout", body.toString()
                )
            }

            // ---- code wing ----
            if (facts.codeAreas != null) {
                val areaLinks = HashMap<String, String>()
                for (a in facts.codeAreas) {
                    val slug = NovaMemoryVault.slugOf(a.area)
                    val id = "lib-code-$slug"
                    val body = StringBuilder()
                    body.append("# Code area — ${a.area}\n\nEvery carried file in this area, with its header line. The full text stays in her carried library; the L2 pointer is the path under files/linux/source/.\n")
                    for (f in a.files.sortedBy { it.path }) {
                        body.append("\n- `").append(f.path).append("` — ").append(f.header.take(160))
                    }
                    val r = file(
                        "code", id, "Code — ${a.area}",
                        "Code area ${a.area}: ${a.files.size} carried files, each with its L2 pointer",
                        "", "library/code", body.toString()
                    )
                    areaLinks[id] = r.relPath
                }
                val total = facts.codeAreas.sumOf { it.files.size }
                val body = StringBuilder("# Her codebase — the code wing\n\nOne node per source area; every carried file is listed in its area's node with its header line and its L2 pointer into files/linux/source/. $total files across ${facts.codeAreas.size} areas.\n")
                for (a in facts.codeAreas.sortedBy { it.area }) {
                    val id = "lib-code-${NovaMemoryVault.slugOf(a.area)}"
                    body.append("\n- ").append(link(areaLinks[id] ?: "")).append(" — ${a.area} (${a.files.size} files)")
                }
                file(
                    "code", "lib-code-index", "Her codebase",
                    "Her codebase: $total carried files in ${facts.codeAreas.size} areas, indexed per file",
                    "", "library/code", body.toString()
                )
            }

            // ---- the library root note ----
            run {
                val body = StringBuilder()
                body.append("# Her library — the complete index of Nova\n\nEvery piece of Nova, one node each, organized in wings. Filed by her own ingest from what she ships; his edits to any node stand over re-ingest.\n")
                body.append("\n- Documents: ${facts.documents.size} documents in full, by section (documents/)")
                body.append("\n- Framework: the unified loop first-class + the framework map (framework/)")
                body.append("\n- Skills: ${facts.skills.size} skills (skills/)")
                body.append("\n- Linux tools: ${facts.tools.size} invocable names, each with install-time + runtime dependencies (tools/)")
                body.append("\n- Languages: ${facts.languages.size} languages (languages/)")
                if (facts.knowledge.isNotEmpty()) body.append("\n- Knowledge: ${facts.knowledge.size} pointed-material nodes, filed under their families (tools/ + skills/)")
                body.append("\n- Layout: ${facts.layouts.size} documented screens/areas (layout/)")
                if (facts.codeAreas != null) body.append("\n- Code: ${facts.codeAreas.sumOf { it.files.size }} carried files by area (code/)")
                body.append("\n")
                file(
                    "", "lib-index", "Her library",
                    "Her library: the complete, organized index of Nova — documents, framework, skills, tools, languages, layout, code",
                    "", "library", body.toString()
                )
            }

            NovaVaultNotes.saveStateJson(storeDir, state)
            val total = created + updated + unchanged + editKept
            NovaJournal.write(
                "vault", "library-ingest",
                "Her library filed into the vault: $total notes ($created new, $updated updated, $unchanged unchanged, $editKept of his edits left standing) — ${facts.documents.size} documents, ${facts.skills.size} skills, ${facts.tools.size} tools, ${facts.languages.size} languages, ${facts.layouts.size} layouts" +
                    (if (facts.codeAreas != null) ", ${facts.codeAreas.sumOf { it.files.size }} code files in ${facts.codeAreas.size} areas" else ", code wing skipped (source library not extracted yet)") + "."
            )
            for (rel in keptEdits) {
                // The ledger provenance field (doc-rewrite
                // DESIGN §3.1, build 65 freeze): a kept text
                // her own pen filed is named as her rewrite,
                // not folded into "his edits" — the rewrite
                // journal is the record the stamp points to.
                val prov = try {
                    state.optJSONObject(NovaDocRewrite.PROVENANCE_SECTION)?.optString(rel, "") ?: ""
                } catch (e: Exception) {
                    ""
                }
                if (prov.startsWith("rewrite:")) {
                    NovaJournal.write("vault", "library-rewrite-kept", "Her rewrite of $rel stands (journal ${prov.removePrefix("rewrite:")}); the library ingest did not overwrite it.")
                } else {
                    NovaJournal.write("vault", "library-edit-kept", "His edit to $rel stands; the library ingest did not overwrite it.")
                }
            }
            return Report(created, updated, unchanged, editKept, total)
        } catch (e: Exception) {
            try {
                NovaJournal.write("vault", "library-ingest-failed", "The library ingest failed (${e.javaClass.simpleName}); the vault's standing notes are untouched and the next start retries.")
            } catch (ignored: Exception) {
            }
            return Report(created, updated, unchanged, editKept, created + updated + unchanged + editKept)
        }
    }

    // ---------- the census parse (the code wing's facts) ----------

    /**
     * Parse her carried source library's INDEX.md (the same
     * text NovaMemoryVault.carriedCensusText distils) into
     * per-area file lists: the System families for code
     * files, path areas for the rest. Pure text in, facts
     * out.
     */
    fun parseCensus(indexText: String): List<CodeAreaFact> {
        val headers = LinkedHashMap<String, String>()
        var inFiles = false
        for (raw in indexText.lines()) {
            val line = raw.trim()
            if (line.startsWith("## ")) { inFiles = line.startsWith("## Files"); continue }
            if (!inFiles || !line.contains(" | ")) continue
            val parts = line.split(" | ")
            if (parts.size < 5 || parts[0] == "path" || parts[0] == "INDEX.md") continue
            headers[parts[0]] = parts[4]
        }
        val areas = LinkedHashMap<String, MutableList<CodeFileFact>>()
        var inFams = false
        val famFiles = HashSet<String>()
        for (raw in indexText.lines()) {
            val line = raw.trim()
            if (line.startsWith("## ")) { inFams = line.startsWith("## System families"); continue }
            if (!inFams || !line.startsWith("- ")) continue
            val colon = line.indexOf(": ")
            if (colon < 0) continue
            val fam = line.substring(2, colon).trim()
            val names = line.substring(colon + 2).split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val list = areas.getOrPut(fam) { ArrayList() }
            for (name in names) {
                val path = headers.keys.firstOrNull { it.endsWith("/$name") || it == name } ?: continue
                famFiles.add(path)
                list.add(CodeFileFact(path, headers[path] ?: ""))
            }
        }
        for ((path, header) in headers) {
            if (path in famFiles) continue
            val area = when {
                path.startsWith("res/") -> "Resources (res)"
                path == "AndroidManifest.xml" -> "Manifest"
                else -> "Source — other"
            }
            areas.getOrPut(area) { ArrayList() }.add(CodeFileFact(path, header))
        }
        return areas.map { (area, files) -> CodeAreaFact(area, files) }.sortedBy { it.area }
    }

    // ---------- the index sections (rebuildIndex's door) ----------

    /**
     * The library's blocks for the vault's index.md: one
     * section per wing, every note linked with its L0 (the
     * vault's law: every note on the index). Empty string
     * when the library is not filed yet.
     */
    fun indexSections(storeDir: File): String {
        val notes = NovaVaultNotes.scanFolder(storeDir, FOLDER)
        if (notes.isEmpty()) return ""
        val wings = listOf(
            "documents" to "Her library — documents", "framework" to "Her library — framework",
            "skills" to "Her library — skills", "tools" to "Her library — Linux tools",
            "languages" to "Her library — languages", "layout" to "Her library — layout",
            "code" to "Her library — code"
        )
        val sb = StringBuilder()
        val root = notes.firstOrNull { it.id == "lib-index" }
        if (root != null) {
            sb.append("\n## Her library\n- [[").append(root.relPath.removeSuffix(".md")).append("]] — ")
                .append(root.l0.replace("\n", " ").take(NovaCabinet.L0_CAP)).append('\n')
        }
        for ((wing, title) in wings) {
            val wingNotes = notes.filter {
                it.relPath.startsWith("library/$wing/") || it.relPath.startsWith("library/$wing-")
            }
            if (wingNotes.isEmpty()) continue
            sb.append("\n## ").append(title).append('\n')
            for (n in wingNotes.sortedByDescending { it.relPath }) {
                sb.append("- [[").append(n.relPath.removeSuffix(".md")).append("]] — ")
                    .append(n.l0.replace("\n", " ").take(NovaCabinet.L0_CAP)).append('\n')
            }
        }
        return sb.toString()
    }

    // ---------- production gathering + the startup door ----------

    private fun gatherFacts(ctx: android.content.Context): Facts {
        val am = ctx.assets
        // Documents: walk assets/docs recursively.
        val documents = ArrayList<DocFact>()
        fun walkDocs(dir: String) {
            val entries = try { am.list(dir) } catch (e: Exception) { null } ?: return
            for (e in entries.sorted()) {
                val path = "$dir/$e"
                val sub = try { am.list(path) } catch (ex: Exception) { null }
                if (sub != null && sub.isNotEmpty()) {
                    walkDocs(path)
                } else if (e.endsWith(".md")) {
                    val text = try {
                        am.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } catch (ex: Exception) { "" }
                    if (text.isNotEmpty()) {
                        val section = dir.removePrefix("docs").trim('/').ifEmpty { "root" }
                        documents.add(DocFact(section, e, text))
                    }
                }
            }
        }
        walkDocs("docs")
        // The build-time facts asset.
        var tools = emptyList<ToolFact>()
        var languages = emptyList<LangFact>()
        var layouts = emptyList<LayoutFact>()
        var knowledge = emptyList<KnowFact>()
        var payloadVersion = ""; var payloadSha = ""
        try {
            val json = am.open(FACTS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(json)
            payloadVersion = root.optString("payloadVersion", "")
            payloadSha = root.optString("payloadSha", "")
            val ta = root.optJSONArray("tools")
            if (ta != null) {
                val list = ArrayList<ToolFact>()
                for (i in 0 until ta.length()) {
                    val o = ta.optJSONObject(i) ?: continue
                    val needed = ArrayList<String>()
                    o.optJSONArray("needed")?.let { a -> for (j in 0 until a.length()) needed.add(a.optString(j)) }
                    val support = ArrayList<String>()
                    o.optJSONArray("support")?.let { a -> for (j in 0 until a.length()) support.add(a.optString(j)) }
                    list.add(
                        ToolFact(
                            o.optString("name"), o.optString("kind"), o.optString("interp", ""),
                            o.optLong("size", 0), needed, o.optString("canonical", ""), support
                        )
                    )
                }
                tools = list
            }
            val la = root.optJSONArray("languages")
            if (la != null) {
                val list = ArrayList<LangFact>()
                for (i in 0 until la.length()) {
                    val o = la.optJSONObject(i) ?: continue
                    val ev = ArrayList<String>(); val pt = ArrayList<String>()
                    o.optJSONArray("evidence")?.let { a -> for (j in 0 until a.length()) ev.add(a.optString(j)) }
                    o.optJSONArray("pointers")?.let { a -> for (j in 0 until a.length()) pt.add(a.optString(j)) }
                    list.add(LangFact(o.optString("name"), o.optString("slug"), ev, pt))
                }
                languages = list
            }
            val ya = root.optJSONArray("layouts")
            if (ya != null) {
                val list = ArrayList<LayoutFact>()
                for (i in 0 until ya.length()) {
                    val o = ya.optJSONObject(i) ?: continue
                    list.add(LayoutFact(o.optString("name"), o.optString("slug"), o.optString("doc"), o.optString("lead")))
                }
                layouts = list
            }
            val ka = root.optJSONArray("knowledge")
            if (ka != null) {
                val list = ArrayList<KnowFact>()
                for (i in 0 until ka.length()) {
                    val o = ka.optJSONObject(i) ?: continue
                    list.add(
                        KnowFact(
                            o.optString("title"), o.optString("slug"), o.optString("family"),
                            o.optString("l0"), o.optString("body"), o.optString("source")
                        )
                    )
                }
                knowledge = list
            }
        } catch (e: Exception) {
            // No facts asset: the wings it feeds file nothing
            // this start (named in the ingest journal).
        }
        // Skills: the shipped index + each SKILL.md body.
        val skills = ArrayList<SkillFact>()
        try {
            val json = am.open("nova-skills-index.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONObject(json).optJSONArray("skills")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val repoPath = o.optString("repoPath", "")
                    val body = try {
                        am.open("$repoPath/SKILL.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } catch (e: Exception) { "" }
                    val famSlug = repoPath.split("/").getOrNull(1) ?: "general"
                    skills.add(
                        SkillFact(
                            o.optString("name"), o.optString("family", famSlug), famSlug,
                            o.optString("description", ""), NovaSkills.parseCatalog(body)?.body ?: body
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // Skills wing files nothing this start.
        }
        // Code wing: the extracted source library's INDEX.md.
        val codeAreas: List<CodeAreaFact>? = try {
            val f = File(NovaLinux.sourceDir(ctx), "INDEX.md")
            if (f.isFile) parseCensus(f.readText(Charsets.UTF_8)) else null
        } catch (e: Exception) {
            null
        }
        return Facts(documents, skills, tools, languages, layouts, codeAreas, payloadVersion, payloadSha, knowledge)
    }

    /** The startup door (NovaMainActivity's vault thread,
     *  after ingestCarried): file her whole library into the
     *  vault, then refresh the index so the new sections
     *  stand. Fail-open like its neighbours; never throws. */
    fun ingest(ctx: android.content.Context) {
        try {
            if (!NovaStore.isLoaded()) return
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            if (!NovaMemoryVault.isMigrated(storeDir)) return
            val facts = gatherFacts(ctx)
            val report = ingestAt(storeDir, facts, System.currentTimeMillis())
            if (report.notes > 0) NovaMemoryVault.refreshIndex(storeDir)
        } catch (e: Exception) {
            // The library decorates startup, like the sync.
        }
    }
}
