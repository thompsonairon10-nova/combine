package com.nova.agent

/**
 * Scrollfix lane (Stage B, 2026-11-22): the chat list as a PURE
 * model — the virtualized surface's brain, host-testable with no
 * Android imports. The old surface (a ScrollView + LinearLayout
 * destroyed and rebuilt whole by every renderChat) made every
 * render cost O(whole transcript) and killed the owner's scroll
 * gesture several times a second during a turn (the scroll lock,
 * INVESTIGATION.md mechanisms 2–3). Here a render is a data
 * reconciliation: build the item list from a state snapshot,
 * diff it against the standing list, and the adapter applies
 * only the resulting ops. Off-screen items are never built.
 *
 * Items mirror the old list's exact construction order:
 * MESSAGE × n · ASK · MANNER ·
 * SIZE · DEVICEPROOF · WORKING · THINKING · STREAM · DIFFS
 * (the live tail). vc214 amendment §STEPS: the STEPS item —
 * her live steps rail inside the chat (owner, 2026-12-01) —
 * takes the WORKING slot while it stands: buildItems emits
 * STEPS instead of WORKING whenever the input's stepsVersion
 * is non-zero (the activity sets it only while a turn runs
 * with the "Show her work live" switch on and the live record
 * carries a line). The toggle governs the rail whole (his
 * 2026-12-01 14:32 EST rule): at settle the tail item leaves
 * with the turn, and the SAME rail stands on as the turn's
 * own message-row rendering from its persisted episodes for
 * as long as the switch stands on; switch off — at any
 * moment — and no rail stands anywhere. (HELLO — the empty-transcript greeting
 * item — is removed by the Appearance build, owner order
 * 2026-11-24 13:56 EST: an empty transcript now builds an
 * empty list, and the opening face is the activity's own
 * furniture. The Kind stands for id-space stability.)
 * DEVICEPROOF joins at the gate build's
 * freeze (build 65): the device-proof decision card renders
 * in the thread while a case summary waits on the owner —
 * the same live-view discipline as ASK, in the model's form.
 * THINKING leaves the emitted tail at the thinking-out
 * build (owner order 2026-11-27 02:58 EST — the thinking
 * box is taken out of the chat messages): buildItems never
 * emits it; the Kind and its id tag stand below.
 * Identity is stable per item (RecyclerView stable ids); a
 * version stamp per item carries everything its row renders, so
 * a diff Change fires exactly when the row's content changed.
 */
object NovaChatListModel {

    enum class Kind { HELLO, MESSAGE, ASK, MANNER, SIZE, DEVICEPROOF, WORKING, THINKING, STREAM, DIFFS, STEPS }

    data class Item(val kind: Kind, val id: Long, val version: Long)

    /** One stored message, pre-stamped by the caller (the stamp
     *  folds everything messageView reads — see the activity's
     *  messageVersion). */
    data class MsgSnap(val storedId: String, val version: Long)

    /** The pure snapshot one render reconciles from. A live-tail
     *  version of 0 means the item is absent. */
    data class Input(
        val chatId: String,
        val messages: List<MsgSnap>,
        val askIds: List<String>,
        val mannerIds: List<String>,
        val sizeCardKey: String?,
        /** Gate build (build 65): the pending device-proof
         *  case's id + a version folding its summary, or null
         *  when no case waits on the owner. */
        val deviceProofKey: String? = null,
        val deviceProofVersion: Long = 0L,
        val turnLive: Boolean,
        val thinkingVersion: Long,
        val streamVersion: Long,
        val diffsVersion: Long,
        /** vc214 amendment §STEPS: the live rail's version —
         *  non-zero only while a turn runs with the work-live
         *  switch on and the live record carries a rail line;
         *  0 (the default, and every settled state) emits no
         *  STEPS item. Appended last with a default so the
         *  standing positional constructions keep their shape. */
        val stepsVersion: Long = 0L,
        /** Diffs are visible only for a turn whose owner explicitly asked. */
        val showDiffs: Boolean = false
    )

    sealed class Op {
        data class Insert(val at: Int, val count: Int) : Op()
        data class Remove(val at: Int, val count: Int) : Op()
        data class Change(val at: Int, val count: Int) : Op()
        object FullReplace : Op()
    }

    // Kind-tagged id space: the tag occupies the top byte-ish of
    // the Long so a message id and a live-slot id can never meet.
    private fun kindTag(kind: Kind): Long = when (kind) {
        Kind.HELLO -> 0x05L
        Kind.MESSAGE -> 0x01L
        Kind.ASK -> 0x02L
        Kind.MANNER -> 0x03L
        Kind.SIZE -> 0x04L
        Kind.DEVICEPROOF -> 0x0AL
        Kind.WORKING -> 0x06L
        Kind.THINKING -> 0x07L
        Kind.STREAM -> 0x08L
        Kind.DIFFS -> 0x09L
        Kind.STEPS -> 0x0BL
    }

    fun stableIdFor(kind: Kind, key: String): Long =
        (kindTag(kind) shl 40) or (key.hashCode().toLong() and 0xFF_FFFF_FFFFL)

    private fun fixedId(kind: Kind): Long = kindTag(kind) shl 40

    fun buildItems(input: Input): List<Item> {
        val out = ArrayList<Item>(input.messages.size + 8)
        // Appearance build (owner order 2026-11-24 13:56 EST):
        // an empty thread builds NO items — the HELLO greeting
        // line ("Hey, I'm Nova. Ask me anything…") that used to
        // stand in an empty chat is REMOVED with the rest of
        // the opening-face clutter: a fresh chat shows nothing
        // in the thread at all (the opening banner + centred
        // composer are the face's own furniture, driven by
        // NovaMainActivity.refreshOpeningFace off this list
        // being empty). Kind.HELLO and its id tag stand in the
        // enum so the kind-tagged id space is unchanged.
        for (m in input.messages) {
            out.add(Item(Kind.MESSAGE, stableIdFor(Kind.MESSAGE, m.storedId), m.version))
        }
        for (id in input.askIds) out.add(Item(Kind.ASK, stableIdFor(Kind.ASK, id), 1L))
        for (id in input.mannerIds) out.add(Item(Kind.MANNER, stableIdFor(Kind.MANNER, id), 1L))
        if (input.sizeCardKey != null) {
            out.add(Item(Kind.SIZE, stableIdFor(Kind.SIZE, input.sizeCardKey), input.sizeCardKey.hashCode().toLong()))
        }
        if (input.deviceProofKey != null) {
            out.add(Item(Kind.DEVICEPROOF, stableIdFor(Kind.DEVICEPROOF, input.deviceProofKey), input.deviceProofVersion))
        }
        // vc214 amendment §STEPS: while the rail stands it IS
        // the working signal in the chat — the STEPS item
        // takes the WORKING slot and the bare working line
        // does not stand beside it. vc216 amendment
        // §HOME-GATE: the WORKING item's own leg (input
        // .turnLive) arrives ALREADY GATED on the work-live
        // switch at the activity's input door (chatModelInput
        // passes turnLive && savedLive) — with the switch OFF
        // neither the rail nor the working line stands in the
        // chat; her steps run up top alone (owner ruling
        // 2026-12-01 21:49 EST). The tail item is the LIVE rail;
        // the settled rail rides the turn's own message row
        // (its persisted episodes, rendered in messageView
        // under the same toggle) — never a second tail item.
        if (input.stepsVersion != 0L) {
            out.add(Item(Kind.STEPS, fixedId(Kind.STEPS), input.stepsVersion))
        } else if (input.turnLive) {
            out.add(Item(Kind.WORKING, fixedId(Kind.WORKING), 1L))
        }
        // THINKING-BOX REMOVAL (owner order 2026-11-27 02:58
        // EST: "Now take out the thinking box from the chat
        // messages"): the THINKING item is NO LONGER EMITTED —
        // the live thinking box does not stand in the chat
        // list at any point in a turn. Her thinking still
        // happens and the record still keeps it (NovaChat
        // .liveThinkingEpisodes + each message's episodes);
        // only this in-chat rendering is gone. Kind.THINKING,
        // its id tag and the Input's thinkingVersion field
        // stand (the kind-tagged id space is unchanged, the
        // HELLO precedent), and the under-logo step line —
        // a different surface, fed by NovaChat
        // .zoneThinkingStepFor — is untouched.
        if (input.streamVersion != 0L) out.add(Item(Kind.STREAM, fixedId(Kind.STREAM), input.streamVersion))
        // Source display law: a live diff is a semantic card only
        // for the turn whose owner explicitly requested a diff.
        if (input.showDiffs && input.diffsVersion != 0L) {
            out.add(Item(Kind.DIFFS, fixedId(Kind.DIFFS), input.diffsVersion))
        }
        return out
    }

    /**
     * The ops that carry [old] to [new]. A different chat is a
     * FullReplace (the adapter's notifyDataSetChanged — the one
     * place a whole-set signal is honest). Otherwise: the common
     * prefix and suffix (same id AND version) stand untouched;
     * a middle with an identical id sequence becomes Change ops
     * (coalesced runs) for the versions that moved; any other
     * middle becomes one Remove + one Insert. During a turn the
     * middle is always the live tail, so a streaming turn's op
     * stream never touches settled history — the fixture pins
     * exactly that.
     */
    fun diff(oldChatId: String, old: List<Item>, newChatId: String, new: List<Item>): List<Op> {
        if (oldChatId != newChatId) return listOf(Op.FullReplace)
        val minSize = minOf(old.size, new.size)
        var prefix = 0
        while (prefix < minSize && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < (minSize - prefix) &&
            old[old.size - 1 - suffix] == new[new.size - 1 - suffix]
        ) suffix++
        val oldMid = old.subList(prefix, old.size - suffix)
        val newMid = new.subList(prefix, new.size - suffix)
        if (oldMid.isEmpty() && newMid.isEmpty()) return emptyList()
        val sameIds = oldMid.size == newMid.size &&
            oldMid.indices.all { oldMid[it].id == newMid[it].id && oldMid[it].kind == newMid[it].kind }
        if (sameIds) {
            val ops = ArrayList<Op>()
            var i = 0
            while (i < oldMid.size) {
                if (oldMid[i].version != newMid[i].version) {
                    var j = i + 1
                    while (j < oldMid.size && oldMid[j].version != newMid[j].version) j++
                    ops.add(Op.Change(prefix + i, j - i))
                    i = j
                } else i++
            }
            return ops
        }
        val ops = ArrayList<Op>(2)
        if (oldMid.isNotEmpty()) ops.add(Op.Remove(prefix, oldMid.size))
        if (newMid.isNotEmpty()) ops.add(Op.Insert(prefix, newMid.size))
        return ops
    }

    /** The anchor seam: where a standing item lives in a list.
     *  The LayoutManager preserves a scrolled-up reader's anchor
     *  item (and his offset inside it) across notify ops
     *  natively; this is the identity half the code owns, pinned
     *  by the fixture across a simulated streaming turn. */
    fun indexOfId(items: List<Item>, id: Long): Int {
        for (i in items.indices) if (items[i].id == id) return i
        return -1
    }

    /** The follow seam, RecyclerView-shaped: he is following
     *  when the last item is the last visible one and the
     *  content remaining below the viewport — the last item's
     *  bottom edge minus the viewport's content bottom, so 0
     *  is flush, negative is slack under short content — is
     *  within [thresholdPx]. The exact analog of the
     *  ScrollView-shaped chatFollowAtBottom's distance (that
     *  seam itself stands for its own fixtures; this is the
     *  reading the new surface maintains the same flag from). */
    fun followAtBottom(lastVisiblePos: Int, itemCount: Int, lastItemRemainingPx: Int, thresholdPx: Int): Boolean =
        itemCount > 0 && lastVisiblePos == itemCount - 1 && lastItemRemainingPx <= thresholdPx

    /** vc217 §FACE-PACKAGE item 1 (owner order 2026-12-02
     *  05:33 EST): a message bubble never runs edge-to-edge —
     *  its width caps at this fraction of the thread's content
     *  width, so a long bubble keeps a standing far-side
     *  margin (hers never reaching the right edge, his never
     *  the left). Short messages hug their words exactly as
     *  before; only the long ones meet the cap. */
    const val BUBBLE_MAX_FRACTION = 0.82

    /** The bubble width cap in px for a thread content width. */
    fun bubbleMaxWidthPx(threadWidthPx: Int): Int =
        if (threadWidthPx <= 0) 0 else (threadWidthPx * BUBBLE_MAX_FRACTION).toInt()

    /** vc217 §FACE-PACKAGE item 5b (owner order 2026-12-02
     *  05:34 EST): the jump-to-bottom arrow stands when he is
     *  TOO FAR up — not following (outside the near-bottom
     *  threshold, [nearPx]) AND either at least one whole
     *  message stands below the fold (the last visible item
     *  is not the last item) or the last item's remaining
     *  tail runs past [farPx]. At or near the bottom the
     *  arrow never stands. Pure over the scroll listener's
     *  own readings. */
    fun jumpArrowShows(
        lastVisiblePos: Int, itemCount: Int, lastItemRemainingPx: Int,
        nearPx: Int, farPx: Int
    ): Boolean =
        itemCount > 0 && lastVisiblePos >= 0 &&
            !followAtBottom(lastVisiblePos, itemCount, lastItemRemainingPx, nearPx) &&
            (lastVisiblePos < itemCount - 1 || lastItemRemainingPx > farPx)
}
