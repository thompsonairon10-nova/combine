package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import android.os.Handler
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaMemoryVault — the vault: her memory's home (owner,
 * 2026-11-22 10:26 EST: "Instead her searching through
 * files"; named 10:28 EST: "That will be her home").
 *
 * Her memory lives in ONE folder of plain-Markdown notes —
 * the Obsidian vault shape — under the storeDir, beside the
 * archive home, so it inherits the account seal exactly:
 *
 *     <storeDir>/vault/
 *         index.md            every note, linked, with its L0
 *         memories/ goals/ people/ chats/
 *         repos.md            the held-repos index as one note
 *         MEMORY.md …         her standing .md documents, verbatim
 *         .nova/              her bookkeeping (vault-state.json)
 *         .obsidian/          Obsidian's own, when he opens it —
 *                             she never writes it
 *
 * She reads the folder natively; Obsidian is HIS window on
 * the same files, never her engine. There is no Obsidian
 * dependency in this file: plain .md, YAML frontmatter in
 * the documented property types only, plain wikilinks, no
 * block references, no attachments (design:
 * nova-vault/INSPECTION-AND-DESIGN.md §4.7).
 *
 * The cabinet's laws carry over whole (vc116): the tiers
 * live in the note — L0 and L1 as frontmatter properties,
 * L2 as the body, byte for byte — and `lsrc` keeps its exact
 * semantics (SHA-256 of the full text, NovaSkills.sha256Hex):
 * a stored label is served only while its stamp matches the
 * body, so an owner edit to a note's body makes its label
 * stale by the same law that governs the store today, the
 * derived label serves, and the cabinet backfill re-labels.
 *
 * The read path is scoped first (the owner's lookup depth
 * cap, 2026-11-22 10:34 EST): the vault serves the lookup
 * chain's MEMORY tier — the first read tier after tier zero
 * (the active chat) — through targeted doors ([noteFor],
 * [scanKind]) and one staged door ([memoryStageFromVault])
 * with the shipped stage's exact hit shape. Files are read
 * fresh on every call: an edit he made in Obsidian is picked
 * up by the next lookup by construction, and [reconcile]
 * pulls it into the store at the next startup.
 *
 * Dir-based on storeDir like NovaArchive (no Android
 * Context), so the host fixture drives every seam. Nothing
 * here ever throws into a caller: the vault decorates her
 * memory, and a vault failure leaves the shipped store
 * behaviour standing (NovaRetrieval falls back to it).
 */
object NovaMemoryVault {

    private val indexRefreshHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var indexRefreshDir: File? = null
    private val indexRefreshRunnable = Runnable {
        val dir = indexRefreshDir
        indexRefreshDir = null
        if (dir != null) refreshIndex(dir)
    }

    const val VAULT_DIR = "vault"
    const val STATE_DIR = ".nova"
    const val STATE_FILE = "vault-state.json"
    const val RECONCILE_CAP = 200

    /** The kinds that are notes, and the folder each lives
     *  in. `doc` and `repos` are files, not note kinds. */
    private val KIND_DIRS = mapOf(
        "memory" to "memories",
        "goal" to "goals",
        "person" to "people",
        "chat" to "chats",
        // Vault completeness (owner, 2026-11-23): the
        // generated families — her library (NovaVaultLibrary)
        // and her lessons (NovaLearning) live in the vault
        // beside the record kinds.
        "library" to "library",
        "lesson" to "lessons",
        // DOC-REWRITE (build 65 freeze): the rewrite
        // families — her governing override notes
        // (NovaDocRewrite, folder governing/) and the
        // rewrite journal (folder rewrites/) are vault
        // citizens with index lines, under the vault law.
        "governing" to "governing",
        "rewrite" to "rewrites",
        // PHONE WING (build 65 freeze, Phase 2): the phone
        // wing's two families — her phone-use notes (folder
        // phone/) and the snapshots they read (folder
        // snapshots/) — are vault citizens with index lines.
        "phone" to "phone",
        "snapshot" to "snapshots",
        // LEARN (build 65 freeze): her learned knowledge
        // (NovaLearn's distillations, folder knowledge/) is a
        // vault citizen with index lines; the packs ride the
        // index through their own section below (their notes
        // live under packs/<slug>/, filed by NovaLearn).
        "knowledge" to "knowledge",
        // BUILD 69: Rollback saves he moves to the vault by
        // hand (Settings › Rollback › Move to vault) are
        // vault citizens with index lines, folder rollbacks/.
        "rollback" to "rollbacks",
        // THE CABINET BUILD: her laws (NovaLawsRegistry's
        // mirror notes) are vault citizens with index lines,
        // folder laws/ — every law its own named entry in
        // the one place, pointable by her and by him.
        "law" to "laws"
    )

    /** Her standing documents' names — the mirror of
     *  NovaScreens2.MD_DOC_NAMES, duplicated here so the
     *  vault core stays free of the UI layer (the cabinet's
     *  purity discipline); the vault fixture pins the two
     *  lists equal, and single-sourcing them is freeze-owed. */
    val DOC_NAMES = listOf(
        "RULES.md", "AGENTS.md", "OPERATING-PRINCIPLES.md",
        "IDENTITY.md", "USER.md", "MEMORY.md", "TOOLS.md", "SOUL.md"
    )

    /** The frontmatter keys she writes, per kind — the V7
     *  plainness census pins notes to exactly these. */
    val ALLOWED_PROPS = setOf(
        "id", "kind", "created", "l0", "l1", "lsrc", "standing",
        "pinned", "done", "source", "chat", "through",
        "name", "relation", "birthday", "email", "phone",
        "address", "work", "updated"
    )

    // ---------- layout ----------

    /** THE root seam: the vault root for [storeDir]. The
     *  freeze's owner-window placement decision (§5 of the
     *  design) moves the vault by changing this one function;
     *  every read and write in the lane goes through it. */
    fun rootDir(storeDir: File): File = File(storeDir, VAULT_DIR)

    private fun kindDir(vaultDir: File, kind: String): File =
        File(vaultDir, KIND_DIRS[kind] ?: kind)

    private fun stateFile(vaultDir: File): File =
        File(File(vaultDir, STATE_DIR), STATE_FILE)

    /** True when a completed migration's marker stands for
     *  [storeDir] — the read path keys off this, so a
     *  half-migrated vault is never served. */
    fun isMigrated(storeDir: File): Boolean {
        val f = stateFile(rootDir(storeDir))
        if (!f.isFile) return false
        return try {
            JSONObject(f.readText(Charsets.UTF_8)).optInt("version", 0) == 1
        } catch (e: Exception) {
            false
        }
    }

    // ---------- small pure helpers ----------

    private fun sha(text: String): String = NovaSkills.sha256Hex(text)

    private fun dateOf(ts: Long): String =
        if (ts > 0) SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts)) else "undated"

    /** A file-name slug from a label: lowercase, [a-z0-9]
     *  kept, everything else collapsed to single dashes,
     *  capped — for his eyes; the id is the identity. */
    fun slugOf(label: String): String {
        val sb = StringBuilder()
        var lastDash = true
        for (c in label.lowercase()) {
            if (c.isLetterOrDigit() && c.code < 128) {
                sb.append(c); lastDash = false
            } else if (!lastDash) {
                sb.append('-'); lastDash = true
            }
        }
        return sb.toString().trim('-').take(40).trim('-').ifEmpty { "note" }
    }

    // The identifying tail of the id, not the head: the
    // shipped id form (novaNewId) opens with a timestamp, so
    // the first 8 chars are the date — the same for every
    // note written that day and no identifier at all. The
    // last 8 carry the seconds + the random suffix, which
    // is the part that names THIS record. (Memory-build
    // root fix, 2026-11-22: the vault fixture's V5 index leg
    // names filed notes by id.takeLast(8); the design
    // paper's "first 8" wording predates the shipped id
    // form and is corrected by this fix.)
    private fun id8(id: String): String = id.takeLast(8).ifEmpty { "noid0000" }

    // ---------- the note codec ----------

    /** Parsed note: the frontmatter properties (insertion
     *  ordered) and the body, verbatim. */
    data class ParsedNote(val props: Map<String, String>, val body: String)

    /** A note loaded from disk, with the hashes reconcile
     *  and the label law judge by. */
    data class ScannedNote(
        val id: String,
        val kind: String,
        val relPath: String,
        val l0: String,
        val l1: String,
        val standing: Boolean,
        val pinned: Boolean,
        val done: Boolean,
        val bodySha: String,
        val propsSha: String,
        val body: String,
        val props: Map<String, String>
    )

    /** YAML double-quote escaping (the writer's one form):
     *  backslash, quote and control characters escaped, so
     *  any label text — colons, quotes, unicode — round-trips
     *  through a standard YAML reader. */
    fun yamlQuote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** The tolerant reader's scalar: a double-quoted value
     *  is unescaped, a single-quoted value undoubled, a plain
     *  value taken as written — the forms Obsidian's property
     *  editor and a hand edit produce. */
    fun yamlUnquote(v: String): String {
        val t = v.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            val inner = t.substring(1, t.length - 1)
            val sb = StringBuilder()
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                if (c == '\\' && i + 1 < inner.length) {
                    when (inner[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        'u' -> {
                            val hex = inner.substring(i + 2, minOf(i + 6, inner.length))
                            val cp = hex.toIntOrNull(16)
                            if (cp != null) { sb.append(cp.toChar()); i += 2 + hex.length } else { sb.append(c); i++ }
                        }
                        else -> { sb.append(inner[i + 1]); i += 2 }
                    }
                } else {
                    sb.append(c); i++
                }
            }
            return sb.toString()
        }
        if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) {
            return t.substring(1, t.length - 1).replace("''", "'")
        }
        return t
    }

    /** Render a note: frontmatter in the given key order,
     *  then the body verbatim — nothing added, nothing
     *  trimmed, so parse-back is byte-exact. */
    fun renderNote(props: List<Pair<String, String>>, body: String): String {
        val sb = StringBuilder("---\n")
        for ((k, v) in props) sb.append(k).append(": ").append(v).append('\n')
        sb.append("---\n")
        sb.append(body)
        return sb.toString()
    }

    /** Parse a note. Null when the file carries no complete
     *  frontmatter block — such a file is not one of her
     *  notes and is never an error. The body is everything
     *  after the closing fence line, verbatim. */
    fun parseNote(text: String): ParsedNote? {
        val t = text.replace("\r\n", "\n")
        if (!t.startsWith("---\n")) return null
        val close = t.indexOf("\n---\n", 3)
        val closeEof = if (close < 0 && t.endsWith("\n---")) t.length - 4 else -1
        val fmText: String
        val body: String
        if (close >= 0) {
            fmText = t.substring(4, close + 1)
            body = t.substring(close + 5)
        } else if (closeEof >= 0) {
            fmText = t.substring(4, closeEof + 1)
            body = ""
        } else {
            return null
        }
        val props = LinkedHashMap<String, String>()
        for (line in fmText.lines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            if (key.isEmpty()) continue
            props[key] = yamlUnquote(line.substring(colon + 1))
        }
        return ParsedNote(props, body)
    }

    /** The canonical frontmatter text of a parsed note —
     *  what the ledger's propsSha is taken over, so any
     *  property edit (his or hers) reads as a change. */
    private fun propsShaOf(props: Map<String, String>): String {
        val sb = StringBuilder()
        for ((k, v) in props) sb.append(k).append(": ").append(v).append('\n')
        return sha(sb.toString())
    }

    // ---------- loading notes from disk ----------

    private fun loadNoteFile(vaultDir: File, kind: String, f: File): ScannedNote? {
        val text = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        val parsed = parseNote(text) ?: return null
        val body = parsed.body
        val bodySha = sha(body)
        val storedL0 = parsed.props["l0"] ?: ""
        // The cabinet's law, over the note: the stored label
        // serves only while its stamp matches the body.
        val labelValid = storedL0.isNotEmpty() && (parsed.props["lsrc"] ?: "") == bodySha
        val l0 = if (labelValid) storedL0 else NovaCabinet.derivedL0(body)
        val l1 = if (labelValid) (parsed.props["l1"] ?: "") else ""
        return ScannedNote(
            id = parsed.props["id"] ?: "",
            kind = kind,
            relPath = f.relativeTo(vaultDir).path.replace(File.separatorChar, '/'),
            l0 = l0,
            l1 = l1,
            standing = parsed.props["standing"]?.let { it != "false" } ?: true,
            pinned = parsed.props["pinned"] == "true",
            done = parsed.props["done"] == "true",
            bodySha = bodySha,
            propsSha = propsShaOf(parsed.props),
            body = body,
            props = parsed.props
        )
    }

    /** Every parseable note of [kind], in file-name order.
     *  Read fresh on every call — no cache anywhere in the
     *  vault, so an external edit is the next read's truth. */
    fun scanKind(storeDir: File, kind: String): List<ScannedNote> {
        val vaultDir = rootDir(storeDir)
        val dir = kindDir(vaultDir, kind)
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") } ?: return emptyList()
        return files.sortedBy { it.name }.mapNotNull { loadNoteFile(vaultDir, kind, it) }
    }

    /** The targeted read (the depth cap's normal door): one
     *  note by kind + record id, parsed whole. */
    fun noteFor(storeDir: File, kind: String, id: String): ParsedNote? {
        if (id.isEmpty()) return null
        val vaultDir = rootDir(storeDir)
        val dir = kindDir(vaultDir, kind)
        if (!dir.isDirectory) return null
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") } ?: return null
        for (f in files.sortedBy { it.name }) {
            val text = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            val parsed = parseNote(text) ?: continue
            if (parsed.props["id"] == id) return parsed
        }
        return null
    }

    /** Find the note FILE for a record id (path stability:
     *  a record keeps its first path even if its label —
     *  and so its would-be slug — later changes). */
    private fun findNoteFile(vaultDir: File, kind: String, id: String): File? {
        val dir = kindDir(vaultDir, kind)
        if (!dir.isDirectory) return null
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") } ?: return null
        for (f in files) {
            val text = try {
                f.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                continue
            }
            if (parseNote(text)?.props?.get("id") == id) return f
        }
        return null
    }

    private fun noteFileFor(vaultDir: File, kind: String, id: String, ts: Long, label: String): File {
        findNoteFile(vaultDir, kind, id)?.let { return it }
        val dir = kindDir(vaultDir, kind)
        return File(dir, "${dateOf(ts)}-${slugOf(label)}-${id8(id)}.md")
    }

    // ---------- rendering records to notes ----------

    /** The vault-relative path of a chat's note, when the
     *  chat has one — the target of a filed record's `chat:`
     *  link. A link is written only when its target exists:
     *  never a dangling link. */
    private fun chatNotePath(vaultDir: File, chatId: String): String? {
        if (chatId.isEmpty()) return null
        val f = findNoteFile(vaultDir, "chat", chatId) ?: return null
        return f.relativeTo(vaultDir).path.replace(File.separatorChar, '/').removeSuffix(".md")
    }

    /**
     * Render a memory/goal record as its note. The note
     * always carries the SERVED label (the stored label when
     * valid, the derived one otherwise) with `lsrc` = the
     * text's hash, so the vault's scan is uniform and the
     * staleness law works over the note exactly as over the
     * store. The store remains the authority on which labels
     * were model-written; the note is a rendering of the
     * record, and its body is the record's text, byte for
     * byte.
     */
    fun renderRecordNote(storeDir: File, rec: JSONObject, kind: String): String {
        val vaultDir = rootDir(storeDir)
        val text = rec.optString("text", "")
        val props = ArrayList<Pair<String, String>>()
        props.add("id" to yamlQuote(rec.optString("id", "")))
        props.add("kind" to kind)
        props.add("created" to dateOf(rec.optLong("ts", 0)))
        props.add("l0" to yamlQuote(NovaCabinet.l0Of(rec)))
        val storedL1 = if (NovaCabinet.storedL0(rec) != null) rec.optString("l1", "") else ""
        if (storedL1.isNotEmpty()) props.add("l1" to yamlQuote(storedL1))
        props.add("lsrc" to yamlQuote(sha(text)))
        props.add("standing" to if (rec.optBoolean("standing", true)) "true" else "false")
        if (kind == "memory" && rec.optBoolean("pinned", false)) props.add("pinned" to "true")
        if (kind == "goal") props.add("done" to if (rec.optBoolean("done", false)) "true" else "false")
        val source = rec.optString("source", "")
        if (source.isNotEmpty()) props.add("source" to yamlQuote(source))
        val chatId = rec.optString("chatId", "")
        if (chatId.isNotEmpty()) {
            chatNotePath(vaultDir, chatId)?.let { path ->
                props.add("chat" to yamlQuote("[[$path]]"))
            }
        }
        return renderNote(props, text)
    }

    /** Render a person record: scalar fields as properties,
     *  the person's notes as the body, verbatim. */
    fun renderPersonNote(rec: JSONObject): String {
        val props = ArrayList<Pair<String, String>>()
        props.add("id" to yamlQuote(rec.optString("id", "")))
        props.add("kind" to "person")
        props.add("name" to yamlQuote(rec.optString("name", "")))
        for (k in listOf("relation", "birthday", "email", "phone", "address", "work")) {
            val v = rec.optString(k, "")
            if (v.isNotEmpty()) props.add(k to yamlQuote(v))
        }
        return renderNote(props, rec.optString("notes", ""))
    }

    /** Render a chat's cabinet card. A converted chat's body
     *  is its rendered summary + the L2 direction (the
     *  chatSummaryRead idiom, so the note and the follow-up
     *  read never disagree); a live chat's body is the
     *  pointer — the transcript stays in the chat store. */
    fun renderChatNote(storeDir: File, chat: JSONObject): String {
        val id = chat.optString("id", "")
        val title = chat.optString("title", "Chat")
        val summary = chat.optJSONObject("summary")
        val cabinet = chat.optJSONObject("cabinet")
        val props = ArrayList<Pair<String, String>>()
        props.add("id" to yamlQuote(id))
        props.add("kind" to "chat")
        props.add("created" to dateOf(NovaChatSummaries.lastActivityMs(chat)))
        if (summary != null) {
            val topic = summary.optString("topic", "")
            if (topic.isNotEmpty()) props.add("l0" to yamlQuote(topic))
            val body = NovaRetrieval.chatSummaryRead(storeDir, id) ?: renderSummaryLocally(title, summary)
            return renderNote(props, body)
        }
        val l0 = cabinet?.optString("l0", "") ?: ""
        val l1 = cabinet?.optString("l1", "") ?: ""
        if (l0.isNotEmpty()) props.add("l0" to yamlQuote(l0))
        if (l1.isNotEmpty()) props.add("l1" to yamlQuote(l1))
        val through = cabinet?.optString("throughId", "") ?: ""
        if (through.isNotEmpty()) props.add("through" to yamlQuote(through))
        val body = "# $title\n\nLive chat (chat $id) — the conversation itself lives in Nova; " +
            "open the chat to read it. This note is the chat's cabinet card: the label and " +
            "overview in its properties are what her lookup scans."
        return renderNote(props, body)
    }

    private fun renderSummaryLocally(title: String, summary: JSONObject): String {
        fun strings(key: String): List<String> {
            val arr = summary.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
            return out
        }
        return NovaChatSummaries.summaryMessageText(
            title,
            NovaChatSummaries.Summary(
                summary.optString("topic", "").ifEmpty { title },
                strings("decisions"),
                strings("facts")
            )
        )
    }

    // ---------- writing notes (+ ledger upkeep) ----------

    private fun writeFile(f: File, body: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(body, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(body, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** Record a written note in the sync ledger (only when
     *  a migration marker already stands — during migration
     *  the ledger is built in memory and saved once). */
    private fun ledgerAfterWrite(storeDir: File, scanned: ScannedNote) {
        try {
            if (!isMigrated(storeDir)) return
            val vaultDir = rootDir(storeDir)
            val state = loadState(vaultDir) ?: JSONObject()
            val ledger = state.optJSONObject("ledger") ?: JSONObject().also { state.put("ledger", it) }
            ledger.put(
                scanned.relPath,
                JSONObject().put("id", scanned.id).put("kind", scanned.kind)
                    .put("bodySha", scanned.bodySha).put("propsSha", scanned.propsSha)
            )
            saveState(vaultDir, state)
        } catch (e: Exception) {
            // Ledger upkeep decorates the write; reconcile
            // re-derives anything it missed.
        }
    }

    private fun scannedOf(storeDir: File, kind: String, f: File, content: String): ScannedNote? {
        val parsed = parseNote(content) ?: return null
        val bodySha = sha(parsed.body)
        val storedL0 = parsed.props["l0"] ?: ""
        val valid = storedL0.isNotEmpty() && (parsed.props["lsrc"] ?: "") == bodySha
        return ScannedNote(
            id = parsed.props["id"] ?: "",
            kind = kind,
            relPath = f.relativeTo(rootDir(storeDir)).path.replace(File.separatorChar, '/'),
            l0 = if (valid) storedL0 else NovaCabinet.derivedL0(parsed.body),
            l1 = if (valid) (parsed.props["l1"] ?: "") else "",
            standing = parsed.props["standing"]?.let { it != "false" } ?: true,
            pinned = parsed.props["pinned"] == "true",
            done = parsed.props["done"] == "true",
            bodySha = bodySha,
            propsSha = propsShaOf(parsed.props),
            body = parsed.body,
            props = parsed.props
        )
    }

    /** Write (or re-write) one memory/goal record's note. */
    fun writeRecordNote(storeDir: File, rec: JSONObject, kind: String): File? {
        return try {
            val vaultDir = rootDir(storeDir)
            val id = rec.optString("id", "")
            if (id.isEmpty()) return null
            val content = renderRecordNote(storeDir, rec, kind)
            val f = noteFileFor(vaultDir, kind, id, rec.optLong("ts", 0), NovaCabinet.l0Of(rec))
            writeFile(f, content)
            scannedOf(storeDir, kind, f, content)?.let { ledgerAfterWrite(storeDir, it) }
            requestIndexRefresh(storeDir)
            NovaBus.requestAutoSync()
            f
        } catch (e: Exception) {
            null
        }
    }

    /** Write (or re-write) one person's note. */
    fun writePersonNote(storeDir: File, rec: JSONObject): File? {
        return try {
            val vaultDir = rootDir(storeDir)
            val id = rec.optString("id", "")
            if (id.isEmpty()) return null
            val content = renderPersonNote(rec)
            val existing = findNoteFile(vaultDir, "person", id)
            val f = existing ?: File(
                kindDir(vaultDir, "person"),
                slugOf(rec.optString("name", "person")) + "-" + id8(id) + ".md"
            )
            writeFile(f, content)
            scannedOf(storeDir, "person", f, content)?.let { ledgerAfterWrite(storeDir, it) }
            requestIndexRefresh(storeDir)
            NovaBus.requestAutoSync()
            f
        } catch (e: Exception) {
            null
        }
    }

    /** Write (or re-write) one chat's cabinet card. */
    fun writeChatNote(storeDir: File, chat: JSONObject): File? {
        return try {
            val vaultDir = rootDir(storeDir)
            val id = chat.optString("id", "")
            if (id.isEmpty()) return null
            val content = renderChatNote(storeDir, chat)
            val label = chat.optJSONObject("summary")?.optString("topic", "")
                ?: chat.optJSONObject("cabinet")?.optString("l0", "")
                ?: chat.optString("title", "Chat")
            val f = noteFileFor(vaultDir, "chat", id, NovaChatSummaries.lastActivityMs(chat), label)
            writeFile(f, content)
            scannedOf(storeDir, "chat", f, content)?.let { ledgerAfterWrite(storeDir, it) }
            requestIndexRefresh(storeDir)
            NovaBus.requestAutoSync()
            f
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the index note ----------

    /**
     * Rebuild `index.md` from the notes ON DISK (the files
     * are the truth — adopted notes appear without any store
     * round-trip): one section per kind, newest first by
     * file name, each line a wikilink + the note's served
     * L0, demoted records marked. [root] is carried for the
     * design's signature; the index is disk-driven and does
     * not consult it.
     */
    @Suppress("UNUSED_PARAMETER")
    fun rebuildIndex(storeDir: File, root: JSONObject) {
        try {
            val vaultDir = rootDir(storeDir)
            val sb = StringBuilder()
            sb.append("---\nkind: index\nupdated: ")
                .append(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
                .append("\n---\n\n# Her memory — the index\n")
            fun section(title: String, kind: String, label: (ScannedNote) -> String) {
                val notes = scanKind(storeDir, kind)
                if (notes.isEmpty()) return
                sb.append("\n## ").append(title).append('\n')
                for (n in notes.sortedByDescending { it.relPath }) {
                    sb.append("- [[").append(n.relPath.removeSuffix(".md")).append("]] — ")
                        .append(label(n).replace("\n", " ").take(NovaCabinet.L0_CAP))
                    if (kind == "memory" || kind == "goal") {
                        if (!n.standing) sb.append(" (filed away)")
                        if (n.done) sb.append(" (done)")
                    }
                    sb.append('\n')
                }
            }
            section("Memories", "memory") { it.l0 }
            section("Goals", "goal") { it.l0 }
            section("People", "person") { it.props["name"] ?: it.l0 }
            section("Chats", "chat") { it.l0.ifEmpty { "Chat" } }
            // Autonomous reply (owner order, 2026-11-23 07:14 EST):
            // her sent-reply journal files as index lines like
            // everything else she keeps — one section, the L0 of
            // each "autoreply" note, the verbatim reply filed
            // behind the line in the note itself.
            section("Autonomous replies", "autoreply") { it.l0 }
            val docs = DOC_NAMES.filter { File(vaultDir, it).isFile }
            if (docs.isNotEmpty()) {
                sb.append("\n## Her documents\n")
                for (d in docs) sb.append("- [[").append(d.removeSuffix(".md")).append("]] — ").append(d).append('\n')
            }
            if (File(vaultDir, "repos.md").isFile) {
                sb.append("\n## Held repos\n- [[repos]] — the held-repos index\n")
            }
            // Vault completeness (owner, 2026-11-23): her
            // lessons (the Universal Learning Law's nodes)
            // and her library's wings join the index — every
            // note on the index, the vault's standing law.
            section("Lessons", "lesson") { it.l0 }
            // DOC-REWRITE (build 65 freeze): the governing
            // overrides and the rewrite journal join the
            // index — her lookups find them under the vault
            // law (the doc-rewrite lane's freeze-owed
            // registration).
            section("Governing overrides", "governing") { it.l0 }
            section("Document rewrites", "rewrite") { it.l0 }
            // PHONE WING (build 65 freeze, Phase 2): the phone
            // wing's notes and snapshots join the index.
            section("Phone", "phone") { it.l0 }
            section("Snapshots", "snapshot") { it.l0 }
            // LEARN (build 65 freeze): her learned knowledge
            // and her packs join the index — the Knowledge
            // section lists the unpacked distillations; the
            // Packs section names each pack with a wikilink
            // to its pack note (NovaLearn.packs is the read).
            section("Knowledge", "knowledge") { it.l0 }
            try {
                val packs = NovaLearn.packs(storeDir)
                if (packs.isNotEmpty()) {
                    sb.append("\n## Packs\n")
                    for ((slug, name) in packs.toSortedMap()) {
                        sb.append("- [[packs/").append(slug).append("/pack]] — ")
                            .append(name.replace("\n", " ")).append('\n')
                    }
                }
            } catch (e: Exception) {
                // The packs section decorates the index; a
                // failed read leaves it out, never the index.
            }
            sb.append(NovaVaultLibrary.indexSections(storeDir))
            writeFile(File(vaultDir, "index.md"), sb.toString())
        } catch (e: Exception) {
            // The index decorates the vault; a failed rebuild
            // leaves the last good index standing.
        }
    }

    /** Rebuild the index from disk alone (the generated
     *  families' door after an ingest: the index is
     *  disk-driven and does not consult the store root, so
     *  an empty root serves). */
    fun refreshIndex(storeDir: File) {
        rebuildIndex(storeDir, JSONObject())
    }

    /** Coalesce bursts of memory/learning writes into one local index
     * rebuild so the on-device vault graph stays current offline. */
    fun requestIndexRefresh(storeDir: File) {
        indexRefreshDir = storeDir
        indexRefreshHandler.removeCallbacks(indexRefreshRunnable)
        indexRefreshHandler.postDelayed(indexRefreshRunnable, 1_000L)
    }

    // ---------- state (marker + ledger) ----------

    private fun loadState(vaultDir: File): JSONObject? {
        val f = stateFile(vaultDir)
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun saveState(vaultDir: File, state: JSONObject) {
        val f = stateFile(vaultDir)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(state.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(state.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun ledgerEntry(scanned: ScannedNote): JSONObject =
        JSONObject().put("id", scanned.id).put("kind", scanned.kind)
            .put("bodySha", scanned.bodySha).put("propsSha", scanned.propsSha)

    // ---------- migration ----------

    /** What a migration/reconcile pass did, in counts. For
     *  reconcile, `migrated` counts notes (re)written from
     *  the store and `verified` counts notes examined. */
    data class Report(
        val migrated: Int,
        val verified: Int,
        val failed: Int,
        val adopted: Int,
        val forgotten: Int,
        val conflicts: Int
    )

    /**
     * The one-time migration: render every mapped store
     * into the layout, parse each note back and compare it
     * against its source before it counts, and write the
     * marker ONLY when every record verifies — a
     * half-migrated vault is never served, and the next
     * startup retries whole. The store JSON is never
     * altered or deleted by migration. Idempotent: with
     * the marker standing, this is a no-op and [reconcile]
     * owns all drift. Never throws.
     */
    fun migrate(storeDir: File, root: JSONObject): Report {
        if (isMigrated(storeDir)) return Report(0, 0, 0, 0, 0, 0)
        var migrated = 0
        var verified = 0
        var failed = 0
        try {
            val vaultDir = rootDir(storeDir)
            vaultDir.mkdirs()
            val ledger = JSONObject()
            fun noteWritten(kind: String, f: File, content: String) {
                val scanned = scannedOf(storeDir, kind, f, content) ?: return
                ledger.put(scanned.relPath, ledgerEntry(scanned))
            }
            // Chats first, so filed records' `chat:` links
            // resolve to real notes.
            val chats = root.optJSONArray("chats")
            if (chats != null) {
                for (i in 0 until chats.length()) {
                    val chat = chats.optJSONObject(i) ?: continue
                    val id = chat.optString("id", "")
                    if (id.isEmpty()) continue
                    val content = renderChatNote(storeDir, chat)
                    val label = chat.optJSONObject("summary")?.optString("topic", "")
                        ?: chat.optJSONObject("cabinet")?.optString("l0", "")
                        ?: chat.optString("title", "Chat")
                    val f = noteFileFor(vaultDir, "chat", id, NovaChatSummaries.lastActivityMs(chat), label)
                    writeFile(f, content)
                    val back = parseNote(f.readText(Charsets.UTF_8))
                    if (back != null && back.props["id"] == id) {
                        migrated++; verified++
                        noteWritten("chat", f, content)
                    } else {
                        failed++
                    }
                }
            }
            // Memories + goals (the record codec).
            for ((arrayKey, kind) in listOf("memories" to "memory", "goals" to "goal")) {
                val arr = root.optJSONArray(arrayKey) ?: continue
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    val id = rec.optString("id", "")
                    if (id.isEmpty()) continue
                    val content = renderRecordNote(storeDir, rec, kind)
                    val f = noteFileFor(vaultDir, kind, id, rec.optLong("ts", 0), NovaCabinet.l0Of(rec))
                    writeFile(f, content)
                    val back = parseNote(f.readText(Charsets.UTF_8))
                    if (back != null && back.props["id"] == id &&
                        back.body == rec.optString("text", "") &&
                        back.props["lsrc"] == sha(rec.optString("text", ""))
                    ) {
                        migrated++; verified++
                        noteWritten(kind, f, content)
                    } else {
                        failed++
                    }
                }
            }
            // People.
            val people = root.optJSONArray("people")
            if (people != null) {
                for (i in 0 until people.length()) {
                    val rec = people.optJSONObject(i) ?: continue
                    val id = rec.optString("id", "")
                    if (id.isEmpty()) continue
                    val content = renderPersonNote(rec)
                    val f = File(
                        kindDir(vaultDir, "person"),
                        slugOf(rec.optString("name", "person")) + "-" + id8(id) + ".md"
                    )
                    writeFile(f, content)
                    val back = parseNote(f.readText(Charsets.UTF_8))
                    if (back != null && back.props["id"] == id && back.body == rec.optString("notes", "")) {
                        migrated++; verified++
                        noteWritten("person", f, content)
                    } else {
                        failed++
                    }
                }
            }
            // Her standing documents, bodies verbatim, no
            // frontmatter added — they are documents, not
            // records.
            val docs = root.optJSONArray("mdDocs")
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val doc = docs.optJSONObject(i) ?: continue
                    val name = doc.optString("name", "")
                    if (name.isEmpty() || name.contains("/") || name.contains("..")) continue
                    val f = File(vaultDir, name)
                    writeFile(f, doc.optString("body", ""))
                    if (f.readText(Charsets.UTF_8) == doc.optString("body", "")) {
                        migrated++; verified++
                    } else {
                        failed++
                    }
                }
            }
            // The held-repos index as one note.
            writeReposNote(storeDir)?.let {
                migrated++; verified++
            }
            rebuildIndex(storeDir, root)
            if (failed > 0) {
                NovaJournal.write(
                    "vault", "migration-incomplete",
                    "Vault migration left $failed record(s) unverified of ${migrated + failed}; no marker written — the vault is not served and the next startup retries."
                )
                return Report(migrated, verified, failed, 0, 0, 0)
            }
            val counts = JSONObject()
                .put("memories", root.optJSONArray("memories")?.length() ?: 0)
                .put("goals", root.optJSONArray("goals")?.length() ?: 0)
                .put("people", root.optJSONArray("people")?.length() ?: 0)
                .put("chats", root.optJSONArray("chats")?.length() ?: 0)
            val state = JSONObject()
                .put("version", 1)
                .put("migratedAt", System.currentTimeMillis())
                .put("counts", counts)
                .put("ledger", ledger)
            saveState(vaultDir, state)
            NovaJournal.write(
                "vault", "migrated",
                "Her memory moved into the vault: $migrated notes written and verified (${counts.optInt("memories")} memories, ${counts.optInt("goals")} goals, ${counts.optInt("people")} people, ${counts.optInt("chats")} chats, plus her documents and the repos index). The store JSON stands as the fallback."
            )
        } catch (e: Exception) {
            try {
                NovaJournal.write(
                    "vault", "migration-incomplete",
                    "Vault migration failed unexpectedly (${e.javaClass.simpleName}); no marker written — the vault is not served and the next startup retries."
                )
            } catch (ignored: Exception) {
            }
            return Report(migrated, verified, failed + 1, 0, 0, 0)
        }
        return Report(migrated, verified, failed, 0, 0, 0)
    }

    /** The repos index note, rendered from archive/repos.json
     *  (NovaArchive.repoEntries). Regenerated, never edited
     *  by hand — the index of record stays repos.json in
     *  this build; the note is the owner's window onto it. */
    fun writeReposNote(storeDir: File): File? {
        return try {
            val entries = NovaArchive.repoEntries(storeDir)
            val sb = StringBuilder()
            sb.append("Held repos — the index of record is her archive (archive/repos.json); ")
                .append("the held trees live in her Linux intake. This note is the readable copy.\n")
            for (e in entries) {
                sb.append("\n## ").append(e.optString("name", "repo")).append('\n')
                val verdict = e.optString("verdictLine", "")
                if (verdict.isNotEmpty()) sb.append(verdict).append('\n')
                val holds = e.optString("holds", "")
                if (holds.isNotEmpty()) sb.append("Holds: ").append(holds).append('\n')
                val host = e.optString("host", "")
                val slug = e.optString("slug", "")
                if (host.isNotEmpty() || slug.isNotEmpty()) {
                    sb.append("Intake: ").append(host).append('/').append(slug).append('\n')
                }
            }
            val content = renderNote(listOf("kind" to "repos-index"), sb.toString())
            val f = File(rootDir(storeDir), "repos.md")
            writeFile(f, content)
            f
        } catch (e: Exception) {
            null
        }
    }

    // ---------- reconcile (the standing two-way door) ----------

    private fun flagsDiffer(rec: JSONObject, kind: String, note: ScannedNote): Boolean {
        if (kind == "person") {
            for (k in listOf("relation", "birthday", "email", "phone", "address", "work")) {
                if ((note.props[k] ?: "") != rec.optString(k, "")) return true
            }
            return (note.props["name"] ?: "") != rec.optString("name", "")
        }
        if (note.standing != rec.optBoolean("standing", true)) return true
        if (kind == "memory" && note.pinned != rec.optBoolean("pinned", false)) return true
        if (kind == "goal" && note.done != rec.optBoolean("done", false)) return true
        return false
    }

    /** Apply a note's truth to its store record (the owner's
     *  hand winning): the body becomes the text (a person's
     *  body becomes their notes), the flag properties become
     *  the flags, and a label set that is valid for the body
     *  is adopted with it. */
    private fun applyNoteToRecord(rec: JSONObject, kind: String, note: ScannedNote) {
        if (kind == "person") {
            rec.put("notes", note.body)
            for (k in listOf("relation", "birthday", "email", "phone", "address", "work")) {
                val v = note.props[k]
                if (v != null) {
                    if (v.isEmpty()) rec.remove(k) else rec.put(k, v)
                }
            }
            note.props["name"]?.takeIf { it.isNotEmpty() }?.let { rec.put("name", it) }
            return
        }
        rec.put("text", note.body)
        rec.put("standing", note.standing)
        if (kind == "memory") rec.put("pinned", note.pinned)
        if (kind == "goal") rec.put("done", note.done)
        val l0 = note.props["l0"] ?: ""
        if (l0.isNotEmpty() && (note.props["lsrc"] ?: "") == note.bodySha) {
            rec.put("l0", l0)
            rec.put("lsrc", note.bodySha)
            val l1 = note.props["l1"] ?: ""
            if (l1.isNotEmpty()) rec.put("l1", l1) else rec.remove("l1")
        }
    }

    private fun recordText(rec: JSONObject, kind: String): String =
        if (kind == "person") rec.optString("notes", "") else rec.optString("text", "")

    /**
     * Reconcile the vault and the store, at startup, after
     * migration. Bounded at [RECONCILE_CAP] note operations
     * per pass (the cabinet backfill's discipline); the rest
     * wait for the next start. The rules (design §4.5):
     * vault-changed wins into the store; store-changed
     * re-renders the note; both-changed — the vault wins
     * for text, journalled as a conflict; a note with no
     * record is adopted; a ledgered note gone from disk
     * forgets its record; a record with no note gains one.
     * Chat cards re-render from the store when stale (their
     * labels are read from the vault on the read path, so a
     * hand edit there already serves). Never throws.
     */
    fun reconcile(storeDir: File, root: JSONObject): Report {
        if (!isMigrated(storeDir)) return Report(0, 0, 0, 0, 0, 0)
        var written = 0
        var verified = 0
        var adopted = 0
        var forgotten = 0
        var conflicts = 0
        var ops = 0
        try {
            val vaultDir = rootDir(storeDir)
            val state = loadState(vaultDir) ?: JSONObject()
            val ledger = state.optJSONObject("ledger") ?: JSONObject().also { state.put("ledger", it) }
            val ledgerById = HashMap<String, Pair<String, JSONObject>>()
            for (key in ledger.keys()) {
                val e = ledger.optJSONObject(key) ?: continue
                val id = e.optString("id", "")
                if (id.isNotEmpty()) ledgerById[id] = key to e
            }
            // The disk view, by kind + id.
            val disk = HashMap<String, HashMap<String, ScannedNote>>()
            for (kind in KIND_DIRS.keys) {
                val byId = HashMap<String, ScannedNote>()
                for (n in scanKind(storeDir, kind)) if (n.id.isNotEmpty()) byId[n.id] = n
                disk[kind] = byId
            }
            fun capped(): Boolean = ops >= RECONCILE_CAP

            // Records <-> notes, for the three record kinds.
            for ((arrayKey, kind) in listOf("memories" to "memory", "goals" to "goal", "people" to "person")) {
                val arr = root.optJSONArray(arrayKey) ?: continue
                val removeIdx = ArrayList<Int>()
                val storeIds = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    val id = rec.optString("id", "")
                    if (id.isEmpty()) continue
                    storeIds.add(id)
                    val note = disk[kind]?.get(id)
                    if (note == null) {
                        if (ledgerById.containsKey(id)) {
                            // He deleted the note: forget the
                            // record. Only ever for a ledgered
                            // note under a standing marker.
                            if (!capped()) {
                                removeIdx.add(i); forgotten++; ops++
                                val (path, _) = ledgerById[id]!!
                                ledger.remove(path)
                                NovaJournal.write(
                                    "vault", "forgotten",
                                    "A ${kind} note was deleted in the vault ($path); its record is forgotten from her store."
                                )
                            }
                        } else if (!capped()) {
                            val f = if (kind == "person") writePersonNote(storeDir, rec)
                            else writeRecordNote(storeDir, rec, kind)
                            if (f != null) {
                                written++; ops++
                                scannedOf(storeDir, kind, f, f.readText(Charsets.UTF_8))
                                    ?.let { ledger.put(it.relPath, ledgerEntry(it)) }
                            }
                        }
                        continue
                    }
                    verified++
                    val entry = ledger.optJSONObject(note.relPath)
                    val storeBodySha = sha(recordText(rec, kind))
                    val vaultChanged = entry == null ||
                        note.bodySha != entry.optString("bodySha", "") ||
                        note.propsSha != entry.optString("propsSha", "")
                    val storeChanged = entry == null ||
                        storeBodySha != entry.optString("bodySha", "") ||
                        flagsDiffer(rec, kind, note)
                    when {
                        vaultChanged && storeChanged -> {
                            if (note.bodySha == storeBodySha && !flagsDiffer(rec, kind, note)) {
                                ledger.put(note.relPath, ledgerEntry(note))
                            } else if (!capped()) {
                                applyNoteToRecord(rec, kind, note)
                                conflicts++; ops++
                                ledger.put(note.relPath, ledgerEntry(note))
                                NovaJournal.write(
                                    "vault", "conflict",
                                    "A $kind record and its vault note both changed since the last sync; the vault's version stands (his hand over her machinery's). Record $id, note ${note.relPath}."
                                )
                            }
                        }
                        vaultChanged -> {
                            if (!capped()) {
                                applyNoteToRecord(rec, kind, note)
                                ops++
                                ledger.put(note.relPath, ledgerEntry(note))
                            }
                        }
                        storeChanged -> {
                            if (!capped()) {
                                val f = if (kind == "person") writePersonNote(storeDir, rec)
                                else writeRecordNote(storeDir, rec, kind)
                                if (f != null) {
                                    written++; ops++
                                    scannedOf(storeDir, kind, f, f.readText(Charsets.UTF_8))
                                        ?.let { ledger.put(it.relPath, ledgerEntry(it)) }
                                }
                            }
                        }
                        else -> ledger.put(note.relPath, ledgerEntry(note))
                    }
                }
                for (i in removeIdx.sortedDescending()) arr.remove(i)
                // Adoptions: notes with no store record.
                val notes = disk[kind] ?: emptyMap()
                for ((noteId, note) in notes) {
                    if (noteId in storeIds) continue
                    if (capped()) break
                    val rec = JSONObject()
                    if (kind == "person") {
                        rec.put("id", noteId).put("name", note.props["name"] ?: "Person")
                        applyNoteToRecord(rec, kind, note)
                    } else {
                        rec.put("id", noteId)
                            .put("text", note.body)
                            .put("ts", noteFileTs(storeDir, note))
                            .put("source", "owner-vault")
                        applyNoteToRecord(rec, kind, note)
                    }
                    arr.put(rec)
                    storeIds.add(noteId)
                    adopted++; ops++
                    ledger.put(note.relPath, ledgerEntry(note))
                    NovaJournal.write(
                        "vault", "adopted",
                        "A new $kind note appeared in the vault (${note.relPath}); it is her ${if (kind == "person") "record of that person" else "memory"} now."
                    )
                }
                // Notes with no id property at all: adopt with
                // a fresh id, written back into the note.
                for (n in scanKind(storeDir, kind)) {
                    if (n.id.isNotEmpty()) continue
                    if (capped()) break
                    if (kind == "chat") continue
                    val newId = novaNewId()
                    val rec = JSONObject()
                    if (kind == "person") {
                        rec.put("id", newId).put("name", n.props["name"] ?: "Person")
                        applyNoteToRecord(rec, kind, n)
                    } else {
                        rec.put("id", newId).put("text", n.body)
                            .put("ts", noteFileTs(storeDir, n)).put("source", "owner-vault")
                        applyNoteToRecord(rec, kind, n)
                    }
                    arr.put(rec)
                    adopted++; ops++
                    // The id is written back INTO HIS FILE,
                    // in place (memory-build root fix,
                    // 2026-11-22): the previous form rendered
                    // a NEW canonical note and left his
                    // original standing id-less beside it —
                    // his file never gained the id (the
                    // fixture's V6 write-back leg), and every
                    // later reconcile re-adopted the id-less
                    // original with a fresh id, so a settled
                    // vault never reconciled to a no-op (the
                    // V6 settle leg). In-place keeps his file
                    // name and his body byte for byte; only
                    // the id line is added.
                    if (writeIdBackInPlace(storeDir, n, newId)) {
                        val f = File(rootDir(storeDir), n.relPath)
                        scannedOf(storeDir, kind, f, f.readText(Charsets.UTF_8))
                            ?.let { ledger.put(it.relPath, ledgerEntry(it)) }
                    }
                }
            }

            // Chat cards: re-render when the store's card has
            // moved since the ledger's copy.
            val chats = root.optJSONArray("chats")
            if (chats != null) {
                for (i in 0 until chats.length()) {
                    val chat = chats.optJSONObject(i) ?: continue
                    val id = chat.optString("id", "")
                    if (id.isEmpty() || capped()) continue
                    val content = renderChatNote(storeDir, chat)
                    val parsed = parseNote(content) ?: continue
                    val entry = findNoteFile(vaultDir, "chat", id)?.let {
                        ledger.optJSONObject(it.relativeTo(vaultDir).path.replace(File.separatorChar, '/'))
                    }
                    val bodySha = sha(parsed.body)
                    val propsSha = propsShaOf(parsed.props)
                    if (entry == null || entry.optString("bodySha", "") != bodySha ||
                        entry.optString("propsSha", "") != propsSha
                    ) {
                        val f = writeChatNote(storeDir, chat)
                        if (f != null) {
                            written++; ops++
                            scannedOf(storeDir, "chat", f, content)
                                ?.let { ledger.put(it.relPath, ledgerEntry(it)) }
                        }
                    }
                }
            }

            // Her documents: the same two-way rule over the
            // body alone (they carry no frontmatter).
            val docs = root.optJSONArray("mdDocs")
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val doc = docs.optJSONObject(i) ?: continue
                    val name = doc.optString("name", "")
                    if (name.isEmpty() || name.contains("/") || name.contains("..")) continue
                    val f = File(vaultDir, name)
                    val storeBody = doc.optString("body", "")
                    val entry = ledger.optJSONObject("doc:$name")
                    val ledgerSha = entry?.optString("bodySha", "") ?: ""
                    val diskBody = if (f.isFile) f.readText(Charsets.UTF_8) else null
                    val diskSha = diskBody?.let { sha(it) } ?: ""
                    val storeSha = sha(storeBody)
                    when {
                        diskBody == null -> {
                            if (!capped()) { writeFile(f, storeBody); written++; ops++ }
                            ledger.put("doc:$name", JSONObject().put("id", name).put("kind", "doc").put("bodySha", storeSha).put("propsSha", ""))
                        }
                        diskSha != ledgerSha && storeSha == ledgerSha -> {
                            // His edit to the document file:
                            // the store takes it.
                            doc.put("body", diskBody)
                            ledger.put("doc:$name", JSONObject().put("id", name).put("kind", "doc").put("bodySha", diskSha).put("propsSha", ""))
                        }
                        storeSha != ledgerSha && diskSha == ledgerSha -> {
                            if (!capped()) { writeFile(f, storeBody); written++; ops++ }
                            ledger.put("doc:$name", JSONObject().put("id", name).put("kind", "doc").put("bodySha", storeSha).put("propsSha", ""))
                        }
                        diskSha != storeSha -> {
                            if (!capped()) {
                                doc.put("body", diskBody)
                                conflicts++; ops++
                                NovaJournal.write(
                                    "vault", "conflict",
                                    "The document $name changed both in the vault and in the store since the last sync; the vault's version stands."
                                )
                            }
                            ledger.put("doc:$name", JSONObject().put("id", name).put("kind", "doc").put("bodySha", diskSha).put("propsSha", ""))
                        }
                        else -> ledger.put("doc:$name", JSONObject().put("id", name).put("kind", "doc").put("bodySha", storeSha).put("propsSha", ""))
                    }
                }
            }

            saveState(vaultDir, state)
            rebuildIndex(storeDir, root)
            persistIfLoadedRoot(root)
            if (written + adopted + forgotten + conflicts > 0) {
                NovaJournal.write(
                    "vault", "reconciled",
                    "Vault reconcile: $written note(s) written from the store, $adopted adopted from the vault, $forgotten forgotten, $conflicts conflict(s) settled for the vault."
                )
            }
        } catch (e: Exception) {
            // Reconcile decorates startup; a failure leaves
            // both sides exactly as they were found.
        }
        return Report(written, verified, 0, adopted, forgotten, conflicts)
    }

    /** Write an adopted note's fresh id back into the
     *  note's OWN file: the `id` line inserted at the head
     *  of its existing frontmatter (or a minimal frontmatter
     *  prepended when the file carries none). His file name
     *  and body are preserved byte for byte. False when the
     *  file is gone, unparsable as a note, or already
     *  carries an id. */
    private fun writeIdBackInPlace(storeDir: File, note: ScannedNote, newId: String): Boolean {
        val f = File(rootDir(storeDir), note.relPath)
        if (!f.isFile) return false
        val raw = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return false
        }
        val parsed = parseNote(raw) ?: return false
        if ((parsed.props["id"] ?: "").isNotEmpty()) return false
        val idLine = "id: " + yamlQuote(newId) + "\n"
        val updated = if (raw.startsWith("---\r\n")) {
            raw.substring(0, 5) + idLine + raw.substring(5)
        } else {
            // parseNote proved the opening fence stands.
            raw.substring(0, 4) + idLine + raw.substring(4)
        }
        writeFile(f, updated)
        return true
    }

    private fun noteFileTs(storeDir: File, note: ScannedNote): Long {
        val f = File(rootDir(storeDir), note.relPath)
        val mtime = if (f.isFile) f.lastModified() else 0L
        return if (mtime > 0) mtime else System.currentTimeMillis()
    }

    /** Mirror of filing's persistence: save now only when
     *  [root] IS the loaded NovaStore root. Never throws. */
    private fun persistIfLoadedRoot(root: JSONObject) {
        try {
            if (NovaStore.isLoaded() && root === NovaStore.store()) NovaStore.saveNow()
        } catch (e: Exception) {
            // The in-memory reconcile stands; the next save retries.
        }
    }

    // ---------- the filing seam ----------

    /**
     * After a filing transaction lands (NovaCabinetFiling):
     * the filed records and the chat's cabinet card are
     * rendered into the vault in the same pass, and the
     * index rebuilt. Resolves the storeDir from the loaded
     * store file; a no-op before migration (migration will
     * render everything). Never throws — filing's fail-open
     * decoration discipline governs this seam too.
     */
    fun onChatFiled(store: JSONObject, chat: JSONObject, filed: List<JSONObject>) {
        try {
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            syncFiled(storeDir, store, chat, filed)
        } catch (e: Exception) {
            // A vault write failure never unmakes a filing;
            // reconcile re-renders at the next startup.
        }
    }

    /** [onChatFiled] with the storeDir named — the form the
     *  host fixture drives. */
    fun syncFiled(storeDir: File, store: JSONObject, chat: JSONObject, filed: List<JSONObject>) {
        try {
            if (!isMigrated(storeDir)) return
            for (rec in filed) writeRecordNote(storeDir, rec, "memory")
            writeChatNote(storeDir, chat)
            rebuildIndex(storeDir, store)
        } catch (e: Exception) {
            // Same discipline as onChatFiled.
        }
    }

    // ---------- the read path (scoped first) ----------

    /**
     * The vault's MEMORY stage: the shipped memory stage's
     * exact hit shape over the vault's memory notes, matched
     * tier-first — L0 pass, then L1, then body (the
     * chatsStage pass structure, inside the one kind). A hit
     * on a demoted record re-promotes it through the same
     * courtesy the store stage performs. Read fresh from
     * disk on every call.
     */
    fun memoryStageFromVault(storeDir: File): (String) -> NovaRetrieval.Hit? = mem@ { q ->
        val needle = q.lowercase()
        val notes = try {
            scanKind(storeDir, "memory")
        } catch (e: Exception) {
            return@mem null
        }
        fun hitOf(n: ScannedNote): NovaRetrieval.Hit {
            if (!n.standing && n.id.isNotEmpty()) {
                try {
                    NovaPermanentBudget.repromote(n.id)
                } catch (e: Exception) {
                    // Re-promotion is a courtesy, never a gate.
                }
            }
            val storedValid = (n.props["lsrc"] ?: "") == n.bodySha && (n.props["l0"] ?: "").isNotEmpty()
            return NovaRetrieval.Hit(
                NovaRetrieval.Stage.MEMORY,
                n.body.take(160),
                NovaRetrieval.capDetail(
                    if (storedValid) "In her memory: ${n.props["l0"]} — ${n.body}"
                    else "In her memory: ${n.body}",
                    n.id
                ),
                n.id
            )
        }
        for (n in notes) if (n.l0.isNotEmpty() && n.l0.lowercase().contains(needle)) return@mem hitOf(n)
        for (n in notes) if (n.l1.isNotEmpty() && n.l1.lowercase().contains(needle)) return@mem hitOf(n)
        for (n in notes) if (n.body.isNotEmpty() && n.body.lowercase().contains(needle)) return@mem hitOf(n)
        null
    }

    /** The conversations overlay: chat id → (l0, l1) from
     *  the chat notes' frontmatter, for NovaRetrieval's
     *  label passes — the vault's labels win over the
     *  store's copies, which remain the fallback. */
    fun chatLabelsFromVault(storeDir: File): Map<String, Pair<String, String>> {
        val out = HashMap<String, Pair<String, String>>()
        try {
            for (n in scanKind(storeDir, "chat")) {
                if (n.id.isNotEmpty()) out[n.id] = n.l0 to n.l1
            }
        } catch (e: Exception) {
            // No overlay: the store's labels serve.
        }
        return out
    }

    /** A live chat's L1 from its vault note (the
     *  chatSummaryRead follow-up's vault-first leg). Null
     *  when the note carries none. */
    fun chatL1FromVault(storeDir: File, chatId: String): String? {
        val parsed = noteFor(storeDir, "chat", chatId) ?: return null
        val l1 = parsed.props["l1"] ?: ""
        return if (l1.isNotEmpty()) l1 else null
    }

    // ---------- memory deletion (build 52's delete flows) ----------

    /** The day tab a memory record belongs to: the local
     *  calendar day it was saved (its `ts`), "undated" when
     *  it carries none. One home for the key — the Settings
     *  grouping, the chat doors and this seam all read it
     *  from here (the house day-key shape). */
    fun memoryDayKey(ts: Long): String = dateOf(ts)

    data class MemoryDeleteReport(val removed: Int, val notesDeleted: Int)

    /**
     * THE memory-deletion seam (memory build 52, owner's
     * delete flows, 2026-11-22 20:38 EST): remove memory
     * records from [root] — one day tab ([dayKey] != null,
     * matched by [memoryDayKey] over `ts`) or ALL of them
     * ([dayKey] == null) — together with their vault notes
     * and ledger entries, and rebuild the index.
     *
     * The notes MUST go with the records: [reconcile] adopts
     * a note with no store record back as a memory, so a
     * store-only deletion would resurrect at the next
     * startup. Every app-side memory deletion in this build
     * (the Settings day tab and Forget zone, the chat doors)
     * routes through here for exactly that reason. Goals,
     * people and chats are not memories and are never
     * touched. Whole-store snapshots are not touched either
     * (decision D-1: a deleted memory survives inside
     * rollback copies until the snapshot byte cap ages them
     * out — the callers' notes say so). Never throws.
     */
    fun deleteMemories(storeDir: File, root: JSONObject, dayKey: String?): MemoryDeleteReport {
        var removed = 0
        var notesDeleted = 0
        try {
            val arr = root.optJSONArray("memories") ?: return MemoryDeleteReport(0, 0)
            val removedIds = ArrayList<String>()
            val removeIdx = ArrayList<Int>()
            for (i in 0 until arr.length()) {
                val rec = arr.optJSONObject(i) ?: continue
                if (dayKey != null && memoryDayKey(rec.optLong("ts", 0)) != dayKey) continue
                removeIdx.add(i)
                val id = rec.optString("id", "")
                if (id.isNotEmpty()) removedIds.add(id)
            }
            if (removeIdx.isEmpty()) return MemoryDeleteReport(0, 0)
            for (i in removeIdx.sortedDescending()) arr.remove(i)
            removed = removeIdx.size
            if (isMigrated(storeDir) && removedIds.isNotEmpty()) {
                val vaultDir = rootDir(storeDir)
                for (id in removedIds) {
                    val f = findNoteFile(vaultDir, "memory", id)
                    if (f != null && f.exists() && f.delete()) notesDeleted++
                }
                val state = loadState(vaultDir)
                val ledger = state?.optJSONObject("ledger")
                if (state != null && ledger != null) {
                    val drop = ArrayList<String>()
                    for (key in ledger.keys()) {
                        val e = ledger.optJSONObject(key) ?: continue
                        if (e.optString("id", "") in removedIds) drop.add(key)
                    }
                    for (key in drop) ledger.remove(key)
                    if (drop.isNotEmpty()) saveState(vaultDir, state)
                }
                rebuildIndex(storeDir, root)
            }
            NovaJournal.write(
                "vault", "memories-deleted",
                if (dayKey != null) {
                    "Deleted the $dayKey day tab of her memory: $removed record(s) and $notesDeleted vault note(s) removed (owner's delete flow, memory build 52)."
                } else {
                    "Forgot all memories: $removed record(s) and $notesDeleted vault note(s) removed (owner's delete flow, memory build 52). Chats, goals, people, settings and keys stay."
                }
            )
        } catch (e: Exception) {
            // Deletion reports through its counts; a partial
            // failure leaves the store as the caller saved it.
        }
        return MemoryDeleteReport(removed, notesDeleted)
    }

    /**
     * Delete ONE memory record by id, with its vault note
     * and ledger entry — the per-item form of
     * [deleteMemories]' discipline (the Settings row delete
     * routes here so a single deleted memory cannot be
     * adopted back from its standing note). Returns true
     * when the record existed. Never throws.
     */
    fun deleteMemoryById(storeDir: File, root: JSONObject, id: String): Boolean {
        if (id.isEmpty()) return false
        return try {
            val arr = root.optJSONArray("memories") ?: return false
            var idx = -1
            for (i in 0 until arr.length()) {
                if (arr.optJSONObject(i)?.optString("id", "") == id) { idx = i; break }
            }
            if (idx < 0) return false
            arr.remove(idx)
            if (isMigrated(storeDir)) {
                val vaultDir = rootDir(storeDir)
                val f = findNoteFile(vaultDir, "memory", id)
                if (f != null && f.exists()) f.delete()
                val state = loadState(vaultDir)
                val ledger = state?.optJSONObject("ledger")
                if (state != null && ledger != null) {
                    val drop = ArrayList<String>()
                    for (key in ledger.keys()) {
                        val e = ledger.optJSONObject(key) ?: continue
                        if (e.optString("id", "") == id) drop.add(key)
                    }
                    for (key in drop) ledger.remove(key)
                    if (drop.isNotEmpty()) saveState(vaultDir, state)
                }
                rebuildIndex(storeDir, root)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------- memorize what she carries (build 52, scope 7) ----------

    /** The carried-census record's reserved id in
     *  memories[] (the NovaVoice.STYLE_ID precedent: a
     *  dedicated record in the same store, upserted by id so
     *  there is only ever one). */
    const val CARRIED_CENSUS_ID = "carried-source-census"

    data class CarriedCensus(val key: String, val text: String)

    /**
     * Distil the carried source library's own INDEX.md into
     * the census text she keeps in her memory (owner,
     * 2026-11-22 19:12 EST: "memorize every file she got…
     * so she never have to keep searching files that's not
     * there"). The distillation keeps the map, not the
     * territory: the census header (build, file count, total
     * bytes), one line per file — its path and its own
     * header line — and the system-family table. The
     * per-file hashes are dropped (they are the witness's
     * business, and a note full of hashes is a copy, not a
     * distillation). Pure: INDEX text in, census out; null
     * when the text is not an index she recognises.
     */
    fun carriedCensusText(indexText: String): CarriedCensus? {
        var vc = ""
        var files = ""
        var totalBytes = ""
        val rows = ArrayList<Pair<String, String>>()
        val families = ArrayList<String>()
        var inFiles = false
        var inFamilies = false
        for (raw in indexText.split("\n")) {
            val line = raw.trim()
            when {
                line.startsWith("versionCode:") -> vc = line.removePrefix("versionCode:").trim()
                line.startsWith("files:") -> files = line.removePrefix("files:").trim()
                line.startsWith("total-bytes:") -> totalBytes = line.removePrefix("total-bytes:").trim()
                line == "## Files" -> { inFiles = true; inFamilies = false }
                line == "## System families" -> { inFamilies = true; inFiles = false }
                line.startsWith("## ") -> { inFiles = false; inFamilies = false }
                inFiles && line.contains(" | ") && !line.startsWith("path |") -> {
                    val parts = line.split(" | ")
                    if (parts.size >= 5) rows.add(parts[0].trim() to parts[4].trim())
                }
                inFamilies && line.startsWith("- ") -> families.add(line.removePrefix("- ").trim())
            }
        }
        if (vc.isEmpty() || rows.isEmpty()) return null
        val key = "$vc:${files.ifEmpty { rows.size.toString() }}:${totalBytes.ifEmpty { "?" }}"
        val sb = StringBuilder()
        sb.append("What I carry — my own source library (build $vc): ")
            .append(files.ifEmpty { rows.size.toString() }).append(" files, ")
            .append(totalBytes.ifEmpty { "?" }).append(" bytes, at files/linux/source. ")
            .append("This census is my memory of the library, distilled from its INDEX.md — the files themselves stay in the library for diagnosis; I consult this list instead of searching for files that may not be there.")
        for ((path, header) in rows) {
            sb.append("\n").append(path)
            if (header.isNotEmpty()) sb.append(" — ").append(header)
        }
        if (families.isNotEmpty()) {
            sb.append("\nSystem families: ").append(families.joinToString("; "))
        }
        return CarriedCensus(key, sb.toString())
    }

    /**
     * The ingest pass (dir seam): read the carried library's
     * INDEX.md and upsert the census as the reserved-id
     * memory record + its vault note. Idempotent per build:
     * when the record already carries this index's census
     * key, nothing is written — an edit he made to the note
     * in the vault stands (his corrections override what she
     * distilled; a NEW build's index is a new distillation
     * and replaces it). Returns true when the census was
     * (re)filed. Never throws.
     */
    fun ingestCarriedAt(storeDir: File, root: JSONObject, sourceIndex: File): Boolean {
        return try {
            if (!sourceIndex.isFile) return false
            val census = carriedCensusText(sourceIndex.readText(Charsets.UTF_8)) ?: return false
            val mems = root.optJSONArray("memories")
                ?: JSONArray().also { root.put("memories", it) }
            var rec: JSONObject? = null
            for (i in 0 until mems.length()) {
                val cand = mems.optJSONObject(i) ?: continue
                if (cand.optString("id", "") == CARRIED_CENSUS_ID) { rec = cand; break }
            }
            if (rec != null && rec.optString("censusKey", "") == census.key) return false
            if (rec == null) {
                rec = JSONObject().put("id", CARRIED_CENSUS_ID)
                mems.put(rec)
            }
            rec.put("text", census.text)
            rec.put("ts", System.currentTimeMillis())
            rec.put("source", "carried-census")
            rec.put("censusKey", census.key)
            NovaCabinet.stampLabels(rec, NovaCabinet.derivedL0(census.text), null)
            persistIfLoadedRoot(root)
            if (isMigrated(storeDir)) {
                writeRecordNote(storeDir, rec, "memory")
                rebuildIndex(storeDir, root)
            }
            NovaJournal.write(
                "vault", "carried-census",
                "Memorised what she carries: the source library's census (${census.key}) distilled into her memory (memory build 52) — a distillation, not a second copy."
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /** [ingestCarriedAt] with the production paths resolved
     *  (the NovaMainActivity startup thread's form). A
     *  library that is not extracted yet files nothing this
     *  start — the next start after the source leg lands
     *  picks it up. Never throws. */
    fun ingestCarried(ctx: android.content.Context) {
        try {
            if (!NovaStore.isLoaded()) return
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            val index = File(NovaLinux.sourceDir(ctx), "INDEX.md")
            ingestCarriedAt(storeDir, NovaStore.store(), index)
        } catch (e: Exception) {
            // The ingest decorates startup, like the sync.
        }
    }

    // ---------- startup ----------

    /**
     * The startup seam (NovaMainActivity, beside the
     * conversion and filing passes): migrate if needed,
     * then reconcile. Resolves everything from the loaded
     * store; never throws, never blocks startup.
     */
    fun startupSync() {
        try {
            NovaBus.initializeAutoSync(NovaChat.appCtx.applicationContext)
            if (!NovaStore.isLoaded()) return
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            val root = NovaStore.store()
            if (!isMigrated(storeDir)) migrate(storeDir, root)
            reconcile(storeDir, root)
        } catch (e: Exception) {
            // The vault decorates startup; the shipped store
            // behaviour stands untouched without it.
        }
    }
}
