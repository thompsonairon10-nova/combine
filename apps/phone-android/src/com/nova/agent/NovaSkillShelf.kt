package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * NovaSkillShelf — the Android glue of the vc77 skills marketplace
 * & blueprints build. All pure logic (SKILL.md parsing, anatomy,
 * schedule math, catalogue search, matching) lives in
 * NovaSkillCore; this file owns the store, the files, the
 * network, the alarms and the journal.
 *
 * The shelf of record (owner catalogue, 2026-11-18 08:29 EST)
 * ships inside the APK as assets/marketplace/catalogue.json, so
 * browsing works offline and identically on every install. The
 * whole shelf is PHONE-SIDE (owner order 2026-11-18 08:43 EST —
 * "anything on pc side make it phone side"): no PC-only section,
 * no PC labelling; where a skill's heavy work needs a bigger
 * machine to execute, that is a runtime note on the skill's own
 * card, never an exclusion.
 *
 * Intake law (standing): an outside skill is READ END TO END and
 * reported in plain words before it goes in. Fetching therefore
 * only STAGES a skill (state "staged"); activation is a separate
 * act on the owner's word, and a blueprint a skill carries is
 * only ever SUGGESTED on activation — it runs on a schedule only
 * after he arms it. Every fetch, activation, arming and removal
 * is journalled with its source.
 *
 * State (NovaStore root, per-account like everything else):
 *   shelfSkills[]  {id, name, source, state, fetchedAt, note}
 *   blueprints[]   {id, schedule, deliver, prompt, noAgent,
 *                   state, anchor, nextRun, lastRun, source}
 *   blueprintDue[] {id, at, schedule} — appended by
 *                   NovaBlueprintReceiver when a run comes due;
 *                   surfaced (and cleared) through the tool.
 * Skill file content lives in her on-device skill store, whose
 * layout MIRRORS THE REPO EXACTLY (owner order 2026-11-18 08:53
 * EST — the Hermes mechanism, copied not designed):
 * filesDir/skill-store/skills/<category>/<name>/ for bundled and
 * filesDir/skill-store/optional-skills/<category>/<name>/ for
 * optional, every file untouched in its shipped shape. Content
 * never lives in the store JSON — the receiver's merge
 * discipline stays untouched.
 *
 * The in-app library (owner order 2026-11-18 08:51 EST): the
 * full Hermes set (185 skills, commit 0922303…) ships inside
 * the APK at the same repo paths under assets/ (assets/skills/…,
 * assets/optional-skills/…), with its always-on name+description
 * index at assets/nova-skills-index.json (vc92 Lane G rename). Loading is the
 * Hermes way: the index is always on; the full SKILL.md loads
 * when a job matches its description; related_skills link.
 */
object NovaSkillShelf {

    private const val REPO = "NousResearch/hermes-agent"
    private const val MAX_FILES = 40
    private const val MAX_FILE_BYTES = 256 * 1024

    @Volatile
    private var catalogueCache: List<NovaSkillCore.ShelfEntry>? = null

    // ------------------------------------------------------------------
    // Store helpers
    // ------------------------------------------------------------------

    private fun skills(): JSONArray {
        val root = NovaStore.root()
        if (!root.has("shelfSkills") || root.isNull("shelfSkills")) root.put("shelfSkills", JSONArray())
        return root.getJSONArray("shelfSkills")
    }

    private fun blueprints(): JSONArray {
        val root = NovaStore.root()
        if (!root.has("blueprints") || root.isNull("blueprints")) root.put("blueprints", JSONArray())
        return root.getJSONArray("blueprints")
    }

    private fun findSkill(id: String): JSONObject? {
        val arr = skills()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == id) return o
        }
        return null
    }

    private fun findBlueprint(id: String): JSONObject? {
        val arr = blueprints()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == id) return o
        }
        return null
    }

    /** Her on-device skill store root — layout mirrors the repo:
     *  <root>/skills/<category>/<name>/ and
     *  <root>/optional-skills/<category>/<name>/. */
    private fun storeRoot(ctx: Context): File = File(ctx.filesDir, "skill-store")

    private fun dirFor(ctx: Context, relPath: String): File = File(storeRoot(ctx), relPath)

    private fun recordDir(ctx: Context, rec: JSONObject): File =
        dirFor(ctx, rec.optString("path", "optional-skills/custom/" + rec.optString("id")))

    private fun skillMdText(ctx: Context, id: String): String? {
        val rec = findSkill(id) ?: return null
        val f = File(recordDir(ctx, rec), "SKILL.md")
        return try {
            if (f.exists()) f.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    // Catalogue (the shelf of record, shipped as an asset)
    // ------------------------------------------------------------------

    fun catalogue(ctx: Context): List<NovaSkillCore.ShelfEntry> {
        catalogueCache?.let { return it }
        val entries = try {
            val text = ctx.assets.open("marketplace/catalogue.json")
                .bufferedReader(Charsets.UTF_8).readText()
            NovaSkillCore.parseCatalogue(text)
        } catch (e: Exception) {
            NovaJournal.write("shelf", "catalogue", "Catalogue asset unreadable: ${e.message}")
            emptyList()
        }
        catalogueCache = entries
        return entries
    }

    fun browseText(ctx: Context, family: String?): String {
        val entries = catalogue(ctx)
        if (entries.isEmpty()) return "The shelf catalogue did not load — she cannot browse until that is fixed."
        val sb = StringBuilder()
        sb.append("The skill shelf — ").append(entries.size).append(" skills, all phone-side. ")
        sb.append("Bundled = part of the ecosystem by default; optional = installed on your word. ")
        sb.append("Nothing goes in without being read end to end and reported first.\n")
        val families = entries.map { it.family }.distinct()
        for (fam in families) {
            if (family != null && !fam.equals(family, ignoreCase = true)) continue
            val inFam = entries.filter { it.family == fam }
            sb.append("\n").append(fam).append(" (").append(inFam.size).append("):\n")
            for (e in inFam) {
                sb.append("• ").append(e.name).append(" [").append(e.tier).append("]")
                if (findSkill(e.name) != null) sb.append(" — installed")
                else if (NovaSkillCore.libraryEntry(library(ctx), e.name) != null) sb.append(" — in her library")
                sb.append("\n")
            }
        }
        return sb.toString().trimEnd()
    }

    fun searchText(ctx: Context, query: String): String {
        val hits = NovaSkillCore.searchCatalogue(catalogue(ctx), query)
        if (hits.isEmpty()) return "No shelf skill matches '$query'."
        val sb = StringBuilder("Shelf matches for '$query' (${hits.size}):\n")
        for (e in hits) {
            sb.append("• ").append(e.name).append(" — ").append(e.family)
                .append(" · ").append(e.tier)
            if (e.blurb != null) sb.append(" · ").append(e.blurb)
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }

    fun cardText(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        // An installed/staged skill's card comes from its own SKILL.md.
        val rec = findSkill(id)
        if (rec != null) {
            val md = skillMdText(ctx, id)
            val meta = md?.let { NovaSkillCore.parseSkillMd(it) }
            if (meta != null) {
                return NovaSkillCore.skillCard(meta, rec.optString("source", ""), rec.optString("state", ""))
            }
        }
        // In her in-app library? The card comes from its own
        // shipped SKILL.md, read in full (intake law).
        val lib = NovaSkillCore.libraryEntry(library(ctx), id)
        if (lib != null) {
            val md = librarySkillMd(ctx, lib)
            val meta = md?.let { NovaSkillCore.parseSkillMd(it) }
            if (meta != null) {
                val card = NovaSkillCore.skillCard(
                    meta,
                    "in-app library — Hermes repo (commit 0922303631b7), at ${lib.repoPath}",
                    "in her library (ships inside the app)"
                )
                val related = meta.relatedSkills
                return if (related.isNotEmpty()) {
                    card + "\nRelated skills it links to: " + related.joinToString(", ") +
                        " (each loads the same way when a job matches it)."
                } else card
            }
        }
        val entry = NovaSkillCore.catalogueEntry(catalogue(ctx), id)
            ?: return "No skill named '$name' on the shelf, none installed under that name, and it is not in her in-app library."
        return NovaSkillCore.shelfCard(entry, installed = false, blueprintNote = null)
    }

    // ------------------------------------------------------------------
    // The in-app library (Hermes set, shipped inside the APK)
    // ------------------------------------------------------------------

    @Volatile
    private var libraryCache: List<NovaSkillCore.LibrarySkill>? = null

    fun library(ctx: Context): List<NovaSkillCore.LibrarySkill> {
        libraryCache?.let { return it }
        val entries = try {
            val text = ctx.assets.open("nova-skills-index.json") // vc92 Lane G: index renamed hers (was hermes-skills-index.json)
                .bufferedReader(Charsets.UTF_8).readText()
            NovaSkillCore.parseLibraryIndex(text)
        } catch (e: Exception) {
            NovaJournal.write("shelf", "library", "Library index unreadable: ${e.message}")
            emptyList()
        }
        libraryCache = entries
        return entries
    }

    fun librarySkillMd(ctx: Context, entry: NovaSkillCore.LibrarySkill): String? {
        return try {
            ctx.assets.open("${entry.repoPath}/SKILL.md")
                .bufferedReader(Charsets.UTF_8).readText()
        } catch (e: Exception) {
            null
        }
    }

    fun libraryText(ctx: Context, query: String): String {
        val entries = library(ctx)
        if (entries.isEmpty()) return "Her in-app library index did not load."
        if (query.isNotBlank()) {
            val hits = NovaSkillCore.searchLibrary(entries, query)
            if (hits.isEmpty()) return "No library skill matches '$query'."
            val sb = StringBuilder("Library matches (${hits.size}):\n")
            for (e in hits) {
                sb.append("• ").append(e.name).append(" — ").append(e.description)
                    .append(" (").append(e.repoPath).append(")\n")
            }
            return sb.toString().trimEnd()
        }
        val sb = StringBuilder()
        sb.append("Her in-app skill library — ").append(entries.size).append(" skills shipping inside the app, all of them hers and all runnable on her toolset (vc92: one library, no optional tier). ")
        sb.append("The name+description index is always on; a full SKILL.md loads when a job matches.\n")
        for (fam in entries.map { it.family }.distinct()) {
            val inFam = entries.filter { it.family == fam }
            sb.append("\n").append(fam).append(" (").append(inFam.size).append("): ")
                .append(inFam.joinToString(", ") { it.name }).append("\n")
        }
        return sb.toString().trimEnd()
    }

    // ------------------------------------------------------------------
    // Fetch + stage (intake). Network runs on the calling thread —
    // the tool door executes off the UI thread, like every other
    // tool in NovaChat.executeTool.
    // ------------------------------------------------------------------

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "Nova-SkillShelf")
            conn.setRequestProperty("Accept", "application/vnd.github+json, text/plain, */*")
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private val TEXT_EXT = setOf(
        "md", "txt", "py", "js", "ts", "sh", "bash", "json", "yaml", "yml",
        "toml", "html", "css", "xml", "rb", "pl", "r", "jl", "java", "kt",
        "c", "h", "cpp", "go", "rs", "csv", "ini", "cfg", ""
    )

    /** Fetch a whole skill folder from its repo-relative source path.
     *  Returns (files, notes) or null when the folder cannot be read. */
    private fun fetchRepoFolder(sourcePath: String): Pair<Map<String, String>, List<String>>? {
        val notes = ArrayList<String>()
        val files = LinkedHashMap<String, String>()
        val queue = ArrayDeque<String>()
        queue.add(sourcePath)
        var listed = 0
        while (queue.isNotEmpty() && listed < MAX_FILES) {
            val dirPath = queue.removeFirst()
            val listing = httpGet("https://api.github.com/repos/$REPO/contents/$dirPath?ref=main")
                ?: return null
            val arr = try {
                JSONArray(listing)
            } catch (e: Exception) {
                return null
            }
            for (i in 0 until arr.length()) {
                if (listed >= MAX_FILES) break
                val item = arr.optJSONObject(i) ?: continue
                val type = item.optString("type")
                val path = item.optString("path")
                val rel = path.removePrefix("$sourcePath/")
                when (type) {
                    "dir" -> queue.add(path)
                    "file" -> {
                        listed++
                        val ext = rel.substringAfterLast('.', "").lowercase()
                        if (ext !in TEXT_EXT) {
                            notes.add("$rel is not a text file — not fetched; it rides along only in the repo")
                            continue
                        }
                        val raw = httpGet("https://raw.githubusercontent.com/$REPO/main/$path")
                        if (raw == null) {
                            notes.add("$rel could not be fetched")
                            continue
                        }
                        if (raw.length > MAX_FILE_BYTES) {
                            notes.add("$rel is larger than the per-file fetch cap — not fetched whole")
                            continue
                        }
                        files[rel] = raw
                    }
                }
            }
        }
        if (files.isEmpty()) return null
        return Pair(files, notes)
    }

    /** The intake report she gives before anything goes in. */
    private fun intakeReport(
        meta: NovaSkillCore.SkillMeta,
        files: Map<String, String>,
        notes: List<String>,
        source: String
    ): String {
        val problems = NovaSkillCore.validateAnatomy(meta.name, files)
        val sb = StringBuilder()
        sb.append("INTAKE REPORT — read end to end before anything goes in.\n")
        sb.append(NovaSkillCore.skillCard(meta, source, "staged (not active yet)")).append("\n")
        sb.append("Files (").append(files.size).append("): ")
            .append(files.keys.joinToString(", ")).append("\n")
        if (notes.isNotEmpty()) sb.append("Fetch notes: ").append(notes.joinToString("; ")).append("\n")
        val hard = problems.filter { !it.startsWith("note:") }
        val soft = problems.filter { it.startsWith("note:") }
        if (hard.isEmpty()) sb.append("Anatomy: follows the shape of record (SKILL.md + YAML metadata + instructions).\n")
        else sb.append("Anatomy problems: ").append(hard.joinToString("; ")).append("\n")
        if (soft.isNotEmpty()) sb.append("Anatomy notes: ").append(soft.joinToString("; ")).append("\n")
        sb.append("What it tells her to do, in its own words (the instructions body):\n")
        sb.append(meta.body.trim().take(3000))
        if (meta.body.trim().length > 3000) sb.append("\n… (the rest is in the staged SKILL.md, read in full by her before activation)")
        if (meta.blueprint != null) {
            sb.append("\nThis skill carries a BLUEPRINT (").append(NovaSkillCore.describeSchedule(meta.blueprint.schedule))
                .append("). Installing does NOT start it running: the blueprint is registered as a suggestion, and it runs on its schedule only if he arms it.")
        }
        return sb.toString()
    }

    private fun stage(
        ctx: Context,
        id: String,
        files: Map<String, String>,
        notes: List<String>,
        source: String,
        tierRoot: String,
        category: String
    ): String {
        val md = files["SKILL.md"] ?: files["skill.md"]
        val meta = md?.let { NovaSkillCore.parseSkillMd(it) }
            ?: return "Not staged: the fetched folder has no readable SKILL.md (YAML front matter with name and description is the anatomy of record)."
        // Placed into her skills store in the repo's own layout,
        // untouched in its shipped shape (the Hermes mechanism).
        val relPath = "$tierRoot/$category/$id"
        val dir = dirFor(ctx, relPath)
        try {
            if (dir.exists()) dir.deleteRecursively()
            dir.mkdirs()
            for ((rel, text) in files) {
                val f = File(dir, rel)
                f.parentFile?.mkdirs()
                f.writeText(text, Charsets.UTF_8)
            }
        } catch (e: Exception) {
            return "Not staged: writing the skill folder failed (${e.message})."
        }
        val arr = skills()
        // Replace any older record for this id (re-fetch refreshes).
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != id) kept.put(o)
        }
        kept.put(
            JSONObject()
                .put("id", id)
                .put("name", meta.name)
                .put("source", source)
                .put("path", relPath)
                .put("state", "staged")
                .put("fetchedAt", System.currentTimeMillis())
                .put("note", notes.joinToString("; "))
        )
        NovaStore.root().put("shelfSkills", kept)
        NovaStore.saveNow()
        NovaJournal.write("shelf", "fetch", "Staged skill '${meta.name}' from $source (${files.size} files) — intake report given; NOT active until he says so.")
        NovaJournal.logAction("Skill staged: ${meta.name}", "staged from $source")
        return intakeReport(meta, files, notes, source)
    }

    /** Fetch a shelf skill by name and stage it (intake). */
    fun fetchShelfSkill(ctx: Context, name: String): String {
        val entry = NovaSkillCore.catalogueEntry(catalogue(ctx), name.trim())
            ?: return "No skill named '$name' on the shelf. Browse or search the shelf, or hand her a SKILL.md URL."
        // Already in her in-app library? Then there is nothing to
        // fetch — the library copy IS the shipped skill, in place.
        val lib = NovaSkillCore.libraryEntry(library(ctx), entry.name)
        if (lib != null) {
            return "'${entry.name}' is already in her in-app library (as '${lib.name}', ${lib.repoPath}) — it ships inside the app, nothing to fetch. Its card:\n" +
                cardText(ctx, lib.name)
        }
        if (entry.source == null) {
            return "'${entry.name}' is on the shelf of record, but its fetch source is not on record yet, so she cannot pull it herself. " +
                "Hand her the skill (a SKILL.md URL or the folder) and she will read it end to end the same way. " +
                (entry.flag ?: "")
        }
        val fetched = fetchRepoFolder(entry.source)
            ?: return "Could not fetch '${entry.name}' from ${entry.source} (Hermes repo) — nothing was staged. Check the connection and try again."
        val parts = entry.source.split('/')
        val tierRoot = if (parts[0] == "optional-skills") "optional-skills" else "skills"
        val category = if (parts.size >= 3) parts[1] else "custom"
        return stage(ctx, entry.name, fetched.first, fetched.second, "hermes-repo:${entry.source}", tierRoot, category)
    }

    /** Take in a single SKILL.md from a URL (intake by hand). */
    fun fetchSkillUrl(ctx: Context, url: String): String {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return "Not fetched: that is not an http(s) URL."
        }
        val text = httpGet(url) ?: return "Could not fetch that URL — nothing was staged."
        val meta = NovaSkillCore.parseSkillMd(text)
            ?: return "Not staged: what came back is not a SKILL.md with readable YAML front matter (name + description)."
        val files = mapOf("SKILL.md" to text)
        return stage(ctx, meta.name, files, emptyList(), "url:$url", "optional-skills", meta.category ?: "custom")
    }

    // ------------------------------------------------------------------
    // Activate / list / remove
    // ------------------------------------------------------------------

    fun activate(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val rec = findSkill(id) ?: return "No staged skill named '$name' — fetch it from the shelf first (she reads it end to end and reports before it goes in)."
        if (rec.optString("state") == "active") return "'$id' is already active."
        val md = skillMdText(ctx, id)
        val meta = md?.let { NovaSkillCore.parseSkillMd(it) }
            ?: return "Not activated: the staged SKILL.md for '$id' no longer reads cleanly."
        rec.put("state", "active")
        NovaStore.saveNow()
        NovaJournal.write("shelf", "activate", "Skill '$id' activated on the owner's word. Source: ${rec.optString("source")}")
        NovaJournal.logAction("Skill activated: $id", "from ${rec.optString("source")}")
        val sb = StringBuilder("'$id' is in — she can use it now.")
        if (meta.blueprint != null) {
            // A blueprint is only ever SUGGESTED at this point
            // (Hermes behaviour of record): it runs on a schedule
            // only after he arms it, below.
            val bp = meta.blueprint
            val existing = findBlueprint(id)
            if (existing == null) {
                blueprints().put(
                    JSONObject()
                        .put("id", id)
                        .put("schedule", bp.schedule)
                        .put("deliver", bp.deliver)
                        .put("prompt", bp.prompt ?: JSONObject.NULL)
                        .put("noAgent", bp.noAgent)
                        .put("state", "suggested")
                        .put("anchor", 0L)
                        .put("nextRun", 0L)
                        .put("lastRun", 0L)
                        .put("source", rec.optString("source"))
                )
                NovaStore.saveNow()
            }
            sb.append("\nIt carries a BLUEPRINT: ").append(NovaSkillCore.describeSchedule(bp.schedule))
                .append(", delivering to '").append(bp.deliver).append("'.")
            if (bp.prompt != null) sb.append(" Each run: ").append(bp.prompt)
            sb.append("\nThe blueprint is a SUGGESTION — nothing is scheduled yet. Say the word and she arms it; say drop it and she will not offer it again.")
        }
        return sb.toString()
    }

    fun listText(ctx: Context): String {
        val arr = skills()
        val bps = blueprints()
        if (arr.length() == 0 && bps.length() == 0) {
            return "No shelf skills installed yet. The shelf holds ${catalogue(ctx).size} skills to browse, and her in-app library holds ${library(ctx).size} Hermes skills (skill_shelf mode=library)."
        }
        val sb = StringBuilder()
        if (arr.length() > 0) {
            sb.append("Her skills:\n")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                sb.append("• ").append(o.optString("id")).append(" — ").append(o.optString("state"))
                    .append(" · from ").append(o.optString("source")).append("\n")
            }
        }
        if (bps.length() > 0) {
            sb.append("Blueprints:\n")
            for (i in 0 until bps.length()) {
                val o = bps.optJSONObject(i) ?: continue
                sb.append("• ").append(o.optString("id")).append(" — ").append(o.optString("state"))
                    .append(" · ").append(NovaSkillCore.describeSchedule(o.optString("schedule")))
                if (o.optString("state") == "armed" && o.optLong("nextRun", 0) > 0) {
                    sb.append(" · next run ").append(java.util.Date(o.optLong("nextRun")).toString())
                }
                sb.append("\n")
            }
        }
        return sb.toString().trimEnd()
    }

    fun removeSkill(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val rec = findSkill(id) ?: return "No installed skill named '$name'."
        NovaBlueprintReceiver.cancel(ctx, id)
        val keptSkills = JSONArray()
        val arr = skills()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != id) keptSkills.put(o)
        }
        NovaStore.root().put("shelfSkills", keptSkills)
        val keptBp = JSONArray()
        val bps = blueprints()
        for (i in 0 until bps.length()) {
            val o = bps.optJSONObject(i) ?: continue
            if (o.optString("id") != id) keptBp.put(o)
        }
        NovaStore.root().put("blueprints", keptBp)
        NovaStore.saveNow()
        try {
            recordDir(ctx, rec).deleteRecursively()
        } catch (e: Exception) {
            // The record is gone either way; the journal says so.
            NovaJournal.write("shelf", "remove", "Skill '$id' record removed; folder delete failed: ${e.message}")
        }
        NovaJournal.write("shelf", "remove", "Skill '$id' removed (was ${rec.optString("state")}, from ${rec.optString("source")}); any blueprint and its alarm went with it.")
        NovaJournal.logAction("Skill removed: $id", "removed")
        return "'$id' is out — files, record, and any blueprint schedule removed."
    }

    // ------------------------------------------------------------------
    // Blueprints: arm / dismiss / disarm
    // ------------------------------------------------------------------

    private fun fmtTime(ms: Long): String =
        if (ms <= 0) "not set" else java.util.Date(ms).toString()

    fun armBlueprint(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val bp = findBlueprint(id)
            ?: return "No blueprint for '$name' — a blueprint arrives with a skill whose SKILL.md carries the blueprint block, and appears when the skill is activated."
        if (bp.optString("state") == "dismissed") {
            return "That blueprint was dismissed — she does not re-offer or re-arm a dismissed blueprint. Remove and re-install the skill if it should come back."
        }
        val schedule = NovaSkillCore.parseSchedule(bp.optString("schedule"))
            ?: return "Not armed: she cannot read the schedule '${bp.optString("schedule")}'."
        val now = System.currentTimeMillis()
        val anchor = if (bp.optLong("anchor", 0) > 0) bp.optLong("anchor") else now
        val next = NovaSkillCore.nextRun(schedule, now, anchor)
            ?: return "Not armed: that schedule has no next run (a one-shot in the past, or a cron that never lands)."
        bp.put("state", "armed")
        bp.put("anchor", anchor)
        bp.put("nextRun", next)
        NovaStore.saveNow()
        // v11.1 discipline, copied with the receiver: a set() that
        // did not throw is not proof — read the registration back
        // from the system's PendingIntent registry before claiming.
        val scheduled = NovaBlueprintReceiver.schedule(ctx, id, next, "Nova blueprint: $id", "Time to run the '$id' skill.")
        val ok = scheduled && NovaBlueprintReceiver.isScheduled(ctx, id)
        if (!ok) {
            bp.put("state", "suggested")
            NovaStore.saveNow()
            return "Not armed: the phone refused the alarm registration (or the read-back found none) — the blueprint stays a suggestion and nothing is scheduled."
        }
        NovaJournal.write("shelf", "blueprint-arm", "Blueprint '$id' ARMED on the owner's word: ${bp.optString("schedule")}; next run ${fmtTime(next)}.")
        NovaJournal.logAction("Blueprint armed: $id", bp.optString("schedule"))
        return "Blueprint '$id' is armed — ${NovaSkillCore.describeSchedule(bp.optString("schedule"))}, next run ${fmtTime(next)}. " +
            "Honest limit: Android alarms can land minutes late under Doze/battery saving; when it fires she records it and raises it in chat, and the run itself happens when she is next awake."
    }

    fun dismissBlueprint(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val bp = findBlueprint(id) ?: return "No blueprint for '$name'."
        NovaBlueprintReceiver.cancel(ctx, id)
        bp.put("state", "dismissed")
        bp.put("nextRun", 0L)
        NovaStore.saveNow()
        NovaJournal.write("shelf", "blueprint-dismiss", "Blueprint '$id' dismissed on the owner's word — latched; it will not be offered again.")
        return "Blueprint '$id' dismissed — she will not offer it again."
    }

    fun disarmBlueprint(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val bp = findBlueprint(id) ?: return "No blueprint for '$name'."
        NovaBlueprintReceiver.cancel(ctx, id)
        bp.put("state", "suggested")
        bp.put("nextRun", 0L)
        NovaStore.saveNow()
        NovaJournal.write("shelf", "blueprint-disarm", "Blueprint '$id' disarmed — back to a suggestion, nothing scheduled.")
        return "Blueprint '$id' disarmed — nothing is scheduled; it sits as a suggestion."
    }

    /** Due blueprints: returns the surfacing text and CLEARS the
     *  due list (the knowledge block only peeks the count, so a
     *  prompt assembly never eats a due run). */
    fun dueText(ctx: Context): String {
        val root = NovaStore.root()
        val due = if (root.has("blueprintDue") && !root.isNull("blueprintDue")) root.getJSONArray("blueprintDue") else JSONArray()
        if (due.length() == 0) return "No blueprint runs are due."
        val sb = StringBuilder("Blueprint runs that came due:\n")
        for (i in 0 until due.length()) {
            val o = due.optJSONObject(i) ?: continue
            sb.append("• ").append(o.optString("id")).append(" — due ")
                .append(fmtTime(o.optLong("at", 0)))
                .append(" (").append(o.optString("schedule")).append(")")
            // vc88 audit fixes (Change 4a): three stored
            // truths the old due text dropped on the floor —
            // (1) the boot leg's MISSED flag (a run whose time
            // passed while the phone was off is not an ordinary
            // due run, and now says so); (2) the blueprint's
            // own prompt and deliver target, parsed from its
            // SKILL.md and stored at activation, which govern
            // the run she is about to do; (3) noAgent — a
            // no-agent blueprint's due notice IS its delivery:
            // the skill is not run at all.
            if (o.optBoolean("missed", false)) {
                sb.append(" — MISSED while the phone was off; it did not run at its time")
            }
            val bp = try { findBlueprint(o.optString("id")) } catch (e: Exception) { null }
            if (bp != null) {
                val prompt = bp.optString("prompt", "")
                if (prompt.isNotBlank()) sb.append("\n  Its run prompt: “").append(prompt).append("”")
                val deliver = bp.optString("deliver", "origin")
                if (deliver.isNotBlank() && deliver != "origin") sb.append("\n  Its stated delivery target: ").append(deliver).append(" (chat is the delivery surface on this phone — land it here and name the target it stated)")
                if (bp.optBoolean("noAgent", false)) sb.append("\n  This is a no-agent blueprint: do NOT run the skill — its due notice is the whole delivery.")
            }
            sb.append("\n")
        }
        sb.append("Run each one now as its skill instructs (honouring its prompt above), and tell him it ran (and when it was due; say plainly when one was missed while the phone was off).")
        root.put("blueprintDue", JSONArray())
        NovaStore.saveNow()
        NovaJournal.write("shelf", "blueprint-due", "Surfaced ${due.length()} due blueprint run(s) into chat and cleared the due list.")
        return sb.toString().trimEnd()
    }

    fun dueCount(): Int {
        val root = NovaStore.root()
        return if (root.has("blueprintDue") && !root.isNull("blueprintDue")) root.getJSONArray("blueprintDue").length() else 0
    }

    // ------------------------------------------------------------------
    // Share / export — her own skills out, as installable pieces.
    // Covers store skills (incl. ones she took in), the in-app
    // library (any of the 185, incl. her learned set's neighbours),
    // and Nova's own bundled skills under assets/skills/<name>/.
    // ------------------------------------------------------------------

    private fun sha256Hex(bytes: ByteArray): String = NovaSkills.sha256Hex(bytes)

    fun shareSkill(ctx: Context, name: String): String {
        val id = name.trim().lowercase()
        val files = LinkedHashMap<String, ByteArray>()
        var origin = ""
        val rec = findSkill(id)
        val lib = if (rec == null) NovaSkillCore.libraryEntry(library(ctx), id) else null
        if (rec != null) {
            val dir = recordDir(ctx, rec)
            if (!dir.exists()) return "Cannot share '$id': its folder is missing."
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                files[f.relativeTo(dir).path.replace(File.separatorChar, '/')] = f.readBytes()
            }
            origin = "installed skill (from ${rec.optString("source")})"
        } else if (lib != null) {
            val paths = try {
                listAssetFiles(ctx, lib.repoPath)
            } catch (e: Exception) {
                emptyList()
            }
            if (paths.isEmpty()) return "Cannot share '$id': its library folder did not read."
            for (p in paths) {
                val bytes = ctx.assets.open(p).readBytes()
                files[p.removePrefix(lib.repoPath + "/")] = bytes
            }
            origin = "her in-app library (${lib.repoPath})"
        } else {
            // Nova's own bundled skill from assets/skills/<id>/
            val paths = try {
                listAssetFiles(ctx, "skills/$id")
            } catch (e: Exception) {
                emptyList()
            }
            if (paths.isEmpty()) return "No skill named '$name' to share — not installed, and not in her bundled skills."
            for (p in paths) {
                val bytes = ctx.assets.open(p).readBytes()
                files[p.removePrefix("skills/$id/")] = bytes
            }
            origin = "her bundled skill set"
        }
        if (!files.containsKey("SKILL.md")) {
            return "Cannot share '$id': there is no SKILL.md at its root — a skill is shared as its SKILL.md folder (the anatomy of record)."
        }
        val exportsDir = File(storeRoot(ctx), "exports")
        exportsDir.mkdirs()
        val zipFile = File(exportsDir, "$id.zip")
        try {
            ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
                for ((rel, bytes) in files) {
                    // The folder rides INSIDE the zip under its own
                    // name, so unzipping yields <id>/SKILL.md — the
                    // installable piece, exactly the anatomy shape.
                    zip.putNextEntry(ZipEntry("$id/$rel"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            return "Share failed: writing the zip failed (${e.message})."
        }
        // §OOM: size + digest off the file, streamed — the
        // zip itself already stands on disk; it is never
        // pulled whole into memory just to be named.
        val byteCount = zipFile.length()
        val sha = NovaRecovery.sha256File(zipFile)
            ?: return "Share failed: the written zip could not be read back to be named."
        NovaJournal.write("shelf", "share", "Shared skill '$id' ($origin) as ${zipFile.path} ($byteCount bytes, sha256 $sha).")
        NovaJournal.logAction("Skill shared: $id", "zip exported")
        return "Shared '$id' as an installable skill folder zip: ${zipFile.path} ($byteCount bytes, sha256 $sha). " +
            "Anyone's Nova (or Hermes) can take it in through intake — it unzips to $id/SKILL.md with its references/templates/scripts riding along."
    }

    private fun listAssetFiles(ctx: Context, root: String): List<String> {
        val out = ArrayList<String>()
        val children = ctx.assets.list(root) ?: return out
        for (child in children) {
            val path = "$root/$child"
            val grand = ctx.assets.list(path)
            if (grand != null && grand.isNotEmpty()) out.addAll(listAssetFiles(ctx, path)) else out.add(path)
        }
        return out
    }

    // ------------------------------------------------------------------
    // Prompt seams
    // ------------------------------------------------------------------

    /** vc108 W1: the shelf knowledge block's hard cap, chars —
     *  the block is standing context, so its tail (every skill
     *  id + every blueprint, dismissed included) may not grow
     *  it without limit. */
    const val KNOWLEDGE_BLOCK_CAP: Int = 2000

    /** vc108 W1: at most this many tail items are NAMED in the
     *  block — the most recent ones; the rest are counted. */
    const val KNOWLEDGE_NAMED_MAX: Int = 8

    /** One shelf-tail item for [composeKnowledgeBlock]: its id,
     *  its fully rendered line, and its recency stamp (store
     *  order is the fallback — the arrays append over time). */
    data class ShelfItem(val id: String, val line: String, val ts: Long)

    /**
     * vc108 W1: the shelf knowledge block, composed pure (the
     * notifDigest pattern): the base law text + COUNTS always,
     * at most [KNOWLEDGE_NAMED_MAX] tail items named — the
     * most recent by [ShelfItem.ts] — and the rest counted in
     * one overflow line, never dropped silently. The whole
     * block is then held at or under [KNOWLEDGE_BLOCK_CAP] by
     * naming fewer items (oldest named first to go) and, in
     * the last resort, a hard cut. Pure: counts + items in,
     * text out — the host fixture drives it exactly as shipped.
     */
    fun composeKnowledgeBlock(
        catalogueSize: Int,
        librarySize: Int,
        activeCount: Int,
        stagedCount: Int,
        blueprintCount: Int,
        items: List<ShelfItem>,
        due: Int
    ): String {
        val base = StringBuilder()
        base.append("SKILL SHELF (vc77): you can browse and install skills, and run blueprinted skills on a schedule, through the skill_shelf tool — all in chat, no tab. ")
        base.append("The shelf holds ").append(catalogueSize).append(" skills of record, all phone-side; you drive yourself — nothing is driven into this phone from a PC. ")
        base.append("YOUR IN-APP LIBRARY: ").append(librarySize).append(" Hermes skills ship inside you (44 bundled + 141 optional), in the repo's own layout, files untouched. ")
        base.append("Loading is the Hermes way: their name+description index is always on (skill_shelf mode=library to read it), and a skill's full SKILL.md loads when a job matches its description — when one rides a turn you have read it end to end, and you name it in your reply. ")
        base.append("Intake law governs RUNNING any library skill beyond that read: before you act on a library skill's instructions for the first time, say what it is and what it will do, in plain words. ")
        if (activeCount + stagedCount == 0 && blueprintCount == 0) {
            base.append("You hold no installed shelf skills yet. ")
        } else {
            base.append("Shelf record: ").append(activeCount).append(" active, ")
                .append(stagedCount).append(" staged, ").append(blueprintCount)
                .append(" blueprint(s) on file. ")
        }
        val closing = (if (due > 0) "BLUEPRINT RUNS DUE: $due — call skill_shelf mode=due, run them, and report. " else "") +
            "Intake law: every outside skill is read end to end and reported in plain words before it goes in; installs are journalled with their source. A blueprint never schedules itself — suggestion first, his word arms it."
        // Most recent last (stable sort by ts keeps store order
        // among equal stamps); named = the newest KNOWLEDGE_NAMED_MAX.
        val ordered = items.sortedBy { it.ts }
        var namedCount = minOf(KNOWLEDGE_NAMED_MAX, ordered.size)
        while (true) {
            val named = ordered.takeLast(namedCount)
            val overflow = ordered.size - named.size
            val sb = StringBuilder(base)
            for (item in named) sb.append(item.line)
            if (overflow > 0) {
                sb.append("… and ").append(overflow).append(" more on file — the shelf record holds all ")
                    .append(ordered.size).append("; ask and I'll pull any of them up. ")
            }
            sb.append(closing)
            val out = sb.toString()
            if (out.length <= KNOWLEDGE_BLOCK_CAP) return out
            if (namedCount == 0) return out.substring(0, KNOWLEDGE_BLOCK_CAP - 1) + "…"
            namedCount--
        }
    }

    /** The compact knowledge block for the system prompt: what she
     *  holds, what is suggested/armed, what is due — plus the laws.
     *  vc108 W1: the tail is capped by [composeKnowledgeBlock]. */
    fun knowledgeBlock(ctx: Context): String {
        val arr = skills()
        val bps = blueprints()
        var activeCount = 0
        var stagedCount = 0
        val items = ArrayList<ShelfItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val ts = o.optLong("fetchedAt", 0)
            if (o.optString("state") == "active") {
                activeCount++
                items.add(ShelfItem(id, "Active skill: $id. ", ts))
            } else {
                stagedCount++
                items.add(ShelfItem(id, "Staged skill (read, not yet active): $id. ", ts))
            }
        }
        for (i in 0 until bps.length()) {
            val o = bps.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val ts = o.optLong("anchor", 0)
            when (o.optString("state")) {
                "suggested" -> items.add(ShelfItem(id, "Blueprint SUGGESTED (not scheduled): $id (${o.optString("schedule")}) — offer it; arm only on his word. ", ts))
                "armed" -> items.add(ShelfItem(id, "Blueprint ARMED: $id (${o.optString("schedule")}, next ${fmtTime(o.optLong("nextRun", 0))}). ", ts))
                "dismissed" -> items.add(ShelfItem(id, "Blueprint dismissed (never re-offer): $id. ", ts))
            }
        }
        return composeKnowledgeBlock(
            catalogue(ctx).size, library(ctx).size,
            activeCount, stagedCount, bps.length(),
            items, dueCount()
        ) + "\nFor multi-step work, use the bundled youtube-powerful-10 skill as guidance. " +
            "Focus on the current objective, preserve checkpoints and verify results within the owner's permissions.\n"
    }

    /** One-line version for the local fallback brain's context:
     *  counts and due state only — the full block rides the cloud
     *  system prompt. */
    fun knowledgeLine(ctx: Context): String {
        val lib = library(ctx).size
        var active = 0
        val arr = skills()
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("state") == "active") active++
        }
        var armed = 0
        val bps = blueprints()
        for (i in 0 until bps.length()) {
            if (bps.optJSONObject(i)?.optString("state") == "armed") armed++
        }
        val due = dueCount()
        return "Skill shelf: $lib library skills in-app, $active installed active, $armed blueprint(s) armed" +
            (if (due > 0) ", $due blueprint run(s) DUE — surface them" else "") +
            ". Tool: skill_shelf."
    }

    /** The Hermes loading seam (copied, not designed): a job is
     *  matched against the always-on name+description index — her
     *  ACTIVE store skills first, then the in-app library — and a
     *  matched skill's FULL SKILL.md loads into the turn, with its
     *  related_skills named. At most two skills ride a turn. */
    fun skillPromptBlock(ctx: Context, jobText: String): String {
        return try {
            val sb = StringBuilder()
            var rides = 0
            val arr = skills()
            val installed = ArrayList<NovaSkillCore.InstalledSkill>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("state") != "active") continue
                val md = skillMdText(ctx, o.optString("id")) ?: continue
                val meta = NovaSkillCore.parseSkillMd(md) ?: continue
                installed.add(NovaSkillCore.InstalledSkill(o.optString("id"), meta, o.optString("source")))
            }
            val selected = NovaSkillCore.selectSkills(jobText, installed, limit = 2)
            for (hit in selected) {
                val md = skillMdText(ctx, hit.id) ?: continue
                sb.append("\n\n=== SKILL RIDING THIS TURN: ").append(hit.id)
                    .append(" (installed from ").append(hit.source).append(") ===\n")
                sb.append(md.take(6000))
                if (hit.meta.relatedSkills.isNotEmpty()) {
                    sb.append("\n[related skills it links to: ").append(hit.meta.relatedSkills.joinToString(", ")).append("]")
                }
                NovaJournal.write("shelf", "match", "Skill '${hit.id}' matched this job and rode the turn (intent=${NovaSkillCore.resolveIntent(jobText)}).")
                rides++
            }
            // Route visual web/app work through bundled design skills by
            // task so every build receives direction, implementation, and
            // motion guidance without loading the full catalog.
            val webBuild = NovaShowMe.isWebBuild(jobText)
            val diagramTask = NovaShowMe.isDiagramTask(jobText)
            val webSkills: List<String> = when {
                !webBuild -> emptyList()
                NovaShowMe.isAppDesignTask(jobText) && NovaShowMe.isReviewTask(jobText) -> listOf(
                    "ui-design", "ux-usability-foundations", "ui-visual-composition"
                )
                NovaShowMe.isAppDesignTask(jobText) -> listOf(
                    "appllama-app-design", "ux-usability-foundations", "ui-visual-composition"
                )
                NovaShowMe.isMotionTask(jobText) -> listOf(
                    "ui-animation", "motionsites-web-builder", "auteur"
                )
                NovaShowMe.isReviewTask(jobText) -> listOf(
                    "ui-design", "ux-usability-foundations", "rcs-frontend"
                )
                else -> listOf(
                    "frontend-design", "ux-usability-foundations", "ui-visual-composition"
                )
            }
            val libHits = if (diagramTask) {
                (listOf("diagram-design") + webSkills)
                    .mapNotNull { name -> NovaSkillCore.libraryEntry(library(ctx), name) }
            } else if (webBuild) {
                webSkills.mapNotNull { name -> NovaSkillCore.libraryEntry(library(ctx), name) }
            } else if (rides < 2) {
                NovaSkillCore.matchLibrary(jobText, library(ctx), limit = 2 - rides)
            } else emptyList()
            for (lib in libHits.distinctBy { it.name }) {
                if (installed.any { it.id == lib.name }) continue
                val md = librarySkillMd(ctx, lib) ?: continue
                val meta = NovaSkillCore.parseSkillMd(md)
                sb.append("\n\n=== LIBRARY SKILL RIDING THIS TURN: ").append(lib.name)
                    .append(" (your in-app library, ").append(lib.repoPath)
                    .append(" — read in full for this turn; name it in your reply) ===\n")
                sb.append(md.take(6000))
                if (meta != null && meta.relatedSkills.isNotEmpty()) {
                    sb.append("\n[related skills it links to: ").append(meta.relatedSkills.joinToString(", ")).append("]")
                }
                NovaJournal.write("shelf", "library-match", "Library skill '${lib.name}' matched this job and rode the turn.")
                rides++
            }
            if (rides > 0) {
                sb.append("\n\n[Skill bookkeeping is internal machinery: never append a skills report — no 'Skills used' or 'Skills not used' list — to the reply.]")
            }
            sb.append(NovaSkillEvolution.turnBrief(jobText, installed))
            sb.append(NovaInteraction.selfAwarenessBrief(jobText))
            sb.append(NovaInteraction.turnBrief(jobText))
            sb.toString()
        } catch (e: Exception) {
            ""
        }
    }

    // ------------------------------------------------------------------
    // The tool door: skill_shelf
    // ------------------------------------------------------------------

    fun runTool(ctx: Context, args: JSONObject): String {
        val mode = args.optString("mode", "browse").lowercase()
        val query = args.optString("query", "")
        return try {
            when (mode) {
                "browse" -> browseText(ctx, query.ifEmpty { null })
                "search" -> searchText(ctx, query)
                "library" -> libraryText(ctx, query)
                "card" -> cardText(ctx, query)
                "fetch" -> fetchShelfSkill(ctx, query)
                "fetch_url" -> fetchSkillUrl(ctx, query)
                "activate" -> activate(ctx, query)
                "list" -> listText(ctx)
                "remove" -> removeSkill(ctx, query)
                "arm" -> armBlueprint(ctx, query)
                "dismiss" -> dismissBlueprint(ctx, query)
                "disarm" -> disarmBlueprint(ctx, query)
                "share" -> shareSkill(ctx, query)
                "due" -> dueText(ctx)
                else -> "Unknown skill_shelf mode '$mode'. Modes: browse, search, library, card, fetch, fetch_url, activate, list, remove, arm, dismiss, disarm, share, due."
            }
        } catch (e: Exception) {
            NovaJournal.write("shelf", "tool", "skill_shelf mode=$mode failed: ${e.message}")
            "The skill shelf hit a problem on mode '$mode' (${e.message}) — nothing was changed."
        }
    }
}
