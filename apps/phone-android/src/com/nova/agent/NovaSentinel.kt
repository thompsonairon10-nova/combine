package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * THE PROACTIVE DAEMON — HER SENTINEL (LEVEL 5, owner
 * order 2026-11-29 — ~/workspace/nova-level5/ORDER.md
 * item 2).
 *
 * What Sister's paper called a daemon that "never waits
 * for a prompt", built here inside her standing machinery
 * instead of as a new engine: a watcher that rides the
 * self-heal engine's periodic thread (NovaSelfHeal.start —
 * the pass that already runs every CHECK_PERIOD_MS while
 * she runs) and, on every tick, walks her standing roads,
 * restarts the ones that fell, and writes every repair to
 * the WATCHDOG LOG (NovaWatchdogLog) — the silence
 * settlement holds whole: the sentinel never posts to
 * chat, never notifies, never announces. The log is the
 * receipt; the records surface is where he reads it.
 *
 * THE WARDS (the roads she keeps alive):
 *  - LINUX — her embedded Linux, the road everything
 *    else stands on. Health = a live probe. Heal = a
 *    fresh probe after a settle (the probe IS the road's
 *    restart: her Linux runs per-command, so a road that
 *    answers again is a road that is back).
 *  - HELPER + PHANTOM — REMOVED in vc206 (B1): both wards
 *    rode the privileged helper's road, and the helper is
 *    removed whole by the owner's word; the wards went with
 *    it. The LINUX ward above is the sentinel's walk now.
 *
 * THE DISCIPLINE (the pure core, fixture-provable):
 *  - A ward that reads UP, UNKNOWN or NOT_STANDING earns
 *    no action and no log line — the log stays a receipt
 *    book of real events, not a heartbeat diary.
 *  - A DOWN ward is healed at once, and the heal is
 *    logged (kind "selfwatch-healed") ONLY when the road
 *    reads back up — a heal that did not land is not a
 *    receipt.
 *  - Heals are budgeted: at most MAX_HEALS_PER_WINDOW
 *    verified-or-attempted heals per ward per rolling
 *    WINDOW_MS. A ward still down with its budget spent
 *    earns ONE defect entry (kind "selfwatch-defect")
 *    per window and then rests — the sentinel never
 *    heal-loops a dead road into a battery fire, and
 *    never floods the log re-naming the same corpse.
 *  - A tick that cannot run (no store loaded, no
 *    context) ends quietly. The sentinel's own failure
 *    must never take the heal pass down with it: every
 *    hook call is guarded at the seam.
 *
 * Shape: [NovaSentinelCore] is the pure core (the ward
 * table, the decision, the window pruning, the log
 * lines) and [NovaSentinel] is the glue (the live ward
 * reads, the heals, the persisted budget state in the
 * loaded store, the watchdog writes).
 */
object NovaSentinelCore {

    const val WARD_LINUX = "linux"

    /** The wards, in the order a tick walks them.
     *  vc206 (B1): the HELPER and PHANTOM wards stood here —
     *  both rode the privileged helper's road (the phantom
     *  slayer reads/applies only through the helper binder),
     *  and the helper is REMOVED whole, so the wards are
     *  removed with it. The LINUX ward stands untouched. */
    val WARDS: List<String> = listOf(WARD_LINUX)

    /** The heal budget: attempts per ward per window. */
    const val MAX_HEALS_PER_WINDOW = 3

    /** The rolling budget window: one hour. */
    const val WINDOW_MS = 3_600_000L

    /** A ward's health as a tick reads it. NOT_STANDING =
     *  the ward does not apply (Linux not installed, the
     *  helper never armed); UNKNOWN = the read itself
     *  could not be made (a closed road, a failed read) —
     *  neither is a fault. */
    enum class Health { UP, DOWN, UNKNOWN, NOT_STANDING }

    enum class Action { NONE, HEAL, DEFECT, REST }

    /**
     * The tick's decision for one ward. [healsInWindow] is
     * the count of heal attempts already spent inside the
     * window; [defectLoggedInWindow] whether this window's
     * one defect entry already stands.
     */
    fun decide(health: Health, healsInWindow: Int, defectLoggedInWindow: Boolean): Action =
        when (health) {
            Health.UP, Health.UNKNOWN, Health.NOT_STANDING -> Action.NONE
            Health.DOWN -> when {
                healsInWindow < MAX_HEALS_PER_WINDOW -> Action.HEAL
                !defectLoggedInWindow -> Action.DEFECT
                else -> Action.REST
            }
        }

    /** The heal timestamps still inside the window at
     *  [nowMs], oldest first. */
    fun pruneWindow(stamps: List<Long>, nowMs: Long): List<Long> =
        stamps.filter { it > nowMs - WINDOW_MS && it <= nowMs }.sorted()

    /** The fault line for a ward found down — the words
     *  the watchdog entry carries. */
    fun faultLine(ward: String): String = when (ward) {
        WARD_LINUX -> "her Linux did not answer its probe — the road her tools and builds stand on was down"
        else -> "a watched road was down"
    }

    /** The action line for a verified heal. */
    fun healLine(ward: String): String = when (ward) {
        WARD_LINUX -> "sentinel re-probed her Linux and it answered — the road is back"
        else -> "sentinel restarted the road and it reads back up"
    }

    /** The action line for a defect entry (budget spent,
     *  road still down). */
    fun defectLine(ward: String): String = when (ward) {
        WARD_LINUX -> "sentinel spent its restart budget (${MAX_HEALS_PER_WINDOW} in the hour) and her Linux still does not answer — left down and logged; the ward rests until the window passes"
        else -> "sentinel spent its restart budget and the road is still down — left down and logged"
    }
}

/**
 * The glue: the tick itself. Called from the self-heal
 * engine's periodic thread (NovaSelfHeal.start) after
 * each pass — never from the UI thread, and every leg is
 * guarded so a sentinel failure is a journal line, never
 * a dead pass.
 */
object NovaSentinel {

    private const val HEALS_KEY = "sentinelHeals"
    private const val DEFECTS_KEY = "sentinelDefects"

    /** One tick. [source] names the road that drove it
     *  ("selfheal-start", "selfheal-periodic") for the
     *  journal. Blocking legs (the Linux probe, the
     *  helper start) run on the caller's thread — the
     *  standing callers are background threads. */
    fun tick(ctx: Context?, source: String) {
        try {
            if (ctx == null) return
            if (!NovaStore.isLoaded()) return
            val now = System.currentTimeMillis()
            val acted = mutableListOf<String>()
            for (ward in NovaSentinelCore.WARDS) {
                try {
                    val line = tickWard(ctx, ward, now)
                    if (line != null) acted.add(line)
                } catch (e: Exception) {
                    // One ward's failure never stops the walk.
                }
            }
            if (acted.isNotEmpty()) {
                try {
                    NovaJournal.write(
                        "sentinel", "tick ($source)",
                        acted.joinToString(" ")
                    )
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
            // The sentinel never takes its driver down.
        }
    }

    /** Walk one ward: read, decide, act, record. Returns
     *  the journal summary fragment when the tick acted on
     *  this ward, else null. */
    private fun tickWard(ctx: Context, ward: String, now: Long): String? {
        val health = readHealth(ctx, ward)
        val heals = healStamps(ward, now)
        val defectAt = defectStamp(ward)
        val defectInWindow = defectAt > now - NovaSentinelCore.WINDOW_MS && defectAt <= now
        return when (NovaSentinelCore.decide(health, heals.size, defectInWindow)) {
            NovaSentinelCore.Action.NONE, NovaSentinelCore.Action.REST -> null
            NovaSentinelCore.Action.DEFECT -> {
                NovaWatchdogLog.record(
                    NovaWatchdogLog.KIND_DEFECT,
                    NovaSentinelCore.faultLine(ward),
                    NovaSentinelCore.defectLine(ward),
                    "sentinel · ward $ward",
                    NovaWatchdogLog.composeLine(
                        NovaSentinelCore.faultLine(ward),
                        NovaSentinelCore.defectLine(ward),
                        "sentinel · ward $ward"
                    )
                )
                saveDefectStamp(ward, now)
                "$ward: defect logged (budget spent, still down)."
            }
            NovaSentinelCore.Action.HEAL -> {
                // The attempt spends budget whether or not
                // it lands — that is what makes the budget a
                // bound on trying, not just on succeeding.
                saveHealStamps(ward, heals + now)
                val healed = attemptHeal(ctx, ward)
                if (healed) {
                    NovaWatchdogLog.record(
                        NovaWatchdogLog.KIND_HEALED,
                        NovaSentinelCore.faultLine(ward),
                        NovaSentinelCore.healLine(ward),
                        "sentinel · ward $ward",
                        NovaWatchdogLog.composeLine(
                            NovaSentinelCore.faultLine(ward),
                            NovaSentinelCore.healLine(ward),
                            "sentinel · ward $ward"
                        )
                    )
                    "$ward: healed and logged."
                } else {
                    "$ward: heal attempted, road still down."
                }
            }
        }
    }

    // ---------------- the live ward reads ----------------

    private fun readHealth(ctx: Context, ward: String): NovaSentinelCore.Health =
        when (ward) {
            NovaSentinelCore.WARD_LINUX -> {
                if (!NovaLinux.isInstalled(ctx)) {
                    NovaSentinelCore.Health.NOT_STANDING
                } else {
                    val r = NovaLinux.execProbe(ctx)
                    if (!r.internalError && r.exitCode == 0) {
                        NovaSentinelCore.Health.UP
                    } else {
                        NovaSentinelCore.Health.DOWN
                    }
                }
            }
            else -> NovaSentinelCore.Health.UNKNOWN
        }

    // ---------------- the heals ----------------

    /** Run the ward's standing restart and judge by the
     *  re-read. True only when the road reads back up. */
    private fun attemptHeal(ctx: Context, ward: String): Boolean {
        return when (ward) {
                NovaSentinelCore.WARD_LINUX -> {
                    try {
                        Thread.sleep(1_500)
                    } catch (e: InterruptedException) {
                        return false
                    }
                    val r = NovaLinux.execProbe(ctx)
                    !r.internalError && r.exitCode == 0
                }
                else -> false
            }
    }

    // ---------------- the persisted budget state ----------------

    private fun healStamps(ward: String, now: Long): List<Long> {
        val root = NovaStore.store()
        val all = root.optJSONObject(HEALS_KEY) ?: return emptyList()
        val arr = all.optJSONArray(ward) ?: return emptyList()
        val out = mutableListOf<Long>()
        for (i in 0 until arr.length()) out.add(arr.optLong(i, 0L))
        return NovaSentinelCore.pruneWindow(out, now)
    }

    private fun saveHealStamps(ward: String, stamps: List<Long>) {
        try {
            val root = NovaStore.store()
            val all = root.optJSONObject(HEALS_KEY) ?: JSONObject().also {
                root.put(HEALS_KEY, it)
            }
            val arr = JSONArray()
            for (ts in stamps) arr.put(ts)
            all.put(ward, arr)
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
    }

    private fun defectStamp(ward: String): Long {
        val root = NovaStore.store()
        val all = root.optJSONObject(DEFECTS_KEY) ?: return 0L
        return all.optLong(ward, 0L)
    }

    private fun saveDefectStamp(ward: String, ts: Long) {
        try {
            val root = NovaStore.store()
            val all = root.optJSONObject(DEFECTS_KEY) ?: JSONObject().also {
                root.put(DEFECTS_KEY, it)
            }
            all.put(ward, ts)
            NovaStore.saveSoon()
        } catch (e: Exception) {
        }
    }
}
