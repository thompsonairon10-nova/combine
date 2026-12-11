package com.nova.agent

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * NovaJobLeases — the scheduler's resource lease registry
 * (nova-concurrent lane; SPEC-SLOT64 §6.2, owner's scheduler
 * addendum 2026-11-23 14:15 EST). When parallel jobs touch
 * overlapping targets, they do NOT fold into one prompt and
 * they do NOT race: each job acquires scoped leases for the
 * resources it uses, and contention resolves as WAIT
 * (blocked_on_lease) or ISOLATE — never fold.
 *
 * Modes: SHARED_READ (many holders at once) and
 * EXCLUSIVE_WRITE (one holder; blocks every other acquire
 * of the same resource key, read or write). Every lease
 * carries the spec's attributes: lease_id, resource_key,
 * mode, holder_job_id, acquired_at, ttl_seconds,
 * heartbeat_at. A running job renews its heartbeats; past
 * ttl_seconds without one the lease is EXPIRED and the
 * scheduler reclaims it (the orphan's own fate — stop /
 * recover — is the caller's, at the reclaim site), which
 * unblocks waiters. Release is immediate at the holder's
 * terminal state.
 *
 * Pure bookkeeping: no Android, no store, no journal —
 * callers (NovaChat's scheduler sites) journal the audit
 * events. All state lives in concurrent maps; every
 * operation is idempotent where the spec demands it
 * (release of a gone lease is a no-op; re-acquiring a lease
 * the same holder already holds returns the standing
 * lease). Host-pinned by ConcurrentFixture.
 */
object NovaJobLeases {

    enum class Mode { SHARED_READ, EXCLUSIVE_WRITE }

    /** One lease record (SPEC-SLOT64 §6.4's LeaseRecord). */
    data class Lease(
        val leaseId: String,
        val resourceKey: String,
        val mode: Mode,
        val holderJobId: String,
        val acquiredAtMs: Long,
        val ttlSeconds: Long,
        @Volatile var heartbeatAtMs: Long
    )

    /** A job's declared need for one resource (the claim-time
     *  input to [acquire] / [canAcquireAll]). */
    data class LeaseRequest(
        val resourceKey: String,
        val mode: Mode,
        val ttlSeconds: Long = DEFAULT_TTL_SECONDS
    )

    /** The acquire verdict: granted (the standing lease), or
     *  blocked on the named holder (WAIT — never fold). */
    sealed class AcquireResult {
        data class Granted(val lease: Lease) : AcquireResult()
        data class Blocked(val resourceKey: String, val holderJobId: String) : AcquireResult()
    }

    /** The spec's example TTL (§6.4: ttl_seconds 120). */
    const val DEFAULT_TTL_SECONDS = 120L

    private val seq = AtomicLong(0L)
    private val byId = ConcurrentHashMap<String, Lease>()
    private val byResource = ConcurrentHashMap<String, MutableSet<String>>()

    private fun resourceSet(key: String): MutableSet<String> =
        byResource.computeIfAbsent(key) {
            java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        }

    /** The leases standing on [resourceKey] (snapshot). */
    fun leasesOn(resourceKey: String): List<Lease> {
        val ids = byResource[resourceKey] ?: return emptyList()
        val out = ArrayList<Lease>()
        synchronized(ids) {
            for (id in ids) byId[id]?.let { out.add(it) }
        }
        return out
    }

    /** Every lease [holderJobId] holds (snapshot). */
    fun leasesOf(holderJobId: String): List<Lease> =
        byId.values.filter { it.holderJobId == holderJobId }

    /**
     * The conflict rule, pure: may [mode] be granted on a
     * resource already holding [existing] modes (from OTHER
     * holders)? EXCLUSIVE_WRITE tolerates nothing beside it;
     * SHARED_READ tolerates only SHARED_READ.
     */
    fun modeCompatible(mode: Mode, existing: Collection<Mode>): Boolean = when (mode) {
        Mode.EXCLUSIVE_WRITE -> existing.isEmpty()
        Mode.SHARED_READ -> existing.all { it == Mode.SHARED_READ }
    }

    /**
     * Acquire (or re-acquire) a lease. A standing lease of
     * the same holder + resource + mode is returned as-is
     * (idempotent — a re-claim never mints a second lease).
     * On conflict the verdict names the blocking holder —
     * the caller marks the job blocked_on_lease with the
     * resource key (the display's "Waiting on lock: …").
     */
    fun acquire(
        resourceKey: String,
        mode: Mode,
        holderJobId: String,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowMs: Long = System.currentTimeMillis()
    ): AcquireResult {
        val standing = leasesOn(resourceKey)
        standing.firstOrNull {
            it.holderJobId == holderJobId && it.mode == mode
        }?.let { return AcquireResult.Granted(it) }
        val others = standing.filter { it.holderJobId != holderJobId }
        if (!modeCompatible(mode, others.map { it.mode })) {
            val blocker = others.firstOrNull {
                mode == Mode.EXCLUSIVE_WRITE || it.mode == Mode.EXCLUSIVE_WRITE
            } ?: others.first()
            return AcquireResult.Blocked(resourceKey, blocker.holderJobId)
        }
        val lease = Lease(
            leaseId = "lease-" + seq.incrementAndGet(),
            resourceKey = resourceKey,
            mode = mode,
            holderJobId = holderJobId,
            acquiredAtMs = nowMs,
            ttlSeconds = ttlSeconds,
            heartbeatAtMs = nowMs
        )
        byId[lease.leaseId] = lease
        resourceSet(resourceKey).add(lease.leaseId)
        return AcquireResult.Granted(lease)
    }

    /** True when every request in [requests] could be granted
     *  to [holderJobId] right now (the scheduler's skip rule:
     *  a queued job whose leases can't be satisfied yet is
     *  skipped, not folded and not failed). Pure read. */
    fun canAcquireAll(holderJobId: String, requests: List<LeaseRequest>): Boolean =
        requests.all { req ->
            val others = leasesOn(req.resourceKey).filter { it.holderJobId != holderJobId }
            modeCompatible(req.mode, others.map { it.mode })
        }

    /** The first request in [requests] that cannot be granted
     *  to [holderJobId], with its blocking holder — the
     *  blocked_on_lease fact the display names. Null when all
     *  can be granted. Pure read. */
    fun firstBlock(holderJobId: String, requests: List<LeaseRequest>): AcquireResult.Blocked? {
        for (req in requests) {
            val others = leasesOn(req.resourceKey).filter { it.holderJobId != holderJobId }
            if (!modeCompatible(req.mode, others.map { it.mode })) {
                val blocker = others.firstOrNull {
                    req.mode == Mode.EXCLUSIVE_WRITE || it.mode == Mode.EXCLUSIVE_WRITE
                } ?: others.firstOrNull() ?: continue
                return AcquireResult.Blocked(req.resourceKey, blocker.holderJobId)
            }
        }
        return null
    }

    /** Renew a lease's heartbeat (a running job's periodic
     *  renewal — NovaChat's loop head). No-op for a gone
     *  lease. */
    fun heartbeat(leaseId: String, nowMs: Long = System.currentTimeMillis()) {
        byId[leaseId]?.heartbeatAtMs = nowMs
    }

    /** Renew every lease [holderJobId] holds. */
    fun heartbeatAll(holderJobId: String, nowMs: Long = System.currentTimeMillis()) {
        for (l in leasesOf(holderJobId)) l.heartbeatAtMs = nowMs
    }

    /** Release one lease (immediate at the holder's terminal
     *  state). Idempotent: a gone lease is a no-op. */
    fun release(leaseId: String) {
        val lease = byId.remove(leaseId) ?: return
        byResource[lease.resourceKey]?.remove(leaseId)
    }

    /** Release every lease [holderJobId] holds — the settle
     *  site's one call. Idempotent. */
    fun releaseAll(holderJobId: String) {
        for (l in leasesOf(holderJobId)) release(l.leaseId)
    }

    /** Expiry, pure: a lease is expired when its last
     *  heartbeat is older than its TTL. */
    fun isExpired(lease: Lease, nowMs: Long): Boolean =
        nowMs - lease.heartbeatAtMs > lease.ttlSeconds * 1000L

    /**
     * Reclaim every expired lease (the scheduler's dispatch
     * step 1): the leases are removed and returned, so the
     * caller can fail/stop the orphaned holders and the
     * waiters' next admission check sees the resource free.
     * Idempotent — a second sweep at the same instant finds
     * nothing.
     */
    fun reclaimExpired(nowMs: Long = System.currentTimeMillis()): List<Lease> {
        val expired = byId.values.filter { isExpired(it, nowMs) }
        for (l in expired) release(l.leaseId)
        return expired
    }

    /** Test/seam hygiene: drop every lease (fixtures only —
     *  production code never calls this). */
    fun clearAll() {
        byId.clear()
        byResource.clear()
    }
}
