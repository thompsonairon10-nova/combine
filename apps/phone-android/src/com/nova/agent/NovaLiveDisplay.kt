package com.nova.agent

/**
 * vc235 (build 143) — §LIVE-DISPLAY: the live phone
 * display's session machine (handoff of record:
 * workshop-records/for-codex/Nova-Live-Phone-Display.md;
 * placement + card controls by the owner's direction,
 * 2026-12-06 12:13 EST: the display pops open into the
 * chat as a resizable card with Exit, Take over and
 * Return to Nova on it).
 *
 * [NovaLiveDisplayMachine] is PURE (no android.* import,
 * no store, no service): every transition the handoff's
 * acceptance checks name is a transition here, so the
 * fixture proves them host-side —
 *  - capture is reachable ONLY through [ownerStart]:
 *    the owner's tap on the card's start control is the
 *    one road to AWAITING_CONSENT, and a consent grant
 *    is accepted only from that state (a grant arriving
 *    in any other state is refused — no background or
 *    hidden capture can exist);
 *  - [takeOver] blocks automation the instant it lands;
 *  - [returnToNova] does NOT unblock: the machine stands
 *    in RETURNING, automation still blocked, until
 *    [freshReadDone] — the automation roads call that
 *    only after their own fresh screen read, so no
 *    action can resume off a stale screen;
 *  - stop / revoke / failure land in terminal states
 *    that capture nothing and block nothing: the session
 *    is over, cleanly, and no job is left stuck behind
 *    a dead session;
 *  - the CARD is a view onto the session, not the
 *    session: [exitCard] detaches the view (its frames
 *    are dropped — [viewGeneration] bumps so a standing
 *    view knows its held frame is dead) and never
 *    touches the capture state; Stop sharing is its own
 *    control and the only card road that ends capture.
 *
 * The Android glue (the MediaProjection foreground
 * service, the consent intent, the frame slot) lives in
 * NovaLiveDisplayService / NovaLiveDisplayCard /
 * NovaMainActivity; this file's [NovaLiveDisplay]
 * object is the one holder they all read and drive.
 */
class NovaLiveDisplayMachine {

    enum class State {
        IDLE, AWAITING_CONSENT, STARTING, LIVE, TAKEN_OVER, RETURNING,
        DENIED, REVOKED, STOPPED, FAILED, UNAVAILABLE
    }

    @Volatile var state: State = State.IDLE
        private set

    /** Increments per owner-started session; glue binds
     *  its service session to the id it started with, so
     *  a late callback from a dead session can never move
     *  a newer one. */
    @Volatile var sessionId: Long = 0
        private set

    /** The exact failure / unavailability reason, in
     *  plain words, for FAILED and UNAVAILABLE. */
    @Volatile var reason: String = ""
        private set

    /** Real frames received in this session. The display
     *  reads Live only while frames actually arrive — a
     *  session with zero frames never claims Live. */
    @Volatile var framesSeen: Long = 0
        private set
    @Volatile var lastFrameAt: Long = 0
        private set

    /** Card view state: attached or not, its size step,
     *  and a generation that bumps on every exit (a view
     *  holding a frame from an older generation must
     *  drop it — frames are never kept past the view). */
    @Volatile var cardAttached: Boolean = false
        private set
    @Volatile var sizeStep: Int = 1
        private set
    @Volatile var viewGeneration: Long = 0
        private set

    companion object {
        /** The card's frame-area heights (dp) per size
         *  step — Small / Medium / Large. */
        val SIZE_DPS = listOf(200, 360, 560)
        val SIZE_LABELS = listOf("Small", "Medium", "Large")
    }

    fun frameHeightDp(): Int = SIZE_DPS[sizeStep]
    fun sizeLabel(): String = SIZE_LABELS[sizeStep]

    /** True while a consented projection session stands
     *  (starting, live, taken over, or handing back). */
    fun capturing(): Boolean =
        state == State.STARTING || state == State.LIVE ||
            state == State.TAKEN_OVER || state == State.RETURNING

    /** True while the owner holds the phone: automation
     *  queues park and the accessibility service refuses
     *  new actions. RETURNING stands here too — the hand
     *  is not back until the fresh read lands. */
    fun automationBlocked(): Boolean =
        state == State.TAKEN_OVER || state == State.RETURNING

    /** True in the hand-back window: the next automation
     *  step must re-read the screen before anything acts. */
    fun awaitingFreshRead(): Boolean = state == State.RETURNING

    /** The consented-path rule for NovaLiveCapture's
     *  screen kind: a screen capture may fire only while
     *  this session is capturing — the MediaProjection
     *  consent the owner granted is the flow that was
     *  missing; without it the refusal stands. */
    fun screenCaptureAllowed(): Boolean = capturing()

    /** The exact state line the card and the live view
     *  read. LIVE claims "Live" only with frames seen. */
    fun stateLabel(): String = when (state) {
        State.IDLE -> "Not sharing"
        State.AWAITING_CONSENT -> "Waiting for your permission"
        State.STARTING -> "Starting…"
        State.LIVE -> if (framesSeen > 0) "Live" else "Starting…"
        State.TAKEN_OVER -> "Paused — you have control"
        State.RETURNING -> "Handing back — reading the screen…"
        State.DENIED -> "Permission denied — sharing is off"
        State.REVOKED -> "Sharing was stopped by Android"
        State.STOPPED -> "Sharing stopped"
        State.FAILED -> "Sharing failed: $reason"
        State.UNAVAILABLE -> "Live display unavailable: $reason"
    }

    // ---------- session events ----------

    /** The owner's tap on the start control — the ONLY
     *  road into a consent request. Accepted from rest
     *  and from any terminal state (a new session);
     *  refused while a session already stands. */
    @Synchronized
    fun ownerStart(): Boolean {
        if (capturing() || state == State.AWAITING_CONSENT) return false
        sessionId++
        framesSeen = 0
        lastFrameAt = 0
        reason = ""
        state = State.AWAITING_CONSENT
        return true
    }

    /** Android's consent result: granted. Accepted ONLY
     *  from AWAITING_CONSENT — a grant that arrives with
     *  no owner-started request standing is refused, so
     *  no capture can begin without the tap + the system
     *  dialog, in that order. */
    @Synchronized
    fun consentGranted(): Boolean {
        if (state != State.AWAITING_CONSENT) return false
        state = State.STARTING
        return true
    }

    /** Android's consent result: denied / dialog closed. */
    @Synchronized
    fun consentDenied(): Boolean {
        if (state != State.AWAITING_CONSENT) return false
        state = State.DENIED
        return true
    }

    /** The device cannot offer capture at all (no
     *  MediaProjection service, service class missing):
     *  the exact state, named, from the consent seat. */
    @Synchronized
    fun consentUnavailable(why: String): Boolean {
        if (state != State.AWAITING_CONSENT) return false
        reason = why
        state = State.UNAVAILABLE
        return true
    }

    /** A real frame arrived from the projection. Only a
     *  capturing session counts frames; the first frame
     *  is what turns STARTING into LIVE. */
    @Synchronized
    fun frame(ts: Long): Boolean {
        if (!capturing()) return false
        framesSeen++
        lastFrameAt = ts
        if (state == State.STARTING) state = State.LIVE
        return true
    }

    /** Take over (the card's button): automation blocks
     *  from this instant. Only from LIVE — a session
     *  with no frames yet has nothing to hand over. */
    @Synchronized
    fun takeOver(): Boolean {
        if (state != State.LIVE) return false
        state = State.TAKEN_OVER
        return true
    }

    /** Return to Nova (the card's button): ends human
     *  control but does NOT unblock automation — the
     *  machine stands in RETURNING until the fresh read. */
    @Synchronized
    fun returnToNova(): Boolean {
        if (state != State.TAKEN_OVER) return false
        state = State.RETURNING
        return true
    }

    /** The fresh screen read after a hand-back has
     *  landed (called by the automation roads only,
     *  after their structured read of the CURRENT
     *  screen): the one road out of RETURNING into
     *  LIVE, and the moment automation unblocks. */
    @Synchronized
    fun freshReadDone(): Boolean {
        if (state != State.RETURNING) return false
        state = State.LIVE
        return true
    }

    /** Stop sharing (the card's own control, the
     *  notification's stop, and Nova's chat STOP through
     *  [NovaLiveDisplay.stopFromChatStop]): the session
     *  ends whole — capture off, automation unblocked
     *  (the run's own roads re-read before acting, as
     *  they always do), nothing left standing. */
    @Synchronized
    fun stopSharing(): Boolean {
        if (!capturing() && state != State.AWAITING_CONSENT) return false
        state = State.STOPPED
        return true
    }

    /** Android revoked the projection (the system's own
     *  stop, the status-bar kill, a policy revoke): the
     *  MediaProjection.Callback lands here. */
    @Synchronized
    fun revoked(): Boolean {
        if (!capturing() && state != State.AWAITING_CONSENT) return false
        state = State.REVOKED
        return true
    }

    /** The foreground service died or could not start
     *  the projection: named, terminal, nothing stuck. */
    @Synchronized
    fun serviceFailed(why: String): Boolean {
        if (!capturing() && state != State.AWAITING_CONSENT) return false
        reason = why
        state = State.FAILED
        return true
    }

    // ---------- card events ----------

    /** The card opened into the chat (or re-attached):
     *  a view state only — it never starts capture. */
    @Synchronized
    fun openCard() {
        cardAttached = true
    }

    /** Exit (the card's close): the view detaches and
     *  its frames are dropped (the generation bump is
     *  the drop signal). The capture session is NOT
     *  touched — Stop sharing is the control that ends
     *  it; the still-running session stays visible in
     *  the system notification and on the live view. */
    @Synchronized
    fun exitCard() {
        cardAttached = false
        viewGeneration++
    }

    /** The size control: cycle Small → Medium → Large →
     *  Small. Purely the card's geometry; nothing else
     *  in the session moves. */
    @Synchronized
    fun resize(): Int {
        sizeStep = (sizeStep + 1) % SIZE_DPS.size
        return sizeStep
    }

    /** Direct size set (clamped to the table). */
    @Synchronized
    fun resizeTo(step: Int): Int {
        sizeStep = step.coerceIn(0, SIZE_DPS.size - 1)
        return sizeStep
    }
}

/**
 * The one holder: the machine the service, the card,
 * the activity, the automation fences and the
 * accessibility service all read and drive. Side-effect
 * hooks (stopping the service, clearing the frame
 * slot) are registered by the glue so this file stays
 * free of android.* — the machine above is the pure
 * record; the doors below are the app's hands on it.
 */
object NovaLiveDisplay {

    @Volatile
    var machine: NovaLiveDisplayMachine = NovaLiveDisplayMachine()
        private set

    /** Registered by NovaLiveDisplayService while it
     *  runs: tears the projection down. Cleared when the
     *  service stops, so a stop door with no service
     *  standing is a clean no-op on the glue side. */
    @Volatile
    var stopHook: (() -> Unit)? = null

    /** Registered by the frame slot's owner: drops the
     *  held frame (session end / card exit). */
    @Volatile
    var frameClearHook: (() -> Unit)? = null

    private fun fireStopGlue() {
        try { stopHook?.invoke() } catch (e: Exception) { }
        try { frameClearHook?.invoke() } catch (e: Exception) { }
    }

    // ---------- reads (the fences' doors) ----------

    fun state(): NovaLiveDisplayMachine.State = machine.state
    fun stateLabel(): String = machine.stateLabel()
    fun capturing(): Boolean = machine.capturing()
    fun awaitingFreshRead(): Boolean = machine.awaitingFreshRead()
    fun screenCaptureAllowed(): Boolean = machine.screenCaptureAllowed()

    /** The accessibility service's gate (Java door):
     *  while the owner holds the phone, every mutating
     *  accessibility action is refused at the service. */
    @JvmStatic
    fun automationBlocked(): Boolean = machine.automationBlocked()

    // ---------- event doors ----------

    fun ownerStart(): Boolean = machine.ownerStart()
    fun consentGranted(): Boolean = machine.consentGranted()
    fun consentDenied() { machine.consentDenied() }
    fun consentUnavailable(why: String) { machine.consentUnavailable(why) }
    fun onFrame(ts: Long) { machine.frame(ts) }
    fun takeOver(): Boolean = machine.takeOver()
    fun returnToNova(): Boolean = machine.returnToNova()

    /** The automation roads' hand-back note: their fresh
     *  structured read of the current screen has landed,
     *  so automation may unblock. */
    fun noteFreshRead() { machine.freshReadDone() }

    /** Stop sharing from any surface (card button,
     *  notification stop): machine first, then the glue
     *  teardown — the service's own stop callback finds
     *  the machine already terminal and just cleans up. */
    fun stopSharing() {
        if (machine.stopSharing()) fireStopGlue()
    }

    /** Nova's chat STOP: the session ends with the work
     *  it was watching — STOP cancels pending as well as
     *  active work, and a capture left running behind a
     *  stopped job would be neither. */
    fun stopFromChatStop() {
        if (machine.stopSharing()) fireStopGlue()
    }

    /** Android revoked the projection: the machine goes
     *  terminal and the glue tears down (the service is
     *  usually already dying on this road; its cleanup
     *  is idempotent). */
    fun onProjectionRevoked() {
        if (machine.revoked()) fireStopGlue()
    }

    /** The service failed or died under a standing
     *  session: named on the machine, frames dropped,
     *  nothing left capturing or blocked. */
    fun onServiceFailed(why: String) {
        if (machine.serviceFailed(why)) {
            try { frameClearHook?.invoke() } catch (e: Exception) { }
        }
    }

    /** The service confirms it is fully down: if the
     *  machine somehow still stands capturing (service
     *  killed without its callback), close the session
     *  honestly rather than leave a phantom Live. */
    fun onServiceDown() {
        if (machine.capturing()) {
            machine.serviceFailed("the display service stopped")
            try { frameClearHook?.invoke() } catch (e: Exception) { }
        }
        stopHook = null
    }

    // ---------- card doors ----------

    fun openCard() { machine.openCard() }

    /** Exit: detach the view and drop the frames it
     *  held. Capture is untouched (see the machine). */
    fun exitCard() {
        machine.exitCard()
        try { frameClearHook?.invoke() } catch (e: Exception) { }
    }

    fun resize(): Int = machine.resize()
}
