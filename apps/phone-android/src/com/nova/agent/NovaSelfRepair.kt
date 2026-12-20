package com.nova.agent

import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded, journaled self-repair tracker for NovaPhone.
 * - Tracks failure signatures; after 2 no-progress failures (10 min cooldown),
 *   signals SEARCH_WORKAROUND instead of repeating the same failing call.
 * - Wraps workaround attempts with a pre-fix snapshot, re-test verification,
 *   and automatic rollback + NovaJournal logging if verification fails.
 * - Never silently rewrites source code.
 */
object NovaSelfRepair {
    enum class Action { RETRY, SEARCH_WORKAROUND, COOLDOWN }

    data class RepairResult(
        val ok: Boolean,
        val rolledBack: Boolean,
        val detail: String
    )

    private const val MAX_ATTEMPTS = 2
    private const val COOLDOWN_MS = 10 * 60 * 1000L

    private val counts = ConcurrentHashMap<String, Int>()
    private val lastSearchAt = ConcurrentHashMap<String, Long>()

    fun recordFailure(signature: String, error: String): Action {
        val next = (counts[signature] ?: 0) + 1
        counts[signature] = next
        NovaJournal.logAction("SelfRepair: failure #$next ($signature): ${error.take(120)}", "failed")
        if (next < MAX_ATTEMPTS) return Action.RETRY
        val now = System.currentTimeMillis()
        val last = lastSearchAt[signature] ?: 0L
        if (now - last < COOLDOWN_MS) return Action.COOLDOWN
        lastSearchAt[signature] = now
        NovaJournal.logAction("SelfRepair: switching to workaround search for $signature", "switch")
        return Action.SEARCH_WORKAROUND
    }

    fun clear(signature: String) {
        counts.remove(signature)
    }

    fun attemptWithRollback(
        signature: String,
        workaroundName: String,
        apply: () -> Boolean,
        verify: () -> Boolean,
        rollback: () -> Unit
    ): RepairResult {
        NovaJournal.logAction("SelfRepair: trying workaround '$workaroundName' for $signature", "start")
        val applied = runCatching { apply() }.getOrElse {
            NovaJournal.logAction("SelfRepair: '$workaroundName' threw: ${it.message}", "failed")
            false
        }
        if (!applied) {
            runCatching { rollback() }
            NovaJournal.logAction("SelfRepair: rolled back '$workaroundName' (apply failed)", "rolled-back")
            return RepairResult(ok = false, rolledBack = true, detail = "Workaround apply failed; rolled back.")
        }
        val verified = runCatching { verify() }.getOrElse { false }
        if (!verified) {
            runCatching { rollback() }
            NovaJournal.logAction("SelfRepair: rolled back '$workaroundName' (verification failed)", "rolled-back")
            return RepairResult(ok = false, rolledBack = true, detail = "Verification failed; rolled back.")
        }
        clear(signature)
        NovaJournal.logAction("SelfRepair: verified '$workaroundName' for $signature", "done")
        return RepairResult(ok = true, rolledBack = false, detail = "Workaround verified.")
    }
}
