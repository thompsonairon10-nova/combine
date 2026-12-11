package com.nova.agent

/**
 * Scrollfix lane (Stage B, 2026-11-22): the pure core of the
 * incremental turn-start history extraction (INVESTIGATION.md
 * mechanism 1). A turn's context assembly used to re-walk the
 * chat's ENTIRE stored transcript on every turn — a fresh
 * JSONObject per stored message — so the worker-thread cost of
 * starting a turn grew with the whole history, every time.
 *
 * The extraction (stored message → role/content pair, with
 * NovaChat.historyFrom's compactBrief / chatSummary transforms)
 * is append-only in practice: appends grow the stored array and
 * never rewrite what stands. This core decides, from a cached
 * state's stamps, whether a new extraction may resume where the
 * last one stopped (extracting only the delta) or must start
 * over. The decision is the whole contract:
 *
 *  - a different chat, a bumped epoch (any non-append mutation
 *    funnel: edit, delete, compact, chat removal), a shrunken
 *    stored array, or a boundary message whose stored id no
 *    longer matches the cached frontier → FULL re-extraction;
 *  - otherwise → resume AT the cached frontier.
 *
 * The epoch/boundary guards are defence in depth: the boundary
 * check alone catches any rewrite that changes the frontier
 * message, and the count check catches any shrink. Extraction
 * counts (not wall-clock) are what the fixture pins.
 */
object NovaHistoryCache {

    /** One extracted history row: the role/content pair
     *  historyFrom produces for one stored message, plus the
     *  stored message's own id (the frontier proof). */
    data class Entry(val sourceId: String, val role: String, val content: String)

    /** The cached extraction for one chat. [upto] is the stored
     *  index the extraction covers up to (exclusive): [entries]
     *  holds the extracted rows for stored messages [0, upto),
     *  in order (a stored message whose kind extracts to
     *  nothing contributes no row). The stored message AT upto
     *  is the first one not yet extracted (historyFrom always
     *  trails the live last message by one — the caller
     *  appends the current message itself). */
    data class State(
        val chatId: String,
        val epoch: Long,
        val upto: Int,
        val boundaryId: String,
        val entries: List<Entry>
    )

    sealed class Plan {
        object Full : Plan()
        data class From(val index: Int) : Plan()
    }

    /**
     * Decide the extraction plan. [boundaryIdAt] reads the
     * stored message id at an index (null when out of range);
     * it is consulted only for the frontier index upto−1.
     */
    fun plan(
        cached: State?,
        chatId: String,
        epoch: Long,
        storedCount: Int,
        boundaryIdAt: (Int) -> String?
    ): Plan {
        if (cached == null) return Plan.Full
        if (cached.chatId != chatId) return Plan.Full
        if (cached.epoch != epoch) return Plan.Full
        if (storedCount < cached.upto) return Plan.Full
        // The frontier may never retreat: if this turn's
        // target sits behind the cached frontier, the cached
        // rows already include a message this turn must
        // exclude (the live last one) — start over.
        if (cached.upto > targetUpto(storedCount)) return Plan.Full
        if (cached.upto > 0) {
            val standing = boundaryIdAt(cached.upto - 1)
            if (standing == null || standing != cached.boundaryId) return Plan.Full
        }
        return Plan.From(cached.upto)
    }

    /** The stored index a turn's extraction must reach: every
     *  stored message except the live last one (the caller
     *  appends it), floored at 0. */
    fun targetUpto(storedCount: Int): Int = maxOf(0, storedCount - 1)
}
