package com.nova.agent

import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NovaGate — the approvals gate (the shipped novaGateAsk contract,
 * frozen page L1878–1900). The matrix (APPR_CAPS) is: automation,
 * callsTexts, messages, installs, downloads, pcjobs, purchases,
 * sharing, github. Mode vocabulary is the shipped one:
 *   'free'   — do freely, no ask
 *   'ask'    — ask first (the default for anything that acts)
 *   'never'  — never allowed
 *   'always' — ALWAYS ASK; it exists only for purchases, which is
 *              locked to it (the page forces purchases='always' on
 *              every read and renders its control disabled).
 * 'ask' parks the calling (worker) thread on a latch until the
 * owner answers in the face; no timeout, no default-allow.
 * Standing rules enforced here, not just in the UI: purchases can
 * never be set free or never. (vc88, owner order 2026-11-18
 * 14:03 EST: callsTexts DOES offer 'free' now — the former
 * standing confirmation rule for calls & texts is superseded;
 * under Free she places calls and sends texts with no
 * per-action confirmation, live or in a cron run.)
 */
object NovaGate {
    enum class Verdict {
        ALLOW, DENY_NEVER, DENY_OWNER, GATE_ERROR,
        // vc111: the owner stopped the turn while the ask was
        // parked at the gate — the ask was WITHDRAWN, not
        // answered (not a decline: DENY_OWNER would lie about
        // what happened). Only ever returned by the stop race
        // in awaitApproval when a stop predicate was supplied.
        DENY_STOPPED
    }

    class PendingAsk(
        val id: String,
        val cap: String,
        val label: String,
        val latch: CountDownLatch = CountDownLatch(1)
    ) {
        @Volatile var verdict: Verdict = Verdict.DENY_OWNER
    }

    val pending = CopyOnWriteArrayList<PendingAsk>()
    @Volatile var onPendingChanged: (() -> Unit)? = null

    // ---------- plain-chat approvals ----------

    /** The plain-chat line that asks the owner for an approval. */
    fun approvalRequestText(label: String): String =
        "Approval needed — $label\n\nReply Yes (this time only), Always (allow this kind from now on), No (decline this one), or Never (block this kind from now on). Purchases always ask; calls and texts follow the choice you make here. Or press STOP to cancel."

    /** Pure: the decision a typed plain-chat reply names, or null
     *  when the text is not an approval answer. */
    fun parseDecision(text: String): String? {
        val w = text.trim().lowercase().trimEnd('.', '!', '?', ',')
        return when (w) {
            "yes", "y", "yes please", "allow", "approve", "ok", "okay", "yes this time", "yes this time only", "once" -> "once"
            "always", "always allow", "yes always", "allow always" -> "always"
            "no", "n", "nope", "deny", "decline", "no thanks", "no thank you", "not now", "don't", "dont" -> "deny"
            "never", "never allow", "block", "block always", "never again" -> "never"
            else -> null
        }
    }

    private fun capLabel(cap: String): String = CAPS.firstOrNull { it.first == cap }?.second ?: cap

    private fun postPlain(kind: String, text: String) {
        try { NovaChat.appendMessage(kind, text) } catch (e: Exception) { }
    }

    private fun announceAsk(ask: PendingAsk) {
        NovaChat.appendMessage("nova", approvalRequestText(ask.label), org.json.JSONObject().put("liveApprovalId",ask.id))
    }

    /** A typed plain-chat reply answers the oldest waiting ask. */
    fun answerFromWords(text: String): Boolean {
        val ask = pending.firstOrNull() ?: return false
        val decision = parseDecision(text) ?: return false
        answer(ask.id, decision)
        return true
    }

    private fun answerNote(ask: PendingAsk, decision: String): String {
        val label = capLabel(ask.cap)
        return when (decision) {
            "once" -> "Approved — this time only: ${ask.label}"
            "always" -> if (ask.cap == "purchases") "Approved — this one only (purchases always ask): ${ask.label}"
                else "Approved — Always: ${ask.label}. $label is set to Free from now on."
            "never" -> if (ask.cap == "purchases") "Declined — ${ask.label}. Purchases always ask."
                else "Blocked — Never: ${ask.label}. $label is set to Never from now on."
            else -> "Declined — ${ask.label}"
        }
    }

    /** Withdraw every waiting ask because the owner pressed STOP.
     *  Returns how many asks were withdrawn. */
    fun withdrawAllForStop(): Int {
        val asks = pending.toList()
        var n = 0
        for (ask in asks) {
            if (pending.remove(ask)) {
                ask.verdict = Verdict.DENY_STOPPED
                try { NovaJournal.write("gate", ask.cap, "ask withdrawn — stopped at the gate (the owner stopped): ${ask.label}") } catch (e: Exception) { }
                NovaPendingRequests.clear(ask.id)
                ask.latch.countDown()
                n++
            }
        }
        return n
    }

    // ---------- vc88: the owner-authored cron run scope ----------
    // Owner order 2026-11-18 13:57 EST (Change 7, named cases
    // A + B): a cron job HE authored — naming the recipient
    // and the message, or the contact and the call — carries
    // his authorization in the job itself: at fire time the
    // send / the call proceeds with NO fresh confirmation.
    // That is the point of scheduling it. This supersedes the
    // vc87 fence's "message jobs never send silently — the
    // gate asks at run time" limit FOR JOBS HE AUTHORS with
    // the content specified; the limit still binds anything
    // she would compose on her own initiative (a live turn
    // never runs under this scope). Bounds, all deliberate:
    //  - only the two acting-as-him caps: callsTexts, messages;
    //  - only the ASK is superseded — a standing NEVER mode
    //    still denies (his standing word outranks a job's);
    //  - GUARD hooks are untouched: NovaCron.guardCheck runs
    //    before the run starts and can still stop/hold it;
    //  - the scope is set by NovaWorkService.runCronJob alone,
    //    for exactly one job's turn, and always cleared.
    @Volatile
    var authoredJobRunId: String? = null
        private set

    fun beginAuthoredJobRun(jobId: String) {
        authoredJobRunId = jobId
    }

    fun endAuthoredJobRun(jobId: String) {
        if (authoredJobRunId == jobId) authoredJobRunId = null
    }

    /**
     * Pure seam (fixture-pinned): the authored scope allows
     * [cap] without a fresh ask only while an authored job
     * run is active, only in 'ask' mode (never in 'never',
     * never for purchases' 'always'), and only for the two
     * send/call caps.
     */
    fun authoredScopeAllows(cap: String, mode: String, jobRunActive: Boolean): Boolean =
        jobRunActive && mode == "ask" && (cap == "callsTexts" || cap == "messages")

    /** The shipped cap list (APPR_CAPS), in page order. */
    val CAPS = listOf(
        "automation" to "Phone automation",
        "callsTexts" to "Calls & texts",
        "messages" to "Sending messages & email",
        "installs" to "Installs",
        "downloads" to "Downloads",
        "pcjobs" to "PC workshop jobs",
        "purchases" to "Purchases",
        "sharing" to "Sharing with services",
        // GitHub full power: GitHub's writes gate under
        // GitHub's OWN cap on this page — its own switch in
        // Settings › Permissions, under the owner's hand —
        // not the borrowed "messages" cap they rode before.
        "github" to "GitHub",
        // vc206 (Section C): the new connectors' writes gate
        // under their own caps, the GitHub precedent — each
        // its own switch in Settings › Permissions.
        "youtube" to "YouTube",
        "x" to "X",
        "linkedin" to "LinkedIn",
        "slack" to "Slack",
        "notion" to "Notion",
        // Standing auto-repair approval: allows Nova to start a
        // selected smallest-safe repair flow without asking each time.
        "autoRepair" to "Auto-repair"
    )

    /**
     * The cap's standing mode, normalised exactly as the page's
     * appr() does: anything not 'free'/'never' reads as 'ask',
     * except purchases, which always reads 'always' (always ask).
     */
    fun mode(cap: String): String = try {
        if (cap == "purchases" && moneyLockStanding()) {
            "always"
        } else {
            when (NovaStore.approval(cap)) {
                "free" -> "free"
                "never" -> "never"
                else -> "ask"
            }
        }
    } catch (e: Exception) {
        "never" // fail closed on an unreadable matrix
    }

    fun autoRepairMode(): String = mode("autoRepair")

    /**
     * Resolve a capability for a worker thread. [cap] is an
     * approvals-matrix key (see CAPS). [label] is the plain-words
     * ask text, naming the true origin of the request.
     *
     * vc111: [stopRequested], when supplied, makes the park
     * race the calling turn's stop flag (see the askId overload).
     * Callers that pass no predicate keep the shipped behaviour
     * exactly — one latch.await(), woken only by an answer, a
     * [withdraw], or an interrupt.
     */
    fun awaitApproval(cap: String, label: String, stopRequested: (() -> Boolean)? = null): Verdict =
        awaitApproval(cap, label, novaNewId(), stopRequested)

    /**
     * [awaitApproval] with a caller-chosen ask id, so the caller
     * can [withdraw] the ask if it stops waiting on it (the
     * INV-338 checkpoint's timed resume / timeout paths). The id
     * is meaningless in 'free'/'never' modes, where no ask exists.
     *
     * vc111 — the gate races the stop flag: when [stopRequested]
     * is non-null, the park polls the latch in 50 ms slices; after
     * any slice that times out unanswered, a true predicate
     * withdraws the ask (the same removal [withdraw] performs —
     * pending entry removed, pending card cleared,
     * onPendingChanged fired — plus the withdrawal journal line)
     * and returns [Verdict.DENY_STOPPED]: stopped-at-the-gate,
     * recorded as such, never dressed as a decline. A stop is
     * the ONLY new wake this adds — there is still no timeout
     * on the ask itself, and with a null predicate the park is
     * the shipped single latch.await() below, untouched. An
     * answer that lands inside a slice wins that slice (the
     * latch returns first), exactly as an answer racing a
     * [withdraw] does today.
     */
    fun awaitApproval(cap: String, label: String, askId: String, stopRequested: (() -> Boolean)? = null): Verdict {
        val m = try {
            mode(cap)
        } catch (e: Exception) {
            return Verdict.GATE_ERROR
        }
        return when (m) {
            "free" -> Verdict.ALLOW
            "never" -> Verdict.DENY_NEVER
            else -> { // 'ask' and purchases' 'always'
                // vc88: inside an owner-authored cron run, the
                // job itself is the authorization for its
                // authored send/call — no fresh ask (see the
                // scope block above; purchases never qualifies).
                if (authoredScopeAllows(cap, m, authoredJobRunId != null)) {
                    return Verdict.ALLOW
                }
                val ask = PendingAsk(askId, cap, label)
                pending.add(ask)
                // vc88 Change 21: the ask joins the one
                // pending-card registry (kind "approval") for
                // as long as it waits on him.
                NovaPendingRequests.register(ask.id, "approval", ask.label)
                onPendingChanged?.invoke()
                announceAsk(ask)
                if (stopRequested == null) {
                    // Shipped path, byte-for-byte: one park on
                    // the latch, woken only by an answer, a
                    // withdraw, or an interrupt. No polling.
                    try {
                        ask.latch.await()
                    } catch (e: InterruptedException) {
                        pending.remove(ask)
                        NovaPendingRequests.clear(ask.id)
                        onPendingChanged?.invoke()
                        return Verdict.DENY_OWNER
                    }
                    pending.remove(ask)
                    NovaPendingRequests.clear(ask.id)
                    onPendingChanged?.invoke()
                    ask.verdict
                } else {
                    // vc111 stop race: poll the latch in 50 ms
                    // slices; a stopped turn withdraws its own
                    // ask instead of leaving it parked forever.
                    try {
                        var answered = false
                        while (!answered) {
                            answered = ask.latch.await(50, TimeUnit.MILLISECONDS)
                            if (!answered && stopRequested()) {
                                // Withdraw exactly as an external
                                // withdraw settles the ask — entry
                                // removed, card cleared, listeners
                                // fired, withdrawal journalled —
                                // but the verdict records the truth:
                                // stopped at the gate, not declined.
                                ask.verdict = Verdict.DENY_STOPPED
                                NovaJournal.write("gate", ask.cap, "ask withdrawn — stopped at the gate (the owner stopped the turn): ${ask.label}")
                                pending.remove(ask)
                                NovaPendingRequests.clear(ask.id)
                                onPendingChanged?.invoke()
                                return Verdict.DENY_STOPPED
                            }
                        }
                    } catch (e: InterruptedException) {
                        pending.remove(ask)
                        NovaPendingRequests.clear(ask.id)
                        onPendingChanged?.invoke()
                        return Verdict.DENY_OWNER
                    }
                    pending.remove(ask)
                    NovaPendingRequests.clear(ask.id)
                    onPendingChanged?.invoke()
                    ask.verdict
                }
            }
        }
    }

    // vc111: [stopRequested] carries the same stop race as
    // awaitApproval — a stopped turn withdraws the ask (recorded
    // stopped-at-the-gate in the journal) and this returns false,
    // its Boolean shape for "the owner did not tap allow". With
    // no predicate the park is the shipped single latch.await().
    /**
     * An ask that is ALWAYS put to the owner on a card, even when
     * the capability's mode is "free" — for consents whose whole
     * meaning is a per-instance owner tap (screen-capture consent
     * is the user). Returns true only when the owner actually
     * answered ALLOW on the card; a standing free mode never
     * manufactures the tap. Mode "never" refuses without a card.
     */
    fun awaitExplicitAsk(cap: String, label: String, stopRequested: (() -> Boolean)? = null): Boolean {
        val m = try {
            mode(cap)
        } catch (e: Exception) {
            return false
        }
        if (m == "never") return false
        val ask = PendingAsk(novaNewId(), cap, label)
        pending.add(ask)
        // vc88 Change 21: explicit asks register the same way
        // (kind "approval") — one mechanism for all her cards.
        NovaPendingRequests.register(ask.id, "approval", ask.label)
        onPendingChanged?.invoke()
        announceAsk(ask)
        if (stopRequested == null) {
            // Shipped path, byte-for-byte (see awaitApproval).
            try {
                ask.latch.await()
            } catch (e: InterruptedException) {
                pending.remove(ask)
                NovaPendingRequests.clear(ask.id)
                onPendingChanged?.invoke()
                return false
            }
            pending.remove(ask)
            NovaPendingRequests.clear(ask.id)
            onPendingChanged?.invoke()
            return ask.verdict == Verdict.ALLOW
        }
        // vc111 stop race, same shape as awaitApproval's: 50 ms
        // slices; on stop, withdraw the ask (removal + card clear
        // + onPendingChanged + the stopped-at-the-gate journal
        // line) and return false — never a manufactured tap.
        try {
            var answered = false
            while (!answered) {
                answered = ask.latch.await(50, TimeUnit.MILLISECONDS)
                if (!answered && stopRequested()) {
                    ask.verdict = Verdict.DENY_STOPPED
                    NovaJournal.write("gate", ask.cap, "ask withdrawn — stopped at the gate (the owner stopped the turn): ${ask.label}")
                    pending.remove(ask)
                    NovaPendingRequests.clear(ask.id)
                    onPendingChanged?.invoke()
                    return false
                }
            }
        } catch (e: InterruptedException) {
            pending.remove(ask)
            NovaPendingRequests.clear(ask.id)
            onPendingChanged?.invoke()
            return false
        }
        pending.remove(ask)
        NovaPendingRequests.clear(ask.id)
        onPendingChanged?.invoke()
        return ask.verdict == Verdict.ALLOW
    }

    /**
     * Owner answers an ask card: 'once' (allow this one),
     * 'always' (allow + set the cap free — except purchases, where
     * it can only ever mean this once; vc88: callsTexts CAN go
     * free by this answer since Change 8), 'never' (deny + set
     * the cap never — except purchases, which stays always-ask),
     * 'deny' (just this one).
     */
    /**
     * Withdraw a pending ask whose waiter has stopped waiting
     * (INV-338: a checkpoint that resumed on a timed success
     * signal or hit its bound). The verdict stays DENY_OWNER —
     * a withdrawal never manufactures an approval — and counting
     * the latch down lets the parked [awaitApproval] remove the
     * ask and fire onPendingChanged itself, exactly as an owner
     * answer does. A late owner answer after withdrawal is
     * inert: the ask is gone from [pending], so [answer] finds
     * nothing. No-op when no ask carries [id] (including the
     * 'free'/'never' modes, which never create one).
     */
    fun withdraw(id: String) {
        val ask = pending.firstOrNull { it.id == id } ?: return
        ask.verdict = Verdict.DENY_OWNER
        NovaJournal.write("gate", ask.cap, "ask withdrawn (waiter stopped waiting): ${ask.label}")
        // vc88 Change 21: the card stops waiting here too —
        // the parked thread's own clear below is then a no-op.
        NovaPendingRequests.clear(ask.id)
        ask.latch.countDown()
    }

    fun answer(id: String, decision: String) {
        val ask = pending.firstOrNull { it.id == id } ?: return
        when (decision) {
            "once" -> ask.verdict = Verdict.ALLOW
            "always" -> {
                ask.verdict = Verdict.ALLOW
                // vc88: callsTexts may go free by an 'always'
                // answer too (Change 8) — purchases alone is
                // excluded, as it can only ever mean this once.
                if (ask.cap != "purchases") {
                    setMode(ask.cap, "free")
                }
            }
            "never" -> {
                ask.verdict = Verdict.DENY_NEVER
                if (ask.cap != "purchases") {
                    setMode(ask.cap, "never")
                }
            }
            else -> ask.verdict = Verdict.DENY_OWNER
        }
        NovaJournal.write("gate", ask.cap, "ask answered '$decision': ${ask.label}")
        // An answered ask is no longer waiting (the parked
        // thread's own clear is a no-op).
        NovaPendingRequests.clear(ask.id)
        postPlain("note", answerNote(ask, decision))
        ask.latch.countDown()
    }

    /** BUILD 31 §GATES-TO-PERMISSIONS (owner's order,
     *  2026-12-02 23:19 EST): the money lock stands under
     *  his Permissions switch (NovaGateSwitches). Standing
     *  (the default, and today's behaviour): purchases is
     *  locked to 'always' below, in mode() and setMode()
     *  alike. Stood down BY HIM: purchases reads and takes
     *  a stored mode like every other capability. */
    fun moneyLockStanding(): Boolean =
        NovaGateSwitches.standing(NovaGateSwitchesCore.MONEY_LOCK)

    fun setMode(cap: String, mode: String) {
        val effective = when {
            cap == "purchases" && moneyLockStanding() -> "always" // locked: always ask
            // vc88 (owner order 2026-11-18 14:03 EST, Change 8):
            // callsTexts CAN be set Free — the former standing
            // confirmation rule ("callsTexts never offers free")
            // is superseded by that order. Purchases stays locked.
            mode == "free" || mode == "never" -> mode
            else -> "ask"
        }
        val st = NovaStore.settings()
        val appr = st.optJSONObject("approvals") ?: JSONObject()
        appr.put(cap, effective)
        st.put("approvals", appr)
        NovaStore.saveNow()
        NovaJournal.write("gate", "approvals", "$cap set to $effective")
    }

    /** Plain-words refusal for a verdict, for result surfaces. */
    fun refusalText(v: Verdict, capLabel: String): String = when (v) {
        Verdict.DENY_NEVER -> "$capLabel is set to Never on this phone"
        Verdict.DENY_OWNER -> "you declined this one"
        // vc111: stopped-at-the-gate — the turn was stopped
        // while the ask waited, so the ask was withdrawn; it
        // was never put to a decision and never declined.
        Verdict.DENY_STOPPED -> "you stopped the turn while this was waiting — the ask was withdrawn, not answered"
        Verdict.GATE_ERROR -> "the approvals settings could not be read on this phone"
        Verdict.ALLOW -> ""
    }
}
