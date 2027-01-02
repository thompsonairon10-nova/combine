package com.nova.agent

import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * NovaTurnContext — the ONE per-turn object (vc110 + vc111,
 * composition contract: workers/track-vc110-composition.md
 * §2/§2.6/§3 — "one object, vc110 first"; reconciled at the
 * vc111 freeze under contract §5.3 R-2: vc110's freeze landed
 * its own latch holder of this name, so that type is the shell
 * of record and vc111's fields joined it here — adoption is
 * total, the fields are never split across two holders).
 *
 * ONE object per turn: created once at the send hand-off, never
 * copied, never re-created mid-turn. It holds, in exactly one
 * place, the state that used to live in NovaChat singleton
 * globals (contract §2.5) plus vc110's class latch, its
 * deliberation latch (vc110 Amendment 4) and the serving
 * fields (§2.2/§2.4). The turn class itself is
 * [NovaBrains.TurnClass] — the enum vc110's freeze landed
 * inside NovaBrains; there is no second TurnClass declaration.
 * Identity fields (§2.1) are immutable; mutable turn state is
 * @Volatile where any thread may touch it.
 *
 * This file defines the object, its classifier and its
 * registry only. Consumers (NovaChat's send/claim/settle wiring,
 * the brain legs, the tool branches, the UI) are re-pointed at
 * it by later workers; the NovaChat globals it replaces are
 * deleted by the build that moves them, not mirrored here.
 */

/** The shipped entry road a turn arrived by (contract §2.1:
 *  replaces the bare fromQueue flag with the named road). */
enum class TurnOrigin { OWNER, CRON, QUEUE_DRAIN, FALLBACK_DRAIN }

/** The turn's lifecycle state (contract §2.5/§3). */
enum class TurnState { PENDING, RUNNING, SETTLING, SETTLED, DROPPED_BY_SWITCH }

/**
 * The concurrent lane a turn runs in (nova-concurrent lane;
 * owner order 2026-11-23 14:09 EST — "Nova works like
 * Muse"). STANDARD: every shipped creation — a turn that
 * claimed an idle chat, a machine send, a drained context.
 * TALK: a concurrent conversation turn claimed while work
 * runs on its chat — read-only at the tool funnel (its
 * sendClass is SEND_READ_ONLY by the sorter's override),
 * answered while the job runs. JOB: a concurrent work turn
 * claimed while another turn runs on its chat — its own
 * job, never a fold into the running one. The role is set
 * by NovaChat's sorter on the send thread between create
 * and claim; it never changes after.
 */
enum class ConcurrentRole { STANDARD, TALK, JOB }

/**
 * One steered message waiting in a running turn's inbox
 * (contract §2.3). [landedRound] is set by the loop-head drain:
 * the round at which the steer entered the turn's messages;
 * null while it is still pending.
 */
class SteerEntry(val text: String, val receivedAtMs: Long) {
    @Volatile var landedRound: Int? = null
}

/**
 * The vc110 latch's pure derivation inputs (contract §2.2/§2.4):
 * the origin-marker rule and the route display-name table. Pure
 * and side-effect free, so fixtures drive them directly.
 */
object NovaTurnClassifier {
    // Require a complete social utterance. A greeting before a request is still a request.
    private val greeting = Regex("""^(?:hi+|hey+|hello+|yo+|good (?:morning|afternoon|evening)) (?:nova )?""")
    private val punctuation = Regex("""[^\p{L}\p{N}/]+""")
    private val social = listOf(
        """hi+|hey+|hello+|yo+|sup|wassup|what s up|whats up|what s new|good (?:morning|afternoon|evening|night)""",
        """how (?:are |r )?(?:you|u)(?: doing| feeling| been)?(?: today| tonight| this morning)?""",
        """how(?: s|s| is) (?:it going|your day(?: going)?|everything|life)|how have you been|how was your day""",
        """what (?:are )?(?:you|u) (?:doing|up to)|how about (?:you|u)|and you|what about you""",
        """(?:i m |im |i am |doing |feeling )?(?:doing |feeling )?(?:good|great|fine|okay|tired|happy|sad|bored|alright)(?: today| too| thanks)?""",
        """i (?:love|miss) you(?: too)?|thanks(?: a lot)?|thank you(?: so much)?|you re welcome|nice to meet you|good to see you""",
        """tell me a joke|let s (?:chat|talk)|can we (?:talk|chat)|talk to me|see you later|bye+|goodbye|lol|haha+"""
    ).map { Regex(it) }

    // Conversation is the default. Keep tools available for ambiguous follow-ups.
    private val analysisRequest = Regex(
        """(?i)\b(?:analy[sz]e|diagnose|debug|troubleshoot|compare|evaluate|calculate|prove|derive|investigate|audit|reason through|think (?:hard|deeply|through)|step by step|trade[ -]?offs|root cause|in depth|pros and cons)\b""")
    private val taskRequest = Regex(
        """(?i)^(?:(?:hey|hi|hello|nova|please|can you|could you|would you|can u|i need you to|i want you to)[, :]+)*(?:build|rebuild|make|create|write|run|fix|download|install|update|pull|clone|repair|design|paint|draw|edit|code|deploy|push|send|open|check|search|find|schedule|remind|call|delete|remove|test|review|look up|set up)\b""")

    fun requiresWork(text: String): Boolean {
        val request = text.trim()
        return request.startsWith("/") || request.contains("```") ||
            analysisRequest.containsMatchIn(request) || taskRequest.containsMatchIn(request)
    }

    fun isSmallTalk(text: String): Boolean {
        if (text.length > 160) return false
        val words = text.lowercase().replace(punctuation, " ").trim()
        val body = words.removePrefix("nova ").removeSuffix(" nova")
        val afterGreeting = body.replaceFirst(greeting, "")
        return social.any { it.matches(body) || it.matches(afterGreeting) }
    }

    /**
     * The scheduled-job origin marker: the literal prefix built
     * at NovaWorkService.java:575 —
     * `"Scheduled job “" + jobName + "”: " + task`
     * (opening curly quote U+201C after "Scheduled job ").
     */
    const val CRON_MARKER: String = "Scheduled job “"

    /** True iff [userText] carries the scheduled-job origin marker. */
    fun isCronOrigin(userText: String): Boolean = userText.startsWith(CRON_MARKER)

    /**
     * The latch rule (contract §2.2): WORK iff the text carries
     * the scheduled-job origin marker; TALK otherwise. No text
     * scoring, no fuzzy classifier.
     */
    fun classFor(userText: String): NovaBrains.TurnClass =
        if (isCronOrigin(userText)) NovaBrains.TurnClass.WORK else NovaBrains.TurnClass.TALK

    /**
     * The pick display-name table (the six picks): one table,
     * beside NovaBrains.pickSlotName — the pick's plain name,
     * the serving face's whole label for the pick dimension.
     */
    fun pickDisplayName(pick: NovaBrains.Pick): String = NovaBrains.pickDisplayName(pick)
}

class NovaTurnContext(
    // ---- §2.1 identity & seal: written once at creation ----
    val turnId: String,
    val chatId: String,
    val accountGeneration: Int,
    val accountScope: String,
    val origin: TurnOrigin,
    val userText: String,
    /** The consumed dictation marker (contract §2.2): spoken
     *  input is classification-neutral evidence — it never sets
     *  [voiceConversation]. Immutable after claim. */
    val spokenInput: Boolean,
    val attachment: JSONObject?,
    /** The unified loop's ingest classification (beat (a)):
     *  what this turn began as — an ordinary WORK turn, or a
     *  SEND (an upload or a link with no work word) that is
     *  read-only at the tool funnel. Computed once at creation
     *  by the registry from the turn's own text + attachment +
     *  origin (machine origins are jobs — always WORK); direct
     *  constructions default to WORK. Immutable after creation,
     *  like the rest of the §2.1 seal. */
    val sendClass: NovaLoop.SendClass = NovaLoop.SendClass.WORK,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val socialOnly = NovaTurnClassifier.isSmallTalk(userText)
    @Volatile var directChat = origin == TurnOrigin.OWNER && attachment == null &&
        !NovaTurnClassifier.isCronOrigin(userText) && (socialOnly || !NovaTurnClassifier.requiresWork(userText))

    /** vc111 (B1): true when a drain (the hygiene fold's
     *  post-fold drain, the settle drain, the fallback drain)
     *  claimed this context out of the pending queue, whatever
     *  its [origin] — set by the claiming drain before it runs
     *  the turn. */
    @Volatile var claimedFromQueue: Boolean = false

    /** Multi-job lane: a claim for this context has been
     *  started (its turn thread is launched and will claim
     *  it at its body head). Set by every immediate-claim
     *  road and by the scheduler drain at launch, so the
     *  drain's pick never selects a context whose claim is
     *  already in flight — a job is never run twice. */
    @Volatile var claimStarted: Boolean = false

    /** vc135 (build 65 freeze form): the door-continuation
     *  annotation for this turn — set by NovaChat's send
     *  path when a chat door saved or refused part of the
     *  message and released the rest (gated
     *  save-and-continue); runTurn joins it to the SENT
     *  message array as a trailing user-role note. It is
     *  NEVER stored in the transcript. On the lane base
     *  this rode a queuedDoorNote field beside the single
     *  queued text; the registry form carries it on the
     *  context itself. */
    @Volatile var voiceOwnerId: String = ""
    @Volatile var doorNote: String? = null

    /** Build 91 (2026-11-27): a call-sight frame riding
     *  this turn BESIDE the §2.1 seal — deliberately NOT the
     *  sealed [attachment]. The seal's attachment feeds
     *  NovaLoop.classifySend at create (an attachment-bearing
     *  owner send with no work word classifies SEND_READ_ONLY),
     *  and a call frame must never reclassify a spoken call
     *  turn: his words are conversation, not an upload. So
     *  the frame is armed on NovaChat before the send, lands
     *  here from sendInternal's create sites (after the seal
     *  and its classification are computed), and is read by
     *  runTurnBody's userMsg image arm only. It is never
     *  stored in the transcript and never enters history. */
    @Volatile var callFrameAttachment: JSONObject? = null

    /** The concurrent lane this turn runs in (nova-concurrent
     *  lane): STANDARD unless NovaChat's mid-work sorter
     *  claimed the turn concurrently — TALK for a conversation
     *  turn answered while a job runs, JOB for a second job
     *  running alongside the first. Set once by the sorter
     *  between create and claim; read by the drains (lane
     *  room), the bend target pick, and the state answer. */
    @Volatile var concurrentRole: ConcurrentRole = ConcurrentRole.STANDARD

    /** The code-attached concurrency note this turn's own
     *  user message carries (nova-concurrent lane): composed
     *  by NovaChat at claim from the registry + the steps
     *  feed (NovaAnswerStraight.concurrentJobNote /
     *  concurrentTalkNote), attached at the userMsg seam in
     *  runTurnBody, turn-local — the stored transcript never
     *  carries it. "" for a STANDARD turn. */
    @Volatile var concurrentNote: String = ""

    /** BUILD 69 (in-hand rule): the pull this turn must hand
     *  back instead of searching again — set at the turn's
     *  prompt assembly when NovaInHand decides HAND_BACK,
     *  read at the tool funnel (a search call on such a turn
     *  is refused with the in-hand note). Empty = no
     *  hand-back stands for this turn. */
    @Volatile var inHandLabel: String = ""

    // ---- SPEC-SLOT64 §4: the JobRecord isolation block ----
    // This context IS her JobRecord (job_id = turnId,
    // session_id = chatId, origin_turn_id = its own send,
    // status = state, steps = its NovaSteps ledger under
    // ownerKey = turnId). The isolation block, as data:

    /** allow_implicit_fold — the invariant as a field: no
     *  road in the send path may append to this record's
     *  prompt, task list, or step ledger except an explicit
     *  targeted control (the steer drain, on a BEND verdict
     *  that names this job). Always false; there is no
     *  setter and no true anywhere in the tree. */
    val allowImplicitFold: Boolean = false

    /** scratchpad_namespace (derived, never stored): this
     *  job's isolated scratchpad seat — its turn-local
     *  message array, its per-turn wall/pivot registries and
     *  its owner-keyed step ledger all live under it. */
    val scratchpadNamespace: String get() = "jobs/$turnId/scratchpad"

    /** The resource leases this job declares (SPEC-SLOT64
     *  §6.2): acquired at claim through NovaJobLeases,
     *  heartbeated at the loop head, released at settle.
     *  Empty for every shipped creation path today — the
     *  mechanism stands complete at the scheduler layer and
     *  a future job class declares its resources here
     *  without touching the scheduler. */
    @Volatile var declaredLeases: List<NovaJobLeases.LeaseRequest> = emptyList()

    /** The lease ids this job currently holds (claim →
     *  settle), written by NovaChat's lease wiring. */
    val heldLeaseIds: MutableList<String> =
        Collections.synchronizedList(ArrayList<String>())

    /** blocked_on_lease (SPEC-SLOT64 §6.2): the resource key
     *  this job waits on, when a claim found its declared
     *  lease held — the display names it ("Waiting on lock:
     *  …"). Null when not blocked. */
    @Volatile var blockedOnLease: String? = null

    /** queue_reason (multi-job lane): WHY this job waits,
     *  stamped on its own record by NovaChat's admission —
     *  "cap" when it waits for a free work lane (the
     *  per-chat or the process-wide cap), "lease" when it
     *  waits on a declared lease ([blockedOnLease] names
     *  the resource). "" when the job is not waiting.
     *  Cleared at claim. A queued job's record says so —
     *  this field, its state and its place in
     *  NovaTurnRegistry.pendingWorkQueue are the saying. */
    @Volatile var queueReason: String = ""

    /** This job's status word, derived from its own state
     *  (multi-job lane): the one word every reader of the
     *  record — the state answer, the work display, a later
     *  pull of the record — reads for this job. A PENDING
     *  work job reads "queued" (its [queueReason] and its
     *  queue position say the rest); a PENDING talk turn is
     *  a claim in flight, never a queued job, and reads
     *  "pending". */
    fun jobStatusWord(): String = when (state) {
        TurnState.PENDING ->
            if (concurrentRole != ConcurrentRole.TALK) "queued" else "pending"
        TurnState.RUNNING -> "running"
        TurnState.SETTLING -> "settling"
        TurnState.SETTLED -> "settled"
        TurnState.DROPPED_BY_SWITCH -> "dropped_by_switch"
    }

    /** Derived from [origin] where shipped code branches on the
     *  old fromQueue flag; no stored duplicate (contract §2.1).
     *  A drain-claimed context reads as from-queue too. */
    val fromQueue: Boolean get() = origin == TurnOrigin.QUEUE_DRAIN || claimedFromQueue

    // ---- lifecycle ----
    @Volatile var state: TurnState = TurnState.PENDING

    /** Any thread may set this (stop resolution, account-switch
     *  seal); the owning turn's loop reads it (contract §2.5). */
    @Volatile var stopRequested: Boolean = false

    // ---- §2.2 the vc110 latch + serving fields ----
    /** Latched once at claim by [latch]; read-only thereafter. */
    @Volatile var turnClass: NovaBrains.TurnClass = NovaBrains.TurnClass.TALK

    /** The shipped turnVoiceConversation, re-bounded by the
     *  amended voice boundary: on this tree nothing sets it at
     *  claim (dictation sets [spokenInput] only); it may only
     *  rise mid-turn, never lower. */
    @Volatile var voiceConversation: Boolean = false

    /**
     * The turn's deliberation latch (vc110 Amendment 4, carried
     * into this object at the vc111 freeze per contract §5.3
     * R-2): a WORK-SIDE escalation state on this same one
     * per-turn object — in the latch's terms REASONING is a
     * work-side kind (vc111 composition), and [turnClass] stays
     * {TALK, WORK}; the latch is the separate fact that this
     * turn has entered deliberation, fed to
     * [NovaBrains.callShapeFor] beside the class on every
     * round. Set only by deterministic code events, never by
     * message-text guessing; sticky once set for the turn's
     * deliberation rounds; a steered message inherits it with
     * the rest of the context. In this build nothing sets it
     * yet (the named vc110 residual: the debugging loop reasons
     * in deterministic code outside chat turns).
     */
    @Volatile var deliberation: Boolean = false

    /** The kind of the most recent brain call this turn made;
     *  null before the first. Written by the brain leg beside
     *  [currentModel]/[currentSeatName]/[servingRound]. */
    @Volatile var currentPick: NovaBrains.Pick? = null
    @Volatile var currentModel: String = ""
    @Volatile var currentSeatName: String = "" // the six picks: the pick display name serving this turn
    @Volatile var servingRound: Int = 0

    // ---- §2.5 per-turn state (the moved NovaChat globals) ----
    @Volatile var streamingText: String = ""
    @Volatile var streamingActive: Boolean = false
    @Volatile var typingActive: Boolean = false
    @Volatile var decidingStreamed: Boolean = false
    @Volatile var replyText: String? = null
    @Volatile var replyChatId: String? = null
    @Volatile var dispatchCount: Int = 0
    @Volatile var rosterSlug: String? = null
    /* vc212: onLocalBrain CUT with the local brain — the turn's
       local-brain marker has no local turn left to mark; its one
       reader (the image door's local refusal in NovaChat) is
       removed with it. */
    @Volatile var pendingAttachRecord: JSONObject? = null

    // ---- vc108 tool valve (contract §2.5; methods below) ----
    @Volatile var toolValveOpen: Boolean = false

    /** The tool names the current request advertised: a
     *  thread-safe set whose CONTENTS [noteSentToolNames]
     *  replaces wholesale per request, exactly as the shipped
     *  global was replaced. */
    val sentToolNames: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet<String>())

    /** The shipped recorded-router-kind beside [sentToolNames]:
     *  NovaChat's `turnToolSeatKind` — a non-null CallShape,
     *  WORKING until the first request records its kind. */
    @Volatile var turnToolSeatKind: NovaBrains.CallShape = NovaBrains.CallShape.WORKING

    @Volatile var toolRequestCount: Int = 0

    /** Per-turn wall registry (the shipped turnWalls). */
    val walls: NovaTurnWall.Registry = NovaTurnWall.Registry()

    /** Per-turn pivot registry (the shipped turnPivots). */
    val pivots: NovaTurnWall.Registry = NovaTurnWall.Registry()

    // ---- the unified loop's per-turn state ----

    /** The loop guard (beats (d)/(e)/(f)): the turn's step
     *  snapshots, the no-progress rule, the rewind budget, the
     *  step cap. Seeded with the goal digest — the SHA-256 of
     *  this turn's own user text. */
    val loopGuard: NovaLoop.Guard = NovaLoop.Guard(NovaLoop.sha256Hex(userText))

    /** The per-step door (beat (b)): tools closed for the rest
     *  of this turn because their call already repeated with
     *  the same result. Written only by the loop's rewind leg;
     *  read at the funnel on every call. */
    val loopDoorClosed: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet<String>())

    /** Exact web-search queries already run in this turn. A
     *  repeat is refused before another request is sent; its
     *  first refusal is shown once, later identical retries are
     *  kept out of the steps feed while the loop guard handles
     *  continued circling. */
    val searchQueryGuard: NovaLoop.SearchQueryGuard = NovaLoop.SearchQueryGuard()

    /** Exact page URLs already read in this turn — the
     *  web_fetch twin of [searchQueryGuard]: a repeat read is
     *  refused before another request is sent, so the earlier
     *  read is reused and an unreadable page is not retried. */
    val readUrlGuard: NovaLoop.ReadUrlGuard = NovaLoop.ReadUrlGuard()

    /** The hosts this turn's searches have actually returned —
     *  the trail the same-source-again check reads (a varied
     *  query that brings back only sources already in hand is
     *  named, and the search branch answers it with its stop
     *  note instead of letting the circling run). */
    val searchSourceTrail: NovaLoop.SearchSourceTrail = NovaLoop.SearchSourceTrail()

    /** The turn's executed-call outcomes (beat (g)): every
     *  call the main loop executed, in order, with the success
     *  read of its result — the record the code-side claim
     *  check judges the closing answer against. */
    private val loopOutcomeList: MutableList<NovaLoop.ToolOutcome> =
        Collections.synchronizedList(ArrayList())

    /** Record one executed call's outcome (the loop wiring,
     *  beside the tool-record capture). */
    fun noteLoopOutcome(name: String, ok: Boolean) {
        loopOutcomeList.add(NovaLoop.ToolOutcome(name, ok))
    }

    /** The outcomes as an immutable copy, for the claim check
     *  at the settle seam. */
    fun loopOutcomes(): List<NovaLoop.ToolOutcome> =
        synchronized(loopOutcomeList) { loopOutcomeList.toList() }

    /* vc212: drainAfterTurn CUT with the local brain — its only
       consumer was the fallback-queue drain trigger in NovaChat,
       removed with the queue it drained. The scheduler drain is
       the standing drain and never read this flag. */

    // ---- AUTO-RESUME (owner order 2026-11-25) ----

    /** The classified failure exit this turn settled
     *  through (NovaAutoResume's KIND_* constants), "" while
     *  none — written once by NovaChat's failure exits (the
     *  first mark stands), read once by the settle hook.
     *  A turn that answered, stopped at his word, or dropped
     *  by switch never carries one. */
    @Volatile var failureExitKind: String = ""

    /** The step the failure exit stopped at, in the step
     *  record's own words (its doing phrase) — the "at what
     *  step" of the chain record and his report. */
    @Volatile var failureStep: String = ""

    /** True when this turn's settle spoke through the
     *  brain-failure road (NovaChat.fallbackPath's queued /
     *  unavailable legs): the road's line stands as the
     *  turn's answer, and a resume chain reading this settle
     *  closes as brain-ended — never "finished". */
    @Volatile var brainRoadSettled: Boolean = false

    /** The auto-resume chain this turn belongs to (the
     *  chain's id is its ORIGINAL turn's id), "" for an
     *  ordinary turn. Set only on a context the settle hook
     *  creates; the original turn's own field stays "". */
    @Volatile var resumeChainId: String = ""

    /** This turn's try number within its chain (1 = the
     *  original try — only ever set on resume contexts,
     *  where it is 2 or more). */
    @Volatile var resumeAttempt: Int = 0

    /** TASK-CONTEXT REPAIR (owner instruction 2026-12-05
     *  17:24 EST, item 4): true when this turn's work was
     *  stopped because he CHANGED TASKS — a new instruction
     *  superseded it (the send sort's ORDER lane sets this,
     *  beside stopRequested, on the work it replaces). The
     *  distinction the settle hook reads: his explicit STOP
     *  is final (the chain closes stopped), but a superseded
     *  task PARKS preserved (NovaAutoResume's
     *  OUTCOME_PARKED_OWNER) — unfinished, never auto-resumed,
     *  resumable only by his word. */
    @Volatile var supersededBySwitch: Boolean = false

    var toolPruneCount: Int = 0
    var toolPruneFolded: Int = 0

    /** The steer inbox (contract §2.3): a synchronized FIFO
     *  list; only the registry/sorter appends, only the owning
     *  turn's loop drains it. */
    @Volatile var heldToolNames: Set<String> = emptySet()
        private set

    @Synchronized fun setToolHeld(name: String, held: Boolean) {
        heldToolNames = if (held) heldToolNames + name else heldToolNames - name
    }

    val steerInbox: MutableList<SteerEntry> =
        Collections.synchronizedList(ArrayList<SteerEntry>())

    /** BUILD 87 PART 2: the turn's standing stop signal as one
     *  read — the stop flag OR the account-switch seal. The
     *  automation roads poll this through the predicate
     *  NovaChat.automationStop threads into them; the brain
     *  legs keep their inline form (Vc88StopFixture's census). */
    fun isStopRequested(): Boolean = stopRequested || stale()

    /**
     * The shipped seal predicate, moved not changed (NovaChat's
     * stale() closure: genAtStart/scopeAtStart against the live
     * accessors): NovaChat.accountGeneration() is the shipped
     * function; NovaStore.accountScope is the shipped @Volatile
     * property (NovaStore.kt:47).
     */
    fun stale(): Boolean =
        accountGeneration != NovaChat.accountGeneration() ||
            accountScope != NovaStore.accountScope

    /**
     * The claim-time latch (contract §2.2/§3.2): turnClass from
     * the origin-marker rule on [userText]. voiceConversation
     * stays false on this tree — dictation never sets it
     * ([spokenInput] carries that marker); the field's only
     * setters are the genuine voice-conversation surface and
     * the bounded mid-turn rise.
     */
    fun latch() {
        turnClass = NovaTurnClassifier.classFor(userText)
        // (The router deletion, owner 2026-11-25: the turn's
        // intent route latched here beside its class — the
        // classifier is deleted entire with the router, and
        // no route is latched, applied or recorded any more:
        // every turn walks the one section, Voice rounds
        // aside.)
    }

    // ---- §2.4 serving labels (derived; never stored) ----

    /** "Nova · " + the serving seat's display name, in
     *  barLabels()' shipped full format; "" when no brain call
     *  has derived a kind yet. */
    fun servingLabelFull(): String {
        val pick = currentPick ?: return ""
        return NovaTurnClassifier.pickDisplayName(pick)
    }

    /** The seat display name alone (the shipped short face:
     *  "ERNIE 5.5 Flash" for CHAT — the display name without
     *  its "(seat)" suffix); "" when no kind yet. */
    fun servingLabelShort(): String {
        val pick = currentPick ?: return ""
        return NovaTurnClassifier.pickDisplayName(pick).substringAfter("· ")
    }

    /**
     * Contract §2.4's third derived value, per-object part:
     * this context is the running turn and a seat is serving.
     * The remaining conditions — the pick of record is the
     * router, and this is the currently visible chat's turn —
     * live at the UI seam (the pick and the visible chat are
     * not per-turn facts) and are checked there.
     */
    fun servingLabelActive(): Boolean =
        state == TurnState.RUNNING && currentPick != null

    // ---- vc108 valve, moved as methods (shipped bodies) ----

    /** Clear the valve latch + sent set + round count at a
     *  turn's head — the latch is per-turn, never carried
     *  across turns. (Shipped resetToolValve, NovaChat.kt.) */
    fun resetToolValve() {
        toolValveOpen = false
        synchronized(sentToolNames) { sentToolNames.clear() }
        toolRequestCount = 0
    }

    /** Record the tool set a brain request is about to
     *  advertise, with the request's router kind (shipped
     *  noteSentToolNames, NovaChat.kt). */
    fun noteSentToolNames(names: Set<String>, kind: NovaBrains.CallShape) {
        synchronized(sentToolNames) {
            sentToolNames.clear()
            sentToolNames.addAll(names)
        }
        turnToolSeatKind = kind
        toolRequestCount++
    }

    /** Record an advertised set without changing the recorded
     *  kind (keeps the current [turnToolSeatKind]). */
    fun noteSentToolNames(names: Collection<String>) {
        synchronized(sentToolNames) {
            sentToolNames.clear()
            sentToolNames.addAll(names)
        }
        toolRequestCount++
    }

    /**
     * Fire the safety valve for [name]: latch the full set for
     * the rest of the turn, journal the firing (seat, tool,
     * round — the shipped journal line verbatim), and return
     * the valve result text the model reads as this call's
     * result. The reaching call itself is never executed.
     * (Shipped fireToolValve, NovaChat.kt.)
     */
    fun fireToolValve(name: String): String {
        toolValveOpen = true
        NovaJournal.write(
            "brain", "tool-valve",
            "Tool valve: $name was called on the ${turnToolSeatKind.name.lowercase()} seat's round $toolRequestCount but was not in that round's tool set; the call was not run, and the full tool set rides the rest of this turn."
        )
        return NovaBrains.valveResultText(name)
    }

    /** Latch-only form: open the valve without a named call
     *  (no journal line — the named form above is the shipped
     *  one the tool branch uses). */
    fun fireToolValve() {
        toolValveOpen = true
    }

    companion object {
        /**
         * vc110's pure turn-class latch, kept on the object it
         * classifies (vc110's freeze form; the brain layer's
         * comment in NovaBrains points here): WORK iff [turnText]
         * carries the scheduled-job origin marker, else TALK —
         * the one rule, delegated to [NovaTurnClassifier] so the
         * marker and the rule live in exactly one place.
         */
        fun turnClassFor(turnText: String): NovaBrains.TurnClass =
            NovaTurnClassifier.classFor(turnText)
    }
}

/**
 * NovaTurnRegistry — how concurrent turns' contexts coexist
 * (contract §2.6). PENDING contexts live in byId plus a
 * per-chat FIFO pending list and enter the chat's RUNNING
 * SET at claim. Different chats run fully parallel.
 *
 * nova-concurrent lane (owner order 2026-11-23 14:09 EST —
 * "Nova works like Muse"; architectural spec 14:14 EST):
 * the per-chat claim used to be a single slot (byChat:
 * chatId → one turnId), which made the chat single-file by
 * construction — a second message had nowhere to run, so it
 * queued or folded. The registry now keeps a RUNNING SET
 * per chat: a job, a second job, and conversation turns run
 * concurrently on one chat, each its own context with its
 * own lifecycle (queued → running → settled), its own steer
 * inbox, its own step ledger (NovaSteps is owner-keyed).
 * [runningTurnFor] keeps its shipped single-turn contract
 * for its shipped consumers, redefined over the set as the
 * PRIMARY running turn (the earliest-created RUNNING one).
 */
object NovaTurnRegistry {

    /**
     * The scheduler's per-chat concurrency bound for WORK
     * turns (nova-concurrent lane): at most this many jobs
     * run at once on one chat; a further order waits PENDING
     * as its own job record (a queue, never a fold) until a
     * settle frees a lane. TALK turns are not work and are
     * never bounded by it — a question is answered while any
     * number of jobs run. Arbitration lives here, at the
     * scheduler layer — never by merging goals into one
     * prompt.
     */
    const val MAX_CONCURRENT_JOBS_PER_CHAT = 2

    /**
     * The scheduler's PROCESS-WIDE bound for WORK turns
     * (multi-job lane, owner order 2026-11-24 23:45 EST —
     * several jobs truly running at once, none starving
     * another): at most this many work turns run at once
     * across ALL chats; a further work order waits PENDING
     * in the one global FIFO queue (see [pendingWorkQueue])
     * as its own job record until a settle frees a lane.
     * TALK turns are not work and are never bounded by it.
     *
     * Why 3: her phone is a Galaxy A16 with ~3.6 GB of RAM.
     * One work turn can hold a full brain context, stream
     * state and tool processes (her Linux payload, roster
     * sub-loops of up to 3 workers inside one job). Three
     * concurrent work turns is several, with headroom left
     * for the OS, the UI and the talk lane; a fourth work
     * job queues instead of pushing the phone into memory
     * pressure that would slow — or kill — the jobs already
     * running. The per-chat cap above stands beside it: no
     * single chat can hold all 3 global lanes, so work
     * arriving in another chat is never starved by one
     * chat's jobs.
     */
    const val MAX_CONCURRENT_WORK_GLOBAL = 3

    /**
     * Queue backpressure bound (SPEC-SLOT64 §6.1): at this
     * many PENDING job records on one chat, a further order
     * is still accepted as its own distinct record — with a
     * clear capacity note in chat — never silently dropped
     * and never folded into an active job.
     */
    const val MAX_QUEUE_DEPTH = 16

    /** The scheduler's admission verdict for one context
     *  (SPEC-SLOT64 §6.3's dispatch order, as a pure seam):
     *  CLAIM (a lane is open and its leases can be
     *  satisfied), QUEUE_CAP (the work lanes are full — it
     *  waits as its own record), QUEUE_LEASE (a lane is open
     *  but a declared lease is held — it waits blocked_on_
     *  lease, and the drain SKIPS it for a later job whose
     *  leases can be satisfied). */
    enum class Admission { CLAIM, QUEUE_CAP, QUEUE_LEASE }

    /**
     * Admission, pure: TALK turns always CLAIM (queries
     * never enter the scheduler queue — §6.3 rule 3). A WORK
     * context claims below BOTH caps (per-chat and the
     * process-wide [MAX_CONCURRENT_WORK_GLOBAL]) with its
     * leases satisfiable; leases block before a cap is
     * consulted only when a lane would otherwise be open —
     * at a full cap the reason is the cap either way.
     * [runningWorkGlobal] defaults to [runningWork] so a
     * caller that only knows its chat's count keeps the
     * shipped per-chat meaning exactly.
     */
    fun admission(
        isTalk: Boolean,
        runningWork: Int,
        leaseBlocked: Boolean,
        runningWorkGlobal: Int = runningWork
    ): Admission = when {
        isTalk -> Admission.CLAIM
        runningWork >= MAX_CONCURRENT_JOBS_PER_CHAT -> Admission.QUEUE_CAP
        runningWorkGlobal >= MAX_CONCURRENT_WORK_GLOBAL -> Admission.QUEUE_CAP
        leaseBlocked -> Admission.QUEUE_LEASE
        else -> Admission.CLAIM
    }

    private val seq = AtomicLong(0L)
    private val byId = ConcurrentHashMap<String, NovaTurnContext>()
    private val runningByChat =
        ConcurrentHashMap<String, MutableSet<String>>()
    private val pendingByChat =
        ConcurrentHashMap<String, ConcurrentLinkedQueue<NovaTurnContext>>()
    private val currentLocal = ThreadLocal<NovaTurnContext?>()

    /**
     * vc140: the door-level tool-valve arm — a one-shot,
     * per-chat latch set by the chat doors (NovaChatDoors'
     * builder-order door, Arm B) when a send's message is
     * a build order, consumed by the NEXT [create] for the
     * same chat: the created context starts with its tool
     * valve open, so the full tool set rides the turn from
     * round 1 on any seat. The arm is a bridge across the
     * send path's own ordering — the doors run BEFORE the
     * context exists — and it is fenced to one send:
     * NovaChat's sendInternal clears every standing arm
     * for the send's chat at its head, so an arm can only
     * ever be set (by that send's doors) and consumed (by
     * that send's create) within the same send; a handled
     * door leaves nothing behind, and machine/cron sends
     * neither set nor inherit one. Keyed by chatId, so
     * parallel chats can never cross-consume.
     */
    private val toolValveArms = ConcurrentHashMap<String, Boolean>()

    /** Set the one-shot valve arm for [chatId] (vc140). */
    fun armToolValve(chatId: String) {
        toolValveArms[chatId] = true
    }

    /** Clear any standing valve arm for [chatId] (vc140) —
     *  the send path's head-of-send fence. */
    fun clearToolValveArm(chatId: String) {
        toolValveArms.remove(chatId)
    }

    /** True when a valve arm stands for [chatId] (vc140) —
     *  the read the doors and the fixture drive. */
    fun toolValveArmed(chatId: String): Boolean =
        toolValveArms.containsKey(chatId)

    /**
     * Create + register a PENDING context (contract §3.1 — the
     * send hand-off, where the seal is captured). turnId is
     * "turn-" + a process-wide AtomicLong sequence.
     */
    fun create(
        chatId: String,
        accountGeneration: Int,
        accountScope: String,
        origin: TurnOrigin,
        userText: String,
        spokenInput: Boolean,
        attachment: JSONObject?,
        sendClassOverride: NovaLoop.SendClass? = null
    ): NovaTurnContext {
        val ctx = NovaTurnContext(
            turnId = "turn-" + seq.incrementAndGet(),
            chatId = chatId,
            accountGeneration = accountGeneration,
            accountScope = accountScope,
            origin = origin,
            userText = userText,
            spokenInput = spokenInput,
            attachment = attachment,
            // The unified loop's ingest classification: an
            // OWNER turn that began as an upload or a link with
            // no work word is a read-only send; every other
            // origin (CRON / QUEUE_DRAIN / FALLBACK_DRAIN) is a
            // job or a drain of one — WORK, as authored.
            // nova-concurrent lane: [sendClassOverride], when
            // the mid-work sorter supplies it (a concurrent
            // TALK turn is SEND_READ_ONLY by construction, so
            // the shipped tool funnel refuses work tools on
            // it), replaces the computed class; every shipped
            // caller passes null and keeps the computed class
            // byte-identically.
            sendClass = sendClassOverride ?: NovaLoop.classifySend(
                userText, attachment != null,
                machine = origin != TurnOrigin.OWNER
            )
        )
        // vc140: consume this chat's door-set valve arm, if
        // one stands — the created turn starts with the
        // full tool set latched (see toolValveArms above).
        if (toolValveArms.remove(chatId) == true) {
            ctx.toolValveOpen = true
        }
        byId[ctx.turnId] = ctx
        pendingByChat.computeIfAbsent(chatId) { ConcurrentLinkedQueue() }.add(ctx)
        return ctx
    }

    /** The single resolution every shipped consumer uses
     *  (contract §2.6): the PRIMARY running turn of [chatId],
     *  or null. nova-concurrent lane: with a running SET per
     *  chat, the primary is the earliest-created RUNNING
     *  context — the job he set first. Consumers that need
     *  the whole set use [runningTurnsFor]. */
    fun runningTurnFor(chatId: String): NovaTurnContext? =
        runningTurnsFor(chatId).firstOrNull()

    /**
     * The chat's whole RUNNING set, oldest first
     * (nova-concurrent lane): every context claimed and not
     * yet settled on [chatId] — the running jobs and talk
     * turns the send sort, the stop fan-out, the steps UI
     * set and the drains all read. Order is claim order
     * (createdAtMs, then the turn sequence), so the primary
     * turn is always element 0.
     */
    fun runningTurnsFor(chatId: String): List<NovaTurnContext> {
        val ids = runningByChat[chatId] ?: return emptyList()
        val out = ArrayList<NovaTurnContext>()
        synchronized(ids) {
            for (id in ids) {
                val ctx = byId[id] ?: continue
                if (ctx.state == TurnState.RUNNING) out.add(ctx)
            }
        }
        out.sortWith(
            compareBy<NovaTurnContext> { it.createdAtMs }
                .thenBy { it.turnId.removePrefix("turn-").toLongOrNull() ?: Long.MAX_VALUE }
        )
        return out
    }

    /** How many of [chatId]'s running turns are WORK turns
     *  (nova-concurrent lane): role STANDARD or JOB — the
     *  count the job cap reads. TALK turns never count. */
    fun workRunningCount(chatId: String): Int =
        runningTurnsFor(chatId).count { it.concurrentRole != ConcurrentRole.TALK }

    /** How many WORK turns are running across ALL chats
     *  (multi-job lane): the count the process-wide cap
     *  ([MAX_CONCURRENT_WORK_GLOBAL]) reads. Same work
     *  definition as [workRunningCount] — role STANDARD or
     *  JOB; TALK turns never count. */
    fun workRunningCountGlobal(): Int =
        byId.values.count { it.state == TurnState.RUNNING && it.concurrentRole != ConcurrentRole.TALK }

    /** The one global work queue (multi-job lane): every
     *  PENDING work context across all chats, in FIFO
     *  order (creation order — the same ordering
     *  [runningTurnsFor] reads a running set in). TALK
     *  contexts never stand here: they claim at once and
     *  are never queued. This is the queue a queued job's
     *  record points at — its place in this list is its
     *  place in line. */
    fun pendingWorkQueue(): List<NovaTurnContext> =
        byId.values
            .filter { it.state == TurnState.PENDING && it.concurrentRole != ConcurrentRole.TALK }
            .sortedWith(
                compareBy<NovaTurnContext> { it.createdAtMs }
                    .thenBy { it.turnId.removePrefix("turn-").toLongOrNull() ?: Long.MAX_VALUE }
            )

    /** [turnId]'s place in the global work queue: 1-based
     *  (1 = next in line), 0 when the context is not a
     *  queued work context. Pure read over [pendingWorkQueue]. */
    fun queuePositionOf(turnId: String): Int {
        val idx = pendingWorkQueue().indexOfFirst { it.turnId == turnId }
        return if (idx < 0) 0 else idx + 1
    }

    /**
     * The drain's pick (multi-job lane; SPEC-SLOT64 §6.3's
     * skip rule, implemented): the first context in the
     * global FIFO work queue whose admission — under the
     * LIVE per-chat and global counts and the caller's
     * lease read — is CLAIM. A candidate that cannot run
     * yet (its chat at the per-chat cap, or a declared
     * lease held) is SKIPPED for a later candidate that
     * can: skipped, never failed, never folded, and it
     * keeps its place for the next drain. Null when no
     * queued work can run now (queue empty, or the global
     * cap is full, or every candidate is blocked).
     */
    fun drainCandidate(leaseBlocked: (NovaTurnContext) -> Boolean): NovaTurnContext? {
        val global = workRunningCountGlobal()
        if (global >= MAX_CONCURRENT_WORK_GLOBAL) return null
        for (ctx in pendingWorkQueue()) {
            if (ctx.claimStarted) continue
            val verdict = admission(
                isTalk = false,
                runningWork = workRunningCount(ctx.chatId),
                leaseBlocked = leaseBlocked(ctx),
                runningWorkGlobal = global
            )
            if (verdict == Admission.CLAIM) return ctx
        }
        return null
    }

    /** FIFO snapshot of [chatId]'s PENDING contexts. */
    fun pendingFor(chatId: String): List<NovaTurnContext> =
        pendingByChat[chatId]?.filter { it.state == TurnState.PENDING } ?: emptyList()

    /** The oldest PENDING context for [chatId], or null. */
    fun nextPending(chatId: String): NovaTurnContext? =
        pendingByChat[chatId]?.firstOrNull { it.state == TurnState.PENDING }

    fun anyRunning(): Boolean = byId.values.any { it.state == TurnState.RUNNING }

    fun anyPending(): Boolean = byId.values.any { it.state == TurnState.PENDING }

    /**
     * Slot 64: any turn of any chat still OPEN — RUNNING or
     * PENDING (queued work is non-terminal; the work
     * display's pin and NovaChat.workOpen read this). Pure
     * read over the registry's records.
     */
    fun anyOpen(): Boolean = byId.values.any {
        it.state == TurnState.RUNNING || it.state == TurnState.PENDING
    }

    /** The oldest pending turn's text across all chats — the
     *  compat observable for NovaWorkService's getQueuedText()
     *  poll (the shipped 1-deep queuedText, FIFO-truthful). */
    fun oldestPendingText(): String? =
        byId.values
            .filter { it.state == TurnState.PENDING }
            .minWithOrNull(
                compareBy<NovaTurnContext> { it.createdAtMs }
                    .thenBy { it.turnId.removePrefix("turn-").toLongOrNull() ?: Long.MAX_VALUE }
            )
            ?.userText

    /**
     * Claim (contract §3.2's registry part): latch the class,
     * leave the pending FIFO, enter the chat's RUNNING SET,
     * PENDING -> RUNNING. The caller runs the shipped
     * stale-check first — a stale context settles via
     * [markSettled] instead of claiming. nova-concurrent
     * lane: entering the set (not a single slot) is the
     * whole change — a claim never evicts another running
     * turn, and re-claiming the same context is a no-op
     * (the set add is idempotent).
     */
    fun markClaimed(ctx: NovaTurnContext) {
        ctx.latch()
        pendingByChat[ctx.chatId]?.remove(ctx)
        ctx.state = TurnState.RUNNING
        runningByChat.computeIfAbsent(ctx.chatId) {
            Collections.synchronizedSet(LinkedHashSet<String>())
        }.add(ctx.turnId)
    }

    /**
     * Settle (contract §3.3's registry part): -> SETTLED, or
     * DROPPED_BY_SWITCH when the context is stale against the
     * live seal. Leaves the chat's RUNNING SET (only its own
     * id — a concurrent turn's membership is never touched;
     * the removal is idempotent, so a double settle cannot
     * clobber the set), leaves byId and the pending FIFO.
     */
    fun markSettled(ctx: NovaTurnContext) {
        ctx.state =
            if (ctx.stale()) TurnState.DROPPED_BY_SWITCH else TurnState.SETTLED
        runningByChat[ctx.chatId]?.let { ids ->
            ids.remove(ctx.turnId)
            if (ids.isEmpty()) runningByChat.remove(ctx.chatId, ids)
        }
        pendingByChat[ctx.chatId]?.remove(ctx)
        byId.remove(ctx.turnId, ctx)
    }

    /** Every live context — for the account-switch walk
     *  (contract §2.6: set stopRequested on the outgoing
     *  generation's contexts; each settles itself). */
    fun allContexts(): List<NovaTurnContext> = byId.values.toList()

    /** One live context by its turnId, or null (nova-concurrent
     *  lane: the lease-reclaim site's holder resolution). */
    fun get(turnId: String): NovaTurnContext? = byId[turnId]

    /**
     * Slot 64: an ingress turn id for a message routed
     * WITHOUT creating a turn context (a state answer, a
     * disambiguation ask, a stop) — the audit's turn_routed
     * / question_answered / turn_disambiguation_requested /
     * job_control_applied events still carry the routed
     * turn's own id, minted from the same sequence so ids
     * never collide with a context's.
     */
    fun mintIngressTurnId(): String = "turn-" + seq.incrementAndGet()

    /** The calling thread's own turn context, or null. */
    fun current(): NovaTurnContext? = currentLocal.get()

    /** Run [block] with [ctx] as the calling thread's current
     *  context; the previous value is restored afterwards. */
    fun <T> withCurrent(ctx: NovaTurnContext?, block: () -> T): T {
        val prev = currentLocal.get()
        if (ctx == null) currentLocal.remove() else currentLocal.set(ctx)
        try {
            return block()
        } finally {
            if (prev == null) currentLocal.remove() else currentLocal.set(prev)
        }
    }
}
