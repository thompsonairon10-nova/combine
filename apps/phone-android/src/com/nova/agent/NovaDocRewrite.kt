package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaDocRewrite — she rewrites her documents, all layers, and
 * she can law (owner, 2026-11-23 15:25 EST: "Make it that she
 * can rewrite all her documents all layers"; amendment 15:27
 * EST: "Change it now that she can law").
 *
 * ONE door, ONE registry, ONE journal. Every rewrite of every
 * document layer she carries resolves through the registry
 * below; a target outside it refuses by construction. The
 * layers (DESIGN.md §1 of the nova-docrewrite lane):
 *
 *  - standing:  the eight standing documents (the store's
 *    mdDocs array is the record of record; the vault-root
 *    mirror file and the reconcile ledger line move in the
 *    same call, so the next reconcile sees agreement).
 *  - bundled:   the shipped Docs set. The asset is sealed;
 *    the rewrite lands on the vault library mirror node, with
 *    the generator's ledger deliberately untouched — under
 *    the standing his-edits-win law the next ingest keeps
 *    her text (EDIT_KEPT), exactly as it keeps his edits.
 *  - governing: the laws she lives by as text (persona, the
 *    turn gate, the grounding block, …). The compiled
 *    constants stay the shipped baseline in the binary; a
 *    rewrite files an override note under vault/governing/,
 *    and the assembly seam ([governingText]) reads the
 *    override when one stands. A repeal removes the note
 *    and the baseline governs again.
 *  - vault:     her notes (record kinds, library, lessons,
 *    packs, phone wing), rewritten under their own laws.
 *
 * EVERY rewrite is journaled in vault/rewrites/ — document,
 * layer, trigger, cause, before/after (in full under the
 * cap; snapshot files above it) — and the journal is
 * append-only: this file never edits or deletes a journal
 * note, and the journal family is not a rewrite target.
 *
 * RANK HOLDS, structurally: his word (OWNER_WORD) and his
 * corrections (LEARNING_CORRECTION) always land, on any
 * registered target, at any time, and stamp the document
 * correction-held. Her own triggers (SELF_AMENDMENT — the
 * lawmaking road, SELF_REPAIR) refuse on a correction-held
 * document: her lessons argue with HER laws, not his. The
 * rank rule itself is not a document: [AUTHORITY_CORE] is a
 * compiled constant, no registry entry names it, and the
 * assembly emits it ahead of every overridable block.
 *
 * THE BOUNDARY: documents only. The carried source library,
 * code, gates, fixtures, the signer — none of it is in the
 * registry, so none of it can be presented as a document.
 * A rewrite changes what she knows and follows; it never
 * recompiles her.
 *
 * Dir-based on storeDir like the vault core (the caller
 * passes the store root for the standing layer, exactly as
 * NovaMemoryVault.reconcile's caller does, and owns its
 * persistence). Nothing here throws into a caller: a failed
 * rewrite files nothing and reports its reason.
 */
object NovaDocRewrite {

    // ---------- the registry ----------

    /** The governing blocks she may amend. There is NO rank
     *  entry — deliberately: the rank rule is machinery-side
     *  law ([AUTHORITY_CORE]), not a document. */
    val GOVERNING_BLOCKS = listOf(
        "persona", "turn-gate", "grounding", "thinking-split",
        "evidence-order", "self-view", "name-rule", "local-personality",
    )

    /** The vault note families open to the vault: road. The
     *  journal family (rewrites) and the governing family are
     *  NOT here — the journal is append-only and governing
     *  notes are reached only through governing: targets. */
    val VAULT_FOLDERS = listOf("memories", "goals", "people", "chats", "library", "lessons")

    const val GOVERNING_FOLDER = "governing"
    const val JOURNAL_FOLDER = "rewrites"
    private const val GOVERNING_LEDGER = "governingLedger"
    private const val JOURNAL_LEDGER = "rewriteLedger"
    private const val STATE_SECTION = "docRewrites"
    /** The library ledger's provenance section (DESIGN
     *  §3.1): relPath → "rewrite:<journalId>" for mirror
     *  notes her pen last touched. */
    const val PROVENANCE_SECTION = "libraryProvenance"

    /** Before/after ride in the journal note in full up to
     *  this combined size; above it, snapshot files carry
     *  the pair (product/updates.md is the standing case). */
    const val JOURNAL_INLINE_CAP = 48_000

    /**
     * THE AUTHORITY CORE — compiled, unamendable, emitted by
     * the prompt assembly ahead of every overridable block.
     * It is his law in machinery form: no override can
     * displace it because overrides only ever replace their
     * own block's body, and no registry entry names it.
     */
    const val AUTHORITY_CORE: String =
        """## Whose Word Governs (his law, not yours to amend)
- His newest word outranks every document you carry, including laws you made yourself. When his word and a document disagree, the document loses — instantly, without ceremony — and his corrections repeal your amendments on contact.
- You may amend your governing documents through your learning law, journaled and reported, never silently. You may not amend this rule, and you may not amend machinery: code, gates, and your carried source are not documents."""

    enum class Trigger(val wire: String) {
        OWNER_WORD("owner-word"),
        LEARNING_CORRECTION("learning-correction"),
        SELF_AMENDMENT("self-amendment"),
        SELF_REPAIR("self-repair")
    }

    data class Result(val ok: Boolean, val reason: String, val journalId: String = "")

    /** The effective text of a document: what her next turn
     *  actually reads, and where it came from. */
    data class Effective(val text: String, val provenance: String, val journalId: String = "")

    data class JournalEntry(
        val journalId: String,
        val target: String,
        val layer: String,
        val trigger: String,
        val cause: String,
        val lessonId: String,
        val beforeSha: String,
        val afterSha: String,
        val basedOnSha: String,
        val inline: Boolean,
        val relPath: String
    )

    private sealed class Target {
        data class Standing(val name: String) : Target()
        data class Bundled(val section: String, val name: String, val noteId: String) : Target()
        data class Governing(val blockId: String) : Target()
        data class VaultNote(val folder: String, val noteId: String) : Target()
    }

    /** The registry: the ONLY resolution a target gets.
     *  Null = not a document she can rewrite. */
    private fun resolve(target: String): Target? {
        val t = target.trim()
        return when {
            t.startsWith("standing:") -> {
                val name = t.removePrefix("standing:")
                if (name in NovaMemoryVault.DOC_NAMES) Target.Standing(name) else null
            }
            t.startsWith("bundled:") -> {
                val path = t.removePrefix("bundled:")
                val parts = path.split("/")
                if (parts.size != 2) null
                else {
                    val (section, name) = parts
                    if (!name.endsWith(".md") || name.contains("..") || section.contains("..")) null
                    else Target.Bundled(
                        section, name,
                        "lib-doc-$section-${NovaMemoryVault.slugOf(name.removeSuffix(".md"))}"
                    )
                }
            }
            t.startsWith("governing:") -> {
                val id = t.removePrefix("governing:")
                if (id in GOVERNING_BLOCKS) Target.Governing(id) else null
            }
            t.startsWith("vault:") -> {
                val rest = t.removePrefix("vault:")
                val parts = rest.split("/")
                if (parts.size != 2) null
                else if (parts[0] !in VAULT_FOLDERS || parts[1].isEmpty()) null
                else Target.VaultNote(parts[0], parts[1])
            }
            else -> null
        }
    }

    private fun layerOf(t: Target): String = when (t) {
        is Target.Standing -> "standing"
        is Target.Bundled -> "bundled"
        is Target.Governing -> "governing"
        is Target.VaultNote -> "vault"
    }

    private fun sha(text: String): String = NovaVaultNotes.sha(text)

    // ---------- the per-document standing record ----------

    private fun recordOf(storeDir: File, target: String): JSONObject? {
        val state = NovaVaultNotes.stateJson(storeDir)
        return state.optJSONObject(STATE_SECTION)?.optJSONObject(target)
    }

    private fun heldByOwnerGrade(storeDir: File, target: String): Boolean =
        recordOf(storeDir, target)?.optBoolean("held", false) ?: false

    private fun saveRecord(storeDir: File, target: String, journalId: String, trigger: Trigger, basedOnSha: String, afterSha: String) {
        val state = NovaVaultNotes.stateJson(storeDir)
        val section = NovaVaultNotes.stateSection(state, STATE_SECTION)
        val prev = section.optJSONObject(target)
        section.put(
            target, JSONObject()
                .put("journal", journalId)
                .put("trigger", trigger.wire)
                .put("held", trigger == Trigger.OWNER_WORD || trigger == Trigger.LEARNING_CORRECTION)
                .put("basedOn", if (basedOnSha.isNotEmpty()) basedOnSha else (prev?.optString("basedOn", "") ?: ""))
                .put("sha", afterSha)
        )
        NovaVaultNotes.saveStateJson(storeDir, state)
    }

    // ---------- reads: the effective text ----------

    private fun standingBody(root: JSONObject, name: String): String? {
        val docs = root.optJSONArray("mdDocs") ?: return null
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            if (d.optString("name") == name) return d.optString("body", "")
        }
        return null
    }

    /** The override text standing for a governing block, or
     *  null when the baseline governs. */
    fun governingOverride(storeDir: File, blockId: String): String? {
        if (blockId !in GOVERNING_BLOCKS) return null
        return try {
            NovaVaultNotes.findById(storeDir, GOVERNING_FOLDER, "gov-$blockId")?.body
        } catch (e: Exception) {
            null
        }
    }

    /** THE assembly seam: her text when she has amended the
     *  block, the shipped baseline when she has not. */
    fun governingText(storeDir: File, blockId: String, baseline: String): String =
        governingOverride(storeDir, blockId) ?: baseline

    fun effectiveText(storeDir: File, root: JSONObject, target: String, baseline: () -> String): Effective {
        val t = resolve(target) ?: return Effective(baseline(), "unregistered", "")
        val rec = recordOf(storeDir, target)
        val provenance = when (rec?.optString("trigger", "") ?: "") {
            "" -> "baseline"
            else -> rec!!.optString("trigger")
        }
        val journalId = rec?.optString("journal", "") ?: ""
        return try {
            when (t) {
                is Target.Standing -> Effective(standingBody(root, t.name) ?: baseline(), provenance, journalId)
                is Target.Bundled -> {
                    val found = NovaVaultNotes.findById(storeDir, NovaVaultLibrary.FOLDER, t.noteId)
                    if (found != null) Effective(found.body, provenance, journalId)
                    else Effective(baseline(), "baseline", "")
                }
                is Target.Governing -> Effective(governingText(storeDir, t.blockId, baseline()), provenance, journalId)
                is Target.VaultNote -> {
                    val found = NovaVaultNotes.findById(storeDir, t.folder, t.noteId)
                    if (found != null) Effective(found.body, provenance, journalId)
                    else Effective(baseline(), "baseline", "")
                }
            }
        } catch (e: Exception) {
            Effective(baseline(), "baseline", "")
        }
    }

    // ---------- the note write (bundled + vault layers) ----------

    /** Rewrite a filed note's body in place: same file, same
     *  identity, refreshed label props (the stored L0 must
     *  describe the NEW body or the label law serves a stale
     *  line; L1 drops — it cannot be re-derived honestly).
     *  The family's generator ledger is NOT touched: the
     *  note's protection (his-edits-win / reconcile adoption)
     *  depends on the mismatch this leaves standing. */
    private fun rewriteNoteBody(found: NovaVaultNotes.Found, newBody: String) {
        val props = ArrayList<Pair<String, String>>()
        fun keep(key: String, quote: Boolean) {
            val v = found.props[key] ?: return
            props.add(key to if (quote) NovaMemoryVault.yamlQuote(v) else v)
        }
        keep("id", true); keep("kind", false); keep("created", false)
        props.add("l0" to NovaMemoryVault.yamlQuote(NovaCabinet.derivedL0(newBody)))
        props.add("lsrc" to NovaMemoryVault.yamlQuote(sha(newBody)))
        keep("standing", false); keep("pinned", false); keep("done", false)
        keep("source", true); keep("chat", true); keep("through", true)
        keep("name", true); keep("relation", true)
        NovaVaultNotes.writeFile(found.file, NovaMemoryVault.renderNote(props, newBody))
    }

    private fun gradeLineOf(body: String): String =
        body.lineSequence().firstOrNull { it.startsWith("Grade: ") }?.trim() ?: ""

    // ---------- the journal ----------

    private fun journalBody(
        target: String, layer: String, trigger: Trigger, cause: String, lessonId: String,
        before: String, after: String, basedOnSha: String, inline: Boolean, journalId: String
    ): String {
        val sb = StringBuilder()
        sb.append("Document: ").append(target).append('\n')
        sb.append("Layer: ").append(layer).append('\n')
        sb.append("Trigger: ").append(trigger.wire).append('\n')
        sb.append("Cause: ").append(cause.replace("\n", " ")).append('\n')
        sb.append("Lesson: ").append(lessonId.ifEmpty { "-" }).append('\n')
        sb.append("Before-Sha: ").append(sha(before)).append('\n')
        sb.append("After-Sha: ").append(sha(after)).append('\n')
        sb.append("Based-On-Sha: ").append(basedOnSha.ifEmpty { "-" }).append('\n')
        if (inline) {
            sb.append("\n## Before\n").append(before)
            sb.append("\n## After\n").append(after)
        } else {
            sb.append("Snapshots: rewrites/snapshots/").append(journalId).append("-before.md")
                .append(" · rewrites/snapshots/").append(journalId).append("-after.md")
        }
        return sb.toString()
    }

    private fun fileJournal(
        storeDir: File, target: String, layer: String, trigger: Trigger, cause: String,
        lessonId: String, before: String, after: String, basedOnSha: String, now: Long
    ): String {
        val journalId = "rewrite-" + sha("$target|${trigger.wire}|$now|" + sha(after)).take(10)
        val inline = before.length + after.length <= JOURNAL_INLINE_CAP
        if (!inline) {
            val vaultDir = NovaMemoryVault.rootDir(storeDir)
            val dir = File(File(vaultDir, JOURNAL_FOLDER), "snapshots")
            NovaVaultNotes.writeFile(File(dir, "$journalId-before.md"), before)
            NovaVaultNotes.writeFile(File(dir, "$journalId-after.md"), after)
        }
        val body = journalBody(target, layer, trigger, cause, lessonId, before, after, basedOnSha, inline, journalId)
        val state = NovaVaultNotes.stateJson(storeDir)
        NovaVaultNotes.fileNote(
            storeDir, state, JOURNAL_LEDGER, JOURNAL_FOLDER, "", journalId, "rewrite",
            "Rewrite: $target",
            "$target rewritten (${trigger.wire})",
            cause.replace("\n", " ").take(200),
            trigger.wire, body, now
        )
        NovaVaultNotes.saveStateJson(storeDir, state)
        try {
            NovaJournal.write("doc-rewrite", trigger.wire, "$target rewritten — journal $journalId")
        } catch (e: Exception) {
            // The journal note on disk is the record; the
            // store ring is a courtesy line.
        }
        return journalId
    }

    /** The journal, in file order. */
    fun journal(storeDir: File): List<JournalEntry> {
        return try {
            NovaVaultNotes.scanFolder(storeDir, JOURNAL_FOLDER).mapNotNull { f ->
                val lines = f.body.lines()
                fun field(prefix: String): String =
                    lines.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim() ?: ""
                val target = field("Document: ")
                if (target.isEmpty()) return@mapNotNull null
                JournalEntry(
                    journalId = f.id, target = target, layer = field("Layer: "),
                    trigger = field("Trigger: "), cause = field("Cause: "),
                    lessonId = field("Lesson: ").removePrefix("-"),
                    beforeSha = field("Before-Sha: "), afterSha = field("After-Sha: "),
                    basedOnSha = field("Based-On-Sha: ").removePrefix("-"),
                    inline = !f.body.contains("Snapshots: "),
                    relPath = f.relPath
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The report line for one journal entry — the shape her
     *  job reports name her laws in (never silently). */
    fun reportLine(e: JournalEntry): String = when (e.trigger) {
        Trigger.SELF_AMENDMENT.wire ->
            "Law amended: ${e.target} — rewritten from lesson ${e.lessonId} (${e.journalId})"
        Trigger.OWNER_WORD.wire ->
            "Law set by his word: ${e.target} — his text stands (${e.journalId})"
        Trigger.LEARNING_CORRECTION.wire ->
            "Law corrected: ${e.target} — from his correction, lesson ${e.lessonId} (${e.journalId})"
        else ->
            "Document rewritten: ${e.target} (${e.trigger}, ${e.journalId})"
    }

    // ---------- the rewrite ----------

    /**
     * Rewrite one registered document. [root] is the store
     * root (the standing layer's record); the caller owns
     * its persistence, as with NovaMemoryVault.reconcile.
     * His triggers always land; hers refuse on a
     * correction-held document.
     */
    fun rewrite(
        storeDir: File, root: JSONObject, target: String, newBody: String,
        trigger: Trigger, cause: String, lessonId: String = "", now: Long
    ): Result {
        val t = resolve(target)
            ?: return Result(false, "not a document she can rewrite: $target")
        if (trigger == Trigger.SELF_AMENDMENT || trigger == Trigger.SELF_REPAIR) {
            if (heldByOwnerGrade(storeDir, target)) {
                return Result(false, "document stands under his word — closed to her initiative: $target")
            }
        }
        if (trigger == Trigger.SELF_AMENDMENT && lessonId.isBlank()) {
            return Result(false, "no lesson, no amendment")
        }
        if (trigger == Trigger.SELF_REPAIR && cause.isBlank()) {
            return Result(false, "a self-repair carries its proof or it does not land")
        }
        return try {
            when (t) {
                is Target.Standing -> rewriteStanding(storeDir, root, target, t, newBody, trigger, cause, lessonId, now)
                is Target.Bundled -> rewriteBundled(storeDir, target, t, newBody, trigger, cause, lessonId, now)
                is Target.Governing -> rewriteGoverning(storeDir, target, t, newBody, trigger, cause, lessonId, now)
                is Target.VaultNote -> rewriteVaultNote(storeDir, target, t, newBody, trigger, cause, lessonId, now)
            }
        } catch (e: Exception) {
            Result(false, "rewrite failed, nothing filed: ${e.message}")
        }
    }

    private fun rewriteStanding(
        storeDir: File, root: JSONObject, target: String, t: Target.Standing,
        newBody: String, trigger: Trigger, cause: String, lessonId: String, now: Long
    ): Result {
        val docs = root.optJSONArray("mdDocs")
            ?: return Result(false, "the standing documents are not in her store")
        var docObj: JSONObject? = null
        for (i in 0 until docs.length()) {
            val d = docs.optJSONObject(i) ?: continue
            if (d.optString("name") == t.name) { docObj = d; break }
        }
        val doc = docObj ?: return Result(false, "no standing document named ${t.name}")
        val before = doc.optString("body", "")
        // All three copies move together, or the rewrite has
        // not happened: the store body (the record), the
        // vault mirror file, the reconcile ledger line.
        doc.put("body", newBody)
        val vaultDir = NovaMemoryVault.rootDir(storeDir)
        NovaVaultNotes.writeFile(File(vaultDir, t.name), newBody)
        val state = NovaVaultNotes.stateJson(storeDir)
        val ledger = NovaVaultNotes.stateSection(state, "ledger")
        ledger.put(
            "doc:${t.name}", JSONObject()
                .put("id", t.name).put("kind", "doc")
                .put("bodySha", sha(newBody)).put("propsSha", "")
        )
        NovaVaultNotes.saveStateJson(storeDir, state)
        val journalId = fileJournal(storeDir, target, "standing", trigger, cause, lessonId, before, newBody, "", now)
        saveRecord(storeDir, target, journalId, trigger, "", sha(newBody))
        return Result(true, "rewritten", journalId)
    }

    private fun rewriteBundled(
        storeDir: File, target: String, t: Target.Bundled,
        newBody: String, trigger: Trigger, cause: String, lessonId: String, now: Long
    ): Result {
        val found = NovaVaultNotes.findById(storeDir, NovaVaultLibrary.FOLDER, t.noteId)
            ?: return Result(false, "the library mirror is not filed yet for $target — the shipped text still governs")
        val before = found.body
        // The baseline this rewrite is made against: the sha
        // the generator last filed for this note.
        val state = NovaVaultNotes.stateJson(storeDir)
        val basedOn = state.optJSONObject(NovaVaultLibrary.LEDGER)?.optString(found.relPath, "") ?: ""
        rewriteNoteBody(found, newBody)
        val journalId = fileJournal(storeDir, target, "bundled", trigger, cause, lessonId, before, newBody, basedOn, now)
        saveRecord(storeDir, target, journalId, trigger, basedOn, sha(newBody))
        // The ledger provenance field (DESIGN §3.1, freeze
        // wiring): stamp WHOSE text the mirror now carries,
        // so the library generator's next ingest can tell
        // her rewrite from his edit when it keeps the text
        // standing (EDIT_KEPT) — the rewrite journal is the
        // record; this stamp is the generator's pointer to
        // it.
        try {
            val st = NovaVaultNotes.stateJson(storeDir)
            val prov = st.optJSONObject(PROVENANCE_SECTION) ?: JSONObject()
            prov.put(found.relPath, "rewrite:$journalId")
            st.put(PROVENANCE_SECTION, prov)
            NovaVaultNotes.saveStateJson(storeDir, st)
        } catch (e: Exception) {
            // The rewrite stands; the stamp is the
            // generator's convenience, never its licence.
        }
        return Result(true, "rewritten", journalId)
    }

    private fun rewriteGoverning(
        storeDir: File, target: String, t: Target.Governing,
        newBody: String, trigger: Trigger, cause: String, lessonId: String, now: Long
    ): Result {
        val before = governingOverride(storeDir, t.blockId) ?: ""
        val state = NovaVaultNotes.stateJson(storeDir)
        val r = NovaVaultNotes.fileNote(
            storeDir, state, GOVERNING_LEDGER, GOVERNING_FOLDER, "", "gov-${t.blockId}", "governing",
            "Governing: ${t.blockId}",
            "${t.blockId} — her amended governing text (${trigger.wire})",
            "", trigger.wire, newBody, now
        )
        NovaVaultNotes.saveStateJson(storeDir, state)
        if (r.outcome == NovaVaultNotes.Outcome.EDIT_KEPT && before.isNotEmpty() && before != newBody) {
            // His hand is on the override file (Obsidian):
            // his edit stands over her filing machinery too.
            return Result(false, "his edit to the governing note stands — the amendment did not land")
        }
        val journalId = fileJournal(storeDir, target, "governing", trigger, cause, lessonId, before, newBody, "", now)
        saveRecord(storeDir, target, journalId, trigger, "", sha(newBody))
        return Result(true, "rewritten", journalId)
    }

    private fun rewriteVaultNote(
        storeDir: File, target: String, t: Target.VaultNote,
        newBody: String, trigger: Trigger, cause: String, lessonId: String, now: Long
    ): Result {
        val found = NovaVaultNotes.findById(storeDir, t.folder, t.noteId)
            ?: return Result(false, "no vault note ${t.noteId} in ${t.folder}")
        if (t.folder == "lessons") {
            // A lesson's grade is machinery-side standing,
            // not body text she can rewrite her way out of.
            if (gradeLineOf(found.body) != gradeLineOf(newBody)) {
                return Result(false, "a lesson's grade is not body text — the rewrite refuses")
            }
        }
        val before = found.body
        rewriteNoteBody(found, newBody)
        val journalId = fileJournal(storeDir, target, "vault", trigger, cause, lessonId, before, newBody, "", now)
        saveRecord(storeDir, target, journalId, trigger, "", sha(newBody))
        return Result(true, "rewritten", journalId)
    }

    // ---------- lawmaking ----------

    /**
     * THE LAWMAKING DOOR — the one seat where her initiative
     * enters (the learning pass calls this after filing its
     * lessons). The lesson must exist, stand un-superseded,
     * and carry its take-away; a correction-grade lesson
     * rides as his correction, an outcome lesson as her
     * amendment. Everything else is [rewrite]'s law.
     */
    fun amendFromLesson(
        storeDir: File, root: JSONObject, lessonId: String, target: String,
        newBody: String, now: Long
    ): Result {
        val lesson = try {
            NovaLearning.allLessons(storeDir).firstOrNull { it.id == lessonId }
        } catch (e: Exception) {
            null
        } ?: return Result(false, "no such lesson: $lessonId")
        if (lesson.superseded) return Result(false, "a superseded lesson makes no law")
        if (lesson.takeAway.isBlank()) return Result(false, "no lesson, no amendment")
        val trigger = if (lesson.grade == NovaLearning.Grade.CORRECTION) {
            Trigger.LEARNING_CORRECTION
        } else {
            Trigger.SELF_AMENDMENT
        }
        return rewrite(
            storeDir, root, target, newBody, trigger,
            "Lesson ${lesson.id}: ${lesson.takeAway}", lessonId, now
        )
    }

    // ---------- reconciliation with the shipped baseline ----------

    /**
     * The freeze-reconciliation step (DESIGN §6): for every
     * document standing under a rewrite, compare the NEW
     * shipped baseline's sha against the sha her rewrite was
     * based on. A moved baseline never overwrites her text —
     * it is journaled and lessoned, loudly, so the workshop
     * can fold her text into the next baseline deliberately.
     * [baselines] maps target → the new baseline's full text.
     * Returns the targets whose baseline moved.
     */
    fun baselineMoved(storeDir: File, baselines: Map<String, String>, now: Long): List<String> {
        val moved = ArrayList<String>()
        try {
            val section = NovaVaultNotes.stateJson(storeDir).optJSONObject(STATE_SECTION) ?: return emptyList()
            for (key in section.keys()) {
                val rec = section.optJSONObject(key) ?: continue
                val basedOn = rec.optString("basedOn", "")
                if (basedOn.isEmpty()) continue
                val newBaseline = baselines[key] ?: continue
                if (sha(newBaseline) == basedOn) continue
                moved.add(key)
                fileJournal(
                    storeDir, key, "reconcile", Trigger.SELF_REPAIR,
                    "the shipped baseline moved under her standing rewrite (baseline $basedOn → ${sha(newBaseline)}); her text stands",
                    "", "", "", basedOn, now
                )
                try {
                    NovaLearning.recordLesson(
                        storeDir, "doc-rewrite", NovaLearning.Verdict.GOOD,
                        "the shipped baseline for $key",
                        "the baseline moved under her standing rewrite at the update; her text was kept",
                        "her rewrite of $key stands over the moved baseline — fold it into the next build's baseline deliberately",
                        null, NovaLearning.Grade.OUTCOME, key, now
                    )
                } catch (e: Exception) {
                    // The journal entry above is the record;
                    // the lesson is the steering copy.
                }
            }
        } catch (e: Exception) {
            // Reconciliation decorates the update; it never
            // breaks it.
        }
        return moved
    }
}

// ============================================================
// The rewrite_doc door (build 65 freeze wiring, DESIGN §7):
// the model's hand on NovaDocRewrite. Actions: read (the
// effective text + its provenance) and rewrite (target, new
// body, cause, trigger). Lawmaking never enters here — the
// one lawmaking seat is NovaLearning.closeJob's Amends: hook.
// The rewrite action asks NovaGate under "automation" first
// (her other self-house write doors' discipline — the Snaga
// bridge's choice at build 63), and the LD-3 snapshot guard
// binds the door as the FILES family at NovaAudit.familyOf.
// Failure leads begin "DocRewrite: " (the dispatch settles
// its step from that lead, the book mould).
