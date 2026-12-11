package com.nova.agent

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaVaultNotes — the shared note seams for the vault's
 * generated families (the library, the lessons, the phone
 * wing; vault completeness, owner 2026-11-23: "I need
 * everything in that vault… organize it right").
 *
 * NovaMemoryVault owns the record kinds (memory / goal /
 * person / chat) and their two-way reconcile with the store.
 * The generated families are one-way by design: her own
 * machinery files them from her shipped facts, they never
 * write back into the store, and they obey the vault's
 * standing laws in the same form:
 *
 *  - plain Markdown + frontmatter inside the pinned
 *    ALLOWED_PROPS keys, L0/L1 in the properties, `lsrc`
 *    the body's SHA-256 (the label law, unchanged);
 *  - one node per piece — its own file, its own index line;
 *  - HIS EDITS WIN: every generated family keeps a per-note
 *    ledger in .nova/vault-state.json (the body sha the
 *    generator last filed). A note whose body no longer
 *    matches its ledger line was edited by him: the
 *    generator leaves his version standing, journals it,
 *    and never overwrites it. A note with no ledger line is
 *    adopted as his on first sight.
 *  - re-runs update in place and never duplicate: a note is
 *    found by its frontmatter id wherever it already lives
 *    in its family folder (path stability, the vault's own
 *    rule), so a second filing of the same facts is a no-op.
 *
 * Dir-based on storeDir like NovaMemoryVault, so the host
 * fixtures drive every seam. Nothing here throws into a
 * caller: a failed filing decorates nothing and breaks
 * nothing.
 */
object NovaVaultNotes {

    fun sha(text: String): String = NovaSkills.sha256Hex(text)

    fun dateOf(ts: Long): String =
        if (ts > 0) SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts)) else "undated"

    /** The identifying tail of an id (the vault's id8 rule:
     *  the shipped id form opens with a timestamp, so the
     *  LAST 8 chars are the part that names the record). */
    fun id8(id: String): String = id.takeLast(8).ifEmpty { "noid0000" }

    /** Atomic write (the vault's own writeFile idiom). */
    fun writeFile(f: File, body: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(body, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(body, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** A note found on disk: parsed, with the label law
     *  applied (the stored L0 serves only while its `lsrc`
     *  matches the body; otherwise the derived label). */
    data class Found(
        val id: String,
        val relPath: String,
        val file: File,
        val props: Map<String, String>,
        val body: String,
        val bodySha: String,
        val l0: String,
        val l1: String
    )

    private fun foundOf(vaultDir: File, kind: String, f: File): Found? {
        val text = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        val parsed = NovaMemoryVault.parseNote(text) ?: return null
        val bodySha = sha(parsed.body)
        val storedL0 = parsed.props["l0"] ?: ""
        val valid = storedL0.isNotEmpty() && (parsed.props["lsrc"] ?: "") == bodySha
        return Found(
            id = parsed.props["id"] ?: "",
            relPath = f.relativeTo(vaultDir).path.replace(File.separatorChar, '/'),
            file = f,
            props = parsed.props,
            body = parsed.body,
            bodySha = bodySha,
            l0 = if (valid) storedL0 else NovaCabinet.derivedL0(parsed.body),
            l1 = if (valid) (parsed.props["l1"] ?: "") else ""
        )
    }

    /** Every parseable note under the vault folder [folder]
     *  (recursive — the generated families nest by wing),
     *  in path order. Read fresh on every call. */
    fun scanFolder(storeDir: File, folder: String): List<Found> {
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        val dir = File(vaultDir, folder)
        if (!dir.isDirectory) return emptyList()
        val out = ArrayList<Found>()
        dir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".md") }
            .sortedBy { it.path }
            .forEach { f -> foundOf(vaultDir, folder, f)?.let { out.add(it) } }
        return out
    }

    /** One note by frontmatter id inside [folder], or null. */
    fun findById(storeDir: File, folder: String, id: String): Found? {
        if (id.isEmpty()) return null
        return scanFolder(storeDir, folder).firstOrNull { it.id == id }
    }

    // ---------- the state file (shared with the vault) ----------

    fun stateJson(storeDir: File): JSONObject {
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        val f = File(File(vaultDir, NovaMemoryVault.STATE_DIR), NovaMemoryVault.STATE_FILE)
        if (!f.isFile) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            JSONObject()
        }
    }

    fun saveStateJson(storeDir: File, state: JSONObject) {
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        val f = File(File(vaultDir, NovaMemoryVault.STATE_DIR), NovaMemoryVault.STATE_FILE)
        writeFile(f, state.toString())
    }

    /** One named section of the state file, created empty
     *  when absent (in memory — the caller saves). */
    fun stateSection(state: JSONObject, key: String): JSONObject =
        state.optJSONObject(key) ?: JSONObject().also { state.put(key, it) }

    // ---------- the disciplined filing ----------

    enum class Outcome { CREATED, UPDATED, UNCHANGED, EDIT_KEPT }

    data class Filed(val outcome: Outcome, val relPath: String)

    /**
     * File one generated note under his-edit-wins discipline.
     *
     * [folder] is the family folder under the vault root;
     * [subDir] the wing path inside it ("" for flat). The
     * note is found by [id] first (path stability); only a
     * genuinely new note gets a fresh
     * `<date>-<slug>-<id8>.md` path. [ledgerSection] names
     * this family's section of the state file; the caller
     * loads the state once, files its whole family against
     * it, and saves once (see NovaVaultLibrary.ingestAt).
     *
     * The `created` property is the note's FIRST filing
     * date: an update keeps the standing note's created
     * value, so a re-ingest never churns a note's identity.
     */
    fun fileNote(
        storeDir: File,
        state: JSONObject,
        ledgerSection: String,
        folder: String,
        subDir: String,
        id: String,
        kind: String,
        label: String,
        l0: String,
        l1: String,
        source: String,
        body: String,
        now: Long,
        prescanned: Map<String, Found>? = null
    ): Filed {
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        val ledger = stateSection(state, ledgerSection)
        // A bulk ingest scans its folder ONCE and hands the
        // map in — filing ~950 notes must not re-scan the
        // folder per note. One-off callers pass null and the
        // note is found fresh.
        val existing = if (prescanned != null) prescanned[id] else findById(storeDir, folder, id)
        val created = existing?.props?.get("created")?.takeIf { it.isNotEmpty() } ?: dateOf(now)
        val props = ArrayList<Pair<String, String>>()
        props.add("id" to NovaMemoryVault.yamlQuote(id))
        props.add("kind" to kind)
        props.add("created" to created)
        props.add("l0" to NovaMemoryVault.yamlQuote(l0.take(NovaCabinet.L0_CAP)))
        if (l1.isNotEmpty()) props.add("l1" to NovaMemoryVault.yamlQuote(l1.take(600)))
        props.add("lsrc" to NovaMemoryVault.yamlQuote(sha(body)))
        props.add("standing" to "true")
        if (source.isNotEmpty()) props.add("source" to NovaMemoryVault.yamlQuote(source))
        val content = NovaMemoryVault.renderNote(props, body)
        if (existing == null) {
            val dir = if (subDir.isEmpty()) File(vaultDir, folder) else File(File(vaultDir, folder), subDir)
            val f = File(dir, "${dateOf(now)}-${NovaMemoryVault.slugOf(label)}-${id8(id)}.md")
            writeFile(f, content)
            val rel = f.relativeTo(vaultDir).path.replace(File.separatorChar, '/')
            ledger.put(rel, sha(body))
            return Filed(Outcome.CREATED, rel)
        }
        val filedSha = ledger.optString(existing.relPath, "")
        if (filedSha.isEmpty()) {
            // No ledger line: the note predates the ledger or
            // arrived by hand. Adopt his bytes as the filed
            // truth — never overwrite what we cannot prove
            // is ours.
            ledger.put(existing.relPath, existing.bodySha)
            return Filed(Outcome.EDIT_KEPT, existing.relPath)
        }
        if (existing.bodySha != filedSha) {
            // He edited it. His version stands.
            return Filed(Outcome.EDIT_KEPT, existing.relPath)
        }
        if (existing.bodySha == sha(body)) {
            return Filed(Outcome.UNCHANGED, existing.relPath)
        }
        writeFile(existing.file, content)
        ledger.put(existing.relPath, sha(body))
        return Filed(Outcome.UPDATED, existing.relPath)
    }
}
