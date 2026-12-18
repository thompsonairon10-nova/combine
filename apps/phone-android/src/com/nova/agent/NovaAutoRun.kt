package com.nova.agent

import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * NovaAutoRun — the automation run engine (INV-334..347, INV-360,
 * INV-362/490 data path). Native counterpart of the shipped page's
 * E2/E7/E9 automation stack, rebuilt on the carried native hands:
 *
 *  - Run registry (INV-334): every automation run is registered
 *    with id / origin / actions / state, is queryable, and settles
 *    honestly (done / partial / refused / error / stopped). Runs
 *    open NO work panel — there is no panel in this app; a run's
 *    actions surface as in-chat NovaSteps steps instead (universal
 *    step trigger, owner order 2026-11-15 21:21 EST).
 *  - Live view data (INV-335/336/337): [liveViewJson] + the
 *    [onLiveChanged] hook expose the current run for a live view.
 *    The view itself lives in files this engine does not own (see
 *    work/impl-auto.md, Hooks). Capture consent is PER RUN and is
 *    written ONLY by an owner tap ([grantCaptureConsent] requires
 *    ownerTap=true; [ensureCaptureConsent] grants it only from a
 *    NovaGate card the owner answered). Stopping capture
 *    ([stopCapture]) never stops the run.
 *  - HITL checkpoints (INV-338): [checkpoint] parks the run as
 *    awaiting_human behind the existing NovaGate doors and resumes
 *    or settles on the owner's answer; a captcha / code-sent
 *    checkpoint also resumes on a timed success-signal (the kind
 *    absent for 2 consecutive ~2.5s polls), and every checkpoint
 *    is bounded at 15 minutes. HUMAN-RESERVED (credential-field)
 *    surfaces never auto-resume on signal.
 *  - App-scope lock (INV-339): a run may lock to one app; the
 *    foreground package is read from the accessibility root and
 *    actions outside the scope are refused; deviations are judged
 *    and journalled, and a deviation onto a consequential
 *    (payment / credential) surface routes to a checkpoint. The
 *    lock lives only in the Run record: it is held while the run
 *    is unsettled ([isScopeLocked]) and RELEASES at settle — a
 *    settled run judges every foreground in scope. Live callers
 *    (vc60 G18): NovaChatDoors.runAutomationBatch (chat door +
 *    the model's phone_batch tool, scope from the call's
 *    targetApp). (The removed NovaPhoneJobs' phone-batch kind
 *    was the second caller; it is gone with the jobs layer.)
 *  - Differential accessibility (INV-340): every executed action
 *    reads the structured screen before and after and appends the
 *    diff to the action's record in the run.
 *  - Batch validation (INV-341): a batch is validated WHOLE
 *    against the frozen allowlist before anything runs; one bad
 *    action refuses the batch. The allowlist mirrors the shipped
 *    NOVA_TOOL_ALLOWLIST verbatim; toggle actions are additionally
 *    validated against PhoneControlSpec's kinds (PhoneControlSpec
 *    itself carries no automation allowlist in this tree — see
 *    impl-auto.md).
 *  - RiskJudge + point-risk gate (INV-342/343): judged tools
 *    (tap / long_press / type_text / swipe) acting on another app
 *    need a RiskJudge declaration in the action; no declaration =
 *    ask, fail-closed. Coordinate taps and swipe starts are
 *    screened by the identity of the node they land on.
 *  - Screen credential watch (INV-344): before any typing, the
 *    screen is read and screened. The authoritative signal is the
 *    structured read's reserved= flag, produced by the SAME
 *    HUMAN-RESERVED classifier NovaAccessibilityService enforces
 *    in its set-text path — the two can never disagree. A visible
 *    credential / OTP / seed-phrase prompt stops typing and is
 *    reported; typing NEVER proceeds on an unread screen (a failed
 *    read refuses the type — unwatched is never typed into).
 *  - Automatic credential fill (vc86 W4; owner credential-entry
 *    law 2026-11-15 15:39 EST + owner order 2026-11-18 10:07 EST
 *    "use all phone credentials automatically"): the HUMAN-
 *    RESERVED stop above is lifted for STORED entries during work
 *    the owner set running (run origin "model" or "chat" — the
 *    two origins a live owner request produces; see
 *    [decideCredentialFill]). When the watch (or the post-action
 *    login checkpoint) meets a credential field, the pure
 *    decision [decideCredentialFill] matches the field against
 *    the vault SCOPE-BOUND: an entry is used only for the app /
 *    site scope it was saved for, a loose or ambiguous match is
 *    NO match, and only then is the field filled through the
 *    existing scoped bridge door (typeTextCredential, scope
 *    "vault"). The USE is journalled by scope only — a credential
 *    VALUE never enters a journal line, a step, or this file's
 *    records. No match (or a non-owner origin, an unreadable
 *    screen, an ambiguous match) keeps today's stop/checkpoint
 *    behaviour, with the text naming why no entry was used. The
 *    pasted-secrets law is untouched: a secret pasted in chat is
 *    still revoked on sight (NovaSecrets / NovaChat intake) and
 *    nothing here stores or uses chat-pasted secrets — the only
 *    values this path fills are entries already in the vault.
 *    VAULT MAP (what the vault can hand back by scope — see
 *    workers/W4-credentials.md for the full census): NovaVault's
 *    16 fixed slots are service keys, not app/site credentials;
 *    the scope-keyed store this law needs is NovaCredStore
 *    (built in this build: NovaStore-backed entries {scope,
 *    scopeKind, username, secretEnc, kind login/payment},
 *    secrets as enc1: tokens via NovaVault's own machinery).
 *    Two live sources feed the decision: NovaCredStore's entries
 *    and NovaVault's Google sign-in pair folded in as the
 *    "google"-scoped entry. SAVE-ON-CHECKPOINT (saving the
 *    owner's manual fill at a checkpoint under the run's scope)
 *    is DOWN in this build — the owner's typed value in a
 *    reserved field is masked by the accessibility collector in
 *    every read surface, and no bridge door returns it (see
 *    NovaCredStore's header for the full reason); the store's
 *    saveEntry API is real and fixture-proven for the day an
 *    approved capture door exists.
 *  - Grounding + Set-of-Mark (INV-345/346): targets ground
 *    against the app's own labels in the structured read first.
 *    (vc88 comment correction, Change 4c audit: the former
 *    text here described a PC grounding leg over the removed
 *    PC link as live. It is not: the runtime — see the
 *    grounding seat below — stops honestly on a label miss,
 *    the hosted leg is off the docket by the owner's order,
 *    and no screenshot is ever sent anywhere. This header
 *    now matches the code.) SoM marks number the
 *    structured fields, capped at [MAX_MARKS].
 *  - APK inspect (INV-360): [inspectApk] reads package / version /
 *    permissions from an APK file with PackageManager archive APIs.
 *  - Video door (INV-362/490): [videoReadRequest] / [readVideo]
 *    are the data path — a video/URL is normalised into a read
 *    request and handed to [videoReader] when a reader is hooked;
 *    with no reader hooked the result is an honest not-wired
 *    answer, never a fabricated transcript (see impl-auto.md).
 *
 * Approvals vocabulary is unchanged: everything asks through
 * NovaGate's free / ask / never matrix (purchases always-ask is
 * NovaGate's own law and is not touched here). Credential safety
 * rules are never weakened: this engine only ever ADDS refusals
 * in front of the bridge's own checks.
 *
 * Threading: gate asks block the calling thread (NovaGate parks on
 * a latch). All entry points that can ask must be called from a
 * worker thread, exactly as the removed NovaPhoneJobs did.
 */
object NovaAutoRun {

    // ------------------------------------------------------------------
    // Vocabulary
    // ------------------------------------------------------------------

    /** Run states — settled honestly, never smoothed over. */
    object State {
        const val QUEUED = "queued"
        const val RUNNING = "running"
        const val AWAITING_HUMAN = "awaiting_human"
        const val DONE = "done"
        const val PARTIAL = "partial"
        const val REFUSED = "refused"
        const val ERROR = "error"
        const val STOPPED = "stopped"
    }

    /** The frozen batch allowlist (INV-341) — the shipped
     *  NOVA_TOOL_ALLOWLIST.tools, verbatim. Frozen: nothing adds
     *  to it at runtime. vc88 AMENDMENT (owner order 2026-11-18
     *  13:55–13:56 EST, Change 7): "setAlarm" joins the list by
     *  that order — a cron job (an ordinary turn, like a live
     *  one) must be able to set his alarm; the bridge's
     *  ACTION_SET_ALARM action was shipped but unreachable from
     *  the automation surface. The freeze stands for everything
     *  else: this set changes only by a named owner order in a
     *  build, never at runtime. */
    val ALLOWLIST: Set<String> = setOf(
        "tap", "swipe", "clickText", "readScreen", "readScreenStructured",
        "typeText", "takeScreenshot", "openApp", "home", "back", "recents",
        "notifications", "flashlight", "getLocation", "setVolume",
        "setBrightness", "vibrate", "listContacts", "findContact",
        "setAlarm", "setTimer", "lockScreen"
    )

    /** Exec-capable tools are refused outright, allowlist or not. */
    val EXEC_CAPABLE: Set<String> = setOf(
        "linuxExec", "linuxExecStart", "shell", "exec", "runCommand",
        "eval", "spawn", "childProcess"
    )

    /** Judged tools (INV-342, the shipped E7_JUDGED_TOOLS): acting
     *  with one of these on another app needs a RiskJudge
     *  declaration; no declaration = ask, fail-closed. Names are
     *  the allowlist's real tool names — a judged set that names
     *  tools that do not exist judges nothing. */
    val JUDGED_TOOLS: Set<String> = setOf("tap", "swipe", "typeText", "clickText")

    /** Set-of-Mark cap (INV-346). */
    const val MAX_MARKS = 120

    // ---- INV-338 timed HITL resume tuning ----
    /** Poll interval while a checkpoint parks (INV-338). */
    const val CHECKPOINT_POLL_MS = 2_500L
    /** Consecutive kind-absent polls required before a timed resume. */
    const val CHECKPOINT_ABSENT_POLLS = 2
    /** Overall checkpoint bound (INV-338): 15 minutes. Past it a
     *  checkpoint settles honestly as timed out (STOPPED) instead
     *  of waiting forever. Stated in the checkpoint step text. */
    const val CHECKPOINT_TIMEOUT_MS = 15L * 60L * 1000L
    /** Checkpoint kinds eligible for timed success-signal resume.
     *  Deliberately captcha / code-sent ONLY: login and login-code
     *  checkpoints are credential surfaces (see the HUMAN-RESERVED
     *  line in [checkpoint]) and NEVER auto-resume on signal. */
    val CHECKPOINT_TIMED_RESUME_KINDS: Set<String> = setOf("captcha", "code-sent")

    // ---- INV-345 PC grounding leg tuning ----
    /** Named job kind for the PC grounding leg (INV-345). */
    const val GROUNDING_JOB_KIND = "grounding"
    /** Bounded wait for PC Nova's grounding reply (INV-345). */
    const val PC_GROUND_TIMEOUT_MS = 20_000L

    private val PAYMENT_WORDS = listOf(
        "pay", "payment", "checkout", "buy", "purchase", "card",
        "order", "send money", "subscribe", "donate"
    )
    private val DANGER_WORDS = listOf(
        "delete", "remove", "send", "confirm", "transfer", "withdraw", "erase", "uninstall"
    )
    /** Screen-text phrases that mean a credential prompt is visible
     *  (the E9Item11 screen-content gate's concern, INV-344). The
     *  structured reserved= flag stays authoritative; these cover
     *  prompt TEXT (headings, instructions) that is not itself a
     *  field — e.g. a seed-phrase warning screen. */
    private val CREDENTIAL_SCREEN_PHRASES = listOf(
        "seed phrase", "recovery phrase", "mnemonic", "verification code",
        "one-time code", "one time code", "enter your password",
        "enter password", "enter your pin", "authentication code",
        "two-factor", "two factor", "security code"
    )

    // ------------------------------------------------------------------
    // Run registry (INV-334)
    // ------------------------------------------------------------------

    class ActionRecord(
        val tool: String,
        val label: String,
        var outcome: String = "pending", // PASS | UNCONFIRMED | FAIL-BLOCKED | HANDED-OFF | NEEDS-OWNER | REFUSED
        var detail: String = "",
        var diff: String = "",
        var risk: Int = -1,
        val ts: Long = System.currentTimeMillis()
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("tool", tool).put("label", label).put("outcome", outcome)
            .put("detail", detail).put("diff", diff).put("risk", risk).put("ts", ts)
    }

    class Run(
        val id: String,
        val origin: String, // "chat" | "pc" | "batch" | "model"
        val title: String,
        /** App-scope lock (INV-339): a package name, or null = unlocked. */
        val appScope: String? = null
    ) {
        @Volatile var state: String = State.QUEUED
        @Volatile var startedAt: Long = 0
        @Volatile var settledAt: Long = 0
        @Volatile var settleNote: String = ""
        /** Per-run capture consent (INV-336). Written ONLY by
         *  [grantCaptureConsent] on an owner tap. */
        @Volatile var captureConsent: Boolean = false
        @Volatile var captureStopped: Boolean = false
        /** BUILD 87 PART 2 (owner's Episode 51 report, 2026-11-27 —
         *  "when she is using screen automation, stop never stops
         *  her"): the CHAT STOP for this run. Set directly through
         *  [requestStop] / [stopAllUnsettled] (the registry door
         *  NovaChat's stop fan-out calls — it reaches runs that
         *  live outside any turn, like the chat batch door's bare
         *  thread), and read through [isStopRequested]. */
        @Volatile var stopRequested: Boolean = false
        /** The owning turn's stop predicate, bound at [beginRun]
         *  by the caller that threads one (the tool dispatches in
         *  NovaChat): the run halts when the turn's flag lands,
         *  even between the registry door's calls. */
        @Volatile var stopPredicate: (() -> Boolean)? = null

        /** True when the chat stop has landed for this run — the
         *  direct flag or the owning turn's predicate. Polled at
         *  every action boundary (runBatch / executeAction /
         *  checkpoint / the gate asks), exactly where the
         *  account-switch fence ([isRunStale]) is polled. */
        fun isStopRequested(): Boolean =
            stopRequested || try { stopPredicate?.invoke() == true } catch (e: Exception) { false }
        /** Account generation this run belongs to (W-SEAL2):
         *  stamped by [beginRun] from the registry's generation
         *  counter; [resetForAccountSwitch] bumps the counter, so
         *  every run of the outgoing account is stale from the
         *  switch instant and fences itself at its next action
         *  boundary. Seeded history runs are stamped with the
         *  generation that seeded them (they are settled; the
         *  stamp only keeps [settle]'s fence from misfiring). */
        @Volatile var generation: Int = 0
        val actions = CopyOnWriteArrayList<ActionRecord>()
        /** The NovaSteps step narrating this run in chat, if any. */
        @Volatile var step: NovaSteps.Step? = null
        /** vc98 (owner steer, the app-building loop): the build
         *  loop's closing statement for this run, composed by
         *  NovaBuildLoop at settle and appended to the run's
         *  completion reporting (see [settle]). Empty until the
         *  run settles with a build record standing. */
        @Volatile var buildLoopReport: String = ""

        fun toJson(): JSONObject {
            val arr = JSONArray()
            for (a in actions) arr.put(a.toJson())
            val o = JSONObject()
                .put("id", id).put("origin", origin).put("title", title)
                .put("state", state).put("appScope", appScope ?: JSONObject.NULL)
                .put("captureConsent", captureConsent)
                .put("startedAt", startedAt).put("settledAt", settledAt)
                .put("settleNote", settleNote).put("actions", arr)
            if (buildLoopReport.isNotEmpty()) o.put("buildLoop", buildLoopReport)
            return o
        }
    }

    private val runs = ConcurrentHashMap<String, Run>()
    private val runOrder = CopyOnWriteArrayList<String>()
    @Volatile private var currentId: String? = null

    // ---- account-switch seal (W-SEAL2, 2026-11-16) ----
    /** Monotonic account-transition counter for the registry:
     *  bumped by [resetForAccountSwitch]; a run whose stamp no
     *  longer matches is a previous account's run and fences
     *  itself (see [isRunStale]). */
    @Volatile private var runGeneration = 0

    fun runGeneration(): Int = runGeneration

    /** True when [run] belongs to an account generation that a
     *  switch has left behind. Stale runs execute no further
     *  actions, raise no gate asks, and write no journal / store
     *  / step / pill state — their threads only unwind. */
    fun isRunStale(run: Run): Boolean = run.generation != runGeneration

    /**
     * The switch seam NovaReseal calls on every REAL account
     * transition, AFTER the outgoing account's unsettled runs
     * have been settled into its own partition (the reseal's
     * step 4 — those settles run under the pre-bump generation
     * and persist normally). This reset:
     *  1. bumps the generation — every live run of the outgoing
     *     account fences at its next action boundary
     *     (executeAction / runBatch / checkpoint / gate legs all
     *     check [isRunStale]); a run parked in [checkpoint] is
     *     additionally released by the reseal's gate-ask
     *     withdrawal, and its late settle is fenced in [settle];
     *  2. releases any pending PC-grounding waiters (their runs
     *     fall back and then hit the action fence — no grounding
     *     reply for the outgoing account is ever consumed under
     *     the incoming one);
     *  3. clears the in-memory registry (runs / order / current)
     *     WITHOUT persisting anything — the outgoing account's
     *     settled summaries stay exactly as persisted in ITS
     *     store file;
     *  4. re-seeds from the ACTIVE account's persisted history
     *     (the store's `autoRuns` summaries) — only when
     *     [newBoundScope] names the account whose store is
     *     actually loaded. On the signed-out leg (""), or any
     *     scope mismatch, the registry starts EMPTY: the
     *     outgoing account's history is never re-seeded into a
     *     signed-out or foreign session.
     * With no switch this is never called — single-account
     * behaviour is unchanged (a cold start still begins with an
     * empty in-memory registry, exactly as before).
     */
    @Synchronized
    fun resetForAccountSwitch(newBoundScope: String) {
        runGeneration++
        // vc73: the PC-grounding waiter release is gone with
        // the leg itself — no waiters can exist.
        runs.clear()
        runOrder.clear()
        currentId = null
        // vc98 build loop: the outgoing account's live build
        // records are dropped with the registry — their files
        // stay in the outgoing partition's archive, untouched.
        buildRecords.clear()
        if (newBoundScope.isNotEmpty() && NovaStore.accountScope == newBoundScope) {
            seedFromStore()
        }
        changed()
    }

    /** Rebuild settled history runs from the LOADED store's
     *  persisted `autoRuns` summaries (written by
     *  [persistSummary] at settle time, cap 50). The seeded runs
     *  are history only: settled, step-less, consent as recorded
     *  (capture can never be live — [canCapture] also requires
     *  settledAt == 0). [currentId] stays null: no run is live
     *  after a switch, and [liveViewJson] must say so. */
    private fun seedFromStore() {
        try {
            val arr = NovaStore.store().optJSONArray("autoRuns") ?: return
            val start = maxOf(0, arr.length() - 50)
            for (i in start until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isEmpty() || runs.containsKey(id)) continue
                val scope = o.optString("appScope", "")
                val r = Run(id, o.optString("origin", ""), o.optString("title", ""), scope.ifEmpty { null })
                r.generation = runGeneration
                r.state = o.optString("state", State.STOPPED)
                r.startedAt = o.optLong("startedAt", 0)
                r.settledAt = o.optLong("settledAt", 0)
                r.settleNote = o.optString("settleNote", "")
                if (r.settledAt == 0L) {
                    // A persisted summary is a settled run by
                    // construction (persistSummary runs only from
                    // settle); an unsettled stamp here would be a
                    // corrupt record — seed it as stopped history,
                    // never as a live run.
                    r.state = State.STOPPED
                    r.settledAt = if (r.startedAt > 0) r.startedAt else System.currentTimeMillis()
                }
                r.captureConsent = o.optBoolean("captureConsent", false)
                r.captureStopped = true
                val acts = o.optJSONArray("actions")
                if (acts != null) {
                    for (j in 0 until acts.length()) {
                        val a = acts.optJSONObject(j) ?: continue
                        r.actions.add(
                            ActionRecord(
                                a.optString("tool", ""), a.optString("label", ""),
                                a.optString("outcome", ""), a.optString("detail", ""),
                                a.optString("diff", ""), a.optInt("risk", -1), a.optLong("ts", 0)
                            )
                        )
                    }
                }
                runs[r.id] = r
                runOrder.add(r.id)
            }
        } catch (ignored: Exception) { NovaLog.w("NovaAutoRun:404", ignored) }
    }

    /** Live-view hook (INV-335): the live view (owned elsewhere)
     *  sets this to be told when run state changes, and reads
     *  [liveViewJson]. Mirrors NovaSteps.onLiveChanged's shape. */
    @Volatile var onLiveChanged: (() -> Unit)? = null

    private fun changed() {
        try { onLiveChanged?.invoke() } catch (ignored: Exception) { NovaLog.w("NovaAutoRun:413", ignored) }
    }

    // ------------------------------------------------------------------
    // Build loop (vc98, owner steer 2026-11-19 13:28 EST)
    // ------------------------------------------------------------------

    /** Live build records by run id (NovaBuildLoop): started at
     *  [beginRun], finished at [settle], dropped from this map
     *  at settle and on an account switch. The record on disk
     *  (<storeDir>/archive/builds/<runId>.json) is the durable
     *  copy; this map is only the live handle. */
    private val buildRecords = ConcurrentHashMap<String, NovaBuildLoop.Record>()

    /** The store dir the build records live under — the loaded
     *  store file's parent, the same convention the vc97
     *  run-start snapshot hook below uses. Null when no store
     *  is loaded: then no build record stands and every build
     *  loop hook is a no-op (the run itself is untouched). */
    private fun buildLoopStoreDir(): File? =
        try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }

    /**
     * Her measured environment for a build record, from the
     * tree's EXISTING reads only — no new probe surface, no new
     * permissions: the app version from PackageManager through
     * the app context (the read [inspectApk] and NovaSelfHeal's
     * versionCodeFor already make), and the OS / device / ABI
     * facts from android.os.Build statics (the reads
     * NovaSelfHeal's diagnosis symptom and NovaDeviceProfile
     * already make). Every fact is guarded; an unreadable fact
     * arrives as its honest fallback, never as a guess.
     */
    private fun buildLoopEnv(): NovaBuildLoop.Env {
        val appVersion = try {
            val ctx = NovaChat.appCtx
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val name = pi.versionName?.takeIf { it.isNotEmpty() }
            @Suppress("DEPRECATION")
            val code = pi.versionCode
            when {
                name != null -> "$name (code $code)"
                code > 0 -> "versionCode $code"
                else -> "unknown on this run"
            }
        } catch (e: Exception) {
            "unknown on this run"
        }
        val osVersion = try {
            "Android " + android.os.Build.VERSION.RELEASE +
                " (API " + android.os.Build.VERSION.SDK_INT + ")"
        } catch (e: Exception) {
            "Android version unknown on this run"
        }
        val sdkInt = try { android.os.Build.VERSION.SDK_INT } catch (e: Exception) { 0 }
        val deviceLabel = try {
            listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL)
                .filter { it != null && it.isNotEmpty() }
                .joinToString(" ")
                .ifEmpty { "unknown device" }
        } catch (e: Exception) {
            "unknown device"
        }
        val abis = try {
            android.os.Build.SUPPORTED_ABIS?.filter { it.isNotEmpty() } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        return NovaBuildLoop.Env(
            appVersion = appVersion,
            osVersion = osVersion,
            sdkInt = sdkInt,
            deviceLabel = deviceLabel,
            abi = abis.firstOrNull() ?: "",
            abis = abis
        )
    }

    /** The live build record for [run]: the in-memory handle,
     *  or the record re-loaded from disk (a run whose beginRun
     *  hook ran in an earlier registry life), cached either
     *  way. Null when no record stands — hooks then no-op. */
    private fun buildRecordFor(run: Run): NovaBuildLoop.Record? {
        buildRecords[run.id]?.let { return it }
        val storeDir = buildLoopStoreDir() ?: return null
        val loaded = try { NovaBuildLoop.load(storeDir, run.id) } catch (e: Exception) { null }
        if (loaded != null) buildRecords[run.id] = loaded
        return loaded
    }

    /** Note one completed action into the run's build record
     *  (per-step snapshot + failure legs live in NovaBuildLoop).
     *  Best-effort exactly like the vc97 run-start snapshot: a
     *  build-loop failure never takes the run down. Never
     *  called for a stale run — the stale legs in
     *  [executeAction] return before this point, so nothing is
     *  written under the incoming account. */
    private fun noteBuildStep(run: Run, rec: ActionRecord) {
        try {
            buildRecordFor(run)?.recordStep(rec.tool, rec.label, rec.outcome, rec.detail)
        } catch (ignored: Exception) { }
    }

    /**
     * Register a run and narrate it as a NovaSteps step (universal
     * trigger: automation actions produce steps; automation still
     * opens no panel — there is none). [stepTitle] is the step's
     * plain-words name.
     */
    fun beginRun(origin: String, title: String, appScope: String? = null, stepTitle: String? = null, stopRequested: (() -> Boolean)? = null): Run {
        val run = Run(novaNewId(), origin, title, appScope)
        run.stopPredicate = stopRequested
        run.generation = runGeneration
        runs[run.id] = run
        runOrder.add(run.id)
        while (runOrder.size > 50) {
            val old = runOrder.removeAt(0)
            if (old != currentId) runs.remove(old)
        }
        currentId = run.id
        run.state = State.RUNNING
        run.startedAt = System.currentTimeMillis()
        run.step = try {
            NovaSteps.emitTool(
                "tool", "automation",
                stepTitle ?: title.ifEmpty { "Phone automation" },
                detail = "Running on your phone",
                tell = "I'm running ${title.ifEmpty { "that automation" }} on your phone now, and I'll carry it through step by step.",
                doing = "Running ${title.ifEmpty { "that automation" }}"
            )
        } catch (e: Exception) { null }
        NovaJournal.write("automation", "run-begin", "Run ${run.id} ($origin): $title" +
            (appScope?.let { " [app-scope lock: $it]" } ?: ""))
        // vc98 (owner steer, the app-building loop): the build
        // record is started here — goal (the run's task text)
        // pinned, environment read first, and an EMPTY check
        // list (beginRun knows no plan yet, so no checks are
        // invented; runBatch pins the plan when it has one).
        // Until 2026-11-26 a vc97 run-start snapshot was taken
        // with the record in place and its id noted into it;
        // the owner removed snapshots from the loop outright
        // ("No snapshot"), so a run now starts with NO snapshot
        // taken — the record stands on its own.
        try {
            NovaStore.currentFile()?.parentFile?.let { storeDir ->
                val record = NovaBuildLoop.start(
                    storeDir, run.id, origin, title, buildLoopEnv(), emptyList()
                )
                if (record != null) buildRecords[run.id] = record
            }
        } catch (ignored: Exception) { }
        changed()
        return run
    }

    fun run(id: String): Run? = runs[id]
    fun currentRun(): Run? = currentId?.let { runs[it] }
    fun allRuns(): List<Run> = runOrder.mapNotNull { runs[it] }

    /** BUILD 87 PART 2: the chat stop, addressed to ONE run.
     *  The run's own thread sees the flag at its next action
     *  boundary and settles STOPPED itself — no thread is
     *  interrupted mid-gesture, and a run parked at a checkpoint
     *  unwinds through the checkpoint's own stop poll (its gate
     *  ask races this same flag and returns DENY_STOPPED). */
    fun requestStop(run: Run) {
        if (run.settledAt == 0L) {
            run.stopRequested = true
            NovaJournal.write("automation", "run-stop", "Run ${run.id}: chat stop requested — the run halts at its next action boundary")
            changed()
        }
    }

    /** BUILD 87 PART 2: the chat stop, fanned out over EVERY
     *  unsettled run in the registry — the door NovaChat's stop
     *  surfaces (requestStop, the STOP door, the ConcurrentSort
     *  .STOP fan-out) call beside setting the turn flags. This
     *  is what reaches runs that no turn owns: the chat batch
     *  door runs its batch on a bare thread, and the LFM3 gate
     *  runner dispatches phone_batch outside any turn — their
     *  runs stand in this registry and nowhere else. Returns how
     *  many runs were flagged. */
    fun stopAllUnsettled(): Int {
        var n = 0
        for (r in allRuns()) {
            if (r.settledAt == 0L && !r.stopRequested) {
                r.stopRequested = true
                n++
            }
        }
        if (n > 0) {
            NovaJournal.write("automation", "run-stop", "Chat stop fanned out to $n unsettled automation run(s) — each halts at its next action boundary")
            changed()
        }
        // vc235 §LIVE-DISPLAY: the chat STOP also ends a
        // standing live-display session — capture never
        // outlives the stopped work it was watching, and
        // no session is left running behind a stopped job.
        try { NovaLiveDisplay.stopFromChatStop() } catch (e: Exception) { }
        return n
    }


    /** Settle a run honestly and close its step. Idempotent: the
     *  first settle wins, so a late duplicate cannot rewrite history.
     *  Switch fence (W-SEAL2): a STALE run (its account was left
     *  behind) settles ONLY on its own detached object — no step
     *  close, no journal, no pill end, no persisted summary: every
     *  one of those would land in the incoming account's session
     *  or store. The reseal's own switch settles run BEFORE the
     *  generation bump, under the outgoing generation, and persist
     *  into the outgoing partition exactly as before. */
    fun settle(run: Run, state: String, note: String) {
        if (run.settledAt != 0L) return
        if (isRunStale(run)) {
            run.state = state
            run.settleNote = note
            run.settledAt = System.currentTimeMillis()
            return
        }
        run.state = state
        run.settleNote = note
        run.settledAt = System.currentTimeMillis()
        try {
            when (state) {
                State.DONE, State.PARTIAL -> run.step?.done(note)
                // BUILD 87 PART 2: a stopped run's step settles in
                // the shipped "stopped" form (the HungStep stopped
                // door's shape), never as a failure — the owner
                // stopped it; nothing failed.
                State.STOPPED -> run.step?.let { st ->
                    if (st.state == "running") {
                        st.detail = note
                        st.settle("stopped")
                    } else {
                        st.fail(note)
                    }
                }
                else -> run.step?.fail(note)
            }
        } catch (ignored: Exception) {}
        NovaJournal.write("automation", "run-settle", "Run ${run.id} settled $state: $note")
        NovaJournal.logAction("Automation run: ${run.title}", state)
        // THE CONFIRMATION (the Cabinet build, Monitor
        // Episode 11): a finished job HE ASKED FOR speaks
        // once at its end — settle() is that end, and its
        // first-settle-wins guard above is the once. Scope
        // is narrow by construction: owner-set origins
        // only (his live asks), terminal states only —
        // DONE / PARTIAL speak as finished, ERROR speaks
        // as failed with its next step. REFUSED and
        // STOPPED are gate/human states, AWAITING_HUMAN
        // is mid-job, internal/batch runs are not his
        // asks — none of them post. Steps never reach
        // here; housekeeping never reaches here.
        if (run.origin in OWNER_SET_ORIGINS) {
            // BLOCKER LOG (Build 91): a settle note that IS a
            // wall report — NovaTurnWall.kindFor classifies it,
            // or it is one of the automation/browser-job
            // BLOCKED lines — is recorded once in the blocker
            // log before it can post. Only PARTIAL and ERROR
            // carry the note into the posted line at all
            // (jobDoneLine's done form never surfaces it, and
            // STOPPED / REFUSED never reach this post), so
            // only those two states route: SHOW IN CHAT posts
            // exactly as shipped; LOG ONLY posts nothing —
            // these notes are single-segment, so a classified
            // note is all wall, with no results text to split
            // off. The run's own records above (step, journal,
            // persisted summary) are record surfaces and stand
            // untouched either way.
            val wallKind = try { NovaTurnWall.kindFor(note) } catch (e: Exception) { null }
            val blockedLine = note.trimStart().startsWith("BLOCKED")
            val jobWallShows = if ((state == State.PARTIAL || state == State.ERROR) && (wallKind != null || blockedLine)) {
                val kind = wallKind ?: NovaTurnWall.BLOCKED
                val blockerId = try {
                    NovaWallMechanics.blockerIdForKind(kind, NovaTurnWall.pivotWallFor(kind, note))
                } catch (e: Exception) {
                    "blocked-generic"
                }
                val entries = try { NovaWallMechanics.loadEntries() } catch (e: Exception) { emptyMap() }
                // BLOCKER MASTER (owner order 2026-11-29):
                // the RESOLVED display — his master applied
                // in the one seam — so the settle's wall post
                // obeys the master like every other road.
                val display = try { NovaWallMechanics.loadResolvedDisplay() } catch (e: Exception) { emptyMap() }
                NovaChat.blockerLogHit(
                    blockerId, "job · ${run.title}", note,
                    "job settled at the wall", state.lowercase(), entries, display
                )
            } else {
                true
            }
            if (jobWallShows) {
                when (state) {
                    State.DONE -> NovaConfirm.postJob("job:${run.id}", run.title, ok = true, partial = false, note = note)
                    State.PARTIAL -> NovaConfirm.postJob("job:${run.id}", run.title, ok = true, partial = true, note = note)
                    State.ERROR -> NovaConfirm.postJob("job:${run.id}", run.title, ok = false, partial = false, note = note)
                }
            }
        }
        // vc98 (owner steer, the app-building loop): finish the
        // run's build record — its pinned acceptance checks are
        // re-read against the action records above (never
        // re-executed) and the loop's closing statement (what
        // ran, what didn't, gaps named) is APPENDED to the run's
        // completion reporting: NovaBuildLoop journals it under
        // kind "build-loop", and it rides the run record from
        // here (so the persisted summary below carries it too).
        // No existing line above is rewritten. Best-effort: a
        // build-loop failure never takes a settle down. The
        // stale branch above returned already, so nothing here
        // lands under an incoming account.
        try {
            val record = buildRecordFor(run)
            if (record != null) {
                run.buildLoopReport = record.finish(
                    state, note,
                    run.actions.map {
                        NovaBuildLoop.ActionOutcome(it.tool, it.label, it.outcome)
                    }
                )
                buildRecords.remove(run.id)
            }
        } catch (ignored: Exception) { }
        // PHONE WING (build 65 freeze, Phase 2): a settled run
        // that drove the phone (hands actions, not a build-loop
        // run — the build loop files its own learning pass)
        // closes its drive through the phone wing: the outcome
        // node + one lesson per failed step file into the
        // vault, the neutral captures die with the drive.
        // Best-effort: the pass never takes a settle down.
        try {
            if (run.buildLoopReport.isEmpty() && run.actions.isNotEmpty()) {
                val dir = buildLoopStoreDir()
                if (dir != null) {
                    NovaVaultPhone.closeDrive(
                        storeDir = dir,
                        driveKey = run.title.ifEmpty { run.id },
                        steps = run.actions.map { a ->
                            NovaVaultPhone.DriveStepFact(
                                action = a.label.ifEmpty { a.tool },
                                ok = a.outcome == "PASS",
                                screenRef = a.diff.ifEmpty { a.detail }
                            )
                        },
                        now = System.currentTimeMillis()
                    )
                }
            }
        } catch (ignored: Exception) { }
        persistSummary(run)
        changed()
    }

    /** Mirror a settled run's summary into the store so the
     *  registry survives a restart as history (cap 50). */
    private fun persistSummary(run: Run) {
        try {
            val root = NovaStore.store()
            val arr = root.optJSONArray("autoRuns") ?: JSONArray().also { root.put("autoRuns", it) }
            arr.put(run.toJson())
            while (arr.length() > 50) arr.remove(0)
            NovaStore.saveSoon()
        } catch (ignored: Exception) { NovaLog.w("NovaAutoRun:494", ignored) }
    }

    // ------------------------------------------------------------------
    // Live view data (INV-335/336/337)
    // ------------------------------------------------------------------

    /**
     * Everything a live view needs for the current run: identity,
     * state, progress (actions settled / total known), the last
     * action and its screen diff, and whether capture is consented
     * and live. The view polls this or rides [onLiveChanged].
     * HOOK (recorded in impl-auto.md): the live-view surface owner
     * must call this (or set onLiveChanged) — this engine renders
     * nothing itself.
     */
    fun liveViewJson(): JSONObject {
        val run = currentRun() ?: return JSONObject()
            .put("active", false).put("note", "no automation run")
        val settled = run.actions.count { it.outcome != "pending" }
        val last = run.actions.lastOrNull()
        return JSONObject()
            .put("active", run.settledAt == 0L)
            .put("runId", run.id).put("origin", run.origin)
            .put("title", run.title).put("state", run.state)
            .put("appScope", run.appScope ?: JSONObject.NULL)
            .put("actionsSettled", settled).put("actionsTotal", run.actions.size)
            .put("lastAction", last?.label ?: "")
            .put("lastOutcome", last?.outcome ?: "")
            .put("lastDiff", last?.diff ?: "")
            .put("captureConsent", run.captureConsent)
            .put("capturing", run.captureConsent && !run.captureStopped && run.settledAt == 0L)
            .put("awaitingHuman", run.state == State.AWAITING_HUMAN)
            .put("checkpointBoundMs", CHECKPOINT_TIMEOUT_MS)
            .put("startedAt", run.startedAt)
    }

    /**
     * The ONLY writer of a run's capture consent (INV-336), and it
     * demands an owner tap: callers pass ownerTap=true only from a
     * real owner interaction (a gate card answer or the live view's
     * own consent tap). Anything else is refused and journalled.
     */
    fun grantCaptureConsent(run: Run, ownerTap: Boolean): Boolean {
        if (!ownerTap) {
            NovaJournal.write("automation", "capture-consent", "Refused a non-owner-tap attempt to grant capture consent for run ${run.id}")
            return false
        }
        run.captureConsent = true
        run.captureStopped = false
        NovaJournal.write("automation", "capture-consent", "Owner granted capture consent for run ${run.id}")
        changed()
        return true
    }

    /**
     * Gate-backed consent: asks through the automation door; the
     * owner's Yes on that card IS the owner tap that grants this
     * run's consent. The ask is an EXPLICIT ask (NovaGate
     * .awaitExplicitAsk): a standing "free" mode returns ALLOW
     * from awaitApproval with no card and no tap, and that must
     * never manufacture a capture consent — consent is per-run
     * and owner-tap-only, by the file's own law. A run that
     * already holds consent keeps it.
     */
    fun ensureCaptureConsent(run: Run, why: String): Boolean {
        if (run.captureConsent && !run.captureStopped) return true
        val yes = NovaGate.awaitExplicitAsk("automation", "Let me capture your phone screen during this run? ($why)")
        if (!yes) return false
        return grantCaptureConsent(run, ownerTap = true)
    }

    /** One-tap stop (INV-337): stops capture and closes the view's
     *  feed — NEVER the run. The run keeps its state and actions. */
    fun stopCapture(run: Run) {
        run.captureStopped = true
        NovaJournal.write("automation", "capture-stop", "Capture stopped for run ${run.id}; the run itself continues")
        changed()
    }

    fun canCapture(run: Run): Boolean =
        run.captureConsent && !run.captureStopped && run.settledAt == 0L

    // ------------------------------------------------------------------
    // HITL checkpoints (INV-338)
    // ------------------------------------------------------------------

    /**
     * Pause the run as awaiting_human behind the existing gate
     * doors and wait for the owner (INV-338). Returns true on a
     * resume. Three ways out, in race order:
     *
     *  1. GATE ANSWER (unchanged behaviour): the owner's verdict
     *     on the NovaGate card — ALLOW resumes exactly as before;
     *     any other verdict settles the run REFUSED with the
     *     honest reason, exactly as before. The ask itself is
     *     raised on a daemon thread so this thread can poll;
     *     NovaGate's own semantics are untouched.
     *  2. TIMED SUCCESS-SIGNAL (new, INV-338): while parked, the
     *     screen is polled every [CHECKPOINT_POLL_MS]. When the
     *     human-gate kind that triggered this checkpoint
     *     ([kind]: captcha / code-sent only) is absent for
     *     [CHECKPOINT_ABSENT_POLLS] consecutive polls — the human
     *     handled it in the app itself — the run resumes exactly
     *     as an ALLOW resume would, journalled as "checkpoint
     *     cleared by timed success-signal" and stepped.
     *     HUMAN-RESERVED LINE (held absolutely): a surface the
     *     engine classifies HUMAN-RESERVED — any structured field
     *     with reserved != "none" (a credential field) — NEVER
     *     auto-resumes on signal. Login / login-code checkpoints
     *     are not in [CHECKPOINT_TIMED_RESUME_KINDS] at all, and
     *     any poll that finds a reserved field on screen resets
     *     the absent streak: those checkpoints wait for the
     *     owner's gate answer or the bound, nothing else.
     *  3. OVERALL BOUND: [CHECKPOINT_TIMEOUT_MS] (15 minutes,
     *     stated in the checkpoint step text below). Past it the
     *     checkpoint settles honestly as timed out (STOPPED,
     *     named + journalled + stepped) instead of waiting
     *     forever. NovaGate has no cancel API, so the gate ask
     *     card may remain visible after a timed-out or
     *     timed-resumed checkpoint; a late answer to it is inert
     *     (the run has already settled / resumed and settle() is
     *     first-wins) — see work/close-inv338-339-345.md.
     *
     * [b] is the bridge used for the success-signal polls; with
     * no bridge (or no [kind]) only the gate answer and the
     * bound apply. Must be called from a worker thread.
     */
    fun checkpoint(run: Run, reason: String, cap: String = "automation", kind: String? = null, b: NovaBridge? = null): Boolean =
        checkpoint(run, reason, cap, kind, Hands(b))

    internal fun checkpoint(run: Run, reason: String, cap: String, kind: String?, hands: Hands): Boolean {
        // Switch fence (W-SEAL2): a stale run raises no gate ask
        // under the incoming account and narrates nothing — it
        // simply does not resume.
        if (isRunStale(run)) return false
        val prev = run.state
        run.state = State.AWAITING_HUMAN
        val boundText = "Waiting up to 15 minutes — if this screen clears on its own, I will notice and carry on."
        val step = try {
            NovaSteps.emitTool("tool", "shield", "Pausing for you", detail = "$reason $boundText", tell = "I'm pausing for you now — ${reason.trim().trimEnd('.').replaceFirstChar { it.lowercase() }}, and I'll wait right here until you're ready.", doing = "Pausing for you")
        } catch (e: Exception) { null }
        NovaJournal.write("automation", "checkpoint", "Run ${run.id} awaiting_human: $reason (bound: 15 minutes; timed-resume kind: ${kind ?: "none"})")
        changed()
        // The gate ask parks on its own daemon thread; this
        // thread races it against the success-signal polls and
        // the overall bound.
        val gateLatch = CountDownLatch(1)
        val gateVerdict = AtomicReference<NovaGate.Verdict?>(null)
        // The ask carries this id so the timed-resume / bound
        // exits can withdraw it (NovaGate.withdraw) instead of
        // leaving a stale card pending after the run has moved on.
        val askId = novaNewId()
        val gateThread = Thread {
            try {
                gateVerdict.set(NovaGate.awaitApproval(cap, reason, askId, { run.isStopRequested() }))
            } catch (e: Exception) {
                gateVerdict.set(NovaGate.Verdict.GATE_ERROR)
            } finally {
                gateLatch.countDown()
            }
        }
        gateThread.isDaemon = true
        gateThread.name = "nova-checkpoint-gate"
        gateThread.start()
        val deadline = System.currentTimeMillis() + CHECKPOINT_TIMEOUT_MS
        val timedEligible = kind != null && kind in CHECKPOINT_TIMED_RESUME_KINDS &&
            (hands.b != null || deviceBridge != null)
        var absentStreak = 0
        while (true) {
            // Switch fence (W-SEAL2): the account changed while
            // this checkpoint was parked. The reseal's gate-ask
            // withdrawal releases the gate thread on its own;
            // here the run just stops — no settle write, no step,
            // no journal lands under the incoming account (the
            // fenced settle in the exit paths would drop them
            // anyway; this exit avoids manufacturing them).
            if (isRunStale(run)) {
                NovaGate.withdraw(askId)
                return false
            }
            // BUILD 87 PART 2: the chat stop, polled in the park
            // beside the stale fence — a stopped run does NOT
            // wait out the 15-minute bound. The gate ask is
            // withdrawn, the checkpoint step settles stopped,
            // and the run settles STOPPED through its own door.
            if (run.isStopRequested()) {
                NovaGate.withdraw(askId)
                try { step?.let { st -> st.detail = "Stopped by you while this run was paused"; st.settle("stopped") } } catch (ignored: Exception) {}
                NovaJournal.write("automation", "checkpoint-stop", "Run ${run.id}: checkpoint halted by the chat stop: $reason")
                settle(run, State.STOPPED, "Stopped — you stopped this run while it was paused for you.")
                return false
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) {
                // Overall bound (leg 3): settle honestly, never
                // wait forever and never time out silently.
                NovaGate.withdraw(askId)
                try { step?.fail("Timed out after 15 minutes at this checkpoint") } catch (ignored: Exception) {}
                NovaJournal.write("automation", "checkpoint-timeout", "Run ${run.id}: checkpoint timed out after 15 minutes: $reason")
                settle(run, State.STOPPED, "Checkpoint timed out after 15 minutes: $reason")
                return false
            }
            val slice = minOf(CHECKPOINT_POLL_MS, remaining)
            val answered = try {
                gateLatch.await(slice, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                NovaGate.withdraw(askId)
                try { step?.fail("Checkpoint interrupted") } catch (ignored: Exception) {}
                NovaJournal.write("automation", "checkpoint-timeout", "Run ${run.id}: checkpoint wait interrupted: $reason")
                settle(run, State.STOPPED, "Checkpoint interrupted while waiting: $reason")
                return false
            }
            if (answered) break
            // Timed success-signal poll (leg 2).
            if (timedEligible && gateVerdict.get() == null) {
                val fields = hands.structured()
                if (fields == null) {
                    // Unreadable is not absent: never resume on
                    // an unwatched screen.
                    absentStreak = 0
                } else if (fields.any { it.reserved != "none" }) {
                    // HUMAN-RESERVED LINE: a credential field is
                    // on screen — this checkpoint can only be
                    // cleared by the owner's gate answer (or the
                    // bound), never by signal.
                    absentStreak = 0
                } else {
                    val nowKind = checkpointKindOnScreen(
                        hands.structuredRaw() ?: "",
                        hands.flat()
                    )
                    if (nowKind == null) {
                        absentStreak++
                        if (absentStreak >= CHECKPOINT_ABSENT_POLLS) {
                            NovaGate.withdraw(askId)
                            run.state = if (prev == State.AWAITING_HUMAN) State.RUNNING else prev
                            try { step?.done("The $kind screen cleared on its own — carrying on") } catch (ignored: Exception) {}
                            NovaJournal.write("automation", "checkpoint", "Run ${run.id}: checkpoint cleared by timed success-signal — '$kind' absent for $absentStreak consecutive polls; resumed without a gate answer")
                            changed()
                            return true
                        }
                    } else {
                        absentStreak = 0
                    }
                }
            }
        }
        // Switch fence (W-SEAL2): an ask withdrawn by the reseal
        // lands here as DENY_OWNER — for a stale run that must
        // not step or settle into the new account; just stop.
        if (isRunStale(run)) return false
        // BUILD 87 PART 2: a stop that raced the gate ask lands
        // here as DENY_STOPPED — it settles STOPPED like the
        // in-loop poll above, never REFUSED (he did not decline;
        // he stopped the run).
        if (gateVerdict.get() == NovaGate.Verdict.DENY_STOPPED) {
            try { step?.let { st -> st.detail = "Stopped by you while this run was paused"; st.settle("stopped") } } catch (ignored: Exception) {}
            NovaJournal.write("automation", "checkpoint-stop", "Run ${run.id}: checkpoint halted by the chat stop at the gate: $reason")
            settle(run, State.STOPPED, "Stopped — you stopped this run while it was paused for you.")
            return false
        }
        // Gate answer (leg 1) — behaviour byte-for-byte as before.
        val v = gateVerdict.get() ?: NovaGate.Verdict.DENY_OWNER
        return when (v) {
            NovaGate.Verdict.ALLOW -> {
                run.state = if (prev == State.AWAITING_HUMAN) State.RUNNING else prev
                try { step?.done("You said go ahead") } catch (ignored: Exception) {}
                NovaJournal.write("automation", "checkpoint", "Run ${run.id} resumed by owner")
                changed()
                true
            }
            else -> {
                try { step?.fail(NovaGate.refusalText(v, "Phone automation")) } catch (ignored: Exception) {}
                settle(run, State.REFUSED, "Checkpoint not approved: $reason (${NovaGate.refusalText(v, "Phone automation")})")
                false
            }
        }
    }

    /** Checkpoint kinds the screen itself can demand (INV-338):
     *  a visible captcha / code / login gate pauses the run. */
    fun checkpointKindOnScreen(structured: String, flat: String): String? {
        val low = (flat + "\n" + structured).lowercase()
        return when {
            low.contains("captcha") || low.contains("not a robot") || low.contains("verify you are human") -> "captcha"
            low.contains("verification code") || low.contains("one-time code") || low.contains("one time code") -> "login-code"
            low.contains("check your email") || low.contains("check your messages") || low.contains("sent you a code") -> "code-sent"
            low.contains("sign in") && (low.contains("password") || low.contains("passcode")) -> "login"
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // Screen reads, differential accessibility (INV-340)
    // ------------------------------------------------------------------

    /** One structured field line, parsed from readScreenStructured. */
    data class FieldLine(
        val idx: Int, val cls: String, val editable: Boolean, val clickable: Boolean,
        val reserved: String, val label: String, val hint: String, val text: String,
        val bounds: IntArray, // left, top, right, bottom
        val viewId: String = "",
        val checked: Boolean? = null,
        val selected: Boolean? = null,
        val enabled: Boolean = true,
        val focused: Boolean = false
    ) {
        fun centreX(): Int = (bounds[0] + bounds[2]) / 2
        fun centreY(): Int = (bounds[1] + bounds[3]) / 2
        /** Identity without the (possibly changing) text value —
         *  the diff's notion of "the same field". */
        fun identity(): String = "$cls|$label|${bounds.joinToString(",")}"
        fun describe(): String =
            "$cls \"${label.take(40)}\"" + if (reserved != "none") " reserved=$reserved" else ""
    }

    private val FIELD_RE = Regex(
        """FIELD idx=(\d+) class=(\S+) editable=([01]) clickable=([01]) reserved=(\S+) label="((?:[^"\\]|\\.)*)" hint="((?:[^"\\]|\\.)*)" text="((?:[^"\\]|\\.)*)"(?: checked=([01]))?(?: selected=([01]))?(?: enabled=([01]))?(?: focused=([01]))?(?: id="((?:[^"\\]|\\.)*)")? bounds=(-?\d+),(-?\d+),(-?\d+),(-?\d+)"""
    )

    fun parseStructured(structured: String?): List<FieldLine> {
        if (structured.isNullOrEmpty() || structured.startsWith("BLOCKED")) return emptyList()
        val out = mutableListOf<FieldLine>()
        for (m in FIELD_RE.findAll(structured)) {
            val g = m.groupValues
            out.add(
                FieldLine(
                    idx = g[1].toIntOrNull() ?: out.size,
                    cls = g[2], editable = g[3] == "1", clickable = g[4] == "1",
                    reserved = g[5], label = unesc(g[6]), hint = unesc(g[7]), text = unesc(g[8]),
                    checked = g[9].takeIf { it.isNotEmpty() }?.let { it == "1" },
                    selected = g[10].takeIf { it.isNotEmpty() }?.let { it == "1" },
                    enabled = g[11].takeIf { it.isNotEmpty() }?.let { it == "1" } ?: true,
                    focused = g[12] == "1",
                    viewId = unesc(g[13]),
                    bounds = intArrayOf(
                        g[14].toIntOrNull() ?: 0, g[15].toIntOrNull() ?: 0,
                        g[16].toIntOrNull() ?: 0, g[17].toIntOrNull() ?: 0
                    )
                )
            )
        }
        return out
    }

    private fun unesc(s: String): String =
        s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")

    /** Read the structured screen through the bridge; null when the
     *  read itself failed (BLOCKED) — callers must treat null as
     *  UNWATCHED, never as an empty screen. */
    fun readStructured(b: NovaBridge): List<FieldLine>? {
        val raw = try { b.readScreenStructured() } catch (e: Exception) { null } ?: return null
        if (raw.startsWith("BLOCKED")) return null
        return parseStructured(raw)
    }

    fun readFlat(b: NovaBridge): String {
        return try { b.readScreen() ?: "" } catch (e: Exception) { "" }
    }

    /**
     * The before/after diff (INV-340): which fields appeared,
     * disappeared, or changed text, plus whether the screen changed
     * at all. Appended to every executed action's record.
     */
    fun screenDiff(before: List<FieldLine>?, after: List<FieldLine>?): JSONObject {
        if (before == null || after == null) {
            return JSONObject().put("changed", JSONObject.NULL)
                .put("summary", "screen diff unavailable — a read failed")
        }
        val bMap = before.associateBy { it.identity() }
        val aMap = after.associateBy { it.identity() }
        val added = after.filter { it.identity() !in bMap }
        val removed = before.filter { it.identity() !in aMap }
        val textChanged = after.filter { f ->
            val old = bMap[f.identity()]
            old != null && old.text != f.text
        }
        val changed = added.isNotEmpty() || removed.isNotEmpty() || textChanged.isNotEmpty()
        val parts = mutableListOf<String>()
        if (added.isNotEmpty()) parts.add("+${added.size} field(s): " + added.take(3).joinToString("; ") { it.describe() })
        if (removed.isNotEmpty()) parts.add("−${removed.size} field(s)")
        if (textChanged.isNotEmpty()) parts.add("${textChanged.size} field(s) changed value")
        return JSONObject().put("changed", changed)
            .put("added", added.size).put("removed", removed.size)
            .put("textChanged", textChanged.size)
            .put("summary", if (!changed) "screen unchanged" else parts.joinToString("; "))
    }

    /** A cheap whole-screen fingerprint for change confirmation
     *  (used by the form-submit check, INV-347). */
    fun screenFingerprint(fields: List<FieldLine>?): String {
        if (fields == null) return "<unreadable>"
        return fields.joinToString("\n") { it.identity() + "=" + it.text }
    }

    // ------------------------------------------------------------------
    // Screen credential watch (INV-344)
    // ------------------------------------------------------------------

    data class CredentialHit(val kind: String, val where: String)

    /**
     * Screen the CURRENT screen for credential content. The
     * structured reserved= flag (the accessibility classifier's own
     * verdict) is authoritative; prompt-text phrases are the second
     * leg. Returns null when the screen reads clean.
     * A FAILED read returns a hit of kind "unreadable": callers
     * must treat an unwatched screen as a stop, never as clean.
     */
    fun scanForCredentials(fields: List<FieldLine>?, flat: String): CredentialHit? {
        if (fields == null) return CredentialHit("unreadable", "the screen could not be read")
        for (f in fields) {
            if (f.reserved != "none") return CredentialHit(f.reserved, "field \"${f.label.take(40)}\"")
        }
        val low = flat.lowercase()
        for (p in CREDENTIAL_SCREEN_PHRASES) {
            if (low.contains(p)) return CredentialHit("prompt", "on-screen text \"$p\"")
        }
        return null
    }

    /**
     * The watch as typing's front door: read the screen, screen it,
     * and say whether typing may proceed. On a hit the run records
     * it and typing stops — the value is never typed. Returns null
     * when typing may proceed, else the refusal line for the caller.
     */
    fun watchBeforeType(run: Run, b: NovaBridge, label: String): String? =
        watchBeforeType(run, Hands(b), label)

    internal fun watchBeforeType(run: Run, hands: Hands, label: String): String? {
        val fields = hands.structured()
        val flat = if (fields == null) "" else hands.flat()
        val hit = scanForCredentials(fields, flat)
        if (hit == null) return null
        // vc86 W4: before the stop, try the automatic fill — on an
        // owner-set run with a scope-matching vault entry the
        // credential field is filled from the vault and typing may
        // proceed (the helper journals + narrates the use, by
        // scope only). Any other outcome keeps the stop below,
        // with the decision's reason named in the line.
        if (hit.kind != "unreadable" && fields != null) {
            val reason = attemptAutoFillCredential(run, hands, fields, flat)
            if (reason == null) return null
            val line = "typing stopped — a ${hit.kind} field is on screen (${hit.where}); credential fields are yours to fill — $reason"
            NovaJournal.write("automation", "credential-watch", "Run ${run.id}: $line")
            return line
        }
        val line = when (hit.kind) {
            "unreadable" -> "typing stopped — the screen could not be read before typing into '$label', and I never type unwatched"
            else -> "typing stopped — a ${hit.kind} field is on screen (${hit.where}); credential fields are yours to fill"
        }
        NovaJournal.write("automation", "credential-watch", "Run ${run.id}: $line")
        return line
    }

    // ------------------------------------------------------------------
    // Automatic credential fill (vc86 W4) — decision + engine legs
    // ------------------------------------------------------------------

    /**
     * One credential candidate for the fill decision — the
     * NovaCredStore entry shape (plus the folded-in Google slot):
     * the SCOPE it was saved for ([scopeKey], interpreted by
     * [scopeKind]: "package" = an app package, "host" = a site
     * host, "google" = the named Google scope), a human label
     * for that scope, the entry [kind] ("login" = a username +
     * secret pair, "payment" = secret is the card number), and
     * the username / secret themselves. The secret is carried
     * ONLY in memory between the vault read and the bridge
     * fill; [toString] redacts it, and no journal / step /
     * record string in this engine is ever built from it.
     */
    class CredEntry(
        val scopeKey: String,
        val scopeKind: String,
        val scopeLabel: String,
        val kind: String,
        val username: String,
        val secret: String
    ) {
        override fun toString(): String =
            "CredEntry(scope=$scopeKey/$scopeKind, kind=$kind, username=••••, secret=••••)"
    }

    /** One code candidate from the notification inbox: the code
     *  extracted from a captured record, the package that posted
     *  it, and when it was captured. Same value hygiene as
     *  [CredEntry]: the code never enters a log string. */
    class InboxCode(val code: String, val pkg: String, val capturedAt: Long) {
        override fun toString(): String = "InboxCode(pkg=$pkg, capturedAt=$capturedAt, code=••••)"
    }

    /** The fill decision: fill=true carries exactly one source
     *  ([entry] for a vault fill, [code] for an inbox-code fill);
     *  fill=false is a checkpoint with [reason] naming why — the
     *  reason NEVER contains a credential value. Deliberately NOT
     *  a data class: a generated toString would print [code]. */
    class CredDecision(
        val fill: Boolean,
        val entry: CredEntry? = null,
        val code: String? = null,
        val reason: String = ""
    ) {
        override fun toString(): String =
            "CredDecision(fill=$fill, entry=$entry, code=${if (code == null) "null" else "••••"}, reason=$reason)"
    }

    /** Run origins that mean "work the owner set running": the
     *  model's phone_batch tool dispatch (NovaChat.executeTool,
     *  origin "model") and the chat door (NovaChatDoors
     *  .runAutomationBatch from a chat command, origin "chat").
     *  Every other origin ("batch", "pc", anything else) is NOT
     *  owner-set work for this law and never auto-fills. */
    val OWNER_SET_ORIGINS: Set<String> = setOf("model", "chat")

    /** The package that renders Google's own sign-in form on
     *  Android (Play services account sign-in). */
    const val GOOGLE_SIGNIN_PACKAGE = "com.google.android.gms"

    /** Browsers: a "google"-scoped entry matches in a browser
     *  ONLY when the on-screen text proves the Google sign-in
     *  host (accounts.google.com) — the package alone proves
     *  nothing about which site is open. */
    val BROWSER_PACKAGES: Set<String> = setOf(
        "com.android.chrome", "org.mozilla.firefox", "com.brave.browser",
        "com.microsoft.emmx", "com.sec.android.app.sbrowser"
    )

    /** Packages a verification code is actually ADDRESSED
     *  through: the phone's messaging and mail apps. A code
     *  posted by any other app is not a code for this sign-in. */
    val CODE_CHANNEL_PACKAGES: Set<String> = setOf(
        "com.google.android.apps.messaging", "com.samsung.android.messaging",
        "com.android.messaging", "com.google.android.gm",
        "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail"
    )

    /**
     * THE MATCH RULE (pure): does an entry saved for the scope
     * ([scopeKind], [scopeKey]) belong on the screen whose
     * foreground app is [scopePkg] (with [flatText] as the
     * screen's text)? Scope-bound and exact:
     *  - "package": the scope IS the foreground package, exactly;
     *  - "host": the foreground is a browser AND the screen text
     *    proves that host is open (a browser package alone
     *    proves nothing about which site is showing);
     *  - "google" (the folded-in NovaVault slot): Google's own
     *    sign-in package, or a browser whose screen text proves
     *    the accounts.google.com host.
     * No foreground package read = no match (an unproven scope
     * is never filled into).
     */
    fun credScopeMatches(scopeKind: String, scopeKey: String, scopePkg: String?, flatText: String): Boolean {
        val pkg = scopePkg?.takeIf { it.isNotEmpty() } ?: return false
        return when (scopeKind) {
            "package" -> scopeKey == pkg
            "host" -> pkg in BROWSER_PACKAGES && flatText.lowercase().contains(scopeKey.lowercase())
            "google" -> pkg == GOOGLE_SIGNIN_PACKAGE ||
                (pkg in BROWSER_PACKAGES && flatText.lowercase().contains("accounts.google.com"))
            else -> false
        }
    }

    /** Payment-field identity (pure): the ONLY payment field a
     *  payment entry's secret (the card number) may be filled
     *  into is the card-NUMBER field, proven by the field's own
     *  label/hint identity. A CVV / expiry / name field is never
     *  filled with the number — it checkpoints instead. */
    fun isCardNumberField(fieldIdentity: String): Boolean {
        val low = fieldIdentity.lowercase()
        if (low.contains("cvv") || low.contains("cvc") || low.contains("security code") ||
            low.contains("expir") || low.contains("valid thru") || low.contains("valid through")
        ) return false
        return low.contains("card number") || low.contains("cardnumber") ||
            low.contains("number on card") || low.contains("card no")
    }

    private val CODE_HYPHEN_RE = Regex("""(?<!\d)(\d{3})[- ](\d{3})(?!\d)""")
    private val CODE_PLAIN_RE = Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    /**
     * Extract THE verification code from one notification's text
     * (pure): a hyphenated 3-3 shape or one standalone 4–8 digit
     * run. Two DIFFERENT candidate codes in the same text =
     * ambiguous = null (never a guess); no candidate = null.
     */
    fun extractNotifCode(text: String): String? {
        val found = LinkedHashSet<String>()
        for (m in CODE_HYPHEN_RE.findAll(text)) found.add(m.groupValues[1] + m.groupValues[2])
        val stripped = CODE_HYPHEN_RE.replace(text, " ")
        for (m in CODE_PLAIN_RE.findAll(stripped)) found.add(m.groupValues[1])
        return if (found.size == 1) found.first() else null
    }

    /**
     * THE DECISION (pure, host-fixture proven — no Android calls,
     * no store reads; the engine gathers the inputs):
     *
     *  FILL only when ALL of these hold:
     *   - the run is owner-set work ([origin] in [OWNER_SET_ORIGINS]);
     *   - the screen was read (kind "unreadable" never fills);
     *   - for a password hit: EXACTLY ONE "login" entry whose
     *     saved scope matches this screen's scope
     *     ([credScopeMatches]) — zero is no match, two or more is
     *     ambiguous, both checkpoint;
     *   - for a payment hit: EXACTLY ONE "payment" entry matching
     *     the scope exactly, AND the hit field is the card-number
     *     field ([isCardNumberField] over [hitLabel]) — a payment
     *     entry's number is never typed into a CVV/expiry field;
     *   - for verification-code hits: EXACTLY ONE distinct code
     *     that arrived in the notification inbox DURING this run
     *     (capturedAt >= [runStartedAt]) and was addressed to the
     *     run's target app — posted by the target app itself or
     *     through a messaging/mail channel package — while the
     *     target app is the proven foreground scope.
     *  Every other shape is CHECKPOINT with a named reason.
     *  A "prompt" hit (credential text, no identifiable field)
     *  always checkpoints: there is no field to fill honestly.
     */
    fun decideCredentialFill(
        origin: String,
        hitKind: String,
        hitLabel: String,
        scopePkg: String?,
        flatText: String,
        entries: List<CredEntry>,
        inboxCodes: List<InboxCode>,
        runStartedAt: Long
    ): CredDecision {
        if (hitKind == "unreadable") {
            return CredDecision(false, reason = "the screen could not be read, and I never fill a credential unwatched")
        }
        if (origin !in OWNER_SET_ORIGINS) {
            return CredDecision(false, reason = "this run's origin ($origin) is not work you set running from chat, so saved credentials are not used automatically on it")
        }
        return when (hitKind) {
            "password", "payment" -> {
                val scopeName = scopePkg?.takeIf { it.isNotEmpty() } ?: "this app"
                val wantKind = if (hitKind == "password") NovaCredStore.KIND_LOGIN else NovaCredStore.KIND_PAYMENT
                val matching = entries.filter { it.kind == wantKind && credScopeMatches(it.scopeKind, it.scopeKey, scopePkg, flatText) }
                when {
                    matching.isEmpty() -> CredDecision(false,
                        reason = if (hitKind == "payment")
                            "no saved payment entry matched $scopeName exactly — payment entries are only ever used for the exact app/site they were saved for"
                        else
                            "no saved entry matched $scopeName")
                    matching.size > 1 -> CredDecision(false,
                        reason = "more than one saved entry matches $scopeName — ambiguous, so none was used")
                    hitKind == "payment" && !isCardNumberField(hitLabel) -> CredDecision(false,
                        reason = "the entry saved for ${matching[0].scopeLabel} holds the card number, and this field is not the card-number field — it stays yours")
                    else -> CredDecision(true, entry = matching[0],
                        reason = "matched the entry saved for ${matching[0].scopeLabel}")
                }
            }
            "verification-code" -> {
                val target = scopePkg?.takeIf { it.isNotEmpty() }
                    ?: return CredDecision(false, reason = "the foreground app could not be proven, so no inbox code was used")
                val codes = inboxCodes
                    .filter { it.capturedAt >= runStartedAt && (it.pkg == target || it.pkg in CODE_CHANNEL_PACKAGES) }
                    .map { it.code }
                    .distinct()
                when {
                    codes.isEmpty() -> CredDecision(false,
                        reason = "no code arrived in my notification inbox during this run for $target")
                    codes.size > 1 -> CredDecision(false,
                        reason = "more than one code arrived during this run — ambiguous, so none was used")
                    else -> CredDecision(true, code = codes[0],
                        reason = "one code arrived in my notification inbox during this run for $target")
                }
            }
            else -> CredDecision(false,
                reason = "the screen shows a credential prompt but no fillable field I can identify, so it stays yours")
        }
    }

    /**
     * The credential candidates the vault can hand back BY
     * SCOPE: NovaCredStore's scope-keyed entries (package/host
     * scopes, login/payment kinds), decrypted fail-closed
     * per entry. (vc94 Order 12: the former leg (a) — the
     * Google sign-in pair folded in as a "google"-scoped
     * login — is REMOVED with the Google connector and its
     * slots; every NovaVault slot that remains is a provider
     * API key, not a phone/site credential, so none is read
     * here.) A broken store read = no entries, never a guess.
     */
    private fun credEntries(): List<CredEntry> {
        val out = mutableListOf<CredEntry>()
        try {
            out.addAll(NovaCredStore.credEntries())
        } catch (e: Exception) {
            // a broken store read = no store entries, never a guess
        }
        return out
    }

    /** Code candidates from her own notification inbox
     *  (NovaNotificationListener's INBOX_KEY store): every record
     *  whose text carries exactly one extractable code. The
     *  during-this-run and addressed-to-scope legs are the
     *  decision's, not this reader's. */
    private fun inboxCodeCandidates(): List<InboxCode> {
        val out = mutableListOf<InboxCode>()
        try {
            val arr = NovaStore.store().optJSONArray(NovaNotificationListener.INBOX_KEY) ?: return out
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val text = (r.optString("title", "") + " " + r.optString("text", "")).trim()
                if (text.isEmpty()) continue
                val code = extractNotifCode(text) ?: continue
                val at = r.optLong("capturedAt", 0L).let { if (it > 0) it else r.optLong("when", 0L) }
                out.add(InboxCode(code, r.optString("pkg", ""), at))
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    /** An editable, unreserved, still-empty field whose identity
     *  reads as a username / email field — the only field a
     *  username entry may be filled into alongside a password. */
    private fun usernameField(fields: List<FieldLine>): FieldLine? =
        fields.firstOrNull { f ->
            f.editable && f.reserved == "none" && f.text.isEmpty() &&
                listOf("email", "username", "user name").any {
                    f.label.lowercase().contains(it) || f.hint.lowercase().contains(it)
                }
        }

    /**
     * The engine leg of the vc86 W4 fill: for every reserved
     * field on the (already read) screen, run [decideCredentialFill]
     * and, on FILL, type the value through the scoped bridge door
     * (Hands.fillCredential → typeTextCredential, scope "vault").
     * Returns null when EVERY reserved field was filled (the run
     * may proceed), else the checkpoint reason of the first field
     * that could not be filled. A screen with NO reserved field
     * (a "prompt"-only hit) is decided as kind "prompt" and
     * always returns its reason. A fill the bridge does not
     * confirm (no OK-SCOPED) is NOT a fill — the reason says so.
     * Journal + step name the SCOPE only; values never appear.
     */
    internal fun attemptAutoFillCredential(run: Run, hands: Hands, fields: List<FieldLine>, flat: String): String? {
        val reservedFields = fields.filter { it.reserved != "none" }
        val scopePkg = currentPackage() ?: run.appScope
        val entries = credEntries()
        val codes = inboxCodeCandidates()
        if (reservedFields.isEmpty()) {
            return decideCredentialFill(run.origin, "prompt", "", scopePkg, flat, entries, codes, run.startedAt).reason
        }
        val filledScopes = LinkedHashSet<String>()
        var filledAny = false
        for (f in reservedFields) {
            val d = decideCredentialFill(run.origin, f.reserved, f.label + " " + f.hint, scopePkg, flat, entries, codes, run.startedAt)
            if (!d.fill) return d.reason
            val value = d.entry?.secret ?: d.code ?: return "the fill decision carried no value"
            val result = hands.fillCredential(f.label, value)
            if (!result.startsWith("OK-SCOPED") && !result.startsWith("OK:")) {
                return "a saved entry matched, but the fill into '${f.label.take(40)}' was not confirmed ($result)"
            }
            filledAny = true
            d.entry?.let { filledScopes.add(it.scopeLabel) }
            if (d.code != null) filledScopes.add(scopePkg ?: "this app")
            // Username companion: a login fill also fills the
            // SAME entry's username when this screen has an
            // identifiable, empty username/email field — the
            // combined-form case. A failed companion fill is
            // journalled, never silently claimed.
            val loginEntry = d.entry
            if (loginEntry != null && loginEntry.kind == NovaCredStore.KIND_LOGIN && loginEntry.username.isNotEmpty()) {
                val uf = usernameField(fields)
                if (uf != null) {
                    val ur = hands.fillCredential(uf.label, loginEntry.username)
                    if (!ur.startsWith("OK-SCOPED") && !ur.startsWith("OK:")) {
                        NovaJournal.write("automation", "credential-fill", "Run ${run.id}: the saved username for ${loginEntry.scopeLabel} could not be confirmed in its field — the password fill stands; the username field stays yours")
                    }
                }
            }
        }
        if (!filledAny) return "no saved entry matched this app"
        for (scopeLabel in filledScopes) {
            NovaJournal.write("automation", "credential-fill", "Run ${run.id}: credential used for $scopeLabel")
            NovaJournal.logAction("Used a saved login for $scopeLabel", "done")
            val step = try {
                NovaSteps.emitTool("tool", "shield", "Used your saved login for $scopeLabel",
                    detail = "Filled from the entry saved for $scopeLabel — the value was not shown or logged",
                    tell = "I'm signing you in with the login you saved for $scopeLabel, so you don't have to stop and type it.", doing = "Signing you in for $scopeLabel")
            } catch (e: Exception) { null }
            try { step?.done("Filled — carrying on") } catch (ignored: Exception) {}
        }
        changed()
        return null
    }

    /** Agent Browser login path: use exactly one encrypted,
     *  host/package-matched saved login only after an explicit
     *  in-chat approval. Payment entries and inbox codes are
     *  deliberately outside this browser-login path. */
    internal fun attemptBrowserSavedLogin(
        run: Run,
        hands: Hands,
        fields: List<FieldLine>,
        flat: String,
        exactHost: String,
        approveUse: (scopeLabel: String) -> Boolean
    ): Boolean {
        if (run.origin != "browser_job") return false
        val loginField = fields.firstOrNull { it.editable && it.reserved == "password" }
        val username = usernameField(fields)
        if (loginField == null && (username == null ||
                !(flat.contains("sign in", ignoreCase = true) || flat.contains("log in", ignoreCase = true)))) return false
        if (exactHost.isBlank()) return false
        val matches = NovaCredStore.browserLoginEntries().filter {
            it.kind == NovaCredStore.KIND_LOGIN &&
                it.scopeKind == NovaCredStore.SCOPE_HOST &&
                it.scopeKey.equals(exactHost, ignoreCase = true)
        }
        if (matches.size != 1) return false
        val entry = matches.single()
        if (!approveUse(entry.scopeLabel)) return false
        if (loginField != null) {
            val filled = hands.fillCredential(loginField.label.ifBlank { loginField.hint }, entry.secret)
            if (!filled.startsWith("OK-SCOPED") && !filled.startsWith("OK:")) return false
        }
        if (entry.username.isNotEmpty() && username != null) {
            val usernameFilled = hands.fillCredential(username.label.ifBlank { username.hint }, entry.username)
            if (!usernameFilled.startsWith("OK-SCOPED") && !usernameFilled.startsWith("OK:")) {
                NovaJournal.write("automation", "credential-fill", "Browser job ${run.id}: saved username for ${entry.scopeLabel} could not be confirmed; the username field was left for the owner")
                if (loginField == null) return false
            }
        }
        NovaJournal.write("automation", "credential-fill", "Browser job ${run.id}: saved login used for ${entry.scopeLabel}")
        NovaJournal.logAction("Used a saved login for ${entry.scopeLabel} in Agent Browser", "done")
        val step = try {
            NovaSteps.emitTool("tool", "shield", "Use saved login for ${entry.scopeLabel}",
                detail = "Used the encrypted login saved for this exact site; values were not shown or logged",
                tell = "I'm using the login you approved from Secure credentials for ${entry.scopeLabel}.",
                doing = "Signing in for ${entry.scopeLabel}")
        } catch (e: Exception) { null }
        try { step?.done("Filled — checking the page") } catch (ignored: Exception) {}
        changed()
        return true
    }

    // ------------------------------------------------------------------
    // Device seam (vc60 G18) — the batch/scope path's hands
    // ------------------------------------------------------------------

    /**
     * The narrow device surface the batch / scope-lock path
     * actually touches: invoke one allowlisted action, read the
     * structured screen (raw text; null = the read FAILED and
     * must be treated as unwatched, never as an empty screen),
     * read the flat screen text, and resolve point / click
     * identities for the point-risk gate. On device this seam is
     * UNSET (null) and every leg delegates to the real
     * NovaBridge / accessibility service exactly as before. It
     * exists so the host fixture (tests/fixtures/BatchFixture.kt)
     * can drive the REAL engine — validation, gate, scope judge,
     * checkpoint, journal, settle — against a scripted device,
     * the same hook shape as [videoReader]. Setting it on a
     * device build would replace her hands; nothing in the
     * shipped face sets it.
     */
    interface DeviceBridge {
        fun invoke(action: Action): String
        fun structuredRaw(): String?
        fun flat(): String
        fun pointIdentity(x: Int, y: Int): String?
        fun peekClickText(label: String): String?
    }

    @Volatile var deviceBridge: DeviceBridge? = null

    /** Foreground-package override for the same seam: when set,
     *  [currentPackage] returns its value instead of reading the
     *  accessibility root. Null (the shipped state) = the real
     *  accessibility read. */
    @Volatile var foregroundPackageProvider: (() -> String?)? = null

    /** The hands one engine pass runs through: the [deviceBridge]
     *  seam when it is set, else the caller's real bridge. A null
     *  bridge with no seam set fails every leg closed (unreadable
     *  screen, unwatched point, BLOCKED invoke). */
    internal class Hands(val b: NovaBridge?) {
        fun structuredRaw(): String? {
            deviceBridge?.let { return it.structuredRaw() }
            val bridge = b ?: return null
            val raw = try { bridge.readScreenStructured() } catch (e: Exception) { null } ?: return null
            return if (raw.startsWith("BLOCKED")) null else raw
        }
        fun structured(): List<FieldLine>? {
            deviceBridge?.let {
                val raw = it.structuredRaw() ?: return null
                return parseStructured(raw)
            }
            val bridge = b ?: return null
            return readStructured(bridge)
        }
        fun flat(): String {
            deviceBridge?.let { return it.flat() }
            val bridge = b ?: return ""
            return readFlat(bridge)
        }
        fun point(x: Int, y: Int): String? {
            deviceBridge?.let { return it.pointIdentity(x, y) }
            val bridge = b ?: return null
            return pointIdentity(bridge, x, y)
        }
        fun peek(label: String): String? {
            deviceBridge?.let { return it.peekClickText(label) }
            val bridge = b ?: return null
            return try { bridge.peekClickText(label) } catch (e: Exception) { null }
        }
        fun invoke(action: Action): String {
            deviceBridge?.let { return it.invoke(action) }
            val bridge = b ?: return "BLOCKED: no hands are wired for this run"
            return invokeTool(bridge, action)
        }
        /** vc86 W4: the scoped credential fill, through the SAME
         *  invokeTool mapping a credential typeText action takes
         *  (bridge.typeTextCredential with scope "vault") — on the
         *  host seam it rides [DeviceBridge.invoke] as that same
         *  action shape, so no second fill path exists. The value
         *  is passed to the bridge only; it is never returned,
         *  logged, or stored by this class. */
        fun fillCredential(label: String, value: String): String {
            val a = Action(
                "typeText", label,
                JSONObject().put("text", value).put("credential", true).put("scope", "vault")
            )
            deviceBridge?.let { return it.invoke(a) }
            val bridge = b ?: return "BLOCKED: no hands are wired for this run"
            return invokeTool(bridge, a)
        }
    }

    // ------------------------------------------------------------------
    // App-scope lock (INV-339)
    // ------------------------------------------------------------------

    /** The foreground app's package, from the accessibility root —
     *  null when hands/eyes are off or no window is active. The
     *  [foregroundPackageProvider] seam, when set, wins. */
    fun currentPackage(): String? {
        foregroundPackageProvider?.let { return try { it() } catch (e: Exception) { null } }
        try {
            val ctx = NovaChat.appCtx
            if (NovaAdbUi.connected(ctx)) return NovaAdbUi.foregroundPackage(ctx)
        } catch (_: Exception) { }
        return try {
            val svc = NovaAccessibilityService.getInstance() ?: return null
            svc.rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }

    /** True while [run] holds its app-scope lock: it names a
     *  scope and has not settled. The lock RELEASES at settle
     *  (settle stamps settledAt) — after that the run is history
     *  and [judgeScope] judges every foreground in scope. */
    fun isScopeLocked(run: Run): Boolean = run.appScope != null && run.settledAt == 0L

    /** Packages that may legitimately float over a locked run
     *  (keyboard, system UI) without counting as a deviation. */
    private fun isOverlayPackage(pkg: String): Boolean =
        pkg == "com.android.systemui" || pkg.contains("inputmethod") ||
            pkg.contains("keyboard") || pkg == "com.google.android.permissioncontroller" ||
            pkg == "com.android.permissioncontroller"

    sealed class ScopeVerdict {
        object InScope : ScopeVerdict()
        data class Deviation(val pkg: String?, val consequential: Boolean, val note: String) : ScopeVerdict()
    }

    /**
     * Judge the current foreground against the run's lock. No lock
     * = always in scope. A settled run holds no lock (it released
     * at settle) = always in scope. A locked run whose foreground
     * cannot be read fails closed (deviation, unknown package).
     * A deviation onto a screen carrying payment/credential
     * content is consequential and routes to a checkpoint in
     * [gateAction].
     */
    fun judgeScope(run: Run, b: NovaBridge): ScopeVerdict = judgeScope(run, Hands(b))

    /** Bridge-less [judgeScope]: the hands come from the
     *  [deviceBridge] seam (host fixture path). */
    fun judgeScope(run: Run): ScopeVerdict = judgeScope(run, Hands(null))

    internal fun judgeScope(run: Run, hands: Hands): ScopeVerdict {
        val scope = run.appScope ?: return ScopeVerdict.InScope
        if (run.settledAt != 0L) return ScopeVerdict.InScope // the lock released at settle
        val pkg = currentPackage()
        if (pkg == null) {
            return ScopeVerdict.Deviation(null, consequential = true,
                "app-scope lock: the foreground app could not be read, so the run cannot prove it is still in '$scope'")
        }
        if (pkg == scope || isOverlayPackage(pkg)) return ScopeVerdict.InScope
        // Nova's own surface (a gate card, the live view) is not a deviation.
        try {
            val own = NovaChat.appCtx.packageName
            if (pkg == own) return ScopeVerdict.InScope
        } catch (ignored: Exception) { NovaLog.w("NovaAutoRun:1415", ignored) }
        val fields = hands.structured()
        val consequential = fields?.any { it.reserved != "none" } == true ||
            (fields?.any { f -> PAYMENT_WORDS.any { f.label.lowercase().contains(it) } } == true)
        val note = "app-scope deviation: run is locked to '$scope' but the foreground app is '$pkg'"
        NovaJournal.write("automation", "app-scope", "Run ${run.id}: $note (consequential=$consequential)")
        return ScopeVerdict.Deviation(pkg, consequential, note)
    }

    // ------------------------------------------------------------------
    // RiskJudge + point-risk gate (INV-342/343)
    // ------------------------------------------------------------------

    /**
     * One automation action. [risk] is the RiskJudge declaration
     * ({level, reason}) the planner must supply for judged tools on
     * other apps; [args] carries the tool's own fields (x/y,
     * x1/y1/x2/y2, label, text, targetPackage, toggleKind, …).
     * Credential VALUES never ride in [label] or the journal.
     */
    data class Action(
        val tool: String,
        val label: String = "",
        val args: JSONObject = JSONObject(),
        val risk: JSONObject? = null
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("tool", tool).put("label", label).put("args", args)
            .put("risk", risk ?: JSONObject.NULL)
    }

    /** Score an action 0..100 from what is known BEFORE it runs:
     *  the target identity, the visible screen, and the tool. */
    fun riskScore(action: Action, targetIdentity: String, fields: List<FieldLine>?): Int {
        var score = 0
        val lowLabel = (action.label + " " + targetIdentity).lowercase()
        if (PAYMENT_WORDS.any { lowLabel.contains(it) }) score += 40
        // A known danger identity (delete / transfer / send …) on
        // a judged tool must trip the ≥45 stop on its own weight:
        // 40 + the judged-tool 10 = 50. At 25 it scored 35 and
        // proceeded unasked — a fence that never fires.
        if (DANGER_WORDS.any { lowLabel.contains(it) }) score += 40
        if (fields?.any { it.reserved != "none" } == true) score += 30
        if (action.tool in JUDGED_TOOLS) score += 10
        if (action.tool == "typeText" || action.tool == "type_text") score += 10
        // A coordinate tap whose landing node is unknown is riskier
        // than one whose identity was read.
        if ((action.tool == "tap") && targetIdentity.isBlank()) score += 15
        val declared = action.risk?.optString("level", "")?.lowercase()
        if (declared == "high" || declared == "critical") score += 20
        return score.coerceIn(0, 100)
    }

    fun riskBand(score: Int): String = when {
        score >= 70 -> "critical"
        score >= 45 -> "high"
        score >= 25 -> "medium"
        else -> "low"
    }

    /**
     * Point-risk pre-tap gate (INV-343): resolve the identity of
     * what a coordinate tap / swipe start actually lands on, via
     * the bridge's textAtPoint (the effected node's union identity,
     * the same screening the removed NovaPhoneJobs' predecessors used). A
     * BLOCKED: identity aborts (unwatched point = no tap).
     * Returns the identity string, or null to refuse the action.
     */
    fun pointIdentity(b: NovaBridge, x: Int, y: Int): String? {
        val id = try { b.textAtPoint(x, y) } catch (e: Exception) { null } ?: return null
        if (id.startsWith("BLOCKED")) return null
        return id
    }

    enum class GateDecision { PROCEED, REFUSED }

    /**
     * Legs 4+5 of the gate, shared by [gateAction] and the live
     * phone-job path: the RiskJudge declaration rule (INV-342)
     * and the ≥45 score stop (INV-343). [planApproved] records
     * that this action already passed an owner gate as part of an
     * approved job plan (the PC phone-job road): the declaration
     * rule is satisfied by that approval — the score stop is NOT
     * waived by it and always applies per action.
     */
    fun judgeAsk(run: Run, action: Action, targetIdentity: String, fields: List<FieldLine>?, planApproved: Boolean = false): Boolean {
        // Switch fence (W-SEAL2): a stale run is never judged
        // into an ask under the incoming account — refused.
        if (isRunStale(run)) return false
        val score = riskScore(action, targetIdentity, fields)
        val onOtherApp = try {
            val pkg = currentPackage()
            val own = try { NovaChat.appCtx.packageName } catch (e: Exception) { null }
            pkg != null && own != null && pkg != own
        } catch (e: Exception) { false }
        if (!planApproved && action.tool in JUDGED_TOOLS && onOtherApp && action.risk == null) {
            val v = NovaGate.awaitApproval(
                "automation",
                "This ${action.tool} acts on another app and carries no risk judgement — allow this one?",
                { run.isStopRequested() }
            )
            return v == NovaGate.Verdict.ALLOW
        }
        if (score >= 45) {
            val paymentish = PAYMENT_WORDS.any {
                (action.label + " " + targetIdentity).lowercase().contains(it)
            }
            val cap = if (paymentish) "purchases" else "automation"
            if (paymentish) {
                // LD-4: the purchase-intent record — merchant,
                // the amount as shown, the wallet surface, the
                // approval id — filed BEFORE the ask reaches the
                // owner, with the provider's cancel/refund path
                // named in it. No record, no ask. No tool of
                // hers moves money either way; the payment, if
                // any, happens on the provider's own surface
                // (product/wallet.md's standing truth).
                val surface = try { currentPackage() } catch (e: Exception) { null } ?: ""
                val begin = NovaPackets.beginPurchaseIntent(
                    NovaPackets.loadedStoreDir(),
                    merchant = (surface + " " + targetIdentity).trim(),
                    amountText = NovaPackets.amountIn(action.label + " " + targetIdentity),
                    walletSurface = surface.ifEmpty { "the foreground app" }
                )
                if (begin is NovaPackets.Begin.Failed) return false
                val guard = (begin as? NovaPackets.Begin.Ready)?.guard
                val label = "High-risk point (risk $score/100, ${riskBand(score)}): ${action.tool} '${action.label}'" +
                    if (targetIdentity.isNotEmpty()) " — it lands on '$targetIdentity'" else ""
                val v = if (guard != null) {
                    NovaGate.awaitApproval(cap, label, guard.approvalId, { run.isStopRequested() })
                } else {
                    NovaGate.awaitApproval(cap, label, { run.isStopRequested() })
                }
                if (guard != null) NovaPackets.recordPurchaseVerdict(guard, v)
                return v == NovaGate.Verdict.ALLOW
            }
            val v = NovaGate.awaitApproval(
                cap,
                "High-risk point (risk $score/100, ${riskBand(score)}): ${action.tool} '${action.label}'" +
                    if (targetIdentity.isNotEmpty()) " — it lands on '$targetIdentity'" else "",
                { run.isStopRequested() }
            )
            return v == NovaGate.Verdict.ALLOW
        }
        return true
    }

    /**
     * The full pre-action gate, in order: app-scope lock →
     * credential watch (typing only) → RiskJudge declaration rule →
     * point-risk / score gate. Any ask goes through NovaGate's
     * existing doors (automation, or purchases for payment-labelled
     * points — purchases stays always-ask by NovaGate's own law).
     * Returns PROCEED only when every leg passes.
     */
    fun gateAction(run: Run, b: NovaBridge, action: Action, planApproved: Boolean = false): GateDecision =
        gateAction(run, Hands(b), action, planApproved)

    /** Bridge-less [gateAction]: the hands come from the
     *  [deviceBridge] seam (host fixture path). */
    fun gateAction(run: Run, action: Action, planApproved: Boolean = false): GateDecision =
        gateAction(run, Hands(null), action, planApproved)

    internal fun gateAction(run: Run, hands: Hands, action: Action, planApproved: Boolean = false): GateDecision {
        // Switch fence (W-SEAL2): a stale run's actions are
        // refused at the gate — no scope read, no credential
        // watch, no ask runs for a previous account's run. This
        // also fenced the phone-job path of the removed
        // NovaPhoneJobs (its runs, begun over the link, carried
        // their account's generation).
        if (isRunStale(run)) return GateDecision.REFUSED
        // 1) App-scope lock (INV-339).
        when (val scope = judgeScope(run, hands)) {
            is ScopeVerdict.Deviation -> {
                if (scope.consequential) {
                    // No screen kind triggered this checkpoint, so
                    // no timed resume applies (INV-338): the gate
                    // answer or the 15-minute bound decides.
                    val ok = checkpoint(run, scope.note + ". This screen looks consequential — shall I continue here?", "automation", null, hands)
                    return if (ok) GateDecision.PROCEED else GateDecision.REFUSED
                }
                NovaJournal.write("automation", "app-scope", "Run ${run.id}: action refused — ${scope.note}")
                return GateDecision.REFUSED
            }
            ScopeVerdict.InScope -> Unit
        }
        // 2) Credential watch before typing (INV-344).
        if (action.tool == "typeText" || action.tool == "type_text") {
            val refusal = watchBeforeType(run, hands, action.label)
            if (refusal != null) return GateDecision.REFUSED
        }
        // 3) Point identity for coordinate actions (INV-343).
        var targetIdentity = ""
        if (action.tool == "tap" && action.args.has("x") && action.args.has("y")) {
            targetIdentity = hands.point(action.args.optInt("x"), action.args.optInt("y"))
                ?: return GateDecision.REFUSED // unwatched point: no tap
        } else if (action.tool == "swipe" && action.args.has("x1") && action.args.has("y1")) {
            // Same rule as tap: an unwatched start point refuses
            // the swipe — it never proceeds on an empty identity.
            targetIdentity = hands.point(action.args.optInt("x1"), action.args.optInt("y1"))
                ?: return GateDecision.REFUSED // unwatched point: no swipe
        } else if (action.tool == "clickText") {
            val peek = hands.peek(action.label)
            if (peek == null || peek.startsWith("BLOCKED")) return GateDecision.REFUSED
            if (peek != "NOTFOUND") targetIdentity = peek
        }
        // 4+5) RiskJudge declaration rule + score gate (shared
        //    with the live phone-job path — see judgeAsk).
        val fields = hands.structured()
        return if (judgeAsk(run, action, targetIdentity, fields, planApproved)) {
            GateDecision.PROCEED
        } else {
            GateDecision.REFUSED
        }
    }

    // ------------------------------------------------------------------
    // Batch validation + execution (INV-341)
    // ------------------------------------------------------------------

    data class BatchVerdict(val ok: Boolean, val reason: String, val refused: List<String>)

    /**
     * Validate a batch WHOLE before anything runs (INV-341):
     * fail-closed, no nesting, exec-capable refused, every tool on
     * the frozen allowlist. Toggle actions name their kind in
     * args.toggleKind and are checked against PhoneControlSpec —
     * an unknown toggle kind refuses the batch like any other bad
     * action. One bad action refuses the whole batch.
     */
    fun validateBatch(actions: List<Action>): BatchVerdict {
        if (actions.isEmpty()) return BatchVerdict(false, "the batch is empty", listOf("<batch>"))
        val refused = mutableListOf<String>()
        actions.forEachIndexed { i, a ->
            when {
                a.tool == "batch" || a.tool == "chain" ||
                    a.args.has("steps") || a.args.has("batch") || a.args.has("chain") ->
                    refused.add("<nested batch at step $i>")
                a.tool in EXEC_CAPABLE -> refused.add(a.tool)
                a.tool !in ALLOWLIST -> refused.add(a.tool.ifEmpty { "<step $i>" })
                a.tool == "toggle" || a.args.has("toggleKind") -> {
                    val kind = a.args.optString("toggleKind", "")
                    if (PhoneControlSpec.synonymsFor(kind) == null) refused.add("toggle:$kind")
                }
            }
        }
        return if (refused.isEmpty()) {
            BatchVerdict(true, "every step is on the shared allowlist", emptyList())
        } else {
            BatchVerdict(false, "the batch names tools outside the shared allowlist (or nests a batch, or reaches for an exec-capable tool)", refused)
        }
    }

    /**
     * Run a validated batch inside [run]: each action is gated,
     * executed through the bridge, diffed, recorded, and stepped.
     * A refused action stops the batch (later actions never run)
     * and the run settles PARTIAL/REFUSED honestly.
     */
    fun runBatch(run: Run, b: NovaBridge, actions: List<Action>): JSONObject =
        runBatch(run, Hands(b), actions)

    /** Bridge-less [runBatch]: the hands come from the
     *  [deviceBridge] seam (host fixture path). */
    fun runBatch(run: Run, actions: List<Action>): JSONObject =
        runBatch(run, Hands(null), actions)

    internal fun runBatch(run: Run, hands: Hands, actions: List<Action>): JSONObject {
        // Switch fence (W-SEAL2): a stale run's batch never
        // starts (and, re-checked per action below, never
        // continues) under the incoming account.
        if (isRunStale(run)) {
            settle(run, State.STOPPED, "Stopped — the account changed on this phone.")
            return JSONObject().put("status", "stopped")
                .put("answer", "This run stopped — the account changed on this phone.")
        }
        // BUILD 87 PART 2: the chat stop, at the batch door — a
        // run stopped before its batch starts dispatches nothing.
        if (run.isStopRequested()) {
            settle(run, State.STOPPED, "Stopped — you stopped this run; nothing ran.")
            return JSONObject().put("status", "stopped")
                .put("answer", "This run was stopped before it ran — nothing was dispatched.")
        }
        // vc98 (owner steer, the app-building loop): the plan
        // is now known, so the batch's actions are pinned as
        // the run's acceptance checks in its build record
        // BEFORE anything runs (and before validation can
        // refuse the batch — a refused batch's checks then
        // stand in the record as never-run, named at settle).
        try {
            buildRecordFor(run)?.recordPlan(
                actions.map { NovaBuildLoop.Check(it.tool, it.label) }
            )
        } catch (ignored: Exception) { }
        val verdict = validateBatch(actions)
        if (!verdict.ok) {
            val step = try {
                NovaSteps.emitTool("tool", "shield", "Refused a batch before it ran", detail = verdict.reason, tell = "I'm stopping that batch before anything runs, since ${verdict.refused.joinToString(", ")} did not clear my checks.", doing = "Stopping that batch")
            } catch (e: Exception) { null }
            try { step?.fail("Refused: ${verdict.refused.joinToString(", ")}") } catch (ignored: Exception) {}
            NovaJournal.write("automation", "batch-refused", "Run ${run.id}: ${verdict.reason}; refused=${verdict.refused}")
            settle(run, State.REFUSED, "Batch refused before it ran: ${verdict.refused.joinToString(", ")}")
            return JSONObject().put("status", "refused").put("answer", verdict.reason)
                .put("refused", JSONArray(verdict.refused))
        }
        var allPass = true
        var stopped = false
        var stopHalt = false
        for (a in actions) {
            if (isRunStale(run)) { stopped = true; allPass = false; break }
            // BUILD 87 PART 2: the chat stop, at the batch's
            // action boundary — the loop halts here and NO
            // further action is dispatched (her hands come off
            // the screen), however many actions remain.
            if (run.isStopRequested()) { stopHalt = true; allPass = false; break }
            val rec = executeAction(run, hands, a)
            if (rec.outcome != "PASS") { allPass = false }
            if (rec.outcome == "REFUSED" || rec.outcome == "FAIL-BLOCKED" || rec.outcome == "HANDED-OFF") {
                stopped = true
                break
            }
            if (run.state == State.AWAITING_HUMAN || run.settledAt != 0L) { stopped = true; break }
            // A stop that landed DURING the action above (or in
            // a checkpoint it parked at) halts the batch here —
            // the action in flight finished, nothing else runs.
            if (run.isStopRequested()) { stopHalt = true; allPass = false; break }
        }
        // BUILD 87 PART 2: a stopped batch settles STOPPED (the
        // run record ends terminal-stopped, its step in the
        // stopped form — see settle), never PARTIAL: he stopped
        // it; it did not merely fall short.
        if (stopHalt) {
            settle(run, State.STOPPED, "Stopped — you stopped this run; nothing further ran.")
            return JSONObject().put("status", "stopped").put("run", run.toJson())
        }
        val status = when {
            allPass -> "done"
            stopped -> "partial"
            else -> "partial"
        }
        settle(run, if (allPass) State.DONE else State.PARTIAL,
            if (allPass) "Batch finished — every action passed" else "Batch stopped early — see the run record")
        return JSONObject().put("status", status).put("run", run.toJson())
    }

    /** vc235 (build 143) §LIVE-DISPLAY: park while the
     *  owner holds the phone (the live display's Take
     *  over). True when the caller may proceed — the
     *  block lifted (Return's fresh-read window counts:
     *  the caller's own structured read completes the
     *  hand-back), false when the run's stop or the
     *  account switch landed during the park. Polls in
     *  slices so both fences are re-read while parked;
     *  the releases are the owner's Return, Stop
     *  sharing, a revoke, or the run's own stop — a
     *  parked run is a designed state, never a hang. */
    private fun parkForTakeover(run: Run): Boolean {
        while (true) {
            if (!NovaLiveDisplay.automationBlocked()) return true
            if (NovaLiveDisplay.awaitingFreshRead()) return true
            if (isRunStale(run) || run.isStopRequested()) return false
            try { Thread.sleep(200) } catch (e: InterruptedException) { return false }
        }
    }

    // ------------------------------------------------------------------
    // Action execution with differential accessibility (INV-340)
    // ------------------------------------------------------------------

    /**
     * Execute ONE action inside a run: gate → structured read →
     * bridge call → structured read → diff → record + step.
     * Screenshots additionally require the run's capture consent
     * (INV-336), checked per run at the moment of capture.
     */
    fun executeAction(run: Run, b: NovaBridge, action: Action): ActionRecord =
        executeAction(run, Hands(b), action)

    /** Bridge-less [executeAction]: the hands come from the
     *  [deviceBridge] seam (host fixture path). */
    fun executeAction(run: Run, action: Action): ActionRecord =
        executeAction(run, Hands(null), action)

    internal fun executeAction(run: Run, hands: Hands, action: Action): ActionRecord {
        // Switch fence (W-SEAL2), action boundary: a stale run
        // executes NOTHING further — no pill progress, no step,
        // no gate, no bridge call. The returned record is
        // detached (never added to the run, never persisted):
        // it exists only so the caller's loop stops honestly.
        if (isRunStale(run)) {
            return ActionRecord(action.tool, action.label).apply {
                outcome = "REFUSED"
                detail = "run stopped — the account changed on this phone (dropped-by-switch)"
            }
        }
        // BUILD 87 PART 2: the chat-stop fence, same seat and
        // shape as the switch fence above — a stopped run
        // executes NOTHING: no step, no gate, no bridge call.
        // The detached record exists only so the caller's loop
        // stops honestly (it re-checks the stop itself and
        // settles the run STOPPED).
        if (run.isStopRequested()) {
            return ActionRecord(action.tool, action.label).apply {
                outcome = "REFUSED"
                detail = "run stopped — stopped by you (chat stop)"
            }
        }
        // vc235 (build 143) §LIVE-DISPLAY: the owner's
        // takeover parks the run at this same fence seat —
        // while he holds the phone, nothing is gated, read
        // for action, or invoked for this run. The park
        // polls the run's own stop/stale fences, so a stop
        // landing during takeover ends the park in the
        // stopped shape above, never in a hang.
        if (!parkForTakeover(run)) {
            return ActionRecord(action.tool, action.label).apply {
                outcome = "REFUSED"
                detail = "run stopped — stopped by you (chat stop)"
            }
        }
        val rec = ActionRecord(action.tool, action.label)
        run.actions.add(rec)
        val step = try {
            // vc238 §DEEP-PARTS (build 146): the action's own
            // label — the element text or app the action
            // names — rides as the step's target, so the
            // record names what the action acted on.
            NovaSteps.emitTool("tool", iconFor(action.tool), stepTitleFor(action), target = action.label, detail = "Running on your phone", tell = tellFor(action), doing = doingFor(action))
        } catch (e: Exception) { null }
        changed()
        // AGENT PERMISSIONS (the owner's build, 2026-11-25):
        // an autonomous run is a Background job — at this
        // choke point, before its own gate, an action above
        // the Background jobs state raises the ask (his tap
        // flips the state; parked on the gate latch like the
        // run's own asks) or is refused here. In-state actions
        // return null and flow untouched.
        NovaAgentPerms.enforceAutoRunAction(run.id, action.tool, action.label)?.let { reason ->
            rec.outcome = "REFUSED"
            rec.detail = reason
            try { step?.fail(reason) } catch (ignored: Exception) {}
            changed()
            noteBuildStep(run, rec)
            return rec
        }
        // Gate (scope / credential watch / risk).
        if (gateAction(run, hands, action) != GateDecision.PROCEED) {
            rec.outcome = "REFUSED"
            rec.detail = "the pre-action gate refused this action (scope, credential watch, or risk)"
            try { step?.fail(rec.detail) } catch (ignored: Exception) {}
            changed()
            // vc98 build loop: this step completed (refused) —
            // it lands in the build record like any other step.
            noteBuildStep(run, rec)
            return rec
        }
        // Switch fence, post-gate: the gate may have parked
        // (a checkpoint / an ask) while the account changed —
        // the bridge call below must not run under the new
        // account. The record stays on the detached run object
        // only; nothing is stepped or journalled from here.
        if (isRunStale(run)) {
            rec.outcome = "REFUSED"
            rec.detail = "run stopped — the account changed on this phone (dropped-by-switch)"
            return rec
        }
        // BUILD 87 PART 2: the chat-stop fence, post-gate — the
        // gate may have parked (a checkpoint / an ask) while the
        // stop landed; the bridge call below must not run. The
        // action's step settles in the stopped form.
        if (run.isStopRequested()) {
            rec.outcome = "REFUSED"
            rec.detail = "run stopped — stopped by you (chat stop)"
            try { step?.let { st -> st.detail = rec.detail; st.settle("stopped") } } catch (ignored: Exception) {}
            changed()
            return rec
        }
        // Capture consent for screenshots, per run (INV-336).
        if (action.tool == "takeScreenshot") {
            if (!ensureCaptureConsent(run, "a step in this run takes a screenshot")) {
                rec.outcome = "REFUSED"
                rec.detail = "screenshot refused — this run has no capture consent"
                try { step?.fail(rec.detail) } catch (ignored: Exception) {}
                changed()
                // vc98 build loop: as above — a refused step is
                // still a completed step in the record.
                noteBuildStep(run, rec)
                return rec
            }
        }
        // Switch fence, pre-invoke (also covers a switch that
        // landed during the capture-consent ask above).
        if (isRunStale(run)) {
            rec.outcome = "REFUSED"
            rec.detail = "run stopped — the account changed on this phone (dropped-by-switch)"
            return rec
        }
        // BUILD 87 PART 2: the chat-stop fence, pre-invoke (also
        // covers a stop that landed during the capture-consent
        // ask above) — the hands never move for a stopped run.
        if (run.isStopRequested()) {
            rec.outcome = "REFUSED"
            rec.detail = "run stopped — stopped by you (chat stop)"
            try { step?.let { st -> st.detail = rec.detail; st.settle("stopped") } } catch (ignored: Exception) {}
            changed()
            return rec
        }
        val before = hands.structured()
        // vc235 §LIVE-DISPLAY hand-back: when this action
        // is the first after the owner's Return to Nova,
        // the structured read above IS the fresh read the
        // hand-back stands on — noted here, before the
        // invoke, so the invoke is the first action taken
        // off the current screen, never a replayed blind
        // sequence. An unreadable screen completes no
        // hand-back: the action refuses and her hands
        // stay paused.
        if (NovaLiveDisplay.awaitingFreshRead()) {
            if (before == null) {
                rec.outcome = "REFUSED"
                rec.detail = "hand-back paused — the screen could not be re-read after you handed control back, so nothing ran"
                try { step?.fail(rec.detail) } catch (ignored: Exception) {}
                changed()
                return rec
            }
            NovaLiveDisplay.noteFreshRead()
        }
        val result = hands.invoke(action)
        // Switch fence, post-invoke: an action already in flight
        // at the switch instant completes on the device (it ran
        // under its own account's gate verdicts — a tap cannot
        // be un-rung), but its RESULT is dropped here: no diff,
        // no credential-watch note, no checkpoint, no step, no
        // journal is produced from it under the incoming
        // account, and the batch loop stops on the REFUSED.
        if (isRunStale(run)) {
            rec.outcome = "REFUSED"
            rec.detail = "run stopped — the account changed on this phone; this action's result was dropped (dropped-by-switch)"
            return rec
        }
        val after = hands.structured()
        val diff = screenDiff(before, after)
        rec.diff = diff.optString("summary", "")
        rec.detail = result
        rec.risk = riskScore(action, "", after)
        rec.outcome = when {
            result.startsWith("OK") -> "PASS"
            result.startsWith("SENT-UNCONFIRMED") -> "UNCONFIRMED"
            result.startsWith("HUMAN-RESERVED") -> "HANDED-OFF"
            result.startsWith("NEEDS-OWNER") -> "NEEDS-OWNER"
            else -> "FAIL-BLOCKED"
        }
        // A credential prompt that APPEARED as a result of this
        // action is reported in the run record at once (INV-344):
        // the next type action will be stopped by the watch, and a
        // checkpoint kind on screen is surfaced here as a note.
        val hit = scanForCredentials(after, "")
        if (hit != null && hit.kind != "unreadable") {
            rec.detail = result + " [credential watch: a ${hit.kind} field is now on screen (${hit.where}) — typing is stopped]"
            NovaJournal.write("automation", "credential-watch", "Run ${run.id}: ${hit.kind} appeared after ${action.tool}")
        }
        // Form-submit confirmation (INV-347): a submit-shaped
        // action is confirmed ONLY by a screen change, exactly as
        // on the phone-job path — a bridge OK with an unchanged
        // (or unreadable) screen is UNCONFIRMED, never PASS.
        val submitShaped = (action.tool == "clickText" || action.tool == "tap") &&
            Regex("(?i)submit|send|post|place order|confirm order|pay now").containsMatchIn(action.label)
        if (submitShaped && rec.outcome == "PASS") {
            val changed = after != null && before != null &&
                screenFingerprint(before) != screenFingerprint(after)
            if (!changed) {
                rec.outcome = "UNCONFIRMED"
                rec.detail = result + " [submit unconfirmed: the screen did not change]"
            }
        }
        // HITL checkpoint (INV-338): a captcha / code / login
        // screen that this action surfaced pauses the run for the
        // owner before anything else runs. A refusal settles the
        // run (checkpoint does that itself).
        val flatNow = hands.flat()
        val kindOnScreen = checkpointKindOnScreen(
            hands.structuredRaw() ?: "",
            flatNow
        )
        if (kindOnScreen != null) {
            // vc86 W4: a login / login-code screen on an owner-set
            // run first tries the automatic fill — a scope-matching
            // saved entry (or an in-run inbox code) fills the field
            // and the run carries on WITHOUT a checkpoint. Only
            // when nothing fills does the checkpoint below fire,
            // its text now naming why no entry was used.
            var noFillReason: String? = null
            var filledLogin = false
            if ((kindOnScreen == "login" || kindOnScreen == "login-code") && after != null) {
                noFillReason = attemptAutoFillCredential(run, hands, after, flatNow)
                if (noFillReason == null) {
                    filledLogin = true
                    rec.detail = result + " [credential watch: a saved entry matched this app and was filled — carrying on]"
                }
            }
            val resumed = if (filledLogin) {
                true
            } else {
                checkpoint(run, "A $kindOnScreen screen appeared during this run — it needs you." +
                    (noFillReason?.let { " No saved entry was used: $it." } ?: ""), "automation", kindOnScreen, hands)
            }
            if (!resumed) {
                rec.outcome = "REFUSED"
                rec.detail = result + " [checkpoint: $kindOnScreen screen — not approved to continue]"
            }
        }
        // vc98 build loop: the step is complete — its outcome
        // and REAL detail text land in the build record, the
        // per-step snapshot is taken, and a failure drops into
        // the debugging loop (all inside NovaBuildLoop). This
        // runs before the step closes so the record stands even
        // if the narration below fails.
        noteBuildStep(run, rec)
        try {
            if (rec.outcome == "PASS") step?.done(result) else step?.fail(result)
        } catch (ignored: Exception) {}
        NovaJournal.write("automation", "action", "Run ${run.id}: ${action.tool} '${action.label}' → ${rec.outcome}; diff: ${rec.diff}")
        changed()
        return rec
    }

    /** The tools whose bridge legs run through Nova's hands
     *  and eyes (the accessibility service) — the ones for
     *  which a settle can truthfully report the accessibility
     *  state it reads live. */
    private val HANDS_RESULT_TOOLS = setOf(
        "tap", "swipe", "clickText", "typeText", "readScreen",
        "readScreenStructured", "home", "back", "recents",
        "notifications", "lockScreen"
    )

    /**
     * vc92 Lane K (audit E-F4; owner Fix 10, 2026-11-19
     * 00:18 EST — every failure told exactly): the settle
     * line for a bridge call that returned null. The bridge
     * interface returns String? with NO reason channel, and
     * threading a result type through it is not bounded —
     * NovaBridge is a 4,000-line Java @JavascriptInterface
     * whose every method is also a WebView JS door, so its
     * signatures are a wire protocol, not an internal call.
     * The honest settle therefore names what the code at the
     * settle point actually holds: the action and its own
     * identifying detail ([detail] — target, coordinates,
     * value), the concrete fact that the bridge came back
     * empty instead of its OK / BLOCKED / NOTFOUND answer,
     * and — for the hands-and-eyes tools — the accessibility
     * state read live at the settle ([handsEnabled]; null
     * when the tool does not run through accessibility or
     * the read itself failed). No cause beyond those read
     * facts is invented. Pure, so the host fixture proves
     * the wording.
     */
    fun noResultLine(tool: String, detail: String, handsEnabled: Boolean?): String {
        val base = "BLOCKED: $tool returned no result — the phone bridge came back empty for $detail " +
            "instead of its OK / BLOCKED / NOTFOUND answer, so the action did not complete " +
            "and no reason was carried back over the bridge"
        return when (handsEnabled) {
            null -> base
            true -> "$base. The state I can read at the settle: Nova's hands and eyes (accessibility) read ENABLED, so the empty return came from the bridge call itself, not from the accessibility switch being off"
            false -> "$base. The state I can read at the settle: Nova's hands and eyes (accessibility) read OFF — that is the wall to clear first"
        }
    }

    /** The live settle: [noResultLine] with the accessibility
     *  state read from the bridge itself for hands tools. */
    private fun noResult(b: NovaBridge, a: Action, detail: String): String {
        val hands = if (a.tool in HANDS_RESULT_TOOLS) {
            try { b.isAccessibilityEnabled() } catch (e: Exception) { null }
        } else {
            null
        }
        return noResultLine(a.tool, detail, hands)
    }

    /** The bridge invocation for an allowlisted tool. Args follow
     *  the bridge's own signatures; unknown shapes fail honestly. */
    private fun invokeTool(b: NovaBridge, a: Action): String {
        val args = a.args
        return try {
            when (a.tool) {
                "tap" -> b.tap(args.optInt("x", -1), args.optInt("y", -1))
                    ?: noResult(b, a, "the tap at (${args.optInt("x", -1)}, ${args.optInt("y", -1)})")
                "swipe" -> b.swipe(
                    args.optInt("x1", -1), args.optInt("y1", -1),
                    args.optInt("x2", -1), args.optInt("y2", -1)
                ) ?: noResult(b, a, "the swipe from (${args.optInt("x1", -1)}, ${args.optInt("y1", -1)}) to (${args.optInt("x2", -1)}, ${args.optInt("y2", -1)})")
                "clickText" -> b.clickText(a.label) ?: noResult(b, a, "the tap on '${a.label}'")
                "typeText" -> {
                    val text = args.optString("text", "")
                    if (text.isBlank()) "BLOCKED: empty text would clear the field — rejected"
                    else if (args.optBoolean("credential", false)) {
                        b.typeTextCredential(a.label, text, args.optString("scope", "job")) ?: noResult(b, a, "typing the credential into '${a.label}'")
                    } else {
                        b.typeText(a.label, text) ?: noResult(b, a, "typing into '${a.label}'")
                    }
                }
                "readScreen" -> b.readScreen() ?: noResult(b, a, "reading the screen")
                "readScreenStructured" -> b.readScreenStructured() ?: noResult(b, a, "reading the structured screen")
                "takeScreenshot" -> {
                    val shot = NovaBridgeHost.requestScreenshot()
                    if (shot.optBoolean("ok")) "OK: Screenshot taken (${(shot.optString("base64", "").length * 3) / 4} bytes)"
                    else "BLOCKED: " + shot.optString("error", "screenshot failed")
                }
                "openApp" -> b.openApp(a.label) ?: noResult(b, a, "opening '${a.label}'")
                "home" -> b.home() ?: noResult(b, a, "the home action")
                "back" -> b.back() ?: noResult(b, a, "the back action")
                "recents" -> b.recents() ?: noResult(b, a, "the recents action")
                "notifications" -> b.notifications() ?: noResult(b, a, "opening the notification shade")
                // vc86 G3 (W1 census §1.4/§7): the remaining 7
                // allowlisted tools were FAKE — they passed
                // validateBatch but had no branch here and always
                // returned BLOCKED. Each now maps to the existing
                // bridge method the chat doors already use; the
                // bridge's own OK/BLOCKED/NOTFOUND string is the
                // result, verbatim.
                "flashlight" -> {
                    val on = if (args.has("on")) args.optBoolean("on", true)
                        else !a.label.equals("off", ignoreCase = true)
                    b.flashlight(on) ?: noResult(b, a, "turning the flashlight ${if (on) "on" else "off"}")
                }
                "getLocation" -> b.getLocation() ?: noResult(b, a, "reading the location")
                "setVolume" -> {
                    val pct = if (args.has("pct")) args.optInt("pct", -1) else args.optInt("percent", -1)
                    if (pct !in 0..100) "BLOCKED: setVolume needs a percent (args.pct, 0–100)"
                    else b.setVolume(pct) ?: noResult(b, a, "setting the volume to $pct%")
                }
                "setBrightness" -> {
                    val pct = if (args.has("pct")) args.optInt("pct", -1) else args.optInt("percent", -1)
                    if (pct !in 0..100) "BLOCKED: setBrightness needs a percent (args.pct, 0–100)"
                    else b.setBrightness(pct) ?: noResult(b, a, "setting the brightness to $pct%")
                }
                "vibrate" -> b.vibrate() ?: noResult(b, a, "the vibrate action")
                // vc88 (owner order 2026-11-18 13:56 EST — the
                // named alarm case under Change 7): the Clock-
                // alarm action. The bridge fires the system's
                // ACTION_SET_ALARM (SKIP_UI), so the alarm is a
                // real ringing alarm owned by the phone's Clock
                // app — NOT her notification-alert path. Args
                // follow the bridge's own signature (hour 0-23,
                // minute 0-59, label = the action's label); a
                // missing or invalid time refuses honestly.
                "setAlarm" -> {
                    val hour = args.optInt("hour", -1)
                    val minute = args.optInt("minute", -1)
                    if (hour !in 0..23 || minute !in 0..59) {
                        "BLOCKED: setAlarm needs the alarm time — args.hour (0-23) and args.minute (0-59)"
                    } else {
                        b.setAlarm(hour, minute, a.label) ?: noResult(b, a, "setting the alarm for ${"%02d:%02d".format(hour, minute)}")
                    }
                }
                // vc88 (owner order 2026-11-18 14:01 EST — the
                // timer case joins Change 7's named cases): the
                // bridge's ACTION_SET_TIMER, same pattern as
                // setAlarm. Args: seconds (> 0); label = the
                // action's label.
                "setTimer" -> {
                    val seconds = args.optInt("seconds", -1)
                    if (seconds <= 0) {
                        "BLOCKED: setTimer needs the length — args.seconds (greater than 0)"
                    } else {
                        b.setTimer(seconds, a.label) ?: noResult(b, a, "setting the timer for $seconds seconds")
                    }
                }
                // vc88 (same order — the lock case): the bridge's
                // lock action (the chat door's own leg, reachable
                // from a batch so a cron turn can use it — the
                // door itself matches only an exact live ask).
                "lockScreen" -> b.lockScreen() ?: noResult(b, a, "locking the screen")
                "listContacts" -> b.listContacts(args.optInt("limit", 25)) ?: noResult(b, a, "listing contacts (limit ${args.optInt("limit", 25)})")
                "findContact" -> {
                    val q = a.label.ifBlank { args.optString("query", "") }
                    if (q.isBlank()) "BLOCKED: findContact needs a name to look up (the action label)"
                    else b.findContact(q) ?: noResult(b, a, "finding the contact '$q'")
                }
                else -> "BLOCKED: tool '${a.tool}' is on the allowlist but has no native invocation wired in this engine"
            }
        } catch (e: Exception) {
            "BLOCKED: ${a.tool} failed: ${e.message ?: "unknown error"}"
        }
    }

    fun iconFor(tool: String): String = when (tool) {
        "setAlarm", "setTimer" -> "clock"
        "lockScreen" -> "shield"
        "tap", "clickText" -> "tap"
        "swipe" -> "swipe"
        "typeText", "type_text" -> "keyboard"
        "takeScreenshot" -> "photo"
        "readScreen", "readScreenStructured" -> "eye"
        "openApp" -> "apps"
        else -> "automation"
    }

    /** The step's one plain sentence in her voice (vc91 tell
     *  law): what she is doing with THIS action, named from the
     *  action's own fields — the tell twin of [stepTitleFor]. */
    fun tellFor(a: Action): String = when (a.tool) {
        "tap" -> "I'm tapping on your phone for you now, right where this step points."
        "swipe" -> "I'm swiping on your phone for you now."
        "clickText" -> "I'm tapping ‘${a.label}’ on your phone for you now."
        "typeText", "type_text" -> "I'm typing into ‘${a.label}’ on your phone for you now."
        "takeScreenshot" -> "I'm taking a screenshot of your phone for you now, so we can see exactly what is on it."
        "readScreen", "readScreenStructured" -> "I'm reading what is on your screen right now, so I know exactly where things stand."
        "openApp" -> "I'm opening ${a.label} on your phone for you now."
        "setAlarm" -> {
            val h = a.args.optInt("hour", -1)
            val m = a.args.optInt("minute", -1)
            if (h in 0..23 && m in 0..59) "I'm setting your alarm for ${"%02d:%02d".format(h, m)} now."
            else "I'm setting that alarm for you now."
        }
        "setTimer" -> {
            val s = a.args.optInt("seconds", -1)
            if (s > 0) "I'm setting your timer for ${s} seconds now."
            else "I'm setting that timer for you now."
        }
        "lockScreen" -> "I'm locking your phone for you now."
        else -> "I'm running ${a.tool} on your phone for you now."
    }

    /** vc105: the doing-phrase twin of [tellFor] — the short gerund the header names for an action step. */
    fun doingFor(a: Action): String = when (a.tool) {
        "tap" -> "Tapping on your phone"
        "swipe" -> "Swiping on your phone"
        "clickText" -> "Tapping ‘${a.label}’"
        "typeText", "type_text" -> "Typing into ‘${a.label}’"
        "takeScreenshot" -> "Taking a screenshot"
        "readScreen", "readScreenStructured" -> "Reading your screen"
        "openApp" -> "Opening ${a.label}"
        "setAlarm" -> "Setting your alarm"
        "setTimer" -> "Setting your timer"
        "lockScreen" -> "Locking your phone"
        // BUILD 67: the fallback was "Running ${a.tool} on
        // your phone" — the raw tool id inside the doing
        // phrase itself, the step line speaking the tool's
        // name. The doing-word stands instead.
        else -> "Working on your phone"
    }

    fun stepTitleFor(a: Action): String = when (a.tool) {
        "tap" -> "Tap on your phone"
        "swipe" -> "Swipe on your phone"
        "clickText" -> "Tap '${a.label}'"
        "typeText", "type_text" -> "Type into '${a.label}'"
        "takeScreenshot" -> "Screenshot of your phone"
        "readScreen", "readScreenStructured" -> "Read the screen"
        "openApp" -> "Open ${a.label}"
        "setAlarm" -> {
            val h = a.args.optInt("hour", -1)
            val m = a.args.optInt("minute", -1)
            if (h in 0..23 && m in 0..59) "Set an alarm for ${"%02d:%02d".format(h, m)}"
            else "Set an alarm"
        }
        "setTimer" -> {
            val s = a.args.optInt("seconds", -1)
            if (s > 0) "Set a timer for ${s}s" else "Set a timer"
        }
        "lockScreen" -> "Lock the phone"
        // BUILD 67: the fallback was the raw tool id itself
        // (`else -> a.tool`) — a step titled with the tool's
        // name. The plain doing form stands instead.
        else -> "Work on your phone"
    }

    // ------------------------------------------------------------------
    // Hosted grounding + Set-of-Mark (INV-345/346)
    // ------------------------------------------------------------------

    data class Mark(
        val n: Int, val label: String, val cls: String,
        val x: Int, val y: Int, val reserved: String
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("mark", n).put("label", label).put("class", cls)
            .put("x", x).put("y", y).put("reserved", reserved)
    }

    /**
     * Set-of-Mark marks (INV-346): number the structured screen's
     * fields in traversal order, capped at [MAX_MARKS]. Reserved
     * fields keep their reserved= kind on the mark — a mark never
     * launders a credential field into an ordinary target.
     */
    fun somMarks(fields: List<FieldLine>): List<Mark> =
        fields.take(MAX_MARKS).mapIndexed { i, f ->
            Mark(i + 1, f.label, f.cls, f.centreX(), f.centreY(), f.reserved)
        }


    /** [source] names the leg that grounded the target:
     *  "labels" (on-device labels), "pc" (PC Nova over the one
     *  connection, INV-345), or "none" (honest stop). */
    data class Grounding(val found: Boolean, val mark: Mark?, val note: String, val source: String = "none")

    // ---- PC grounding leg (INV-345) — REMOVED in vc73 ----
    // The leg asked PC Nova over the one connection to ground
    // a target against a consented screenshot. The PC-remote
    // stack is removed (owner order 2026-11-18), so the leg,
    // its link-bus hook and its waiters are gone; groundTarget
    // below falls through to the hosted honest-stop exactly as
    // it did when the link was down.

    /**
     * Ground a target description (INV-345): the app's OWN labels
     * first — an exact label match in the structured read wins,
     * then a case-insensitive contains match on a clickable field.
     * When the labels give no match, the PC leg arises (INV-345):
     * if the link is open AND this run holds capture consent
     * (INV-336 — per-run, owner-tap only; no consent, no send),
     * PC Nova was asked over the one connection (leg removed in vc73);
     * its answer returns recorded as PC-grounded ([Grounding]
     * .source == "pc", and on [rec] when the caller supplies the
     * action record). On timeout / no reply / link down the chain
     * falls back to exactly today's behaviour — the hosted
     * honest-stop block below, unchanged: there is NO hosted
     * client in this build, the HOSTED leg stays an honest stop,
     * and no screenshot is ever sent anywhere except PC Nova over
     * her one connection.
     */
    fun groundTarget(run: Run, b: NovaBridge, query: String, rec: ActionRecord? = null): Grounding {
        // Switch fence (W-SEAL2): no screen read, no PC send for
        // a previous account's run.
        if (isRunStale(run)) {
            return Grounding(false, null, "grounding stopped — the account changed on this phone")
        }
        val fields = readStructured(b)
            ?: return Grounding(false, null, "grounding stopped — the screen could not be read")
        val marks = somMarks(fields)
        val q = query.trim().lowercase()
        val exact = fields.firstOrNull { it.label.trim().lowercase() == q }
        val fuzzy = exact ?: fields.firstOrNull { it.clickable && it.label.lowercase().contains(q) && q.isNotEmpty() }
        val hit = fuzzy
        if (hit != null) {
            val mark = marks.firstOrNull { it.n == hit.idx + 1 }
                ?: Mark(hit.idx + 1, hit.label, hit.cls, hit.centreX(), hit.centreY(), hit.reserved)
            NovaJournal.write("automation", "grounding", "Run ${run.id}: '$query' grounded on-device to mark ${mark.n} ('${hit.label}')")
            return Grounding(true, mark, "grounded against the app's own labels", source = "labels")
        }
        // vc73: the PC leg (INV-345) is removed with the PC
        // link — labels missed means the honest stop below.
        val hostedOn = try { NovaStore.settings().optBoolean("hostedGrounding", false) } catch (e: Exception) { false }
        return if (!hostedOn) {
            NovaJournal.write("automation", "grounding", "Run ${run.id}: '$query' not found in the app's labels; hosted grounding is off — honest stop")
            Grounding(false, null, "not found in the app's own labels, and hosted grounding is off — stopped honestly")
        } else {
            NovaJournal.write("automation", "grounding", "Run ${run.id}: '$query' not found in the app's labels; hosted grounding is ON but no hosted client is wired in this build — nothing was sent")
            Grounding(false, null, "not found in the app's own labels; hosted grounding is on but no hosted client is wired in this build, so nothing was sent — stopped honestly")
        }
    }

    // ------------------------------------------------------------------
    // APK inspect (INV-360)
    // ------------------------------------------------------------------

    /**
     * Inspect an APK file on-phone (INV-360): package, version,
     * permissions, activities — the basic facts, from
     * PackageManager's archive APIs. [pathOrId] may be an absolute
     * file path or a chat attachment id (resolved under
     * nova_store/attachments/, the bridge's own attachment store).
     * Full reverse engineering is NOT done on-phone and the result
     * says so (the shipped door's honesty: basic facts here, full
     * RE is Muse-side).
     */
    fun inspectApk(pathOrId: String): JSONObject {
        val file = resolveApkFile(pathOrId)
            ?: return JSONObject().put("ok", false)
                .put("answer", "I could not find that file on this phone — it may have been deleted, or the id is not an attachment.")
        if (!file.exists()) {
            return JSONObject().put("ok", false)
                .put("answer", "That file is not on this phone any more.")
        }
        val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
            ?: return JSONObject().put("ok", false).put("answer", "APK inspect is unavailable — Nova's context is not ready.")
        val pm = ctx.packageManager
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
        val pi = try { pm.getPackageArchiveInfo(file.absolutePath, flags) } catch (e: Exception) { null }
            ?: return JSONObject().put("ok", false).put("isApk", false)
                .put("answer", "That file is not a valid Android app package (PackageManager could not parse it).")
        val perms = JSONArray()
        pi.requestedPermissions?.forEach { perms.put(it) }
        @Suppress("DEPRECATION")
        val versionCode: Long = try {
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        } catch (e: Exception) { -1L }
        val label = try {
            pi.applicationInfo?.let { ai ->
                ai.sourceDir = file.absolutePath
                ai.publicSourceDir = file.absolutePath
                pm.getApplicationLabel(ai).toString()
            } ?: ""
        } catch (e: Exception) { "" }
        NovaJournal.logAction("Inspected APK ${pi.packageName}", "done")
        return JSONObject().put("ok", true).put("isApk", true)
            .put("package", pi.packageName ?: "")
            .put("appLabel", label)
            .put("versionName", pi.versionName ?: "")
            .put("versionCode", versionCode)
            .put("permissions", perms)
            .put("permissionCount", perms.length())
            .put("activityCount", pi.activities?.size ?: 0)
            .put("serviceCount", pi.services?.size ?: 0)
            .put("receiverCount", pi.receivers?.size ?: 0)
            .put("sizeBytes", file.length())
            .put("fileName", file.name)
            .put("note", "Basic facts read on-phone. A full reverse-engineering read is done on the PC/Muse side, not on this phone.")
    }

    private fun resolveApkFile(pathOrId: String): File? {
        val raw = pathOrId.trim()
        if (raw.isEmpty()) return null
        val direct = File(raw)
        if (direct.isAbsolute && direct.exists()) return direct
        // Attachment id: sanitise exactly as NovaBridge.safeAttId does.
        val safe = raw.replace(Regex("[^A-Za-z0-9_-]"), "")
        if (safe.isEmpty()) return null
        val ctx = try { NovaChat.appCtx } catch (e: Exception) { null } ?: return null
        return File(File(File(ctx.filesDir, "nova_store"), "attachments"), safe)
    }

    // ------------------------------------------------------------------
    // Video door data path (INV-362/490)
    // ------------------------------------------------------------------

    /**
     * The video-read hook (INV-490's native data path): the owner
     * of the caption-fetch machinery (NovaChatDoors / a future
     * NovaVideo port) sets this to perform the actual read of a
     * request built by [videoReadRequest]. Until then [readVideo]
     * answers honestly that the fetch leg is not wired when no
     * reader is hooked (MainActivity hooks NovaVideo.read at
     * face build) — it never
     * invents a transcript.
     * HOOK recorded in impl-auto.md.
     */
    @Volatile var videoReader: ((JSONObject) -> JSONObject)? = null

    private val YT_ID = Regex("""(?:youtube\.com/(?:watch\?[^#]*v=|shorts/|live/|embed/)|youtu\.be/)([A-Za-z0-9_-]{11})(?=[&#?/]|$)""")

    /** Normalise a video reference (URL or bare id) into the read
     *  request the existing machinery consumes: the YouTube
     *  timedtext legs + oEmbed title leg the shipped NovaVideo door
     *  used, named so the hooked reader needs no re-parsing. */
    fun videoReadRequest(ref: String): JSONObject {
        val raw = ref.trim()
        val id = YT_ID.find(raw)?.groupValues?.get(1)
            ?: if (raw.matches(Regex("[A-Za-z0-9_-]{11}"))) raw else ""
        return JSONObject()
            .put("kind", "video")
            .put("ref", raw)
            .put("videoId", id)
            .put("provider", if (id.isNotEmpty()) "youtube" else "unknown")
            .put("legs", JSONArray().put("timedtext-list").put("timedtext-fetch").put("oembed-title"))
            .put("url", if (id.isNotEmpty()) "https://www.youtube.com/watch?v=$id" else raw)
    }

    /**
     * Hand a video/URL to the read machinery. With a [videoReader]
     * hooked, its result is returned verbatim (and stepped +
     * journalled). Without one, the honest not-wired result is
     * returned — the data path exists, the fetch leg does not yet
     * in the native tree.
     */
    fun readVideo(ref: String): JSONObject {
        val req = videoReadRequest(ref)
        if (req.optString("videoId", "").isEmpty()) {
            return JSONObject().put("status", "error")
                .put("answer", "That does not look like a video I can read — give me a YouTube link.")
        }
        val step = try {
            NovaSteps.emitTool("tool", "video", "Reading that video", detail = req.optString("url"), tell = "I'm reading that video at ${req.optString("url")} now, so I can tell you what it actually says.", doing = "Reading that video")
        } catch (e: Exception) { null }
        val reader = videoReader
        if (reader == null) {
            try { step?.fail("Video caption fetch is not wired in this build") } catch (ignored: Exception) {}
            NovaJournal.write("automation", "video", "Video read requested for ${req.optString("videoId")} — no reader hooked in this build")
            return JSONObject().put("status", "error")
                .put("request", req)
                .put("answer", "I can take that video link, but the caption-reading leg is not wired in this build of Nova yet — I will not invent what the video says.")
        }
        val out = try { reader(req) } catch (e: Exception) {
            JSONObject().put("status", "error").put("answer", "video read failed: ${e.message ?: "unknown error"}")
        }
        try {
            if (out.optString("status") == "done") step?.done(out.optString("title", "Read the video"))
            else step?.fail(out.optString("answer", "Video read failed"))
        } catch (ignored: Exception) {}
        NovaJournal.logAction("Read a video from chat", out.optString("status", "error"))
        return out
    }
}
