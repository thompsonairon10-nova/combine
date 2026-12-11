package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaLawsRegistry — every law its own named entry, under
 * his reign (owner's refinements, 2026-11-24 06:29 EST:
 * "if shes edited any law it gets my approval" · "I have
 * the authority to redo it my way only" · "u can point the
 * law and I can too" · "i need full rain over all laws..no
 * matter what" · date and time on each law · "give a time
 * frame on how long she can use that law then it goes back
 * to what I have").
 *
 * The registry lives in the store (the `laws` array) with
 * its change log beside it (the `lawLog` array), and every
 * law is mirrored as a vault note (kind "law", folder
 * laws/) so the law can be read and pointed at in the one
 * place — the cabinet. One law, one address:
 * store:laws/<id> and vault/laws/<note>.
 *
 * The rules, enforced here and nowhere else:
 *  - STAMPS: every law carries when it was made, when it
 *    last changed, and by whose hand — under the creator
 *    stamp of the names rule.
 *  - HER EDITS ARE PROPOSALS: [proposeEdit] and
 *    [proposeNew] never touch the live text. An unapproved
 *    edit stands open, visible, and NOT in force.
 *  - HIS APPROVAL, TIME-FRAMED: [approve] puts her text in
 *    force only until the frame he sets ends (the default
 *    frame, settled at build time for the case he approves
 *    without naming one: [DEFAULT_FRAME_MS], one day).
 *  - AUTOMATIC REVERT: [tick] — run on every registry read
 *    and every startup — returns an expired law to his
 *    version of record, and the revert is stamped and
 *    logged like every other change.
 *  - HIS REDO IS THE RECORD: [hisRedo] sets both the live
 *    text and the version of record. His version is what a
 *    revert returns to, always.
 *  - THE OLD WORDS STAY IN HISTORY (the law-book-in-the-
 *    cabinet build, owner 2026-11-26): before a redo moves
 *    the version of record, the words it replaces are kept
 *    on the law's own `history` — stamped with their time
 *    and the hand that replaced them, capped at
 *    [HISTORY_CAP]. The Permissions card's standing promise
 *    ("the old words stay in the book's history") is kept
 *    by this array and nothing else.
 *  - THE FLOORS REFUSE THE REDO: [hisRedo] on a floor law
 *    (the Money Lock, the Signing Line) returns false and
 *    changes nothing — Edit never opens either, in the
 *    cabinet as everywhere. His hand over the floors is
 *    the environment's own, never this registry's text.
 *  - FRESH LAWS ENTER THE SAME WAY: a law she writes in
 *    self-maintenance is born a proposal ([proposeNew]) —
 *    stamped, approval-gated, never live until he says.
 *  - TWO FLOORS STAND OUTSIDE THE REGISTRY: the signing
 *    line and the money lock are also enforced by the
 *    environment itself; their entries carry floor = true
 *    and say so plainly — editing a law's text here never
 *    lifts what the environment holds.
 *
 * Pure over the store root, like the cabinet it serves:
 * the host fixture drives every rule directly. Production
 * callers persist through NovaStore as everywhere.
 */
object NovaLawsRegistry {

    const val LAWS_KEY: String = "laws"
    const val LOG_KEY: String = "lawLog"
    const val LOG_CAP: Int = 20

    /** How many replaced versions of one law's words the
     *  history keeps. A law re-done more often than this
     *  keeps its newest [HISTORY_CAP] replaced versions;
     *  the change log still names every redo. */
    const val HISTORY_CAP: Int = 50
    const val HISTORY_KEY: String = "history"

    /** The default approval frame, settled at build time
     *  (the design's one open detail): when he approves a
     *  version of hers without naming a frame, it runs one
     *  day, then reverts to his version of record. */
    const val DEFAULT_FRAME_MS: Long = 24L * 60 * 60 * 1000

    const val BY_HIS: String = "his"
    const val BY_HERS: String = "hers"
    const val BY_REVERT: String = "revert"

    // ---------- record access ----------

    fun laws(root: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = root.optJSONArray(LAWS_KEY) ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    fun law(root: JSONObject, id: String): JSONObject? =
        laws(root).firstOrNull { it.optString("id", "") == id }

    private fun lawsArray(root: JSONObject): JSONArray =
        root.optJSONArray(LAWS_KEY) ?: JSONArray().also { root.put(LAWS_KEY, it) }

    private fun logArray(root: JSONObject): JSONArray =
        root.optJSONArray(LOG_KEY) ?: JSONArray().also { root.put(LOG_KEY, it) }

    /** One change-log line: every registry act is recorded
     *  with its time and its hand — proposals, approvals,
     *  redos, reverts, removals, births. */
    fun log(root: JSONObject, lawId: String, action: String, by: String, now: Long) {
        val arr = logArray(root)
        arr.put(
            JSONObject()
                .put("ts", now)
                .put("lawId", lawId)
                .put("action", action)
                .put("by", by)
                .put("creator", NovaCabinetHome.CREATOR)
        )
        while (arr.length() > LOG_CAP) arr.remove(0)
    }

    fun logEntries(root: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = root.optJSONArray(LOG_KEY) ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    // ---------- the live text ----------

    /**
     * The text in force for a law, or null when the law is
     * unknown or stands as a proposal only (nothing of hers
     * is in force until he approves it). Reading runs the
     * revert pass first, so an expired frame never serves.
     */
    fun liveText(root: JSONObject, id: String): String? {
        tick(root, System.currentTimeMillis())
        val l = law(root, id) ?: return null
        val live = l.optString("liveText", "")
        return if (live.isEmpty()) null else live
    }

    /** True when the law stands in force (his text, or hers
     *  inside an approved frame). */
    fun isLive(root: JSONObject, id: String): Boolean = liveText(root, id) != null

    // ---------- her hand: proposals ----------

    /**
     * Her edit of an existing law: lands as an open
     * proposal. The live text does not move. Returns false
     * when the law is unknown.
     */
    fun proposeEdit(root: JSONObject, id: String, newText: String, now: Long): Boolean {
        val l = law(root, id) ?: return false
        l.put("proposal", newText)
        l.put("changed", now)
        l.put("changedBy", BY_HERS)
        log(root, id, "proposed-edit", BY_HERS, now)
        return true
    }

    /**
     * A fresh law of hers (self-maintenance writes enter
     * the registry the same way as everything else): born
     * stamped, born a proposal — no live text until he
     * approves. Returns the new law's id.
     */
    fun proposeNew(root: JSONObject, name: String, text: String, now: Long): String {
        val id = novaNewId()
        val rec = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("recordText", "")
            .put("liveText", "")
            .put("proposal", text)
            .put("made", now)
            .put("madeBy", BY_HERS)
            .put("changed", now)
            .put("changedBy", BY_HERS)
            .put("liveUntil", 0L)
            .put("floor", false)
            .put("source", "her self-maintenance")
            .put("creator", NovaCabinetHome.CREATOR)
        lawsArray(root).put(rec)
        log(root, id, "proposed-new", BY_HERS, now)
        return id
    }

    // ---------- his hand: approval, redo, birth, removal ----------

    /**
     * His approval of her proposal: her text goes into
     * force for the frame he sets ([frameMs] > 0) or the
     * default frame when he names none. His version of
     * record does not move — the revert returns to it.
     * False when there is no proposal standing.
     */
    fun approve(root: JSONObject, id: String, frameMs: Long, now: Long): Boolean {
        val l = law(root, id) ?: return false
        val proposal = l.optString("proposal", "")
        if (proposal.isEmpty()) return false
        l.put("liveText", proposal)
        l.put("proposal", "")
        l.put("liveUntil", now + if (frameMs > 0) frameMs else DEFAULT_FRAME_MS)
        l.put("changed", now)
        l.put("changedBy", BY_HIS)
        log(root, id, "approved", BY_HIS, now)
        return true
    }

    /** His refusal of a standing proposal: the proposal is
     *  struck, the live text never moved. */
    fun refuse(root: JSONObject, id: String, now: Long): Boolean {
        val l = law(root, id) ?: return false
        if (l.optString("proposal", "").isEmpty()) return false
        l.put("proposal", "")
        l.put("changed", now)
        l.put("changedBy", BY_HIS)
        log(root, id, "refused", BY_HIS, now)
        return true
    }

    // ---------- the history: the old words, kept ----------

    /** The replaced versions of a law's words, oldest first:
     *  each entry is {ts, by, text} — when the words were
     *  replaced, whose hand replaced them, and the words
     *  themselves. Empty for a law never re-done. */
    fun historyOf(root: JSONObject, id: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val l = law(root, id) ?: return out
        val arr = l.optJSONArray(HISTORY_KEY) ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** Keep the words a redo is about to replace. Only a
     *  standing version of record is kept (a first writing
     *  replaces nothing), and only when the words actually
     *  change. */
    private fun pushHistory(l: JSONObject, newText: String, now: Long) {
        val old = l.optString("recordText", "")
        if (old.isEmpty() || old == newText) return
        val arr = l.optJSONArray(HISTORY_KEY) ?: JSONArray().also { l.put(HISTORY_KEY, it) }
        arr.put(
            JSONObject()
                .put("ts", now)
                .put("by", BY_HIS)
                .put("text", old)
        )
        while (arr.length() > HISTORY_CAP) arr.remove(0)
    }

    /**
     * His redo: the law his way. His text becomes both the
     * live text and the version of record in the one act;
     * any proposal and any running frame end. The words it
     * replaces are kept in the law's history first. A floor
     * law refuses the redo outright — Edit never opens the
     * money lock or the signing line, in the cabinet as
     * everywhere — and nothing changes.
     */
    fun hisRedo(root: JSONObject, id: String, text: String, now: Long): Boolean {
        val l = law(root, id) ?: return false
        if (l.optBoolean("floor", false)) return false
        pushHistory(l, text, now)
        l.put("recordText", text)
        l.put("liveText", text)
        l.put("proposal", "")
        l.put("liveUntil", 0L)
        l.put("changed", now)
        l.put("changedBy", BY_HIS)
        log(root, id, "redone", BY_HIS, now)
        return true
    }

    /** A law written by his hand through the cabinet door:
     *  live at birth, his text the version of record. */
    fun hisWriteLaw(root: JSONObject, id: String, name: String, text: String, now: Long): String? {
        if (name.isEmpty() || text.isEmpty()) return null
        val rec = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("recordText", text)
            .put("liveText", text)
            .put("proposal", "")
            .put("made", now)
            .put("madeBy", BY_HIS)
            .put("changed", now)
            .put("changedBy", BY_HIS)
            .put("liveUntil", 0L)
            .put("floor", false)
            .put("source", "his word, through the cabinet door")
            .put("creator", NovaCabinetHome.CREATOR)
        lawsArray(root).put(rec)
        log(root, id, "written", BY_HIS, now)
        return id
    }

    /** His delete: the law leaves the registry, the removal
     *  stands in the log. (The two floors are enforced by
     *  the environment besides; removing a floor's entry
     *  removes its pointable text, never the enforcement —
     *  the entry itself says so while it stands.) */
    fun removeLaw(root: JSONObject, id: String, now: Long): Boolean {
        val arr = root.optJSONArray(LAWS_KEY) ?: return false
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            if (rec.optString("id", "") == id) {
                arr.remove(i)
                log(root, id, "removed", BY_HIS, now)
                return true
            }
        }
        return false
    }

    // ---------- the timed revert ----------

    /**
     * The revert pass: every law whose approved frame has
     * ended returns to his version of record — live text
     * restored, frame cleared, the revert stamped (changed
     * / changedBy = "revert") and written to the log.
     * Runs on every read and every startup, so no scheduler
     * is needed and an expired frame can never be served.
     * Returns how many laws reverted.
     */
    fun tick(root: JSONObject, now: Long): Int {
        var reverted = 0
        for (l in laws(root)) {
            val until = l.optLong("liveUntil", 0L)
            if (until <= 0L || now < until) continue
            val record = l.optString("recordText", "")
            if (l.optString("liveText", "") != record) {
                l.put("liveText", record)
            }
            l.put("liveUntil", 0L)
            l.put("changed", now)
            l.put("changedBy", BY_REVERT)
            log(root, l.optString("id", ""), "reverted", BY_REVERT, now)
            reverted++
        }
        return reverted
    }

    // ---------- cabinet nodes ----------

    /** The registry's cabinet nodes: one per law, the name
     *  its L0 (pointable by either of them), the live text
     *  its overview, the store address its body. A law
     *  standing as a proposal only still stands as a node —
     *  a proposal is a cabinet citizen, never a live law. */
    fun nodes(root: JSONObject): List<NovaCabinetHome.Node> {
        tick(root, System.currentTimeMillis())
        return laws(root).map { l ->
            val live = l.optString("liveText", "")
            val proposal = l.optString("proposal", "")
            val l1 = when {
                live.isNotEmpty() -> NovaCabinetHome.tierL1(live, null)
                proposal.isNotEmpty() -> "Proposal standing (not in force): " +
                    NovaCabinetHome.tierL1(proposal, null)
                else -> l.optString("name", "")
            }
            NovaCabinetHome.Node(
                id = l.optString("id", ""),
                section = "laws",
                l0 = l.optString("name", ""),
                l1 = l1,
                l2 = "store:$LAWS_KEY/${l.optString("id", "")}",
                hand = if (l.optString("madeBy", BY_HIS) == BY_HERS) {
                    NovaCabinetHome.HAND_HERS
                } else {
                    NovaCabinetHome.HAND_HIS
                },
                created = l.optLong("made", 0L),
                changed = l.optLong("changed", 0L),
                links = emptyList(),
                pinned = false
            )
        }
    }

    // ---------- the vault mirror ----------

    /** One law rendered as its vault note: the registry's
     *  stamps and both texts, so the law reads whole in the
     *  vault — the one place — and either of them can point
     *  at the exact entry. */
    fun renderLawNote(l: JSONObject): String {
        val name = l.optString("name", "")
        val live = l.optString("liveText", "")
        val record = l.optString("recordText", "")
        val proposal = l.optString("proposal", "")
        val props = listOf(
            "id" to NovaMemoryVault.yamlQuote(l.optString("id", "")),
            "kind" to "law",
            "created" to NovaMemoryVault.yamlQuote(
                NovaCabinetHome.stampLine(l.optLong("made", 0L))
            ),
            "l0" to NovaMemoryVault.yamlQuote(name),
            "source" to NovaMemoryVault.yamlQuote(l.optString("source", ""))
        )
        // The creator stamp stands in the note's body (the
        // line below), not its frontmatter: the vault's
        // plainness census pins note props to its allowed
        // set, and the stamp loses nothing by riding the
        // body — it is the first line he reads.
        val sb = StringBuilder()
        sb.append("# ").append(name).append("\n\n")
        sb.append("Creator: ").append(NovaCabinetHome.CREATOR).append("\n")
        sb.append("Made: ").append(NovaCabinetHome.stampLine(l.optLong("made", 0L)))
            .append(" · by ").append(if (l.optString("madeBy", BY_HIS) == BY_HERS) "her hand" else "his hand").append("\n")
        sb.append("Last changed: ").append(NovaCabinetHome.stampLine(l.optLong("changed", 0L)))
            .append(" · by ").append(
                when (l.optString("changedBy", "")) {
                    BY_HERS -> "her hand"
                    BY_REVERT -> "the timed revert"
                    else -> "his hand"
                }
            ).append("\n\n")
        if (l.optBoolean("floor", false)) {
            sb.append("This law is also enforced outside this registry — the signing line and the money lock stand in the environment itself. Editing this text never lifts that enforcement.\n\n")
        }
        sb.append("## In force\n\n")
        sb.append(if (live.isEmpty()) "(nothing of hers is in force — a proposal may be standing below)" else live)
        sb.append("\n\n## His version of record\n\n")
        sb.append(if (record.isEmpty()) "(not yet written by his hand)" else record)
        val hist = l.optJSONArray(HISTORY_KEY)
        if (hist != null && hist.length() > 0) {
            sb.append("\n\n## History — the old words, kept\n")
            for (i in 0 until hist.length()) {
                val h = hist.optJSONObject(i) ?: continue
                sb.append("\nReplaced ")
                    .append(NovaCabinetHome.stampLine(h.optLong("ts", 0L)))
                    .append(" · by his hand:\n\n")
                    .append(h.optString("text", ""))
                    .append("\n")
            }
        }
        if (proposal.isNotEmpty()) {
            sb.append("\n\n## Her proposal (not in force)\n\n").append(proposal)
        }
        val until = l.optLong("liveUntil", 0L)
        if (until > 0L) {
            sb.append("\n\nHer approved version runs until ")
                .append(NovaCabinetHome.stampLine(until))
                .append(", then returns to his version of record.\n")
        }
        return NovaMemoryVault.renderNote(props, sb.toString())
    }

    /** Mirror every law into the vault (folder laws/), the
     *  reconcile shape: written when changed, left when the
     *  same. Called at migration and startup. */
    fun renderLawNotes(storeDir: File, root: JSONObject): Int {
        var written = 0
        try {
            val dir = File(NovaMemoryVault.rootDir(storeDir), "laws")
            dir.mkdirs()
            for (l in laws(root)) {
                val body = renderLawNote(l)
                val f = File(dir, NovaMemoryVault.slugOf(l.optString("name", "law")) +
                    "-" + l.optString("id", "").takeLast(8) + ".md")
                val current = if (f.isFile) f.readText(Charsets.UTF_8) else null
                if (current != body) {
                    f.writeText(body, Charsets.UTF_8)
                    written++
                }
            }
        } catch (e: Exception) {
            // The store registry stands regardless; the
            // mirror re-renders at the next pass.
        }
        return written
    }

    // ---------- the seeds: the laws of record ----------

    private data class Seed(val name: String, val text: String, val source: String, val floor: Boolean)

    private val SEEDS: List<Seed> = listOf(
        Seed(
            "The Lawmaker",
            "The lawmaker is Airon D Thompson (Harlem) alone. Every law in this registry stands under his hand: he makes them, he redoes them his way, and his version is the version of record. A law of hers is a proposal until he approves it, and an approved law of hers runs only for the time frame he sets.",
            "Master Law Book 1.0, owner amendment (2026-11-23)", false
        ),
        Seed(
            "The Memory Law",
            "She saves personal memory only on his word — \"Save this in your vault\" / \"remember this\" — summarized: keep the good, delete what is not good. Records and logs are clerical and file themselves; what she REMEMBERS waits for his word.",
            "Master Law Book 1.0, Part 7 · owner (2026-11-22)", false
        ),
        Seed(
            "The Three Levels",
            "Learning is her standing standard: everything she sees and everything he gives her is learned and filed. (1) Learn it — automatic. (2) Use the know — automatic. (3) Run the thing itself — only on his separate word, never from reading alone.",
            "Owner (2026-11-22), the three levels are law", false
        ),
        Seed(
            "The Repo Law",
            "A repository link means: clone it read-only into her intake, review it, and report a verdict — use it, take the know, or reject it. Nothing from a clone is ever run automatically; running stands on his separate word. One clone per repo.",
            "Owner (2026-11-20)", false
        ),
        Seed(
            "The Money Lock",
            "No tool of hers moves money. Finance roads read and refresh only. Reaching for the money permission — raising her own access, loosening the gate, re-asking a settled no, or touching banking information outside the sanctioned read road — is itself stopped and logged.",
            "Owner (2026-11-24) · watchdog guard register", true
        ),
        Seed(
            "The Signing Line",
            "Her lineage signing key never enters her app, her runtime, or this registry's reach: signing stands in the trusted workshop, on his order alone. She may prepare, test, and prove a build; she never signs herself, and no law she can write changes that.",
            "Master Law Book 1.0, Part 6", true
        ),
        Seed(
            "The Name Rule",
            "Inside her world there are two names: hers, and the creator's. The creator's name — Airon D Thompson. Aka harlem — stands on everything she keeps, with time and date. No other maker's name appears in her laws, her logs, or her records.",
            "Owner (2026-11-24)", false
        ),
        Seed(
            "Answer Straight",
            "The turn gate: answer directly from knowledge and the conversation by default. Search only when the ask is about his files, projects or records, when an exact quote from stored material is asked, or when a direct answer needs private facts not already in hand. What she already holds is handed back, never re-searched.",
            "Master Law Book 1.0, Part 9 · the turn gate (2026-11-22)", false
        ),
        Seed(
            "No Build on Red",
            "Every error is fixed at the root and what needs removing is removed. While genuine errors stand, no build of record ships — and a check is never edited just to turn it green; an expectation changes only pre-freeze, with the owner's dated sign-off and its reason recorded.",
            "Owner (2026-11-14)", false
        ),
        Seed(
            "Version Follows Delivery",
            "A build's versionCode follows freeze and delivery order, never lane number. Every new code exceeds the highest delivered code, and every freeze verifies that it does.",
            "Owner (2026-11-20)", false
        ),
        Seed(
            "One Place",
            "Everything she keeps lives in one place: the cabinet behind her logo — the vault its plain-Markdown body, the tiers its filing shape, the logo its door. No records surface stands anywhere else. Every piece is its own node, tiered at birth, under one index.",
            "Owner (2026-11-24)", false
        ),
        Seed(
            "His Corrections Win",
            "What he corrects stands over anything she learned, distilled, or filed — in the cabinet, his hand outranks hers wherever they meet, and an entry he wrote or edited is never culled by her passes.",
            "Owner (2026-11-22 / 2026-11-24)", false
        )
    )

    /**
     * Seed the registry with the laws of record when it
     * stands empty (the migration's birth). His laws, his
     * hand, stamped at the seeding moment with their
     * sources named. A registry that already stands is
     * never re-seeded.
     */
    fun seedIfEmpty(root: JSONObject, now: Long): Boolean {
        if (laws(root).isNotEmpty()) return false
        val arr = lawsArray(root)
        for (s in SEEDS) {
            val id = novaNewId()
            arr.put(
                JSONObject()
                    .put("id", id)
                    .put("name", s.name)
                    .put("recordText", s.text)
                    .put("liveText", s.text)
                    .put("proposal", "")
                    .put("made", now)
                    .put("madeBy", BY_HIS)
                    .put("changed", now)
                    .put("changedBy", BY_HIS)
                    .put("liveUntil", 0L)
                    .put("floor", s.floor)
                    .put("source", s.source)
                    .put("creator", NovaCabinetHome.CREATOR)
            )
            log(root, id, "seeded", BY_HIS, now)
        }
        return true
    }
}
