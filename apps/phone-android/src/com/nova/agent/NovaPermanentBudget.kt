package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaPermanentBudget — vc108 / v15.5.21, Mechanism 1 (memory
 * limits): the stated budget for the PERMANENT part of her
 * context (NovaContext.systemPrompt + NovaChat.REACTION_PROMPT)
 * and the pure demotion plan that enforces it.
 *
 * House pattern (NovaContextWindow's mould): a pure object —
 * constants + a pure [plan] over plain values — driven exactly
 * as shipped by the host fixture
 * (Vc108PermanentBudgetFixture); the Android glue (assembly
 * enforcement in NovaContext, the journal + chat line, the
 * store flag writes) lives at the call sites and in the small
 * store seams at the bottom of this file.
 *
 * The law, in one place:
 *  - The assembled permanent part is measured in CHARS (every
 *    cap in this subsystem is in chars; the token figure is an
 *    estimator by its own doc) against [BUDGET_CHARS].
 *  - Over budget, material is DEMOTED, never deleted: a record
 *    gains `standing:false` and stays in the same store array,
 *    so NovaRetrieval's MEMORY stage and the chat-doors recall
 *    find it with zero changes to search — retrievable, never
 *    lost, by construction. A demoted goal stays in goals[]
 *    (the Goals tab is unaffected; only its prompt ride ends).
 *  - Selection, oldest/least-standing first: undone goals
 *    oldest-first, then memories oldest-first by ts — NEVER
 *    the conv-style record (a setting, not a memory), never a
 *    `pinned == true` record, never the newest
 *    [RECENCY_FLOOR_COUNT] memories.
 *  - Hysteresis: demote to [DEMOTE_TO_PERCENT]% of the
 *    demotable sub-budget, so one new memory does not
 *    re-trigger demotion every turn.
 *  - Floor: demotion never takes the demotable remainder
 *    below [DEMOTABLE_FLOOR_CHARS]; when reaching the target
 *    would do that, it demotes only to the floor and the plan
 *    flags [Plan.overBudget] — the budget itself is over,
 *    journalled as such, never a silent squeeze.
 */
object NovaPermanentBudget {

    /**
     * The permanent-part budget, chars. Coordinator ruling of
     * record (LANE-REGISTER, Phase 2): 78,000 — NOT the design
     * draft's 72,000. The vc107 re-measured census
     * (REVERIFY-VC108 §1): fixed pool ≈57,784, all-caps worst
     * case ≈70,045; at 72,000 the standing headroom (≈1,955)
     * would fall below this build's own 4,000-char demotable
     * floor and a healthy install would journal "budget over"
     * as routine. 78,000 restores the design's original
     * ≈7,200-char standing room above the all-caps worst case.
     * RAISED to 79,000 at vc140's freeze (freeze addition A2;
     * owner ask 2026-11-21 12:12 EST "Can you increase it"):
     * the ~1,000 chars of room carry the unreadable-message
     * conduct, which moves from product/chat.md into
     * phone-core.txt's upload rule (Law 10) in the same build.
     * RAISED to 80,000 at build 58's freeze (2026-11-23): the
     * ~1,000 chars of room carry the autonomous-reply conduct
     * the owner ordered on 2026-11-23, which rides
     * phone-core.txt's Area 4 in the same build (the vc140 A2
     * form).
     * RE-DERIVED to 81,600 at build 66 (2026-11-23, the Q12
     * ruling of the 65 freeze — parent sign-off of record in
     * the 65 FREEZE-REPORT): the ceiling is re-derived from
     * the measured worst case, not raised by feel. Vc108's
     * fa6 all-caps measure on the FINAL merged 158 tree is
     * 81,340 (identical to its 157 measure — neither build
     * 66 scope grows the permanent pool; the growth over the
     * vc107 census is the merged line's own, carried since).
     * The vc129 derivation rule — measured max + 250,
     * rounded to the nearest 50 — gives 81,340 + 250 =
     * 81,590 → 81,600. The fixture's fa6 leg passes on the
     * re-measured value honestly; nothing about the measure
     * itself changes.
     *
     * SO-93-5 re-derivation (parent, 2026-11-27, build 93):
     * the voice strip's chartered carried-docs text grew
     * the fixed pool (phone-core +195, nova-contract +186);
     * measured max 81,721 + 250 = 81,971 → 81,950 by the
     * same rule.
     *
     * vc210 §A re-derivation (2026-11-30): the owner's
     * MASTER HEART & KNOWLEDGE RECORD joins the fixed pool
     * as the prompt's first block (core boot — NovaContext's
     * promptHead ride: the document's 9,345 chars + the
     * 2-char separator). Fa6's method re-measured on this
     * tree: the pre-§A all-caps worst case reads 81,721
     * (the SO-93-5 measure, unchanged), so the new measured
     * max is 81,721 + 9,347 = 91,068; 91,068 + 250 =
     * 91,318 → 91,300 by the same rule. Recorded as
     * RP-210-1 in the vc210 DISPOSITIONS.
     *
     * vc210 AMENDMENT re-derivation (2026-11-30, RP-210-9):
     * the owner replaced the Master Record with a new
     * version of record ("Replace it with this one") —
     * the document now reads 9,224 chars + the 2-char
     * separator = a 9,226 ride, 121 under the old ride.
     * Fa6's method re-measured on this tree: measured
     * max 91,068 − 121 = 90,947; 90,947 + 250 = 91,197
     * → 91,200 by the same rule.
     *
     * vc211 re-derivation (2026-11-30, RP-211-1, final
     * form RP-211-11): three owner-ordered rides join the
     * permanent part — §B's in-hand ride
     * (NovaInHandFiles.RIDE_TOTAL_CAP 2,400), §C's
     * recent-record digest (NovaRecentRecord.DIGEST_CAP
     * 1,800), and §D's source-workshop standing line in
     * its final form (855 chars + the 2-char separator =
     * 857; §F's additions to it were removed with §F,
     * steers 8+9) — and §H's widening of the reaction
     * guidance rides the same pool (+496, measured on
     * NovaChat.REACTION_PROMPT). Fa6's method re-measured
     * on this tree: measured max 90,947 + 2,400 + 1,800 +
     * 857 + 496 = 96,500; 96,500 + 250 = 96,750 by the
     * same rule.
     *
     * vc214 re-derivation (2026-12-01, RP-214-1): the
     * owner's SEARCH ORDER joins the permanent part as a
     * standing discipline block in NovaContext (files
     * first → Google → OpenAI → GitHub → YouTube → take
     * the know → proceed, with his stop rule, scale rule
     * and model-answer labelling) — 1,595 decoded chars
     * including its 2-char separator, measured on this
     * tree, carried in fa6's proxy as an explicit term
     * like the vc211 rides. Fa6's method re-measured on
     * this tree: measured max 96,500 + 1,595 = 98,095;
     * 98,095 + 250 = 98,345 → 98,350 by the same rule.
     */
    const val BUDGET_CHARS: Int = 98_350

    /** Hysteresis: demote until the demotable pool is at or
     *  under this percent of its sub-budget. */
    const val DEMOTE_TO_PERCENT: Int = 90

    /** Demotion never takes the demotable remainder below
     *  this many chars (see the class doc's floor rule). */
    const val DEMOTABLE_FLOOR_CHARS: Int = 4_000

    /** Recency floor: the newest this many memories are never
     *  demoted, regardless of size (the fold protects the
     *  recent, like the compressor protects the newest
     *  message). */
    const val RECENCY_FLOOR_COUNT: Int = 10

    /** The rendered cost of one standing bullet beyond its
     *  text: the "\n- " prefix NovaContext renders. Entry
     *  [Entry.chars] values are measured in this unit so a
     *  plan's arithmetic tracks the assembled string. */
    const val BULLET_PREFIX_CHARS: Int = 3

    enum class Kind { GOAL, MEMORY }

    /**
     * One demotable standing record, measured. [chars] is the
     * record's rendered contribution (text + bullet prefix).
     * [standing] false records are already demoted: they are
     * not in the demotable pool and are never re-planned.
     */
    data class Entry(
        val id: String,
        val kind: Kind,
        val chars: Int,
        val ts: Long,
        val pinned: Boolean = false,
        val isConvStyle: Boolean = false,
        val standing: Boolean = true,
        val title: String = ""
    )

    /**
     * The demotion plan for one assembly. [demoteIds] is in
     * demotion order (goals oldest-first, then memories
     * oldest-first). [overBudget] is true when, after demoting
     * everything this plan may demote (floor and protections
     * honoured), the permanent part would STILL pass the
     * budget — the honest-red case the journal names.
     */
    data class Plan(
        val demoteIds: List<String>,
        val demotedChars: Int,
        val overBudget: Boolean,
        val targetDemotableChars: Int,
        val resultingDemotableChars: Int,
        val resultingTotalChars: Int
    )

    /** True when an assembled permanent total passes the budget. */
    fun overBudget(totalChars: Int): Boolean = totalChars > BUDGET_CHARS

    /**
     * The pure plan. [totalChars] is the measured assembled
     * permanent total; [nonDemotableChars] is the part of it
     * demotion may never touch (fixed pool + capped components
     * + headers — everything except the standing demotable
     * entries' rendered chars); [entries] is the demotable
     * pool (standing and already-demoted records alike;
     * already-demoted ones are ignored).
     *
     * Under budget → an empty plan. Over budget → demote in
     * the class doc's order until the demotable remainder is
     * at or under the hysteresis target, but never below the
     * floor: the effective target is max(hysteresis target,
     * floor), capped at the pool itself (a pool already at or
     * under the floor demotes nothing and flags over).
     */
    fun plan(totalChars: Int, nonDemotableChars: Int, entries: List<Entry>): Plan {
        val standing = entries.filter { it.standing }
        val demotableChars = standing.sumOf { it.chars }
        if (!overBudget(totalChars)) {
            return Plan(emptyList(), 0, false, demotableChars, demotableChars, totalChars)
        }
        val subBudget = BUDGET_CHARS - nonDemotableChars
        val hysteresisTarget = subBudget * DEMOTE_TO_PERCENT / 100
        val target = minOf(demotableChars, maxOf(hysteresisTarget, DEMOTABLE_FLOOR_CHARS))
        if (demotableChars <= target) {
            // Nothing may move (pool at/under the floor, or the
            // target already met) yet the total is over: the
            // budget itself is over — flag it, demote nothing.
            return Plan(emptyList(), 0, true, target, demotableChars, totalChars)
        }
        // Protections: conv-style (a setting, not a memory),
        // pinned records, and the newest RECENCY_FLOOR_COUNT
        // memories (by ts; ties keep store order — the later
        // record is the newer one).
        val memoryNewestFirst = standing
            .filter { it.kind == Kind.MEMORY && !it.isConvStyle }
            .sortedByDescending { it.ts }
        val recencyProtected = memoryNewestFirst.take(RECENCY_FLOOR_COUNT)
            .map { it.id }.toSet()
        fun demotable(e: Entry): Boolean =
            !e.isConvStyle && !e.pinned && e.id !in recencyProtected
        // Order: undone goals oldest-first, then memories
        // oldest-first (stable sorts — store order breaks ties).
        val candidates =
            standing.filter { it.kind == Kind.GOAL && demotable(it) }.sortedBy { it.ts } +
                standing.filter { it.kind == Kind.MEMORY && demotable(it) }.sortedBy { it.ts }
        val demoteIds = ArrayList<String>()
        var remaining = demotableChars
        var demotedChars = 0
        for (c in candidates) {
            if (remaining <= target) break
            demoteIds.add(c.id)
            remaining -= c.chars
            demotedChars += c.chars
        }
        val resultingTotal = nonDemotableChars + remaining
        return Plan(
            demoteIds = demoteIds,
            demotedChars = demotedChars,
            overBudget = resultingTotal > BUDGET_CHARS,
            targetDemotableChars = target,
            resultingDemotableChars = remaining,
            resultingTotalChars = resultingTotal
        )
    }

    /** Convenience form: the non-demotable part is whatever of
     *  [totalChars] the standing entries do not account for. */
    fun plan(totalChars: Int, entries: List<Entry>): Plan =
        plan(totalChars, totalChars - entries.filter { it.standing }.sumOf { it.chars }, entries)

    // ---------- store-shaped seams (pure over JSON) ----------

    /**
     * The demotable entries of a store's arrays, in store
     * order. Memories: every record (its rendered bullet is
     * text + prefix); goals: UNDONE records only (a done goal
     * never rides, so it is never demotable). A record with no
     * `standing` field stands (the pre-vc108 shape); `pinned`
     * defaults false. The conv-style record is flagged, never
     * hidden — the plan and the renderer each honour it.
     */
    fun entries(memories: JSONArray?, goals: JSONArray?): List<Entry> {
        val out = ArrayList<Entry>()
        if (goals != null) {
            for (i in 0 until goals.length()) {
                val g = goals.optJSONObject(i) ?: continue
                if (g.optBoolean("done", false)) continue
                val text = g.optString("text", "")
                if (text.isEmpty()) continue
                out.add(
                    Entry(
                        id = g.optString("id", ""),
                        kind = Kind.GOAL,
                        chars = text.length + BULLET_PREFIX_CHARS,
                        ts = g.optLong("ts", 0),
                        pinned = g.optBoolean("pinned", false),
                        standing = g.optBoolean("standing", true),
                        title = text
                    )
                )
            }
        }
        if (memories != null) {
            for (i in 0 until memories.length()) {
                val m = memories.optJSONObject(i) ?: continue
                val text = m.optString("text", "")
                if (text.isEmpty()) continue
                val id = m.optString("id", "")
                out.add(
                    Entry(
                        id = id,
                        kind = Kind.MEMORY,
                        chars = text.length + BULLET_PREFIX_CHARS,
                        ts = m.optLong("ts", 0),
                        pinned = m.optBoolean("pinned", false),
                        isConvStyle = id == NovaVoice.STYLE_ID,
                        standing = m.optBoolean("standing", true),
                        title = text
                    )
                )
            }
        }
        return out
    }

    /**
     * Apply a plan to the store arrays: each named record
     * gains `standing:false` IN PLACE — the array, the record
     * and its text are otherwise untouched (no deletion, no
     * text edit, `done` untouched). Returns how many records
     * actually flipped (an id that matches nothing flips
     * nothing). Pure over the given arrays; the caller owns
     * persistence.
     */
    fun applyDemotions(memories: JSONArray?, goals: JSONArray?, demoteIds: List<String>): Int {
        if (demoteIds.isEmpty()) return 0
        val ids = demoteIds.toSet()
        var flipped = 0
        fun flip(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optString("id", "") in ids && r.optBoolean("standing", true)) {
                    r.put("standing", false)
                    flipped++
                }
            }
        }
        flip(goals)
        flip(memories)
        return flipped
    }

    // ---------- the say-so (journal + chat line, pure text) ----------

    /** The one journal text for a demotion event: count, chars,
     *  the first titles, that the items remain on file, and —
     *  when the plan still flags over — that the budget itself
     *  remains over after demoting to the floor. */
    fun journalText(count: Int, chars: Int, firstTitles: List<String>, overBudget: Boolean): String {
        val titles = firstTitles.filter { it.isNotEmpty() }.take(3)
            .joinToString("; ") { it.take(60) }
        val base = "Permanent context over budget (${BUDGET_CHARS} chars): demoted $count item(s) " +
            "(≈$chars chars) to searchable storage — still on file, retrievable by search" +
            (if (titles.isNotEmpty()) ": $titles" else "") + "."
        return if (overBudget) {
            base + " The budget itself remains over after demoting to the ${DEMOTABLE_FLOOR_CHARS}-char floor — the fixed part has grown past what demotion can repay."
        } else {
            base
        }
    }

    /** The quiet chat line for a demotion event, in the
     *  compactedLine idiom (NovaChat's compaction lines): what
     *  happened, the amount, and that nothing was deleted. */
    fun demotedLine(count: Int, chars: Int): String =
        "Filed some standing memory — my permanent context passed its limit, so I moved the oldest $count item(s) (≈$chars chars) to searchable storage. Nothing is deleted; ask me and I'll pull any of them back up."

    // ---------- re-promotion (the session-search landing) ----------

    /**
     * Re-promote one demoted memory: flip its record back to
     * `standing:true` in the live store and persist. Returns
     * true when the record was found (already standing counts
     * as found — it stands). The retrieval worker calls this
     * when a search surfaces a demoted item in a turn: use it
     * and it stands again (the budget re-checks next turn).
     * Glue over NovaStore, per the vc108 lane contract.
     */
    fun repromote(memoryId: String): Boolean {
        if (memoryId.isEmpty()) return false
        return try {
            val mems = NovaStore.store().optJSONArray("memories") ?: return false
            for (i in 0 until mems.length()) {
                val m = mems.optJSONObject(i) ?: continue
                if (m.optString("id", "") == memoryId) {
                    if (!m.optBoolean("standing", true)) {
                        // vc116: a label gone stale against the
                        // current text is dropped at this door,
                        // not carried back into standing — the
                        // derived label serves until backfill
                        // re-labels the record.
                        if (NovaCabinet.labelStale(m)) {
                            m.remove("l0")
                            m.remove("l1")
                            m.remove("lsrc")
                        }
                        m.put("standing", true)
                        NovaStore.saveSoon()
                    }
                    return true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }
}
