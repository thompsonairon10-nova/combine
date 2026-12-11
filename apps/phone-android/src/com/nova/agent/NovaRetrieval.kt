package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaRetrieval — vc97 Item 4 (owner order 2026-11-19 12:07 EST):
 * MEMORY FIRST. He watched the on-device agent rummage through
 * phone storage when asked to build something — "it didn't search
 * memory first". Her retrieval order is now law in code:
 *
 *   (1) MEMORY       — her NovaStore "memories" array + the
 *                      NovaJournal actions ring (things he
 *                      mentioned, prior work she recorded);
 *   (2) ARCHIVE      — her in-app archive under
 *                      <storeDir>/archive/: the error journal's
 *                      summary.json FIRST (Item 5: summaries are
 *                      what search reads — sample / newest /
 *                      where), then the snapshots index.json
 *                      (name / reason);
 *   (3) EXPORT_INDEX — <storeDir>/archive/exports.json
 *                      (name / holds / where it went), the index
 *                      she keeps "so it can still find them"
 *                      after the owner exports logs/snapshots
 *                      out to phone storage;
 *   (4) STORAGE      — the phone-storage walk, LAST, and only
 *                      ever reached through this seam.
 *
 * [resolve] is the pure staged core: it consults the stages in
 * charter order, stops at the first hit, and calls [probe] for
 * every stage it touches, so a host fixture can PROVE storage
 * was never touched when an earlier stage answered. The stage
 * implementations below are dir/store-based (no Android
 * Context), following the house fixture discipline.
 *
 * No behaviour change beyond ORDER anywhere this is wired: the
 * same hits, found earlier; storage untouched when an earlier
 * stage answers.
 *
 * vc108 (Mechanism 2 — session search completed, gaps G1–G6):
 * the ORDER above does not change. Inside stage 2 (ARCHIVE) the
 * scan now also covers, after the journal summary and the
 * snapshot index: her CONVERSATIONS (G1 — per chat: title →
 * structured summary → message text, newest 200 messages per
 * chat; a hit is a title + one-line excerpt + the chat id, and
 * the full conversation enters only by opening that chat) and
 * her tool RESULTS (G3 — the NovaToolRecord store: tool name +
 * one-line outcome + bounded excerpt, newest first; the full
 * output comes back only through [toolResultRead]). Every hit's
 * detail is capped at [DETAIL_CAP] chars with the ref carrying
 * the way to the full text (G4 — memory hits included; they
 * leaked full text before vc108). A memory-stage hit on a
 * demoted record (standing:false, vc108 Mechanism 1) re-promotes
 * it through NovaPermanentBudget. [alsoFound] is the probe-only
 * pass behind filesSearch's "also found in:" note (G5) — the
 * answering rule stays stop-at-first-hit.
 *
 * vc116 (the cabinet — tiered retrieval): the ORDER above
 * still does not change, and neither do the caps. What changes
 * is what each stage reads and what fills the 300 chars:
 * a MEMORY hit leads with the record's stored L0 label when
 * it carries a valid one (NovaCabinet); the CONVERSATIONS
 * scan's first pass matches title + L0 (a converted chat's
 * summary topic, a live chat's cabinet l0), its second pass
 * searches L1 (the summary object, extended to a live chat's
 * cabinet l1), and a hit on a chat that carries an L1 names
 * the new [chatSummaryRead] follow-up — the bounded overview
 * read, which for a converted chat also names the exported
 * file holding the full text (its L2). The RESULTS scan is
 * prefix-bounded: content match tests only the first
 * [RESULTS_PREFIX_CHARS] chars of a body, through
 * NovaToolRecord's header-only listing and prefix door; the
 * full body still comes only through [toolResultRead]. A
 * store with no labels is searched and rendered exactly as
 * vc108 rendered it.
 *
 * The vault (owner, 2026-11-22 — "That will be her home"):
 * the ORDER still does not change. When a migrated vault
 * stands for the storeDir (NovaMemoryVault), the MEMORY
 * stage's notes live in the vault: [vaultFirstMemoryStage]
 * answers from the vault's memory notes first — read fresh
 * from disk at lookup time, tier-first (L0 → L1 → body),
 * the shipped hit shape — and the store leg runs on a
 * vault miss. The CONVERSATIONS label passes read the
 * vault's chat-note labels through the overlay
 * ([vaultOverlay]) before the store's cabinet/summary
 * copies; message text still reads the store, and
 * [chatSummaryRead] serves a live chat's L1 from its
 * vault note first. The archive stage's other legs, the
 * export index and storage never moved. With no migrated
 * vault, every stage is the shipped behaviour byte for
 * byte. Scoped reads (the depth cap) call the vault's
 * doors directly; [resolve]'s full-chain walk is the
 * escalation, not the default.
 */
object NovaRetrieval {

    /** G4 grain bound: no stage hit's detail exceeds this many
     *  chars; the hit's ref names the way to the full text. */
    const val DETAIL_CAP: Int = 300

    /** G1 bound: message-text scan per chat (mirrors the owner's
     *  Search page, NovaScreens.searchInto). */
    const val CHAT_MESSAGE_SCAN: Int = 200

    /** G3 bound: how many of the newest tool records one scan
     *  examines, and the follow-up read's char bound (the
     *  read_text 16 KB mould). */
    const val RESULTS_SCAN_LIMIT: Int = 50
    const val FOLLOWUP_READ_CAP: Int = 16_384

    /** vc116 bound: the RESULTS scan's content match reads
     *  only this many leading chars of a record's body. A
     *  match deeper in a large body is found by the follow-up
     *  read ([toolResultRead], full body), not by the scan —
     *  the named trade for a scan that stays cheap. */
    const val RESULTS_PREFIX_CHARS: Int = 4_096

    /**
     * Cap one hit detail at [DETAIL_CAP] chars (G4). A capped
     * detail ends with the ref marker naming the way to the
     * full text, so the truncation is never silent. A detail
     * already within the cap is returned byte-identical.
     */
    fun capDetail(detail: String, ref: String = ""): String {
        if (detail.length <= DETAIL_CAP) return detail
        val marker = if (ref.isNotEmpty()) " … [full text on file — ref: $ref]" else " …"
        val keep = (DETAIL_CAP - marker.length).coerceAtLeast(0)
        return detail.take(keep) + marker
    }

    /** The charter order. Declaration order IS the law —
     *  [resolve] walks Stage.values() in exactly this order. */
    enum class Stage { MEMORY, ARCHIVE, EXPORT_INDEX, STORAGE }

    /** One staged hit: which stage answered, a one-line title,
     *  a plain detail line, and a ref (a memory id, a snapshot
     *  id, an export's relative path, or a storage path). */
    data class Hit(val stage: Stage, val title: String, val detail: String, val ref: String = "")

    /**
     * Pure staged resolve: consult [stages] in charter order
     * (MEMORY → ARCHIVE → EXPORT_INDEX → STORAGE), stop at the
     * first non-null hit, and call [probe] once per stage
     * touched, in the order touched. A stage with no
     * implementation in the map is still probed (it was
     * consulted; it simply cannot answer) and skipped. A stage
     * implementation that throws counts as a miss — a broken
     * stage never takes the lookup down, and never promotes
     * itself. A blank query resolves to null without touching
     * any stage.
     */
    fun resolve(
        query: String,
        stages: Map<Stage, (String) -> Hit?>,
        probe: (Stage) -> Unit = {}
    ): Hit? {
        val q = query.trim()
        if (q.isEmpty()) return null
        for (stage in Stage.values()) {
            probe(stage)
            val fn = stages[stage] ?: continue
            val hit = try {
                fn(q)
            } catch (e: Exception) {
                null
            }
            // G4: the grain cap is enforced centrally, so no
            // stage — present or future — can leak a full text
            // through a hit detail.
            if (hit != null) return hit.copy(detail = capDetail(hit.detail, hit.ref))
        }
        return null
    }

    /**
     * G5 probe pass: consult the stages AFTER [answered] (the
     * stage that produced the answer) and collect (stage, title)
     * for each that would also have matched — titles only, no
     * details. Stop-at-first-hit stays the answering rule; this
     * pass only names the masking. A throwing stage is skipped,
     * exactly as in [resolve].
     */
    fun alsoFound(
        query: String,
        stages: Map<Stage, (String) -> Hit?>,
        answered: Stage
    ): List<Pair<Stage, String>> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val out = mutableListOf<Pair<Stage, String>>()
        for (stage in Stage.values()) {
            if (stage.ordinal <= answered.ordinal) continue
            val fn = stages[stage] ?: continue
            val hit = try {
                fn(q)
            } catch (e: Exception) {
                null
            }
            if (hit != null) out.add(stage to hit.title)
        }
        return out
    }

    /** The one-line also-found note (G5): stage names + titles
     *  only, never a second detail. Empty when nothing later
     *  matched. */
    fun alsoFoundNote(found: List<Pair<Stage, String>>): String {
        if (found.isEmpty()) return ""
        val parts = found.map { (stage, title) ->
            val where = when (stage) {
                Stage.MEMORY -> "memory"
                Stage.ARCHIVE -> "her in-app logs/snapshots"
                Stage.EXPORT_INDEX -> "the export index"
                Stage.STORAGE -> "phone storage"
            }
            "$where (“${title.take(80)}”)"
        }
        return "Also found in: ${parts.joinToString("; ")}."
    }

    // ---------- shared matching ----------

    private fun matches(haystack: String, needleLower: String): Boolean =
        haystack.isNotEmpty() && haystack.lowercase().contains(needleLower)

    /** Read a JSON file that may be an object wrapping an array
     *  under [arrayKey], a bare array, or missing/unparseable
     *  (→ null). The archive writers of record (W1/W2/W3) write
     *  the wrapped-object shape; the bare-array shape is accepted
     *  so a hand-rolled or older index still reads. */
    private fun readJsonArray(f: File, arrayKey: String): JSONArray? {
        if (!f.isFile) return null
        val body = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        return try {
            val t = body.trim()
            if (t.startsWith("[")) JSONArray(t)
            else JSONObject(t).optJSONArray(arrayKey)
        } catch (e: Exception) {
            null
        }
    }

    private fun readJsonObject(f: File): JSONObject? {
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    // ---------- MEMORY ----------

    /**
     * The MEMORY stage over explicit arrays (pure): substring
     * match (case-insensitive) over the NovaStore "memories"
     * array's text first — things he mentioned — then over the
     * NovaJournal actions ring's text — prior work she did.
     */
    fun memoryStage(memories: JSONArray?, actions: JSONArray?): (String) -> Hit? = mem@ { q ->
        val needle = q.lowercase()
        if (memories != null) {
            for (i in 0 until memories.length()) {
                val m = memories.optJSONObject(i) ?: continue
                val text = m.optString("text", "")
                if (matches(text, needle)) {
                    val id = m.optString("id", "")
                    // vc108 Mechanism 1 × 2: a demoted record
                    // (standing:false) surfaced by retrieval is
                    // re-promoted — use it and it stands again.
                    // The budget re-check happens at the next
                    // assembly; a failure here never takes the
                    // lookup down.
                    if (id.isNotEmpty() && m.has("standing") && !m.optBoolean("standing", true)) {
                        try {
                            NovaPermanentBudget.repromote(id)
                        } catch (e: Exception) {
                            // Re-promotion is a courtesy to the
                            // budget, never a lookup gate.
                        }
                    }
                    // vc116: a record carrying a stored VALID
                    // L0 label leads with it — the label fills
                    // the head of the 300 and the record's text
                    // fills the rest. No stored label (or a stale
                    // one — NovaCabinet.storedL0 reads both as
                    // absent) keeps vc108's exact detail form,
                    // byte for byte.
                    val storedL0 = try {
                        NovaCabinet.storedL0(m)
                    } catch (e: Exception) {
                        null
                    }
                    return@mem Hit(
                        Stage.MEMORY,
                        text.take(160),
                        // G4: capped like every hit (this detail
                        // was the memory's FULL text before vc108).
                        capDetail(
                            if (storedL0 != null) "In her memory: $storedL0 — $text"
                            else "In her memory: $text",
                            id
                        ),
                        id
                    )
                }
            }
        }
        if (actions != null) {
            // Newest first: the actions ring is newest-last, and
            // the most recent matching action is the useful one.
            for (i in actions.length() - 1 downTo 0) {
                val a = actions.optJSONObject(i) ?: continue
                val text = a.optString("text", "")
                if (matches(text, needle)) {
                    return@mem Hit(
                        Stage.MEMORY,
                        text.take(160),
                        capDetail("In her action history: $text"),
                        ""
                    )
                }
            }
        }
        null
    }

    /** MEMORY stage read from the store FILE in [storeDir]
     *  (dir-based — the host-fixture seam, and the fallback when
     *  the live store is not loaded). NOTE (named deviation,
     *  W4 report): NovaStore exposes the live root through
     *  store()/root() and the journal through NovaJournal, but
     *  has no public accessor handing out the store DIRECTORY;
     *  [liveStages] therefore takes the directory from
     *  NovaStore.currentFile() and this file-based variant is
     *  what [productionStages] builds, so fixture and production
     *  run the identical code. */
    fun memoryStageFromStoreFile(storeDir: File): (String) -> Hit? {
        val root = readJsonObject(File(storeDir, NovaStore.STORE_FILE))
        return memoryStage(root?.optJSONArray("memories"), root?.optJSONArray("actions"))
    }

    // ---------- ARCHIVE ----------

    /**
     * The ARCHIVE stage over <storeDir>/archive/ (dir-based):
     * the error journal's summary.json FIRST (Item 5 — summaries
     * are what search reads: sample / newest / where, plus the
     * key), then the snapshots index.json (name / reason, plus
     * the id), then — vc117 — her held repos (the repos index:
     * name / host / verdictLine / holds, plus the slug), then
     * — vc108 G1/G3 — her conversations and her tool results.
     * A hit here is something she still holds in-app.
     */
    fun archiveStage(storeDir: File): (String) -> Hit? = arc@ { q ->
        journalSnapshotStage(storeDir)(q)?.let { return@arc it }
        reposStage(storeDir)(q)?.let { return@arc it }
        chatsStageFromStoreFile(storeDir, vaultOverlay(storeDir))(q)?.let { return@arc it }
        resultsStage(storeDir)(q)?.let { return@arc it }
        null
    }

    /** The vault lane's conversations overlay for
     *  [storeDir]: the chat notes' (l0, l1) when a migrated
     *  vault stands there, an empty map otherwise — so the
     *  label passes read the vault first and the store's
     *  copies whenever there is no vault. */
    fun vaultOverlay(storeDir: File): Map<String, Pair<String, String>> =
        if (NovaMemoryVault.isMigrated(storeDir)) NovaMemoryVault.chatLabelsFromVault(storeDir)
        else emptyMap()

    /** The MEMORY stage, vault-first (the vault lane):
     *  when a migrated vault stands for [storeDir], its
     *  notes answer first; the shipped store-file leg runs
     *  on a vault miss — it also covers records written
     *  in-app since the last vault sync, and the actions
     *  ring, which never moved. No vault → the shipped leg
     *  alone, byte for byte. */
    fun vaultFirstMemoryStage(storeDir: File): (String) -> Hit? {
        val fallback = memoryStageFromStoreFile(storeDir)
        return { q ->
            val hit = if (NovaMemoryVault.isMigrated(storeDir)) {
                NovaMemoryVault.memoryStageFromVault(storeDir)(q)
            } else {
                null
            }
            // LEARN (build 65 freeze): learned knowledge is
            // memory-tier material — the vault's memory
            // notes answer first, her learned knowledge
            // next, the shipped store leg on a miss of both.
            // Reachable ONLY through NovaRetrieval.resolve —
            // the turn gate governs when this runs at all.
            val learned = if (hit == null && NovaMemoryVault.isMigrated(storeDir)) {
                NovaLearn.knowledgeStage(storeDir)(q)
            } else {
                null
            }
            hit ?: learned ?: fallback(q)
        }
    }

    /** The journal-summary + snapshot-index leg of ARCHIVE —
     *  the stage's original vc97 shape, kept separable so the
     *  live stage map can slot the LIVE chat store between the
     *  file legs and the results leg. */
    fun journalSnapshotStage(storeDir: File): (String) -> Hit? = arc@ { q ->
        val needle = q.lowercase()
        val archiveDir = File(storeDir, "archive")
        // 1) Journal summary first.
        val summary = readJsonArray(File(archiveDir, "journal/summary.json"), "entries")
            ?: readJsonArray(File(archiveDir, "journal/summary.json"), "failures")
        if (summary != null) {
            for (i in 0 until summary.length()) {
                val e = summary.optJSONObject(i) ?: continue
                val where = e.optString("where", "")
                val sample = e.optString("sample", "")
                val newest = e.optString("newest", "")
                val key = e.optString("key", "")
                if (matches(where, needle) || matches(sample, needle) ||
                    matches(newest, needle) || matches(key, needle)
                ) {
                    val count = e.optLong("count", 0)
                    return@arc Hit(
                        Stage.ARCHIVE,
                        (if (where.isNotEmpty()) where else sample).take(160),
                        "In her error journal summary: $sample" +
                            (if (count > 0) " (seen $count time${if (count == 1L) "" else "s"})" else "") +
                            // G4: the key rides the detail so the
                            // bounded journal-detail follow-up read
                            // (NovaErrorJournal.detail) is reachable
                            // from this hit.
                            (if (key.isNotEmpty()) " [journal key: $key]" else ""),
                        "journal/summary.json"
                    )
                }
            }
        }
        // 2) Snapshot index.
        val index = readJsonArray(File(archiveDir, "snapshots/index.json"), "entries")
        if (index != null) {
            for (i in 0 until index.length()) {
                val e = index.optJSONObject(i) ?: continue
                val name = e.optString("name", "")
                val reason = e.optString("reason", "")
                val id = e.optString("id", "")
                if (matches(name, needle) || matches(reason, needle) || matches(id, needle)) {
                    return@arc Hit(
                        Stage.ARCHIVE,
                        name.take(160),
                        "In her snapshots: $name — $reason",
                        id
                    )
                }
            }
        }
        null
    }

    // ---------- ARCHIVE leg: REPOS (vc117) ----------

    /**
     * The REPOS scan (vc117) over the repos index
     * (NovaArchive.repoEntries — <storeDir>/archive/repos.json,
     * the intake bookkeeping of record): substring match
     * (case-insensitive, the house [matches] idiom) over each
     * held repo's name / host / verdictLine / holds. The hit
     * is the repo's name, its verdict line + what it holds as
     * the detail (capped at [DETAIL_CAP], like every hit),
     * and ref = the entry's slug — the way to the held tree.
     * A repo she holds answers here, in stage 2, before any
     * storage walk.
     */
    fun reposStage(storeDir: File): (String) -> Hit? = rep@ { q ->
        val needle = q.lowercase()
        for (e in NovaArchive.repoEntries(storeDir)) {
            val name = e.optString("name", "")
            val host = e.optString("host", "")
            val verdictLine = e.optString("verdictLine", "")
            val holds = e.optString("holds", "")
            if (matches(name, needle) || matches(host, needle) ||
                matches(verdictLine, needle) || matches(holds, needle)
            ) {
                val slug = e.optString("slug", "")
                return@rep Hit(
                    Stage.ARCHIVE,
                    name.take(160),
                    capDetail(verdictLine + " · " + holds, slug),
                    slug
                )
            }
        }
        null
    }

    // ---------- ARCHIVE leg: CONVERSATIONS (vc108 G1) ----------

    /** One-line excerpt for a hit: whitespace collapsed, and
     *  when [needleLower] sits deep in a long text, windowed
     *  around the match so the excerpt shows WHY it matched. */
    private fun excerptOf(text: String, needleLower: String): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= 160) return flat
        val at = flat.lowercase().indexOf(needleLower)
        if (at <= 80) return flat.take(160)
        return "…" + flat.substring(at - 40).take(160)
    }

    /** A chat's L0 (vc116): a converted chat's is its
     *  summary's topic; a live chat's is its cabinet l0.
     *  Absent (unlabelled chat) reads as "".
     *  The vault lane: when [overlay] (chat id → (l0, l1)
     *  from the vault's chat notes) carries an L0 for this
     *  chat, the vault's label wins — the vault is the
     *  home; the store's copies are the fallback. */
    private fun chatL0(c: JSONObject, overlay: Map<String, Pair<String, String>> = emptyMap()): String {
        val vaultL0 = overlay[c.optString("id", "")]?.first ?: ""
        if (vaultL0.isNotEmpty()) return vaultL0
        val topic = c.optJSONObject("summary")?.optString("topic", "") ?: ""
        if (topic.isNotEmpty()) return topic
        return c.optJSONObject("cabinet")?.optString("l0", "") ?: ""
    }

    /** Whether a chat carries an L1 (vc116): a converted
     *  chat's summary object, or a live chat's cabinet l1 —
     *  or, the vault lane, an L1 on its vault note. */
    private fun chatHasL1(c: JSONObject, overlay: Map<String, Pair<String, String>> = emptyMap()): Boolean {
        if ((overlay[c.optString("id", "")]?.second ?: "").isNotEmpty()) return true
        if (c.optJSONObject("summary") != null) return true
        val l1 = c.optJSONObject("cabinet")?.optString("l1", "") ?: ""
        return l1.isNotEmpty()
    }

    /** The follow-up wiring (vc116): a hit on a chat that
     *  carries an L1 names [chatSummaryRead] as the offered
     *  next step, in the idiom the journal hit names its key —
     *  the overview is read second, the full conversation
     *  only by opening the chat. Chats with no L1 get no
     *  suffix, so an unlabelled store's hits stay vc108's. */
    private fun chatOverviewSuffix(c: JSONObject, overlay: Map<String, Pair<String, String>> = emptyMap()): String {
        if (!chatHasL1(c, overlay)) return ""
        val id = c.optString("id", "")
        if (id.isEmpty()) return ""
        return " — overview on file: chatSummaryRead($id)"
    }

    /**
     * The CONVERSATIONS scan (G1) over an explicit chats array
     * (pure): per chat, in priority order — (1) title + L0,
     * (2) L1 (the structured summary: topic → decisions →
     * facts; a live chat's cabinet l1 in the same pass
     * position), (3) message text, bounded to the newest
     * [CHAT_MESSAGE_SCAN] messages per chat. The passes run
     * title-first across chats, then summary, then messages, so
     * a summary match is never shadowed by another chat's stray
     * message mention. The hit is the chat's title + a one-line
     * excerpt + ref = the chat id; NO transcript rides the hit —
     * the full conversation enters only by opening the chat
     * (NovaChat.switchChat, the existing door).
     *
     * vc116 pass forms: a TITLE hit keeps vc108's exact detail
     * (including the " — its summary's topic: …" annotation for
     * a converted chat; a live chat with a cabinet annotates
     * analogously " — its topic: <cabinet.l0>"); an L0-ONLY hit
     * (title missed, L0 matched) takes the pass-2 topic-hit
     * shape, "In her conversations: <excerpt of the L0>". A hit
     * on a chat carrying an L1 additionally names the
     * [chatSummaryRead] follow-up (see [chatOverviewSuffix]).
     */
    fun chatsStage(
        chats: JSONArray?,
        overlay: Map<String, Pair<String, String>> = emptyMap()
    ): (String) -> Hit? = conv@ { q ->
        if (chats == null) return@conv null
        val needle = q.lowercase()
        // Pass 1 — titles + L0 (the scan labels).
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            val title = c.optString("title", "")
            val topic = c.optJSONObject("summary")?.optString("topic", "") ?: ""
            val cabinetL0 = (overlay[c.optString("id", "")]?.first ?: "").ifEmpty {
                c.optJSONObject("cabinet")?.optString("l0", "") ?: ""
            }
            val l0 = chatL0(c, overlay)
            if (matches(title, needle)) {
                return@conv Hit(
                    Stage.ARCHIVE,
                    title.ifEmpty { "Chat" }.take(160),
                    "In her conversations: a chat titled “$title”" +
                        (if (topic.isNotEmpty()) " — its summary's topic: $topic"
                        else if (cabinetL0.isNotEmpty()) " — its topic: $cabinetL0"
                        else "") +
                        chatOverviewSuffix(c, overlay),
                    c.optString("id", "")
                )
            }
            if (l0.isNotEmpty() && matches(l0, needle)) {
                return@conv Hit(
                    Stage.ARCHIVE,
                    title.ifEmpty { "Chat" }.take(160),
                    "In her conversations: ${excerptOf(l0, needle)}" +
                        chatOverviewSuffix(c, overlay),
                    c.optString("id", "")
                )
            }
        }
        // Pass 2 — L1: structured summaries (topic, then
        // decisions, then facts, in the summary's own order),
        // extended to live chats' cabinet l1 in the same pass.
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            val lines = mutableListOf<String>()
            val s = c.optJSONObject("summary")
            if (s != null) {
                s.optString("topic", "").takeIf { it.isNotEmpty() }?.let { lines.add(it) }
                s.optJSONArray("decisions")?.let { arr ->
                    for (j in 0 until arr.length()) arr.optString(j, "").takeIf { it.isNotEmpty() }?.let { lines.add(it) }
                }
                s.optJSONArray("facts")?.let { arr ->
                    for (j in 0 until arr.length()) arr.optString(j, "").takeIf { it.isNotEmpty() }?.let { lines.add(it) }
                }
            } else {
                val l1 = (overlay[c.optString("id", "")]?.second ?: "").ifEmpty {
                    c.optJSONObject("cabinet")?.optString("l1", "") ?: ""
                }
                if (l1.isNotEmpty()) lines.add(l1)
            }
            val hitLine = lines.firstOrNull { matches(it, needle) } ?: continue
            val title = c.optString("title", "")
            return@conv Hit(
                Stage.ARCHIVE,
                title.ifEmpty { "Chat" }.take(160),
                "In her conversations: ${excerptOf(hitLine, needle)}" +
                    chatOverviewSuffix(c, overlay),
                c.optString("id", "")
            )
        }
        // Pass 3 — message text, newest first, bounded per chat.
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            val msgs = c.optJSONArray("messages") ?: continue
            val from = maxOf(0, msgs.length() - CHAT_MESSAGE_SCAN)
            for (j in msgs.length() - 1 downTo from) {
                val m = msgs.optJSONObject(j) ?: continue
                val text = m.optString("text", "")
                if (matches(text, needle)) {
                    val title = c.optString("title", "")
                    return@conv Hit(
                        Stage.ARCHIVE,
                        title.ifEmpty { "Chat" }.take(160),
                        "In her conversations (${title.ifEmpty { "Chat" }}): ${excerptOf(text, needle)}" +
                            chatOverviewSuffix(c, overlay),
                        c.optString("id", "")
                    )
                }
            }
        }
        null
    }

    /** CONVERSATIONS scan read from the store FILE in
     *  [storeDir] (the dir-based seam, as [memoryStageFromStoreFile]). */
    fun chatsStageFromStoreFile(
        storeDir: File,
        overlay: Map<String, Pair<String, String>> = emptyMap()
    ): (String) -> Hit? {
        val root = readJsonObject(File(storeDir, NovaStore.STORE_FILE))
        return chatsStage(root?.optJSONArray("chats"), overlay)
    }

    // ---------- ARCHIVE leg: RESULTS (vc108 G3) ----------

    /**
     * The RESULTS scan (G3) over the NovaToolRecord store (the
     * fixed vc108 contract: records at
     * <storeDir>/archive/tool-results/<chatId>/<toolCallId>.txt;
     * [NovaToolRecord.listNewest] / [NovaToolRecord.readPrefix]
     * are the only doors used here). Newest first, capped at
     * [RESULTS_SCAN_LIMIT] records examined: a record matches on
     * its tool name or on its stored output's text. The hit is
     * the tool name + a one-line outcome (the output's first
     * line, or the matching line) + ref = "<chatId>/<toolCallId>";
     * the full output returns only through [toolResultRead].
     * [storeDir] is carried for signature symmetry with the
     * other stage legs — the record store resolves its own home
     * from the loaded store, per the contract.
     *
     * vc116: the scan is prefix-bounded — the listing reads
     * headers only (NovaToolRecord.listNewest), and content
     * match tests only the first [RESULTS_PREFIX_CHARS] chars
     * of each body through the prefix door. The hit's outcome
     * line comes from that same prefix (falling back to the
     * listing's summary line if the record vanished between
     * listing and read). Small records — whose whole body fits
     * the prefix — behave exactly as vc108's full-body scan.
     */
    @Suppress("UNUSED_PARAMETER")
    fun resultsStage(storeDir: File): (String) -> Hit? = res@ { q ->
        val needle = q.lowercase()
        val entries = try {
            NovaToolRecord.listNewest(RESULTS_SCAN_LIMIT)
        } catch (e: Exception) {
            return@res null
        }
        for (e in entries) {
            val nameMatch = matches(e.toolName, needle)
            val prefix = try {
                NovaToolRecord.readPrefix(e.chatId, e.toolCallId, RESULTS_PREFIX_CHARS)
            } catch (ex: Exception) {
                null
            }
            val content = prefix?.body
            val contentMatch = content != null && matches(content, needle)
            if (!nameMatch && !contentMatch) continue
            val lines = ((content ?: e.summaryLine).lines().map { it.trim() }.filter { it.isNotEmpty() })
            val outcome = when {
                contentMatch -> lines.firstOrNull { matches(it, needle) } ?: lines.firstOrNull() ?: ""
                else -> lines.firstOrNull() ?: ""
            }
            return@res Hit(
                Stage.ARCHIVE,
                e.toolName.take(160),
                "In her tool results: ${e.toolName} — ${excerptOf(outcome, needle)}",
                "${e.chatId}/${e.toolCallId}"
            )
        }
        null
    }

    /**
     * The G3/G4 follow-up read: the FULL stored output behind a
     * RESULTS hit's ref ("<chatId>/<toolCallId>"), bounded to
     * [FOLLOWUP_READ_CAP] chars with the cut named — reachable
     * only after a stage-2 hit, never a search output itself.
     * Null when the ref names no record.
     */
    fun toolResultRead(ref: String): String? {
        val slash = ref.indexOf('/')
        if (slash <= 0 || slash == ref.length - 1) return null
        return toolResultRead(ref.substring(0, slash), ref.substring(slash + 1))
    }

    /** [toolResultRead] by parts. */
    fun toolResultRead(chatId: String, toolCallId: String): String? {
        val full = try {
            NovaToolRecord.read(chatId, toolCallId)
        } catch (e: Exception) {
            null
        } ?: return null
        if (full.length <= FOLLOWUP_READ_CAP) return full
        return full.take(FOLLOWUP_READ_CAP) +
            "\n… (tool result capped at $FOLLOWUP_READ_CAP chars — the record on file holds all ${full.length}.)"
    }

    /** The G4 journal follow-up: bounded raw journal detail for
     *  a summary hit's key (see NovaErrorJournal.detail). Null
     *  for an unknown key. */
    fun journalDetailRead(storeDir: File, key: String): String? =
        NovaErrorJournal.detail(storeDir, key)

    /** The G4 snapshot follow-up: a bounded read of one
     *  snapshot's content by id (see NovaArchive.snapshotContent)
     *  — a read, never a restore. Null for an unknown id. */
    fun snapshotRead(storeDir: File, id: String): String? =
        NovaArchive.snapshotContent(storeDir, id)

    /** Bound one follow-up read at [FOLLOWUP_READ_CAP] chars,
     *  the cut named — the mould [toolResultRead] set. */
    private fun capFollowupRead(text: String, what: String): String {
        if (text.length <= FOLLOWUP_READ_CAP) return text
        return text.take(FOLLOWUP_READ_CAP) +
            "\n… ($what capped at $FOLLOWUP_READ_CAP chars — the record on file holds all ${text.length}.)"
    }

    /**
     * The vc116 chat follow-up — the middle step the cabinet
     * adds between a conversation hit and the full text: the
     * chat's L1 overview, whole, bounded at
     * [FOLLOWUP_READ_CAP] with the cut named (the mould of
     * [toolResultRead] / [journalDetailRead] / [snapshotRead]).
     * Dir-based like its siblings: the store is loaded from
     * [storeDir]'s store file, the same way
     * [chatsStageFromStoreFile] loads it.
     *
     * A CONVERTED chat (a summary object) renders its L1 in
     * the house idiom — NovaChatSummaries.summaryMessageText:
     * the topic line, then the decision lines, then the fact
     * lines — and appends the L2 direction: the entry in the
     * store's exports index (archive/exports.json) whose
     * `holds` names this chat ("(chat <chatId>)", convert's
     * own holds string) is named, in the index's own terms,
     * as the exported file holding the full text of the
     * conversation — a converted chat's transcript lives
     * there, not in the chat. A LIVE chat with a cabinet
     * returns its cabinet l1. A chat with neither (or an
     * unknown id) reads as null, never an error.
     */
    fun chatSummaryRead(storeDir: File, chatId: String): String? {
        if (chatId.isEmpty() || chatId.contains('/') || chatId.contains('\\') ||
            chatId.contains("..")
        ) return null
        val root = readJsonObject(File(storeDir, NovaStore.STORE_FILE)) ?: return null
        val chats = root.optJSONArray("chats") ?: return null
        var chat: JSONObject? = null
        for (i in 0 until chats.length()) {
            val c = chats.optJSONObject(i) ?: continue
            if (c.optString("id", "") == chatId) {
                chat = c
                break
            }
        }
        val found = chat ?: return null
        val summary = found.optJSONObject("summary")
        if (summary != null) {
            val title = found.optString("title", "")
            val rendered = NovaChatSummaries.summaryMessageText(
                title,
                NovaChatSummaries.Summary(
                    summary.optString("topic", "").ifEmpty { title },
                    jsonStringList(summary.optJSONArray("decisions")),
                    jsonStringList(summary.optJSONArray("facts"))
                )
            )
            val exports = readJsonArray(File(storeDir, "archive/exports.json"), "entries")
            var l2 = ""
            if (exports != null) {
                for (i in 0 until exports.length()) {
                    val e = exports.optJSONObject(i) ?: continue
                    val holds = e.optString("holds", "")
                    if (!holds.contains("(chat $chatId)")) continue
                    val name = e.optString("name", "")
                    val kind = e.optString("kind", "")
                    val rel = e.optString("relativePath", "")
                    l2 = "\nFull text of this conversation (L2): exported " +
                        (if (kind.isNotEmpty()) "$kind " else "") +
                        "“$name”" +
                        (if (rel.isNotEmpty()) " to $rel" else "") +
                        (if (holds.isNotEmpty()) " — holds: $holds" else "") +
                        "."
                    break
                }
            }
            return capFollowupRead(rendered + l2, "chat overview")
        }
        // The vault lane: a live chat's L1 is served from
        // its vault note first — the vault is the home; the
        // store's cabinet is the fallback.
        if (NovaMemoryVault.isMigrated(storeDir)) {
            NovaMemoryVault.chatL1FromVault(storeDir, chatId)?.let {
                return capFollowupRead(it, "chat overview")
            }
        }
        val l1 = found.optJSONObject("cabinet")?.optString("l1", "") ?: ""
        if (l1.isNotEmpty()) return capFollowupRead(l1, "chat overview")
        return null
    }

    /** Flatten a JSON string array to a list, empties dropped
     *  (the shaping convert applies to a summary's lines). */
    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (j in 0 until arr.length()) {
            arr.optString(j, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        return out
    }

    // ---------- EXPORT_INDEX ----------

    /**
     * The EXPORT_INDEX stage over <storeDir>/archive/exports.json
     * (dir-based): substring match over name / holds (plus
     * displayName / kind). The hit's detail names where the
     * export went (relativePath) and what it holds — she can
     * find and use an exported log/snapshot without rummaging
     * the phone for it.
     */
    fun exportIndexStage(storeDir: File): (String) -> Hit? = exp@ { q ->
        val needle = q.lowercase()
        val exports = readJsonArray(File(storeDir, "archive/exports.json"), "entries")
            ?: return@exp null
        for (i in 0 until exports.length()) {
            val e = exports.optJSONObject(i) ?: continue
            val name = e.optString("name", "")
            val holds = e.optString("holds", "")
            val displayName = e.optString("displayName", "")
            val kind = e.optString("kind", "")
            if (matches(name, needle) || matches(holds, needle) ||
                matches(displayName, needle) || matches(kind, needle)
            ) {
                val rel = e.optString("relativePath", "")
                return@exp Hit(
                    Stage.EXPORT_INDEX,
                    name.take(160),
                    "Exported ${if (kind.isNotEmpty()) "$kind " else ""}“$name”" +
                        (if (rel.isNotEmpty()) " to $rel" else "") +
                        (if (holds.isNotEmpty()) " — holds: $holds" else ""),
                    rel
                )
            }
        }
        null
    }

    // ---------- stage-map builders ----------

    /**
     * The production stage map, dir-based on [storeDir]: MEMORY
     * from the store file in [storeDir], ARCHIVE and
     * EXPORT_INDEX from <storeDir>/archive/, and STORAGE =
     * [storage] — the caller's existing walk, reachable only as
     * the last stage of this seam.
     */
    fun productionStages(storeDir: File, storage: (String) -> Hit?): Map<Stage, (String) -> Hit?> =
        mapOf(
            Stage.MEMORY to vaultFirstMemoryStage(storeDir),
            Stage.ARCHIVE to archiveStage(storeDir),
            Stage.EXPORT_INDEX to exportIndexStage(storeDir),
            Stage.STORAGE to storage
        )

    /**
     * The production stage map for the LIVE app: MEMORY from the
     * loaded store + journal rings (freshest — a memory saved
     * seconds ago answers before any file is read), ARCHIVE /
     * EXPORT_INDEX from [storeDir]'s archive home when the
     * directory is known, STORAGE = [storage], last.
     */
    fun liveStages(storeDir: File?, storage: (String) -> Hit?): Map<Stage, (String) -> Hit?> {
        val memoryBase = try {
            memoryStage(
                NovaStore.store().optJSONArray("memories"),
                NovaJournal.actions()
            )
        } catch (e: Exception) {
            storeDir?.let { memoryStageFromStoreFile(it) } ?: memoryStage(null, null)
        }
        // The vault lane: with a migrated vault standing for
        // [storeDir], the vault's notes answer the MEMORY
        // stage first and the live store leg runs on a miss —
        // the freshest of both, the vault's files read at
        // lookup time (an owner's Obsidian edit included).
        val memory: (String) -> Hit? = if (storeDir != null) {
            { q: String ->
                val hit = if (NovaMemoryVault.isMigrated(storeDir)) {
                    NovaMemoryVault.memoryStageFromVault(storeDir)(q)
                } else {
                    null
                }
                // LEARN (build 65 freeze): her learned knowledge
                // answers inside the MEMORY stage, after the
                // vault's memory notes, before the live store.
                val learned = if (hit == null && NovaMemoryVault.isMigrated(storeDir)) {
                    NovaLearn.knowledgeStage(storeDir)(q)
                } else {
                    null
                }
                hit ?: learned ?: memoryBase(q)
            }
        } else {
            memoryBase
        }
        // vc108 G1/G3, live form: journal/snapshots from the
        // archive home, CONVERSATIONS from the LIVE chat store
        // (freshest — a chat from seconds ago answers), RESULTS
        // from the tool-record store.
        val archive: (String) -> Hit? = arc@ { q ->
            if (storeDir != null) {
                journalSnapshotStage(storeDir)(q)?.let { return@arc it }
                // vc117: the repos class rides the live ARCHIVE leg
                // too, in the same seat as archiveStage (after
                // journal/snapshots, before conversations).
                reposStage(storeDir)(q)?.let { return@arc it }
            }
            val liveChats = try {
                NovaStore.store().optJSONArray("chats")
            } catch (e: Exception) {
                null
            }
            val overlay = storeDir?.let { vaultOverlay(it) } ?: emptyMap()
            val chatsHit = when {
                liveChats != null -> chatsStage(liveChats, overlay)(q)
                storeDir != null -> chatsStageFromStoreFile(storeDir, overlay)(q)
                else -> null
            }
            chatsHit?.let { return@arc it }
            if (storeDir != null) {
                resultsStage(storeDir)(q)?.let { return@arc it }
            }
            null
        }
        return mapOf(
            Stage.MEMORY to memory,
            Stage.ARCHIVE to archive,
            Stage.EXPORT_INDEX to (storeDir?.let { exportIndexStage(it) } ?: { _: String -> null }),
            Stage.STORAGE to storage
        )
    }

    /** One-line plain rendering of a hit, for tool results. */
    fun describe(hit: Hit): String = when (hit.stage) {
        Stage.MEMORY -> "Found in memory first: ${hit.detail}"
        Stage.ARCHIVE -> "Found in her in-app logs/snapshots: ${hit.detail}"
        Stage.EXPORT_INDEX -> "Found through the export index: ${hit.detail}"
        Stage.STORAGE -> "Found on the phone (storage, checked last): ${hit.detail}"
    }
}
