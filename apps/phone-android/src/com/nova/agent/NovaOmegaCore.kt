package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaOmegaCore — the OMEGA CORE (owner order 2026-11-29:
 * "give me all the engines… all of them"): the
 * shared-consciousness heart of Nova. ONE shared state
 * surface that every engine she has reads and writes, so
 * her engines are organs of one body, not separate machines
 * that happen to share a phone:
 *
 *  1. THE ENGINE REGISTRY — every engine registers itself
 *     under a stable id with a plain name, a heartbeat, and
 *     a one-line state. The registry is the census of what
 *     she is made of right now: who is here, when each last
 *     beat, and what each says it is doing.
 *
 *  2. THE SHARED BOARD — the current turn's working state:
 *     what is being worked on, by which engine, at what
 *     step. Any engine writes under its own id; any engine
 *     reads what another wrote. The step engine's per-turn
 *     record plugs in here through [plugStep] — the board
 *     holds the live current step under a reserved key, and
 *     the step engine's own record stays its own book.
 *
 *  3. THE SEAMS THE OTHER LEVEL 5 PIECES STAND ON —
 *     Lane F's consciousness bus is this surface's
 *     TRANSPORT to a paired PC: the bus carries
 *     [syncSnapshot] out and brings snapshots back into
 *     [applySyncSnapshot]; the core shapes the payload and
 *     the merge, the bus is only the road. Lane E's
 *     proactive work service is this surface's KEEPER: the core
 *     exposes the heartbeat/staleness facts ([staleEngines],
 *     [healthLine]) her work service acts on; the core itself
 *     restarts nothing and watches nothing.
 *
 * THE STORE: a ROOT key in NovaStore ([STORE_KEY]), exactly
 * like the blocker log's "blockerLog" — not a settings
 * sub-key. RESET CLASSIFICATION: "omegaCore" is a root
 * store key that NovaSystemResetCore never names — it is
 * not in RESET_ROOT_KEYS and not a preserved-settings
 * sub-key, because it is not settings at all. It survives
 * the system reset BY THE SAME CONSTRUCTION as the blocker
 * log and the journal: the reset door cannot reach what it
 * does not name.
 *
 * HONESTY RULES: the registry starts EMPTY — no engine is
 * written in as beating that has not beaten; an engine
 * appears when it registers, and its state line is its own
 * words, never composed for it here. A heartbeat from an
 * unregistered id registers it under its own id as its
 * name — an engine that beats exists, and the registry
 * says no more than that. Staleness is a FACT the core
 * reports (last beat vs a threshold the caller names), not
 * a verdict the core passes.
 *
 * The board is capped per turn ([BOARD_CAP] writes, the
 * oldest fall off) and the boards kept are capped
 * ([TURNS_CAP], the oldest turn's board falls off whole).
 * The registry is not capped: she has the engines she has.
 */
object NovaOmegaCore {

    const val STORE_KEY: String = "omegaCore"
    const val BOARD_CAP: Int = 200
    const val TURNS_CAP: Int = 20

    /** Reserved board keys. [STEP_KEY] carries the live
     *  current step's words for the turn (written through
     *  [plugStep] alone); [STEP_INDEX_KEY] its index;
     *  [GOAL_KEY] the turn's goal, written at [beginTurn]. */
    const val STEP_KEY: String = "step.current"
    const val STEP_INDEX_KEY: String = "step.index"
    const val GOAL_KEY: String = "turn.goal"

    // ---------------- shapes ----------------

    data class EngineRecord(
        val id: String,
        val name: String,
        val firstSeenMs: Long,
        val lastBeatMs: Long,
        val state: String
    )

    data class BoardEntry(
        val key: String,
        val value: String,
        val writer: String,
        val tsMs: Long
    )

    fun engineToJson(e: EngineRecord): JSONObject = JSONObject()
        .put("id", e.id)
        .put("name", e.name)
        .put("first", e.firstSeenMs)
        .put("beat", e.lastBeatMs)
        .put("state", e.state)

    fun engineFromJson(o: JSONObject): EngineRecord = EngineRecord(
        id = o.optString("id", ""),
        name = o.optString("name", ""),
        firstSeenMs = o.optLong("first", 0L),
        lastBeatMs = o.optLong("beat", 0L),
        state = o.optString("state", "")
    )

    fun entryToJson(e: BoardEntry): JSONObject = JSONObject()
        .put("key", e.key)
        .put("value", e.value)
        .put("writer", e.writer)
        .put("ts", e.tsMs)

    fun entryFromJson(o: JSONObject): BoardEntry = BoardEntry(
        key = o.optString("key", ""),
        value = o.optString("value", ""),
        writer = o.optString("writer", ""),
        tsMs = o.optLong("ts", 0L)
    )

    // ---------------- pure seams ----------------

    /** An engine is stale when its last beat is older than
     *  [staleAfterMs] before [nowMs]. An engine that has
     *  never beaten (lastBeatMs <= 0) is stale at any
     *  threshold. Pure — her work service (Lane E) reads this and
     *  decides what to do; the core only states the fact. */
    fun isStale(e: EngineRecord, nowMs: Long, staleAfterMs: Long): Boolean =
        e.lastBeatMs <= 0L || nowMs - e.lastBeatMs > staleAfterMs

    fun staleOf(engines: List<EngineRecord>, nowMs: Long, staleAfterMs: Long): List<EngineRecord> =
        engines.filter { isStale(it, nowMs, staleAfterMs) }

    /** The one-line health of the whole registry: how many
     *  engines stand registered, how many beat fresh, how
     *  many are stale — the line a reading surface (or the
     *  keeper's journal) shows. Pure. */
    fun healthLineOf(engines: List<EngineRecord>, nowMs: Long, staleAfterMs: Long): String {
        if (engines.isEmpty()) return "omega core: no engines registered"
        val stale = staleOf(engines, nowMs, staleAfterMs).size
        val fresh = engines.size - stale
        return "omega core: ${engines.size} engines · $fresh beating · $stale stale"
    }

    /** Merge two records of the same engine (the bus seam):
     *  the newer heartbeat wins whole — its name, its state,
     *  its beat — and firstSeen is the earlier of the two:
     *  an engine was first seen when it was first seen, on
     *  whichever side saw it first. Pure. */
    fun mergeEngine(local: EngineRecord, incoming: EngineRecord): EngineRecord {
        val winner = if (incoming.lastBeatMs >= local.lastBeatMs) incoming else local
        return winner.copy(firstSeenMs = minOf(local.firstSeenMs, incoming.firstSeenMs))
    }

    /** Merge two board entries for the same key (the bus
     *  seam): the newer write wins; a tie keeps the LOCAL
     *  entry, so a snapshot echoed back changes nothing.
     *  Pure. */
    fun mergeEntry(local: BoardEntry, incoming: BoardEntry): BoardEntry =
        if (incoming.tsMs > local.tsMs) incoming else local

    /** The latest entry per key out of a turn's write ring,
     *  in key order — the board a reader sees. Pure. */
    fun latestPerKey(writes: List<BoardEntry>): List<BoardEntry> {
        val byKey = LinkedHashMap<String, BoardEntry>()
        for (w in writes) {
            val cur = byKey[w.key]
            byKey[w.key] = if (cur == null) w else mergeEntry(cur, w)
        }
        return byKey.values.sortedBy { it.key }
    }

    // ---------------- the store ----------------

    /** The loaded store's omegaCore object, created empty
     *  on first touch. Null when no store is loaded — a
     *  write raised before load is the caller's business,
     *  never silently dropped here (the blocker log's rule). */
    private fun core(): JSONObject? {
        if (!NovaStore.isLoaded()) return null
        val root = NovaStore.store()
        val existing = root.optJSONObject(STORE_KEY)
        if (existing != null) return existing
        val fresh = JSONObject()
            .put("engines", JSONArray())
            .put("boards", JSONObject())
        root.put(STORE_KEY, fresh)
        return fresh
    }

    private fun registryArr(core: JSONObject): JSONArray {
        val arr = core.optJSONArray("engines")
        if (arr != null) return arr
        val fresh = JSONArray()
        core.put("engines", fresh)
        return fresh
    }

    private fun boardsObj(core: JSONObject): JSONObject {
        val obj = core.optJSONObject("boards")
        if (obj != null) return obj
        val fresh = JSONObject()
        core.put("boards", fresh)
        return fresh
    }

    private fun registryList(core: JSONObject): List<EngineRecord> {
        val arr = registryArr(core)
        val out = ArrayList<EngineRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val e = engineFromJson(o)
            if (e.id.isNotEmpty()) out.add(e)
        }
        return out
    }

    private fun putRegistry(core: JSONObject, engines: List<EngineRecord>) {
        val arr = JSONArray()
        for (e in engines.sortedBy { it.id }) arr.put(engineToJson(e))
        core.put("engines", arr)
    }

    private fun boardWrites(core: JSONObject, turnId: String): MutableList<BoardEntry> {
        val arr = boardsObj(core).optJSONArray(turnId) ?: return ArrayList()
        val out = ArrayList<BoardEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(entryFromJson(o))
        }
        return out
    }

    private fun putBoardWrites(core: JSONObject, turnId: String, writes: List<BoardEntry>) {
        val arr = JSONArray()
        for (w in writes) arr.put(entryToJson(w))
        boardsObj(core).put(turnId, arr)
    }

    /** Keep at most [TURNS_CAP] boards: when a new turn's
     *  board would exceed the cap, the board whose newest
     *  write is oldest falls off whole. */
    private fun pruneBoards(core: JSONObject, keepTurnId: String) {
        val boards = boardsObj(core)
        val ids = ArrayList<String>()
        val it = boards.keys()
        while (it.hasNext()) ids.add(it.next())
        if (ids.size <= TURNS_CAP) return
        val newestTs = HashMap<String, Long>()
        for (id in ids) {
            var max = 0L
            val arr = boards.optJSONArray(id)
            if (arr != null) for (i in 0 until arr.length()) {
                val ts = arr.optJSONObject(i)?.optLong("ts", 0L) ?: 0L
                if (ts > max) max = ts
            }
            newestTs[id] = max
        }
        val byAge = ids.sortedBy { newestTs[it] ?: 0L }
        var excess = ids.size - TURNS_CAP
        for (id in byAge) {
            if (excess <= 0) break
            if (id == keepTurnId) continue
            boards.remove(id)
            excess--
        }
    }

    // ---------------- the registry ----------------

    /** Register an engine: it stands in the census from
     *  this moment, first seen now, not yet beaten (its
     *  first heartbeat is its own to give). Registering an
     *  id that already stands refreshes its name and keeps
     *  its first-seen and last beat — registration is a
     *  census act, not a heartbeat. Returns true when the
     *  record landed. */
    @Synchronized
    fun register(id: String, name: String, nowMs: Long): Boolean {
        if (id.isEmpty()) return false
        return try {
            val c = core() ?: return false
            val engines = registryList(c).toMutableList()
            val idx = engines.indexOfFirst { it.id == id }
            if (idx >= 0) {
                engines[idx] = engines[idx].copy(name = if (name.isNotEmpty()) name else engines[idx].name)
            } else {
                engines.add(EngineRecord(id, if (name.isNotEmpty()) name else id, nowMs, 0L, ""))
            }
            putRegistry(c, engines)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** One heartbeat: the engine says it is alive and what
     *  it is doing, in one line of its own words. A beat
     *  from an unregistered id registers it (name = its id,
     *  first seen = this beat) — an engine that beats
     *  exists. Returns true when the beat landed. */
    @Synchronized
    fun heartbeat(id: String, state: String, nowMs: Long): Boolean {
        if (id.isEmpty()) return false
        return try {
            val c = core() ?: return false
            val engines = registryList(c).toMutableList()
            val idx = engines.indexOfFirst { it.id == id }
            if (idx >= 0) {
                engines[idx] = engines[idx].copy(lastBeatMs = nowMs, state = state)
            } else {
                engines.add(EngineRecord(id, id, nowMs, nowMs, state))
            }
            putRegistry(c, engines)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The whole census, in id order. Empty when no store
     *  is loaded or nothing has registered — never a
     *  composed list. */
    fun engines(): List<EngineRecord> {
        val c = core() ?: return emptyList()
        return registryList(c).sortedBy { it.id }
    }

    fun engine(id: String): EngineRecord? = engines().firstOrNull { it.id == id }

    /** The staleness FACTS the keeper (Lane E) acts
     *  on: which engines stand stale at [nowMs] under the
     *  caller's threshold. The core restarts nothing. */
    fun staleEngines(nowMs: Long, staleAfterMs: Long): List<EngineRecord> =
        staleOf(engines(), nowMs, staleAfterMs)

    fun healthLine(nowMs: Long, staleAfterMs: Long): String =
        healthLineOf(engines(), nowMs, staleAfterMs)

    // ---------------- the shared board ----------------

    /** Open a turn's board and write its goal under the
     *  reserved key, by the engine that opened it. Opening
     *  a turn that already stands keeps its writes and
     *  refreshes the goal only when a new one is given. */
    @Synchronized
    fun beginTurn(turnId: String, goal: String, writer: String, nowMs: Long): Boolean {
        if (turnId.isEmpty()) return false
        return try {
            val c = core() ?: return false
            if (boardsObj(c).optJSONArray(turnId) == null) {
                putBoardWrites(c, turnId, emptyList())
                pruneBoards(c, turnId)
            }
            if (goal.isNotEmpty()) {
                writeOn(c, turnId, GOAL_KEY, goal, writer, nowMs)
            }
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun writeOn(core: JSONObject, turnId: String, key: String, value: String, writer: String, nowMs: Long) {
        val writes = boardWrites(core, turnId)
        writes.add(BoardEntry(key, value, writer, nowMs))
        while (writes.size > BOARD_CAP) writes.removeAt(0)
        putBoardWrites(core, turnId, writes)
    }

    /** Write one piece of the turn's working state under
     *  the writer's own engine id. The write is a fact with
     *  an author and a time — a later reader sees whose
     *  words a value is, never an anonymous state. Returns
     *  true when the write landed. */
    @Synchronized
    fun boardWrite(turnId: String, writer: String, key: String, value: String, nowMs: Long): Boolean {
        if (turnId.isEmpty() || key.isEmpty() || writer.isEmpty()) return false
        return try {
            val c = core() ?: return false
            if (boardsObj(c).optJSONArray(turnId) == null) {
                putBoardWrites(c, turnId, emptyList())
                pruneBoards(c, turnId)
            }
            writeOn(c, turnId, key, value, writer, nowMs)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Read the latest value any engine wrote under [key]
     *  on this turn's board — the cross-engine read the
     *  whole surface exists for. Null when the turn or the
     *  key stands unwritten. */
    fun boardRead(turnId: String, key: String): BoardEntry? {
        val c = core() ?: return null
        return latestPerKey(boardWrites(c, turnId)).firstOrNull { it.key == key }
    }

    /** The turn's whole board as a reader sees it: the
     *  latest entry per key, in key order. */
    fun board(turnId: String): List<BoardEntry> {
        val c = core() ?: return emptyList()
        return latestPerKey(boardWrites(c, turnId))
    }

    /** The full write ring of a turn, oldest first — every
     *  write, not only the latest per key. The step
     *  engine's record and the bus's history read here. */
    fun boardHistory(turnId: String): List<BoardEntry> {
        val c = core() ?: return emptyList()
        return boardWrites(c, turnId)
    }

    // ---------------- the step plug ----------------

    /** THE STEP PLUG: the step engine's per-turn record
     *  meets the shared board here. The step engine calls
     *  this as each step lands; the board then carries the
     *  live current step — its words under [STEP_KEY], its
     *  index under [STEP_INDEX_KEY] — written by the step
     *  engine's own id, so the under-logo pill, the step
     *  list, and every other engine read the current step
     *  from ONE surface and can never disagree. The step
     *  engine's own whole record stays in its own book;
     *  only the live step plugs in here. */
    @Synchronized
    fun plugStep(turnId: String, engineId: String, stepIndex: Int, stepWords: String, nowMs: Long): Boolean {
        if (turnId.isEmpty() || engineId.isEmpty()) return false
        return try {
            val c = core() ?: return false
            if (boardsObj(c).optJSONArray(turnId) == null) {
                putBoardWrites(c, turnId, emptyList())
                pruneBoards(c, turnId)
            }
            writeOn(c, turnId, STEP_INDEX_KEY, stepIndex.toString(), engineId, nowMs)
            writeOn(c, turnId, STEP_KEY, stepWords, engineId, nowMs)
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The turn's live current step as the board carries
     *  it — the entry the pill and the list read. Null
     *  when no step has been plugged for the turn. */
    fun currentStep(turnId: String): BoardEntry? = boardRead(turnId, STEP_KEY)

    // ---------------- the bus seam (Lane F's transport) ----------------

    /** The snapshot Lane F's consciousness bus carries to
     *  the paired PC: the whole registry and every kept
     *  turn's board (latest entry per key — the state, not
     *  the history), stamped when it was taken. The core
     *  shapes it; the bus is only the road, and no other
     *  shape crosses. */
    fun syncSnapshot(nowMs: Long): JSONObject {
        val snap = JSONObject()
            .put("v", 1)
            .put("takenAt", nowMs)
        val c = core() ?: return snap.put("engines", JSONArray()).put("boards", JSONObject())
        val enginesArr = JSONArray()
        for (e in registryList(c).sortedBy { it.id }) enginesArr.put(engineToJson(e))
        snap.put("engines", enginesArr)
        val boardsOut = JSONObject()
        val boards = boardsObj(c)
        val it = boards.keys()
        while (it.hasNext()) {
            val turnId = it.next()
            val arr = JSONArray()
            for (e in latestPerKey(boardWrites(c, turnId))) arr.put(entryToJson(e))
            boardsOut.put(turnId, arr)
        }
        snap.put("boards", boardsOut)
        return snap
    }

    /** Bring a snapshot home: merge it into this surface
     *  by the pure merge rules — per engine, the newer
     *  heartbeat wins; per board key, the newer write
     *  wins; a tie changes nothing. What the other side
     *  knew later stands; what this side knew later is
     *  never overwritten by an older echo. Returns true
     *  when the snapshot was applied. */
    @Synchronized
    fun applySyncSnapshot(snap: JSONObject): Boolean {
        return try {
            val c = core() ?: return false
            val localEngines = registryList(c).associateBy { it.id }.toMutableMap()
            val inEngines = snap.optJSONArray("engines")
            if (inEngines != null) for (i in 0 until inEngines.length()) {
                val o = inEngines.optJSONObject(i) ?: continue
                val incoming = engineFromJson(o)
                if (incoming.id.isEmpty()) continue
                val local = localEngines[incoming.id]
                localEngines[incoming.id] = if (local == null) incoming else mergeEngine(local, incoming)
            }
            putRegistry(c, localEngines.values.toList())
            val inBoards = snap.optJSONObject("boards")
            if (inBoards != null) {
                val keys = inBoards.keys()
                while (keys.hasNext()) {
                    val turnId = keys.next()
                    val inArr = inBoards.optJSONArray(turnId) ?: continue
                    val merged = latestPerKey(boardWrites(c, turnId)).associateBy { it.key }.toMutableMap()
                    for (i in 0 until inArr.length()) {
                        val o = inArr.optJSONObject(i) ?: continue
                        val incoming = entryFromJson(o)
                        if (incoming.key.isEmpty()) continue
                        val local = merged[incoming.key]
                        merged[incoming.key] = if (local == null) incoming else mergeEntry(local, incoming)
                    }
                    putBoardWrites(c, turnId, merged.values.sortedBy { it.key })
                    pruneBoards(c, turnId)
                }
            }
            NovaStore.saveSoon()
            true
        } catch (e: Exception) {
            false
        }
    }
}
