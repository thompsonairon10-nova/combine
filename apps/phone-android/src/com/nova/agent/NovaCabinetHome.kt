package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaCabinetHome — THE CABINET, completed as the ONE PLACE
 * (owner's word, 2026-11-24: "everything needs to be in one
 * place" / "do the cabin like how it supposed to be").
 *
 * Before this build the cabinet was a labelling layer
 * (NovaCabinet) over stores that each kept their own home:
 * memory in the store + the vault, logs in their rings, laws
 * in a document, rollback saves behind a Settings page. This
 * build makes the cabinet the home itself:
 *
 *  - ONE INDEX over every store she keeps, persisted at
 *    vault/.nova/cabinet-index.json and rebuilt from the live
 *    stores, so it is complete by construction. Her lookups
 *    scan the index (L0/L1 — scan-then-open, the pinpoint
 *    rule) and open exactly one body: the hit's.
 *  - TIERS AT BIRTH: every piece enters as a node carrying
 *    its tier — an L0 line, an L1 overview, and an L2 address
 *    (the body: a vault path or a store pointer). A node that
 *    cannot resolve all three is untiered; the migration and
 *    the fixture count them, and the count of record is zero.
 *  - EVERY PIECE ITS OWN NODE, with its links recorded both
 *    ways: a node's `links` name its neighbours, and the
 *    index computes the reverse edges, so either end can be
 *    walked from the other.
 *  - RECORDS AUTO-FILE: the log sections (journey, watchdog,
 *    memory log, rollback) are views over the live stores —
 *    a record is a cabinet node the moment it exists in its
 *    store. There is no save step and nothing to forget.
 *    MEMORIES still file only on his word: the memory-law
 *    doors (NovaCabinetFiling) are the only road a memory
 *    takes into the store, untouched by this file.
 *  - HIS HAND IN EVERY SECTION: write / edit / delete doors
 *    at this data layer for the sections that hold entries.
 *    His entries carry hand = "his", outrank hers where they
 *    meet, and are NEVER culled: [cullable] is the one guard
 *    every cull consults.
 *  - THE NAMES RULE over the whole cabinet: the creator
 *    stamp below stands on every law, log render and entry
 *    this build produces, and no other maker's name appears
 *    anywhere in the cabinet.
 *
 * The node shape (index entries, JSON):
 *   {id, section, l0, l1, l2, hand, created, changed,
 *    links:[ids], pinned}
 * The index is a scan surface: bodies never ride in it.
 */
object NovaCabinetHome {

    /** The creator stamp of the names rule: his name stands
     *  on everything the cabinet holds, with time and date. */
    const val CREATOR: String = "Airon D Thompson. Aka harlem"

    const val HAND_HIS: String = "his"
    const val HAND_HERS: String = "hers"

    /** The cabinet's sections, in the home's own order: what
     *  she remembers, what governs her, what happened, what
     *  she has learned, what she is holding. */
    val SECTIONS: List<String> = listOf(
        "memory", "goals", "people", "chats", "laws",
        "journey", "watchdog", "memorylog", "rollback",
        "lessons", "knowledge", "library", "inhand", "gaps"
    )

    /** Journal kinds that are the MEMORY LOG's family: the
     *  record of what was saved, filed, labelled and culled. */
    val MEMORY_LOG_KINDS: Set<String> = setOf(
        "chat-filing", "cabinet", "memory", "vault", "memory-prune"
    )

    const val INDEX_FILE: String = "cabinet-index.json"

    // Brain-parse cache (owner 2026-12-15): the synced brain
    // file parses once per (mtime, length); index rebuilds
    // reuse it until the file actually changes. Wiring intact.
    private var brainCacheMtime: Long = -1L
    private var brainCacheLen: Long = -1L
    private var brainCacheNodes: List<Node>? = null

    data class Node(
        val id: String,
        val section: String,
        val l0: String,
        val l1: String,
        val l2: String,
        val hand: String,
        val created: Long,
        val changed: Long,
        val links: List<String>,
        val pinned: Boolean
    )

    // ---------- stamps ----------

    /** Date + time, the house form (the Rollback real-time
     *  ruling): "Nov 24, 2026 · 6:42 AM". */
    fun stampLine(ts: Long): String {
        if (ts <= 0L) return ""
        val f = java.text.SimpleDateFormat("MMM d, yyyy · h:mm a", java.util.Locale.US)
        return f.format(java.util.Date(ts))
    }

    /** The creator line every cabinet render carries. */
    fun creatorLine(ts: Long): String =
        if (ts > 0L) "Creator: $CREATOR · ${stampLine(ts)}" else "Creator: $CREATOR"

    // ---------- tiers ----------

    /** L0 resolution: a valid stored label, else the line
     *  derived from the text itself (NovaCabinet's law). */
    fun tierL0(text: String, storedL0: String?): String =
        if (!storedL0.isNullOrBlank()) storedL0 else NovaCabinet.derivedL0(text)

    /** L1 resolution: a stored overview, else the text itself
     *  when it fits the overview cap, else its head. */
    fun tierL1(text: String, storedL1: String?): String =
        if (!storedL1.isNullOrBlank()) storedL1
        else if (text.length <= NovaCabinet.L1_CAP) text
        else text.take(NovaCabinet.L1_CAP)

    /** A node is tiered when its scan line and its body
     *  address both resolve. Nothing else is a tier. */
    fun isTiered(l0: String, l2: String): Boolean = l0.isNotBlank() && l2.isNotBlank()

    // ---------- node <-> JSON ----------

    fun nodeToJson(n: Node): JSONObject = JSONObject()
        .put("id", n.id)
        .put("section", n.section)
        .put("l0", n.l0)
        .put("l1", n.l1)
        .put("l2", n.l2)
        .put("hand", n.hand)
        .put("created", n.created)
        .put("changed", n.changed)
        .put("links", JSONArray(n.links))
        .put("pinned", n.pinned)

    fun nodeFromJson(o: JSONObject): Node {
        val links = mutableListOf<String>()
        val arr = o.optJSONArray("links")
        if (arr != null) for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) links.add(s)
        }
        return Node(
            id = o.optString("id", ""),
            section = o.optString("section", ""),
            l0 = o.optString("l0", ""),
            l1 = o.optString("l1", ""),
            l2 = o.optString("l2", ""),
            hand = o.optString("hand", HAND_HERS),
            created = o.optLong("created", 0L),
            changed = o.optLong("changed", 0L),
            links = links,
            pinned = o.optBoolean("pinned", false)
        )
    }

    fun nodesOf(index: JSONObject): List<Node> {
        val out = mutableListOf<Node>()
        val arr = index.optJSONArray("nodes") ?: return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(nodeFromJson(it)) }
        }
        return out
    }

    /**
     * vc214 amendment §CABINET-ORDER (owner order, 2026-12-01
     * 14:35 EST: "it should start uptop first — all the times
     * today i have to scroll all the way to the bottom"): a
     * cabinet list's READING order — newest first, by the
     * entry's own creation stamp, reading down into the
     * older. Presentation only: the records and their order
     * on disk are untouched (the index keeps its filing
     * order; [nodesOf] above is unchanged), and entries
     * sharing a stamp keep their standing order between
     * themselves. The cabinet page applies this to every
     * section's entries; the section board itself (SECTIONS)
     * is NOT reordered — this governs entries inside lists,
     * not the board. (The scan seam below already read
     * newest-first; the rollback saves already stand pinned-
     * first, newest-first — this seam brings the section
     * lists to the same rule.)
     */
    fun newestFirst(nodes: List<Node>): List<Node> =
        nodes.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Node>> { it.value.created }
                    .thenBy { it.index }
            )
            .map { it.value }

    /** Both-way links over a node set: each node's own links
     *  plus every edge that points AT it. Either end walks to
     *  the other — the vault's node law, computed once here. */
    fun linksBothWays(nodes: List<Node>): Map<String, Set<String>> {
        val out = LinkedHashMap<String, LinkedHashSet<String>>()
        for (n in nodes) out.getOrPut(n.id) { LinkedHashSet() }
        for (n in nodes) {
            for (target in n.links) {
                if (target == n.id) continue
                out.getOrPut(n.id) { LinkedHashSet() }.add(target)
                out.getOrPut(target) { LinkedHashSet() }.add(n.id)
            }
        }
        return out
    }

    // ---------- the index ----------

    fun indexFile(storeDir: File): File =
        File(File(NovaMemoryVault.rootDir(storeDir), NovaMemoryVault.STATE_DIR), INDEX_FILE)

    private fun handOf(rec: JSONObject): String =
        if (rec.optString("hand", "") == HAND_HIS) HAND_HIS else HAND_HERS

    private fun linksOf(rec: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = rec.optJSONArray("links") ?: return out
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    /** Nodes for one store-array section (memory / goals /
     *  people / chats): the record's own labels when valid,
     *  derived otherwise; the body address is the store
     *  pointer the opener resolves. */
    private fun storeArrayNodes(root: JSONObject, arrayKey: String, section: String): List<Node> {
        val out = mutableListOf<Node>()
        val arr = root.optJSONArray(arrayKey) ?: return out
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            val id = rec.optString("id", "")
            if (id.isEmpty()) continue
            val text = rec.optString("text", "")
            val title = rec.optString("title", "")
            val body = if (section == "chats") title.ifEmpty { text } else text
            out.add(
                Node(
                    id = id, section = section,
                    l0 = tierL0(body, NovaCabinet.storedL0(rec)),
                    l1 = tierL1(body, rec.optString("l1", "").ifEmpty { null }),
                    l2 = "store:$arrayKey/$id",
                    hand = handOf(rec),
                    created = rec.optLong("ts", 0L),
                    changed = rec.optLong("changed", rec.optLong("ts", 0L)),
                    links = linksOf(rec),
                    pinned = rec.optBoolean("pinned", false)
                )
            )
        }
        return out
    }

    /** Nodes for one journal-family section: each ring entry
     *  is a node; the memory log takes only its own kinds,
     *  the journey takes the whole ring. */
    private fun journalNodes(root: JSONObject, section: String): List<Node> {
        val out = mutableListOf<Node>()
        val arr = root.optJSONArray("journal") ?: return out
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val kind = e.optString("kind", "")
            if (section == "memorylog" && kind !in MEMORY_LOG_KINDS) continue
            val ts = e.optLong("ts", 0L)
            val text = e.optString("text", "")
            out.add(
                Node(
                    id = "$section-$ts-$i", section = section,
                    l0 = tierL0(text, null), l1 = tierL1(text, null),
                    l2 = "store:journal/$ts/$i",
                    hand = handOf(e),
                    created = ts, changed = ts,
                    links = emptyList(), pinned = false
                )
            )
        }
        return out
    }

    /** Watchdog nodes: the ring's entries, newest standing as
     *  recorded (the ring is the log; the cabinet files it by
     *  indexing it — auto-file is structural). */
    private fun watchdogNodes(root: JSONObject): List<Node> {
        val out = mutableListOf<Node>()
        val arr = root.optJSONArray(NovaWatchdogLog.STORE_KEY) ?: return out
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val ts = e.optLong("ts", 0L)
            val line = e.optString("line", "")
            out.add(
                Node(
                    id = "watchdog-$ts-$i", section = "watchdog",
                    l0 = tierL0(line, null), l1 = tierL1(line, null),
                    l2 = "store:${NovaWatchdogLog.STORE_KEY}/$ts/$i",
                    hand = handOf(e),
                    created = ts, changed = ts,
                    links = emptyList(), pinned = false
                )
            )
        }
        return out
    }

    /** Rollback nodes: the store's saves, pinned standing
     *  first in the section's own order (the index keeps the
     *  store's order; the page sorts pinned-first as the
     *  Rollback page always has). */
    private fun rollbackNodes(storeDir: File): List<Node> {
        val out = mutableListOf<Node>()
        for (s in NovaStore.snapshotsIn(storeDir)) {
            val ts = s.optLong("ts", 0L)
            val l0 = "Rollback save · ${stampLine(ts)}"
            out.add(
                Node(
                    id = "rollback-$ts", section = "rollback",
                    l0 = l0, l1 = l0,
                    l2 = "store:snapshots/$ts",
                    hand = HAND_HERS,
                    created = ts, changed = ts,
                    links = emptyList(),
                    pinned = s.optBoolean("pinned", false)
                )
            )
        }
        return out
    }

    /** A vault date prop ("yyyy-MM-dd") as a timestamp. */
    private fun dateProp(s: String?): Long {
        if (s.isNullOrEmpty()) return 0L
        return try {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(s)?.time ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    /** Vault-note nodes for one kind (lessons, the library
     *  families): the note's own scan line is its L0, its
     *  vault path its L2 — the body stays in the vault, the
     *  plain-Markdown home. */
    private fun vaultKindNodes(storeDir: File, kind: String, section: String): List<Node> {
        val out = mutableListOf<Node>()
        try {
            for (n in NovaMemoryVault.scanKind(storeDir, kind)) {
                val ts = dateProp(n.props["created"])
                out.add(
                    Node(
                        id = n.id, section = section,
                        l0 = n.l0.ifEmpty { tierL0(n.body, null) },
                        l1 = n.l1.ifEmpty { tierL1(n.body, null) },
                        l2 = "vault:${n.relPath}",
                        // His hand rides the note's own
                        // marks: a hand prop where one stands,
                        // or the owner-source convention (a
                        // note whose source is his word is
                        // his) — the law-book build's port
                        // (owner 2026-11-26).
                        hand = if (n.props["hand"] == HAND_HIS ||
                            (n.props["source"] ?: "").startsWith("owner:")
                        ) HAND_HIS else HAND_HERS,
                        created = ts, changed = ts,
                        links = emptyList(), pinned = n.pinned
                    )
                )
            }
        } catch (e: Exception) {
            // A kind that cannot be scanned files nothing;
            // the index stays complete over what stands.
        }
        return out
    }

    /** Knowledge nodes: her distilled notes (NovaLearn) —
     *  the always-learn standard's filing, indexed here. A
     *  note whose source is his own word (source "owner:…",
     *  filed through the cabinet door) is a HIS-hand node. */
    private fun knowledgeNodes(storeDir: File): List<Node> {
        val out = mutableListOf<Node>()
        try {
            for (n in NovaLearn.allNotes(storeDir)) {
                val ts = dateProp(n.props["created"])
                out.add(
                    Node(
                        id = n.id, section = "knowledge",
                        l0 = n.l0.ifEmpty { tierL0(n.body, null) },
                        l1 = n.l1.ifEmpty { tierL1(n.body, null) },
                        l2 = "vault:${n.relPath}",
                        hand = if ((n.props["source"] ?: "").startsWith("owner:")) HAND_HIS else HAND_HERS,
                        created = ts, changed = ts,
                        links = emptyList(), pinned = false
                    )
                )
            }
        } catch (e: Exception) {
        }
        // Brain-sync learnings (owner 2026-12-14, build 212): Mac-synced
        // facts + experience tail from /sdcard/Nova/brain/memory.json
        // render here read-only (l2 prefix "brain:"), alongside her
        // phone-distilled notes. Additive only; absent file = no-op.
        try {
            val brainFile = File("/sdcard/Nova/brain/memory.json")
            if (brainFile.isFile) {
              val bm = brainFile.lastModified()
              val bl = brainFile.length()
              val cachedBrain = brainCacheNodes
              if (cachedBrain != null && brainCacheMtime == bm && brainCacheLen == bl) {
                  out.addAll(cachedBrain)
              } else {
                val brainNodes = mutableListOf<Node>()
                val root = JSONObject(brainFile.readText(Charsets.UTF_8))
                val factsObj = root.optJSONObject("facts")
                if (factsObj != null) {
                    val factNodes = mutableListOf<Node>()
                    val keys = factsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val rec = factsObj.optJSONObject(k) ?: continue
                        val created = try { java.time.Instant.parse(rec.optString("ts", "")).toEpochMilli() } catch (e: Exception) { 0L }
                        val v = rec.opt("value")
                        val l1 = (if (v is String) v else v?.toString() ?: "").replace('\n', ' ').take(160)
                        factNodes.add(Node(id = "brain-fact-" + k.hashCode(), section = "knowledge",
                            l0 = k, l1 = l1, l2 = "brain:memory.json#fact:" + k,
                            hand = HAND_HERS, created = created, changed = created,
                            links = emptyList(), pinned = false))
                    }
                    factNodes.sortByDescending { it.created }
                    brainNodes.addAll(factNodes.take(100))
                }
                val expArr = root.optJSONArray("experience")
                if (expArr != null) {
                    for (i in maxOf(0, expArr.length() - 100) until expArr.length()) {
                        val rec = expArr.optJSONObject(i) ?: continue
                        val created = try { java.time.Instant.parse(rec.optString("ts", "")).toEpochMilli() } catch (e: Exception) { 0L }
                        val task = rec.optString("task", "").replace('\n', ' ')
                        val outcome = rec.optString("outcome", "")
                        val lesson = rec.optString("lesson", "").replace('\n', ' ').take(160)
                        brainNodes.add(Node(id = "brain-exp-" + i + "-" + task.hashCode(),
                            section = "knowledge",
                            l0 = (if (outcome == "verified") "✓ " else "✗ ") + task.take(80),
                            l1 = lesson.ifEmpty { rec.optString("evidence", "").replace('\n', ' ').take(160) },
                            l2 = "brain:memory.json#experience:" + i,
                            hand = HAND_HERS, created = created, changed = created,
                            links = emptyList(), pinned = false))
                    }
                }
                brainCacheNodes = brainNodes
                brainCacheMtime = bm
                brainCacheLen = bl
                out.addAll(brainNodes)
              }
            }
        } catch (e: Exception) {
        }
        return out
    }

    /** Generic nodes over a root array of records carrying
     *  id + a label/problem field (the in-hand registry and
     *  the gaps list ride this shape). */
    private fun registryNodes(root: JSONObject, key: String, section: String, labelField: String): List<Node> {
        val out = mutableListOf<Node>()
        val arr = root.optJSONArray(key) ?: return out
        for (i in 0 until arr.length()) {
            val rec = arr.optJSONObject(i) ?: continue
            val id = rec.optString("id", "")
            if (id.isEmpty()) continue
            val label = rec.optString(labelField, "")
            out.add(
                Node(
                    id = id, section = section,
                    l0 = tierL0(label, null), l1 = tierL1(label, null),
                    l2 = "store:$key/$id",
                    hand = handOf(rec),
                    created = rec.optLong("ts", 0L),
                    changed = rec.optLong("changed", rec.optLong("ts", 0L)),
                    links = linksOf(rec), pinned = false
                )
            )
        }
        return out
    }

    /**
     * Build the ONE index over the whole cabinet from the
     * live stores. Complete by construction: every source is
     * enumerated, and a source that fails to read contributes
     * nothing rather than stopping the build — its absence is
     * visible in the counts, never hidden.
     */
    fun buildIndex(storeDir: File, root: JSONObject): JSONObject {
        val nodes = mutableListOf<Node>()
        nodes.addAll(storeArrayNodes(root, "memories", "memory"))
        nodes.addAll(storeArrayNodes(root, "goals", "goals"))
        nodes.addAll(storeArrayNodes(root, "people", "people"))
        nodes.addAll(storeArrayNodes(root, "chats", "chats"))
        nodes.addAll(NovaLawsRegistry.nodes(root))
        nodes.addAll(journalNodes(root, "journey"))
        nodes.addAll(watchdogNodes(root))
        nodes.addAll(journalNodes(root, "memorylog"))
        nodes.addAll(rollbackNodes(storeDir))
        nodes.addAll(vaultKindNodes(storeDir, "rollback", "rollback"))
        nodes.addAll(vaultKindNodes(storeDir, "lesson", "lessons"))
        nodes.addAll(knowledgeNodes(storeDir))
        nodes.addAll(vaultKindNodes(storeDir, "library", "library"))
        nodes.addAll(vaultKindNodes(storeDir, "governing", "library"))
        nodes.addAll(vaultKindNodes(storeDir, "rewrite", "library"))
        nodes.addAll(registryNodes(root, NovaInHandCabinet.REGISTRY_KEY, "inhand", "label"))
        nodes.addAll(registryNodes(root, NovaStudyRoads.GAPS_KEY, "gaps", "problem"))
        val counts = JSONObject()
        for (s in SECTIONS) counts.put(s, nodes.count { it.section == s })
        counts.put("total", nodes.size)
        counts.put("untiered", nodes.count { !isTiered(it.l0, it.l2) })
        val arr = JSONArray()
        for (n in nodes) arr.put(nodeToJson(n))
        return JSONObject()
            .put("version", 2)
            .put("builtAt", System.currentTimeMillis())
            .put("sourceFp", sourceFingerprint(storeDir))
            .put("creator", CREATOR)
            .put("counts", counts)
            .put("nodes", arr)
    }

    fun persistIndex(storeDir: File, index: JSONObject): Boolean {
        return try {
            val f = indexFile(storeDir)
            f.parentFile?.mkdirs()
            f.writeText(index.toString(), Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun loadIndex(storeDir: File): JSONObject? {
        val f = indexFile(storeDir)
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    /** Saved-list freshness (owner 2026-12-15, hardened): the
     *  persisted index stands until a source actually changes,
     *  compared by a source fingerprint — store path+mtime+len,
     *  brain mtime+len, and every vault file's sorted relative
     *  path + mtime + len. A plain mtime check on the vault
     *  root missed edits and additions inside existing
     *  subdirectories, same-timestamp or backdated changes, and
     *  store-path switches; the fingerprint catches all of
     *  them. The cabinet index file itself is excluded from
     *  the walk so persisting never self-invalidates. An index
     *  saved without a fingerprint (pre-fix) counts as stale
     *  and rebuilds once. */
    private fun sourceFingerprint(storeDir: File): String {
        val sb = StringBuilder()
        try {
            val storeF = NovaStore.currentFile()
            sb.append("store:").append(storeF?.absolutePath ?: "")
                .append('|').append(storeF?.lastModified() ?: -1L)
                .append('|').append(storeF?.length() ?: -1L).append('\n')
        } catch (_: Exception) { sb.append("store:err\n") }
        try {
            val bf = File("/sdcard/Nova/brain/memory.json")
            sb.append("brain:")
                .append(if (bf.isFile) bf.lastModified().toString() + "|" + bf.length()
                        else "absent")
                .append('\n')
        } catch (_: Exception) { sb.append("brain:err\n") }
        try {
            val vd = NovaMemoryVault.rootDir(storeDir)
            val idxAbs = try { indexFile(storeDir).absolutePath } catch (_: Exception) { null }
            if (vd.isDirectory) {
                val entries = mutableListOf<String>()
                vd.walkTopDown().forEach { f ->
                    if (f.isFile && f.absolutePath != idxAbs) {
                        entries.add(f.relativeTo(vd).path + "|" +
                            f.lastModified() + "|" + f.length())
                    }
                }
                entries.sort()
                for (e in entries) sb.append("vault:").append(e).append('\n')
            }
        } catch (_: Exception) { sb.append("vault:err\n") }
        return sb.toString()
    }

    private fun indexStale(storeDir: File, saved: JSONObject): Boolean {
        val fp = saved.optString("sourceFp", "")
        if (fp.isEmpty()) return true
        return fp != sourceFingerprint(storeDir)
    }

    /** The saved index when fresh, else one rebuild + persist
     *  (the save-once list: callers read this instead of
     *  rebuilding on every open). Fail-open to a fresh build. */
    fun freshIndex(storeDir: File, root: JSONObject): JSONObject {
        val saved = loadIndex(storeDir)
        if (saved != null && !indexStale(storeDir, saved)) return saved
        val built = buildIndex(storeDir, root)
        persistIndex(storeDir, built)
        return built
    }

    // ---------- lookup: scan-then-open ----------

    /** The scan half of the pinpoint rule: L0/L1 lines only,
     *  no body is opened. Newest first within a section-less
     *  search; section order breaks ties. */
    fun scan(index: JSONObject, query: String): List<Node> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return nodesOf(index)
            .filter { n ->
                val hay = (n.l0 + "\n" + n.l1).lowercase()
                words.all { it in hay }
            }
            .sortedWith(
                compareByDescending<Node> { it.changed }
                    .thenBy { SECTIONS.indexOf(it.section) }
            )
    }

    /**
     * The open half: exactly one body, the hit's, resolved
     * from its L2 address. Returns the body text, or null
     * when the address no longer resolves (the index is
     * rebuilt at startup; a stale address reads as absent,
     * never as a guess).
     */
    fun openNode(storeDir: File, root: JSONObject, node: Node): String? {
        val l2 = node.l2
        return try {
            when {
                l2.startsWith("vault:") -> {
                    val f = File(NovaMemoryVault.rootDir(storeDir), l2.removePrefix("vault:"))
                    if (f.isFile) f.readText(Charsets.UTF_8) else null
                }
                l2.startsWith("store:") -> openStoreAddress(root, storeDir, l2.removePrefix("store:"))
                l2.startsWith("brain:") -> openBrainAddress(l2)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun openBrainAddress(l2: String): String? {
        val spec = l2.removePrefix("brain:")
        if (!spec.startsWith("memory.json#")) return null
        val root = JSONObject(File("/sdcard/Nova/brain/memory.json").readText(Charsets.UTF_8))
        val frag = spec.removePrefix("memory.json#")
        return when {
            frag.startsWith("fact:") -> {
                val rec = root.optJSONObject("facts")?.optJSONObject(frag.removePrefix("fact:")) ?: return null
                val v = rec.opt("value")
                val body = if (v is String) v else v?.toString() ?: ""
                listOf(body, rec.optString("evidence", ""), rec.optString("ts", "")).filter { it.isNotEmpty() }.joinToString("\n")
            }
            frag.startsWith("experience:") -> {
                val i = frag.removePrefix("experience:").toIntOrNull() ?: return null
                val rec = root.optJSONArray("experience")?.optJSONObject(i) ?: return null
                listOf(rec.optString("task", ""), rec.optString("outcome", ""), rec.optString("lesson", ""), rec.optString("evidence", ""), rec.optString("what", ""))
                    .filter { it.isNotEmpty() }.joinToString("\n")
            }
            else -> null
        }
    }

    private fun openStoreAddress(root: JSONObject, storeDir: File, addr: String): String? {
        val parts = addr.split("/")
        if (parts.isEmpty()) return null
        return when (parts[0]) {
            "memories", "goals", "people", "chats" -> {
                val arr = root.optJSONArray(parts[0]) ?: return null
                val id = parts.getOrNull(1) ?: return null
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") == id) {
                        return if (parts[0] == "chats") {
                            rec.optString("title", "").ifEmpty { rec.optString("text", "") }
                        } else {
                            rec.optString("text", "")
                        }
                    }
                }
                null
            }
            "journal", NovaWatchdogLog.STORE_KEY -> {
                val arr = root.optJSONArray(parts[0]) ?: return null
                val idx = parts.getOrNull(2)?.toIntOrNull() ?: return null
                val e = arr.optJSONObject(idx) ?: return null
                if (parts[0] == "journal") e.optString("text", "") else e.optString("line", "")
            }
            "snapshots" -> {
                val ts = parts.getOrNull(1)?.toLongOrNull() ?: return null
                NovaStore.snapshotBodyIn(storeDir, ts)
            }
            "laws" -> {
                val id = parts.getOrNull(1) ?: return null
                NovaLawsRegistry.liveText(root, id)
            }
            NovaInHandCabinet.REGISTRY_KEY -> {
                val arr = root.optJSONArray(parts[0]) ?: return null
                val id = parts.getOrNull(1) ?: return null
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") == id) return rec.toString()
                }
                null
            }
            NovaStudyRoads.GAPS_KEY -> {
                val arr = root.optJSONArray(parts[0]) ?: return null
                val id = parts.getOrNull(1) ?: return null
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") == id) return rec.optString("problem", "")
                }
                null
            }
            else -> null
        }
    }

    // ---------- his hand: the doors ----------

    /** The one cull guard: his entries are never culled —
     *  not by the learning pass, not by a prune, not by a
     *  reconcile. Every cull consults this. */
    fun cullable(node: Node): Boolean = node.hand != HAND_HIS

    /** The same guard over a raw record (the store shape). */
    fun cullableRecord(rec: JSONObject): Boolean = handOf(rec) != HAND_HIS

    /**
     * Write HIS OWN entry into a section. Lands in the
     * section's own store with hand = "his" and the creator
     * stamp; memory-family entries render their vault note
     * in the same pass (the vault is the body). Returns the
     * node as filed, or null when the section takes no
     * written entries.
     *
     * EVERY section takes his written entry (the law-book
     * build, owner 2026-11-26: "I want to add to all laws
     * and memories"). The rollback section takes it as a
     * note in the vault standing with the saves — never a
     * save itself (saves are born from the store alone).
     * The laws section rides this same door: this data
     * door is the registry's birth, unchanged.
     */
    fun hisWrite(
        storeDir: File, root: JSONObject, section: String,
        title: String, text: String, now: Long
    ): Node? {
        val id = novaNewId()
        when (section) {
            "memory", "goals", "people" -> {
                val arrayKey = when (section) {
                    "memory" -> "memories"
                    "goals" -> "goals"
                    else -> "people"
                }
                val arr = root.optJSONArray(arrayKey) ?: JSONArray().also { root.put(arrayKey, it) }
                val rec = JSONObject()
                    .put("id", id)
                    .put("text", text)
                    .put("ts", now)
                    .put("hand", HAND_HIS)
                    .put("source", "cabinet-door")
                    .put("creator", CREATOR)
                if (section == "people" && title.isNotEmpty()) rec.put("name", title)
                arr.put(rec)
                try {
                    if (section == "people") NovaMemoryVault.writePersonNote(storeDir, rec)
                    else NovaMemoryVault.writeRecordNote(storeDir, rec, section)
                } catch (e: Exception) {
                    // The store record stands; reconcile re-renders.
                }
                return nodeOf(root, section, id)
            }
            "laws" -> {
                return NovaLawsRegistry.hisWriteLaw(root, id, title, text, now)?.let {
                    nodeOf(root, "laws", it)
                }
            }
            "journey", "memorylog" -> {
                val arr = root.optJSONArray("journal") ?: JSONArray().also { root.put("journal", it) }
                arr.put(
                    JSONObject()
                        .put("ts", now)
                        .put("kind", "owner")
                        .put("stage", "cabinet")
                        .put("text", text)
                        .put("hand", HAND_HIS)
                        .put("creator", CREATOR)
                )
                return Node(
                    id = "$section-$now-${arr.length() - 1}", section = section,
                    l0 = tierL0(text, null), l1 = tierL1(text, null),
                    l2 = "store:journal/$now/${arr.length() - 1}",
                    hand = HAND_HIS, created = now, changed = now,
                    links = emptyList(), pinned = false
                )
            }
            "watchdog" -> {
                val arr = root.optJSONArray(NovaWatchdogLog.STORE_KEY)
                    ?: JSONArray().also { root.put(NovaWatchdogLog.STORE_KEY, it) }
                arr.put(
                    JSONObject()
                        .put("ts", now)
                        .put("kind", "owner")
                        .put("line", text)
                        .put("hand", HAND_HIS)
                        .put("creator", CREATOR)
                )
                return Node(
                    id = "watchdog-$now-${arr.length() - 1}", section = "watchdog",
                    l0 = tierL0(text, null), l1 = tierL1(text, null),
                    l2 = "store:${NovaWatchdogLog.STORE_KEY}/$now/${arr.length() - 1}",
                    hand = HAND_HIS, created = now, changed = now,
                    links = emptyList(), pinned = false
                )
            }
            "knowledge" -> {
                return hisKnowledgeWrite(storeDir, title, text, now)
            }
            "chats" -> {
                // BUILD 94: the chats section takes his
                // written entries like every other category
                // (the four doors stand on every category).
                val arr = root.optJSONArray("chats") ?: JSONArray().also { root.put("chats", it) }
                arr.put(
                    JSONObject()
                        .put("id", id)
                        .put("title", title)
                        .put("text", text)
                        .put("ts", now)
                        .put("hand", HAND_HIS)
                        .put("source", "cabinet-door")
                        .put("creator", CREATOR)
                )
                return Node(
                    id = id, section = "chats",
                    l0 = tierL0(if (title.isNotEmpty()) title else text, null),
                    l1 = tierL1(text, null),
                    l2 = "store:chats/$id",
                    hand = HAND_HIS, created = now, changed = now,
                    links = emptyList(), pinned = false
                )
            }
            "lessons", "library" -> {
                // BUILD 94: his own lesson / library entry,
                // filed as a vault note of the section's own
                // kind through the vault's standing filing
                // door — the note is the entry, as everywhere
                // in the vault-backed sections. The note's
                // source is his word ("owner:cabinet-door") —
                // the convention by which the index knows its
                // hand (the law-book build's port, owner
                // 2026-11-26), so the entry stands under his
                // hand and the cull guard protects it.
                val kind = if (section == "lessons") "lesson" else "library"
                val ledger = if (section == "lessons") "cabinetLessons" else "cabinetLibrary"
                val label = title.ifEmpty { NovaCabinet.derivedL0(text) }
                val state = NovaVaultNotes.stateJson(storeDir)
                val filed = NovaVaultNotes.fileNote(
                    storeDir, state, ledger, section, "",
                    id, kind, label, label, "", "owner:cabinet-door", text, now
                )
                NovaVaultNotes.saveStateJson(storeDir, state)
                NovaMemoryVault.refreshIndex(storeDir)
                if (filed.outcome == NovaVaultNotes.Outcome.EDIT_KEPT) return null
                return nodeOf(storeDir, root, section, id)
            }
            "inhand" -> {
                // BUILD 94: adding an in-hand entry is
                // registering a file he names — the title is
                // its label, the body its path on the phone.
                // The registry's own shape rules: a real file,
                // fingerprinted at the door.
                val f = File(text)
                if (f.isFile) {
                    val fp = NovaInHandCabinet.fingerprintOfFile(f) ?: return null
                    val newId = NovaInHandCabinet.registerPull(
                        root, title.ifEmpty { f.name }, f.absolutePath, fp, "", now
                    )
                    if (newId.isEmpty()) return null
                    return nodeOf(storeDir, root, "inhand", newId)
                }
                // The law-book build's port (owner
                // 2026-11-26): a written entry that names no
                // file is his note in the registry — it
                // carries no fingerprint, because it holds
                // no file.
                val arr = root.optJSONArray(NovaInHandCabinet.REGISTRY_KEY)
                    ?: JSONArray().also { root.put(NovaInHandCabinet.REGISTRY_KEY, it) }
                arr.put(
                    JSONObject()
                        .put("id", id)
                        .put("label", title.ifEmpty { NovaCabinet.derivedL0(text) })
                        .put("path", "")
                        .put("note", text)
                        .put("ts", now)
                        .put("changed", now)
                        .put("hand", HAND_HIS)
                        .put("source", "cabinet-door")
                        .put("creator", CREATOR)
                )
                return nodeOf(root, "inhand", id)
            }
            "rollback" -> return hisVaultKindWrite(storeDir, "rollback", "rollback", title, text, now)
            "gaps" -> {
                val gap = NovaStudyRoads.addGap(root, text, "owner", now, HAND_HIS) ?: return null
                return nodeOf(root, "gaps", gap)
            }
            else -> return null
        }
    }

    /** His own entry in a vault-kind section (the
     *  rollback section rides this door — the law-book
     *  build, owner 2026-11-26): a record note in the
     *  kind's own folder, its source his word ("owner:…")
     *  — the convention by which the index knows its hand,
     *  so the cull guard protects it like every entry of
     *  his. A written entry in the rollback section is his
     *  note standing with the saves, never a save itself.
     *  Returns the node as the index will carry it. */
    private fun hisVaultKindWrite(
        storeDir: File, section: String, kind: String,
        title: String, text: String, now: Long
    ): Node? {
        val id = novaNewId()
        val rec = JSONObject()
            .put("id", id)
            .put("text", text)
            .put("ts", now)
            .put("hand", HAND_HIS)
            .put("source", "owner:cabinet-door")
            .put("creator", CREATOR)
        if (title.isNotEmpty()) NovaCabinet.stampLabels(rec, title, null)
        val f = try {
            NovaMemoryVault.writeRecordNote(storeDir, rec, kind)
        } catch (e: Exception) {
            null
        } ?: return null
        val scanned = try {
            NovaMemoryVault.scanKind(storeDir, kind).firstOrNull { it.props["id"] == id }
        } catch (e: Exception) {
            null
        }
        val rel = scanned?.relPath ?: f.relativeTo(NovaMemoryVault.rootDir(storeDir)).path
        return Node(
            id = scanned?.id ?: id, section = section,
            l0 = NovaCabinet.l0Of(rec), l1 = tierL1(text, null),
            l2 = "vault:$rel",
            hand = HAND_HIS, created = now, changed = now,
            links = emptyList(), pinned = false
        )
    }

    /**
     * Edit an entry by HIS hand. The edit stamps the entry
     * with his hand — an entry he edited is an entry of his,
     * and the cull guard protects it from then on. Laws are
     * edited only through the registry's redo (his version
     * becomes the version of record in the same act).
     */
    fun hisEdit(
        storeDir: File, root: JSONObject, node: Node,
        newText: String, now: Long
    ): Boolean {
        when (node.section) {
            "memory", "goals", "people" -> {
                val arrayKey = when (node.section) {
                    "memory" -> "memories"
                    "goals" -> "goals"
                    else -> "people"
                }
                val arr = root.optJSONArray(arrayKey) ?: return false
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") != node.id) continue
                    rec.put("text", newText)
                    rec.put("changed", now)
                    rec.put("hand", HAND_HIS)
                    NovaCabinet.stampLabels(rec, NovaCabinet.derivedL0(newText), null)
                    try {
                        if (node.section == "people") NovaMemoryVault.writePersonNote(storeDir, rec)
                        else NovaMemoryVault.writeRecordNote(storeDir, rec, node.section)
                    } catch (e: Exception) {
                    }
                    return true
                }
                return false
            }
            "laws" -> return NovaLawsRegistry.hisRedo(root, node.id, newText, now)
            "knowledge" -> return hisKnowledgeEdit(storeDir, node, newText, now)
            "gaps" -> return NovaStudyRoads.editGap(root, node.id, newText, now)
            "chats" -> {
                // BUILD 94: everything in the cabinet is an
                // option to edit — a chat entry's text is his
                // to rewrite, stamped with his hand.
                val arr = root.optJSONArray("chats") ?: return false
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") != node.id) continue
                    rec.put("text", newText)
                    rec.put("changed", now)
                    rec.put("hand", HAND_HIS)
                    return true
                }
                return false
            }
            "journey", "memorylog" -> {
                // BUILD 94: a log line is an entry like any
                // other — his edit rewrites the line in the
                // ring, named by index + stamp as the delete
                // door names it, and stamps his hand on it.
                val parts = node.id.split("-")
                val ts = parts.getOrNull(1)?.toLongOrNull() ?: return false
                val idx = parts.getOrNull(2)?.toIntOrNull() ?: return false
                val arr = root.optJSONArray("journal") ?: return false
                val e = arr.optJSONObject(idx) ?: return false
                if (e.optLong("ts", 0L) != ts) return false
                e.put("text", newText)
                e.put("hand", HAND_HIS)
                e.put("changed", now)
                return true
            }
            "watchdog" -> {
                val parts = node.id.split("-")
                val ts = parts.getOrNull(1)?.toLongOrNull() ?: return false
                val idx = parts.getOrNull(2)?.toIntOrNull() ?: return false
                val arr = root.optJSONArray(NovaWatchdogLog.STORE_KEY) ?: return false
                val e = arr.optJSONObject(idx) ?: return false
                if (e.optLong("ts", 0L) != ts) return false
                e.put("line", newText)
                e.put("hand", HAND_HIS)
                e.put("changed", now)
                return true
            }
            "lessons", "library" -> return editVaultNoteBody(storeDir, node, newText)
            "inhand" -> {
                // BUILD 94: a held file's edit is its label
                // (the fingerprint is the file's own truth
                // and is never edited by hand).
                val arr = root.optJSONArray(NovaInHandCabinet.REGISTRY_KEY) ?: return false
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") != node.id) continue
                    rec.put("label", newText)
                    rec.put("changed", now)
                    rec.put("hand", HAND_HIS)
                    return true
                }
                return false
            }
            else -> return false
        }
    }

    /**
     * BUILD 94: his edit of a vault-backed entry (lessons,
     * library) — the note's BODY is rewritten with his
     * words, in place: the frontmatter stands as the note
     * carries it, with only the label lines (l0 / l1 /
     * lsrc) refreshed from his text, so the note stays
     * self-consistent and every other filer's ledger then
     * reads his edit as an owner edit and keeps it (the
     * EDIT_KEPT rule working for him, as designed).
     */
    private fun editVaultNoteBody(storeDir: File, node: Node, newText: String): Boolean {
        if (!node.l2.startsWith("vault:")) return false
        val f = File(NovaMemoryVault.rootDir(storeDir), node.l2.removePrefix("vault:"))
        if (!f.isFile) return false
        val raw = try { f.readText(Charsets.UTF_8) } catch (e: Exception) { return false }
        if (NovaMemoryVault.parseNote(raw) == null) return false
        // Work on the RAW frontmatter lines: every line the
        // edit does not touch stands byte-for-byte as the
        // note carries it; only l0 / l1 / lsrc are rewritten.
        val t = raw.replace("\r\n", "\n")
        val close = t.indexOf("\n---\n", 3)
        if (close < 0) return false
        val fmLines = t.substring(4, close + 1).lines().filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var sawL0 = false
        var sawLsrc = false
        for (line in fmLines) {
            val key = line.substringBefore(':').trim()
            when (key) {
                "l0" -> { out.add("l0: " + NovaMemoryVault.yamlQuote(NovaCabinet.derivedL0(newText))); sawL0 = true }
                "l1" -> out.add("l1: " + NovaMemoryVault.yamlQuote(newText.take(NovaCabinet.L1_CAP)))
                "lsrc" -> { out.add("lsrc: " + NovaMemoryVault.yamlQuote(NovaSkills.sha256Hex(newText))); sawLsrc = true }
                else -> out.add(line)
            }
        }
        if (!sawL0) out.add("l0: " + NovaMemoryVault.yamlQuote(NovaCabinet.derivedL0(newText)))
        if (!sawLsrc) out.add("lsrc: " + NovaMemoryVault.yamlQuote(NovaSkills.sha256Hex(newText)))
        val sb = StringBuilder("---\n")
        for (line in out) sb.append(line).append('\n')
        sb.append("---\n").append(newText)
        return try {
            f.writeText(sb.toString(), Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Delete an entry by HIS hand — his hand alone deletes
     * from the cabinet's entry sections. (Log lines are the
     * record of what happened; their delete doors live in
     * NovaCabinetRecords, per line, as the watchdog's always
     * have.)
     */
    fun hisDelete(storeDir: File, root: JSONObject, node: Node, now: Long = System.currentTimeMillis()): Boolean {
        when (node.section) {
            "memory", "goals", "people" -> {
                val arrayKey = when (node.section) {
                    "memory" -> "memories"
                    "goals" -> "goals"
                    else -> "people"
                }
                val arr = root.optJSONArray(arrayKey) ?: return false
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") != node.id) continue
                    arr.remove(i)
                    try {
                        val kind = node.section
                        val f = findVaultNote(storeDir, kind, node.id)
                        f?.delete()
                    } catch (e: Exception) {
                    }
                    return true
                }
                return false
            }
            "laws" -> return NovaLawsRegistry.removeLaw(root, node.id, now)
            "chats" -> {
                // BUILD 94: a chat entry deletes like every
                // other store entry — his hand alone.
                val arr = root.optJSONArray("chats") ?: return false
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("id", "") != node.id) continue
                    arr.remove(i)
                    return true
                }
                return false
            }
            "knowledge" -> return NovaLearn.forgetNote(storeDir, node.id, now) != null ||
                deleteVaultPath(storeDir, node.l2)
            "gaps" -> return NovaStudyRoads.removeGap(root, node.id)
            "inhand" -> return NovaInHandCabinet.drop(root, node.id)
            "lessons", "library" -> return deleteVaultPath(storeDir, node.l2)
            else -> return false
        }
    }

    /** His own knowledge entry, filed through the learn
     *  engine's own door: the source is his word (basis
     *  POINTED — he is handing her the material), the note
     *  carries source "owner:…" forever, which is how the
     *  index knows its hand. */
    private fun hisKnowledgeWrite(storeDir: File, title: String, text: String, now: Long): Node? {
        val source = "owner:" + novaNewId()
        val outcome = try {
            NovaLearn.fileDistillation(
                storeDir, source, title, "", text, text,
                null, false, NovaLearn.Basis.POINTED, now
            )
        } catch (e: Exception) {
            return null
        }
        if (outcome == NovaLearn.FileOutcome.NO_VAULT) return null
        val note = NovaLearn.noteForSource(storeDir, NovaLearn.sourceIdOf(source)) ?: return null
        return Node(
            id = note.id, section = "knowledge",
            l0 = note.l0.ifEmpty { tierL0(text, null) },
            l1 = note.l1.ifEmpty { tierL1(text, null) },
            l2 = "vault:${note.relPath}",
            hand = HAND_HIS, created = now, changed = now,
            links = emptyList(), pinned = false
        )
    }

    /** His edit of a knowledge note, through the same door:
     *  the learn engine's update path lands his body in
     *  place (and its OWNER_EDIT_KEPT rule then protects
     *  his text from her re-distillation, as everywhere). */
    private fun hisKnowledgeEdit(storeDir: File, node: Node, newText: String, now: Long): Boolean {
        val note = NovaLearn.noteById(storeDir, node.id) ?: return false
        val source = note.props["source"] ?: return false
        val outcome = try {
            NovaLearn.fileDistillation(
                storeDir, source, note.l0, note.l1, newText, newText,
                note.pack, false, NovaLearn.Basis.POINTED, now
            )
        } catch (e: Exception) {
            return false
        }
        return outcome == NovaLearn.FileOutcome.UPDATED ||
            outcome == NovaLearn.FileOutcome.FILED ||
            outcome == NovaLearn.FileOutcome.OWNER_EDIT_KEPT
    }

    private fun findVaultNote(storeDir: File, kind: String, id: String): File? {
        val dir = File(NovaMemoryVault.rootDir(storeDir), when (kind) {
            "memory" -> "memories"
            "goals" -> "goals"
            "people" -> "people"
            else -> kind
        })
        val files = dir.listFiles() ?: return null
        return files.firstOrNull { it.name.contains(id.takeLast(8)) }
    }

    private fun deleteVaultPath(storeDir: File, l2: String): Boolean {
        if (!l2.startsWith("vault:")) return false
        val f = File(NovaMemoryVault.rootDir(storeDir), l2.removePrefix("vault:"))
        return f.isFile && f.delete()
    }

    /** One node by section + id, freshly built from the live
     *  stores (the doors' return shape). */
    fun nodeOf(storeDir: File, root: JSONObject, section: String, id: String): Node? {
        val index = buildIndex(storeDir, root)
        return nodesOf(index).firstOrNull { it.section == section && it.id == id }
    }

    fun nodeOf(root: JSONObject, section: String, id: String): Node? {
        // Store-only sections resolve without a store dir.
        val nodes = when (section) {
            "memory" -> storeArrayNodes(root, "memories", "memory")
            "goals" -> storeArrayNodes(root, "goals", "goals")
            "people" -> storeArrayNodes(root, "people", "people")
            "chats" -> storeArrayNodes(root, "chats", "chats")
            "laws" -> NovaLawsRegistry.nodes(root)
            "inhand" -> registryNodes(root, NovaInHandCabinet.REGISTRY_KEY, "inhand", "label")
            "gaps" -> registryNodes(root, NovaStudyRoads.GAPS_KEY, "gaps", "problem")
            else -> emptyList()
        }
        return nodes.firstOrNull { it.id == id }
    }

    // ---------- migration ----------

    data class SourceCount(val source: String, val before: Int, val after: Int)

    private fun countSource(storeDir: File, root: JSONObject, source: String): Int {
        return when (source) {
            "memories" -> root.optJSONArray("memories")?.length() ?: 0
            "goals" -> root.optJSONArray("goals")?.length() ?: 0
            "people" -> root.optJSONArray("people")?.length() ?: 0
            "chats" -> root.optJSONArray("chats")?.length() ?: 0
            "laws" -> NovaLawsRegistry.laws(root).size
            "journal" -> root.optJSONArray("journal")?.length() ?: 0
            "watchdog" -> root.optJSONArray(NovaWatchdogLog.STORE_KEY)?.length() ?: 0
            "rollback" -> try {
                NovaStore.snapshotsIn(storeDir).size +
                    NovaMemoryVault.scanKind(storeDir, "rollback").size
            } catch (e: Exception) { 0 }
            "lessons" -> try { NovaMemoryVault.scanKind(storeDir, "lesson").size } catch (e: Exception) { 0 }
            "knowledge" -> try { NovaLearn.allNotes(storeDir).size } catch (e: Exception) { 0 }
            "library" -> try {
                NovaMemoryVault.scanKind(storeDir, "library").size +
                    NovaMemoryVault.scanKind(storeDir, "governing").size +
                    NovaMemoryVault.scanKind(storeDir, "rewrite").size
            } catch (e: Exception) { 0 }
            "inhand" -> root.optJSONArray(NovaInHandCabinet.REGISTRY_KEY)?.length() ?: 0
            "gaps" -> root.optJSONArray(NovaStudyRoads.GAPS_KEY)?.length() ?: 0
            else -> 0
        }
    }

    val MIGRATION_SOURCES: List<String> = listOf(
        "memories", "goals", "people", "chats", "laws", "journal",
        "watchdog", "rollback", "lessons", "knowledge", "library",
        "inhand", "gaps"
    )

    /**
     * The migration: every existing store enumerated, given
     * a cabinet address, and re-homed under the one index —
     * counts matched before and after, per source. Nothing
     * moves house physically: the vault stays the body, the
     * store stays the ledger; what migrates is the ADDRESS —
     * after this pass every piece stands in the one index
     * and no store is reachable except through the cabinet.
     * The laws registry is seeded in the same pass (its
     * before-count is the registry's own, zero at birth).
     * Idempotent: a second pass changes nothing and counts
     * the same.
     */
    fun migrate(storeDir: File, root: JSONObject, now: Long): List<SourceCount> {
        val before = MIGRATION_SOURCES.associateWith { countSource(storeDir, root, it) }
        NovaLawsRegistry.seedIfEmpty(root, now)
        NovaLawsRegistry.tick(root, now)
        NovaLawsRegistry.renderLawNotes(storeDir, root)
        val index = buildIndex(storeDir, root)
        persistIndex(storeDir, index)
        val after = MIGRATION_SOURCES.associateWith { countSource(storeDir, root, it) }
        return MIGRATION_SOURCES.map { SourceCount(it, before[it] ?: 0, after[it] ?: 0) }
    }

    /** The counts the index itself carries for a migration
     *  report: nodes per section against the source counts. */
    fun indexCounts(index: JSONObject): Map<String, Int> {
        val counts = index.optJSONObject("counts") ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = counts.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = counts.optInt(k, 0)
        }
        return out
    }

    /**
     * Startup sync, the vault's own shape: on the loaded
     * store, seed + migrate once (the index absent), then
     * keep the index and the registry's timed reverts
     * current on every start. Fail-open — the cabinet
     * decorates startup; a failure never breaks it.
     */
    fun startupSync() {
        try {
            if (!NovaStore.isLoaded()) return
            val f = NovaStore.currentFile() ?: return
            val storeDir = f.parentFile ?: return
            val root = NovaStore.store()
            val now = System.currentTimeMillis()
            if (loadIndex(storeDir) == null) {
                migrate(storeDir, root, now)
            } else {
                NovaLawsRegistry.seedIfEmpty(root, now)
                NovaLawsRegistry.tick(root, now)
                NovaLawsRegistry.renderLawNotes(storeDir, root)
                freshIndex(storeDir, root)
            }
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Decoration discipline, as everywhere here.
        }
    }
}
