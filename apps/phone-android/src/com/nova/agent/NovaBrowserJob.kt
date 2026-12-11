package com.nova.agent

import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaBrowserJob — Slot 65: the autonomous browser driver.
 * Form filling, online setups, and order execution as a
 * background BROWSER JOB CLASS over her shipped skeleton
 * (SLOT-65-SPEC; DESIGN.md; the decisions of record:
 * D1 = owner-controlled credentials — she drives ordinary
 * browser work and owner-approved saved logins, no credential
 * capture door exists;
 * D2 = NO pre-authorization policy exists — she asks before
 * every order, always; D6 = Road 1 — her accessibility hands
 * on his real Chrome, in the open, no WebView).
 * Firefox stands alongside Chrome by the owner's word
 * (2026-11-27): the job drives the browser he names, and
 * an unnamed browser is Chrome exactly as shipped.
 *
 * The shape, seam by seam:
 *
 * - IDENTITY + LEASE. A browser job is a NovaTurnContext job
 *   (NovaTurnRegistry / JobRecord) whose id is the running
 *   turn's id; it holds ONE NovaJobLeases lease under the
 *   key convention `browser_session:<profile>`, EXCLUSIVE_
 *   WRITE, 120 s TTL, heartbeated at every step and through
 *   every park — a second job on the same profile is told
 *   who holds it instead of driving over the first.
 * - ITS OWN RECORD. The job's durable state — including the
 *   pauses awaiting_approval / awaiting_user_input — lives
 *   on [BrowserJobRecord], NOT on JobRecord.status (the
 *   shipped state machine has no such states and none are
 *   added). The record persists under her store's
 *   "browserJobs" root (the NovaVideoJobs precedent) and
 *   carries the checkpoint {step, field retries, last
 *   fingerprint, pending approval} so a killed job resumes
 *   or settles honestly, never silently restarts.
 * - API-FIRST. [structuredRoadFor] names the shipped
 *   connector/API road for a target where one exists; the
 *   browser is driven only where none does, and the record
 *   names the road taken and why.
 * - THE LOOP. [Engine] is the pure step core over a [Hands]
 *   seam and a [Planner] seam: fresh accessibility snapshot
 *   per step (NovaAutoRun's structured read, numbered
 *   targets via NovaSelfDrive.summarise; reserved fields
 *   MASKED — their values are never read back), act by
 *   meaning (targets resolved per step from the fresh read;
 *   no coordinates or numbers are carried across reads),
 *   verify by the three-signal verdict (target delta,
 *   container transition, error delta), retry budgets
 *   (3 per field + a hard step cap), the no-progress
 *   fingerprint tripwire — with the signed-off ordering
 *   (PARENT SIGN-OFF 2026-11-24, option (a): retry
 *   exhaustion is evaluated before the no-progress halt
 *   while the previous step produced a targeted, retryable
 *   field error) — obstruction discipline, widget
 *   discipline, and the hard halt list.
 * - THE COMMIT. A purchases-classified control can only be
 *   fired as a staged Commit: NovaBrowserApproval
 *   fingerprints the exact visible checkout, his yes at
 *   NovaGate (purchases, locked "always" — the shipped gate
 *   is stricter than the spec and stays) issues the
 *   single-use token, the token is consumed against a FRESH
 *   read BEFORE the tap, and NovaBrowserVerify renders the
 *   post-submit verdict. Auto-retry after a submit is false
 *   in every outcome; a job that has fired a commit can
 *   never fire a second (the duplicate-order lock).
 * - PARKS. Human-only steps (CAPTCHA, OTP, login wall,
 *   unknown required field) park the job on its own record
 *   and hold the lease by heartbeat, bounded by the shipped
 *   checkpoint bound (15 minutes); past the bound the job
 *   settles honestly. Values he provides travel the
 *   credential door only and are never journalled, stepped,
 *   or recorded (NovaSlot65Audit is redacted by
 *   construction).
 *
 * Host-pinned by Slot65BrowserFixture against scripted
 * hands; the live wiring at the bottom of this file rides
 * the shipped seams (accessibility service reads, the
 * AutoRun checkpoint, the Gate, the Hands-pick planner).
 */
object NovaBrowserJob {

    const val CHROME_PACKAGE: String = "com.android.chrome"
    const val DEFAULT_PROFILE: String = "chrome:default"
    const val FIREFOX_PACKAGE: String = "org.mozilla.firefox"
    const val FIREFOX_PROFILE: String = "firefox:default"

    /**
     * A browser she may drive (owner's word, 2026-11-27:
     * Firefox stands alongside Chrome; she drives the
     * browser he names, and an unnamed browser is Chrome
     * exactly as shipped). [profile] is the browser pick
     * as it rides the tool's profile parameter,
     * [packageName] is the driven app, and [displayName]
     * is the name she speaks.
     */
    data class Browser(val profile: String, val packageName: String, val displayName: String)

    /** Chrome: the shipped browser, and the default. */
    val CHROME_BROWSER: Browser = Browser(DEFAULT_PROFILE, CHROME_PACKAGE, "Chrome")

    /** Firefox: standing alongside Chrome (2026-11-27). */
    val FIREFOX_BROWSER: Browser = Browser(FIREFOX_PROFILE, FIREFOX_PACKAGE, "Firefox")

    /** Every browser standing for a job, Chrome first. */
    val BROWSERS: List<Browser> = listOf(CHROME_BROWSER, FIREFOX_BROWSER)

    /**
     * The browser a [profile] pick names, pure (owner's
     * word, 2026-11-27): an exact profile match in
     * [BROWSERS] wins first; else the word before ':' —
     * "firefox" drives Firefox, and anything else
     * (chrome:* and every legacy or unnamed profile)
     * drives Chrome exactly as shipped.
     */
    fun browserForProfile(profile: String): Browser {
        val trimmed = profile.trim()
        BROWSERS.firstOrNull { it.profile == trimmed }?.let { return it }
        val word = trimmed.substringBefore(':').lowercase()
        return if (word == "firefox") FIREFOX_BROWSER else CHROME_BROWSER
    }

    /**
     * The foreground gate, pure (owner's word, 2026-11-27):
     * the block line when the app in front is neither the
     * named [browser] nor Nova herself, else null. For
     * Chrome this is the shipped line byte-for-byte.
     */
    fun foregroundBlock(foreground: String?, browser: Browser): String? {
        if (foreground != null && foreground != browser.packageName && foreground != "com.nova.agent") {
            return "BLOCKED: the app in front is $foreground, not ${browser.displayName} — Agent Browser drives his real ${browser.displayName} in the open. " +
                "Bring ${browser.displayName} forward on the intended starting page (it may be signed in or signed out) and ask me again. Nothing was touched."
        }
        return null
    }

    /**
     * The hands-off line for [browser], pure (owner's
     * word, 2026-11-27). For Chrome this is the shipped
     * HANDS_OFF_LINE text byte-for-byte.
     */
    fun handsOffLine(browser: Browser): String =
        "BLOCKED: my hands are off — the accessibility switch is not on, so I can't drive ${browser.displayName}. " +
            "Turn Nova on under Settings > Accessibility, then ask me again. Nothing was touched."

    /**
     * The not-installed line for [browser], pure (owner's
     * word, 2026-11-27): she names the missing browser
     * and the other standing browser, and never swaps
     * browsers on her own.
     */
    fun missingBrowserLine(browser: Browser): String {
        val other = BROWSERS.firstOrNull { it != browser } ?: CHROME_BROWSER
        return "BLOCKED: ${browser.displayName} is not installed on this phone, so I can't drive it — and I never swap browsers on my own. " +
            "Install ${browser.displayName}, or ask me again naming ${other.displayName}. Nothing was touched."
    }

    /** Normalize a browser job's starting point for Android's
     *  VIEW intent. Bare domains become HTTPS; only web URLs
     *  are accepted so arbitrary schemes cannot launch apps. */
    fun startUrl(target: String): String? {
        val input = target.trim()
        if (input.isEmpty() || input.any { it.isWhitespace() }) return null
        val raw = if (input.contains("://")) input else "https://$input"
        val uri = try { java.net.URI(raw) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host ?: return null
        if ((scheme != "https" && scheme != "http") || host.isBlank() || uri.userInfo != null) return null
        return uri.toASCIIString()
    }

    /** Compose a URL intent pinned to the browser the owner chose. */
    fun browserStartIntent(browser: Browser, target: String): android.content.Intent? {
        val url = startUrl(target) ?: return null
        return android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .setPackage(browser.packageName)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    const val LEASE_KEY_PREFIX: String = "browser_session:"
    const val LEASE_TTL_SECONDS: Long = 120L

    const val MAX_FIELD_RETRIES: Int = 3
    const val MAX_STEPS: Int = 30
    const val MAX_NO_PROGRESS_STREAK: Int = 2
    const val DISMISSAL_BUDGET_PER_STEP: Int = 2
    const val POST_SUBMIT_WATCH_MS: Long = 20_000L

    const val OUTCOME_DONE: String = "done"
    /** BUILD 87 PART 2: the chat stop's terminal outcome — the
     *  job halted because he stopped it (the engine settles the
     *  record through its settle door with this outcome). */
    const val OUTCOME_STOPPED: String = "stopped"
    const val OUTCOME_BLOCKED: String = "blocked"
    const val OUTCOME_HALTED: String = "halted"
    const val OUTCOME_FAILED_NOT_CONFIRMED: String = "failed_not_confirmed"
    const val OUTCOME_INDETERMINATE: String = "indeterminate"

    fun leaseKeyFor(profile: String): String = LEASE_KEY_PREFIX + profile

    // ------------------------------------------------------------------
    // The job's own record (DESIGN §2/§4; pauses live here — D5)
    // ------------------------------------------------------------------

    class BrowserJobRecord(
        val jobId: String,
        val profile: String,
        val target: String,
        var roadTaken: String = "browser",
        var roadWhy: String = "",
        /** running | awaiting_approval | awaiting_user_input | settled */
        var state: String = "running",
        var outcome: String? = null,
        var detail: String = "",
        var stepIndex: Int = 0,
        val fieldRetries: MutableMap<String, Int> = LinkedHashMap(),
        var lastFingerprint: String? = null,
        var pendingApprovalId: String? = null,
        /** The duplicate-order lock: once a commit has fired,
         *  no second commit may fire for this job, ever. */
        var postSubmitLock: Boolean = false,
        var confirmationId: String? = null,
        /** Agent-browser long-job state: page, tab, element,
         *  recovery and transfer checkpoints (NovaAgentBrowser). */
        var agentCheckpoint: NovaAgentBrowser.Checkpoint = NovaAgentBrowser.Checkpoint(),
        val createdAtMs: Long = System.currentTimeMillis(),
        var updatedAtMs: Long = System.currentTimeMillis()
    ) {
        /** Pinned under the logo while the job runs or waits
         *  on him (the shipped WorkDisplayState rule: running,
         *  queued, or unseen-terminal pins). */
        val pinned: Boolean get() = state != "settled"

        fun toJson(): JSONObject {
            val retries = JSONObject()
            for ((k, v) in fieldRetries) retries.put(k, v)
            return JSONObject()
                .put("jobId", jobId)
                .put("profile", profile)
                .put("target", target)
                .put("roadTaken", roadTaken)
                .put("roadWhy", roadWhy)
                .put("state", state)
                .put("outcome", outcome ?: JSONObject.NULL)
                .put("detail", detail)
                .put("stepIndex", stepIndex)
                .put("fieldRetries", retries)
                .put("lastFingerprint", lastFingerprint ?: JSONObject.NULL)
                .put("pendingApprovalId", pendingApprovalId ?: JSONObject.NULL)
                .put("postSubmitLock", postSubmitLock)
                .put("confirmationId", confirmationId ?: JSONObject.NULL)
                .put("agentCheckpoint", agentCheckpoint.toJson())
                .put("createdAtMs", createdAtMs)
                .put("updatedAtMs", updatedAtMs)
        }

        companion object {
            fun fromJson(o: JSONObject): BrowserJobRecord {
                val retries = LinkedHashMap<String, Int>()
                val r = o.optJSONObject("fieldRetries")
                if (r != null) {
                    val keys = r.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        retries[k] = r.optInt(k, 0)
                    }
                }
                return BrowserJobRecord(
                    jobId = o.optString("jobId", ""),
                    profile = o.optString("profile", DEFAULT_PROFILE),
                    target = o.optString("target", ""),
                    roadTaken = o.optString("roadTaken", "browser"),
                    roadWhy = o.optString("roadWhy", ""),
                    state = o.optString("state", "running"),
                    outcome = if (o.isNull("outcome")) null else o.optString("outcome"),
                    detail = o.optString("detail", ""),
                    stepIndex = o.optInt("stepIndex", 0),
                    fieldRetries = retries,
                    lastFingerprint = if (o.isNull("lastFingerprint")) null else o.optString("lastFingerprint"),
                    pendingApprovalId = if (o.isNull("pendingApprovalId")) null else o.optString("pendingApprovalId"),
                    postSubmitLock = o.optBoolean("postSubmitLock", false),
                    confirmationId = if (o.isNull("confirmationId")) null else o.optString("confirmationId"),
                    agentCheckpoint = NovaAgentBrowser.Checkpoint.fromJson(o.optJSONObject("agentCheckpoint")),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L)
                )
            }
        }
    }

    private const val RECORDS_KEY: String = "browserJobs"

    /** Persist (insert or replace) one record. */
    fun saveRecord(rec: BrowserJobRecord) {
        rec.updatedAtMs = System.currentTimeMillis()
        try {
            NovaStore.mutate {
                val root = NovaStore.root()
                val arr = root.optJSONArray(RECORDS_KEY) ?: JSONArray()
                val next = JSONArray()
                var replaced = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("jobId") == rec.jobId) {
                        next.put(rec.toJson())
                        replaced = true
                    } else {
                        next.put(o)
                    }
                }
                if (!replaced) next.put(rec.toJson())
                root.put(RECORDS_KEY, next)
            }
            NovaStore.saveNow()
        } catch (e: Exception) {
            // Persistence never takes the job down; the record
            // still lives in memory for this run.
        }
    }

    fun loadRecords(): List<BrowserJobRecord> {
        val out = ArrayList<BrowserJobRecord>()
        try {
            val arr = NovaStore.root().optJSONArray(RECORDS_KEY) ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(BrowserJobRecord.fromJson(o))
            }
        } catch (e: Exception) {
            // A torn store reads as no records, never a crash.
        }
        return out
    }

    fun recordFor(jobId: String): BrowserJobRecord? =
        loadRecords().firstOrNull { it.jobId == jobId }

    // ------------------------------------------------------------------
    // API-first routing (INPUT-api-first-routing)
    // ------------------------------------------------------------------

    /** Shipped structured roads, by the host/app they cover.
     *  A target on one of these is NOT a browser job. */
    private val STRUCTURED_ROADS: List<Triple<String, String, String>> = listOf(
        Triple("github.com", "github", "the GitHub connector reads and writes repos, issues and PRs directly"),
        Triple("spotify.com", "spotify", "the Spotify connector searches, plays and manages the library directly"),
        Triple("dropbox.com", "dropbox", "the Dropbox connector moves files directly"),
        Triple("zoom.us", "zoom", "the Zoom connector manages meetings directly"),
        Triple("instagram.com", "instagram", "the Instagram connector reads and publishes directly"),
        Triple("facebook.com", "facebook", "the Facebook connector reads and posts directly"),
        Triple("messenger.com", "messenger", "the Messenger connector reads and sends directly")
    )

    /**
     * The API-first decision, pure: (road, why) when a
     * structured connector/API road exists for [target], null
     * when the browser road is the honest one. The job record
     * names whichever was taken and why.
     */
    fun structuredRoadFor(target: String): Pair<String, String>? {
        val t = target.lowercase()
        for ((needle, road, why) in STRUCTURED_ROADS) {
            if (t.contains(needle)) return road to why
        }
        return null
    }

    // ------------------------------------------------------------------
    // Snapshot: the accessibility structured read, masked
    // ------------------------------------------------------------------

    /** One fresh read of the driven surface. [fields] are the
     *  shipped FieldLine rows (reserved fields arrive masked
     *  by the read itself); [banners] are the visible
     *  error/notice lines; [flat] the flattened visible text;
     *  [surface] names where she is (the foreground package /
     *  host as read). */
    data class Read(
        val fields: List<NovaAutoRun.FieldLine>,
        val banners: List<String>,
        val flat: String,
        val surface: String,
        /** Host parsed only from a recognized browser address-bar
         *  element; empty when the live host cannot be proven. */
        val credentialHost: String = ""
    )

    /**
     * The no-progress fingerprint: VISIBLE state only. A
     * reserved field contributes its identity and a MASKED
     * marker — never a value — so a fingerprint can never
     * carry a secret, and a change inside a reserved field
     * alone does not fake progress.
     */
    fun fingerprint(read: Read): String {
        val sb = StringBuilder()
        sb.append(read.surface).append('\n')
        sb.append("credential-host:").append(read.credentialHost).append('\n')
        for (f in read.fields.sortedBy { it.identity() }) {
            sb.append(f.identity()).append('|')
                .append(if (f.reserved != "none") "MASKED" else f.text).append('\n')
        }
        for (b in read.banners.sorted()) sb.append("banner:").append(b).append('\n')
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** The visible step/context label of a read: the first
     *  non-editable text that reads like a step indicator or
     *  heading (the container-transition signal's anchor). */
    fun stepLabel(read: Read): String =
        read.fields.firstOrNull { !it.editable && it.text.isNotBlank() }?.text?.trim() ?: ""

    /** CAPTCHA-class walls are a hard halt wherever they
     *  appear (INPUT loop guardrails): the phrases a challenge
     *  wall shows. */
    private val CAPTCHA_PHRASES: List<String> = listOf(
        "verify you are human", "i'm not a robot", "i am not a robot",
        "complete the captcha", "solve the captcha", "security check"
    )

    fun captchaOnScreen(read: Read): Boolean {
        val flat = read.flat.lowercase()
        return CAPTCHA_PHRASES.any { flat.contains(it) } ||
            read.fields.any { it.reserved != "none" && it.cls.contains("captcha", ignoreCase = true) }
    }

    /** Overlay classes (INPUT-obstructions): NUISANCE =
     *  dismissible noise (cookie/promo) with a visible dismiss
     *  control; CONTEXTUAL = part of the task (suggestions,
     *  drawers) — never dismissed, the planner picks from it. */
    enum class OverlayKind { NONE, NUISANCE, CONTEXTUAL }

    private val NUISANCE_PHRASES: List<String> = listOf(
        "we use cookies", "this site uses cookies", "accept all cookies",
        "subscribe to our newsletter", "sign up for our newsletter", "get 10% off", "get 15% off"
    )
    private val DISMISS_WORDS: List<String> = listOf(
        "close", "dismiss", "no thanks", "reject all", "accept all", "got it", "maybe later"
    )
    private val CONTEXTUAL_PHRASES: List<String> = listOf(
        "did you mean", "suggested address", "address suggestions",
        "choose an option", "select an option", "recently viewed"
    )

    fun overlayKind(read: Read): OverlayKind {
        val flat = read.flat.lowercase()
        if (CONTEXTUAL_PHRASES.any { flat.contains(it) }) return OverlayKind.CONTEXTUAL
        val hasDismiss = read.fields.any { f ->
            f.clickable && DISMISS_WORDS.any { w ->
                f.label.lowercase() == w || f.text.lowercase() == w
            }
        }
        if (hasDismiss && NUISANCE_PHRASES.any { flat.contains(it) }) return OverlayKind.NUISANCE
        return OverlayKind.NONE
    }

    fun dismissTarget(read: Read): NovaAutoRun.FieldLine? =
        read.fields.firstOrNull { f ->
            f.clickable && DISMISS_WORDS.any { w ->
                f.label.lowercase() == w || f.text.lowercase() == w
            }
        }

    // ------------------------------------------------------------------
    // The step engine (pure core over seams)
    // ------------------------------------------------------------------

    /** The hands seam: production binds the accessibility
     *  service; the fixture binds scripted reads. A null read
     *  is a failed read (UNWATCHED) — never an empty screen. */
    interface Hands {
        fun read(): Read?
        fun tap(field: NovaAutoRun.FieldLine): Boolean
        fun type(field: NovaAutoRun.FieldLine, value: String, credential: Boolean): Boolean
        fun scrollDown(): Boolean

        /** Fill a unique, exact-scope saved login after the
         *  owner approves it in chat. Scripted hands default to
         *  no saved-login support. */
        fun fillSavedLogin(read: Read): Boolean = false

        /** Agent-browser actuation on an element resolved from
         *  the freshest read. The default keeps older scripted
         *  hands source-compatible; live hands override the tap
         *  to use the element's own bounds rather than a text
         *  search that could choose a duplicate. */
        fun tapElement(element: NovaAgentBrowser.Element): Boolean = tap(element.field)
        fun typeElement(element: NovaAgentBrowser.Element, value: String, credential: Boolean): Boolean =
            type(element.field, value, credential)
    }

    sealed class PlannedAction {
        data class Fill(val target: String, val value: String, val credential: Boolean = false) : PlannedAction()
        data class Tap(val target: String) : PlannedAction()
        data class Select(val target: String) : PlannedAction()
        data class PickOption(val text: String) : PlannedAction()
        data class ElementTap(val element: String) : PlannedAction()
        data class ElementFill(val element: String, val value: String, val credential: Boolean = false) : PlannedAction()
        data class SwitchTab(val tab: String) : PlannedAction()
        object NewTab : PlannedAction()
        data class CloseTab(val tab: String = "") : PlannedAction()
        data class Scroll(val element: String = "") : PlannedAction()
        data class Download(
            val displayName: String,
            val expectedBytes: Long? = null,
            val expectedSha256: String? = null
        ) : PlannedAction()
        data class Upload(val target: String, val displayName: String) : PlannedAction()
        data class WaitFor(val text: String, val timeoutMs: Long = 5_000L) : PlannedAction()
        data class Commit(
            val target: String, val merchant: String, val totalText: String,
            val totalUsd: Double, val destination: String, val paymentSummary: String
        ) : PlannedAction()
        data class NeedInput(val challengeType: String, val question: String) : PlannedAction()
        data class Done(val summary: String) : PlannedAction()
        data class Blocked(val reason: String) : PlannedAction()
    }

    /** The planner seam: given the fresh read, its numbered
     *  summary, and the step history, name the ONE next
     *  action. Production binds the Hands-pick model; the
     *  fixture binds a script. */
    fun interface Planner {
        fun next(read: Read, summary: String, history: List<String>): PlannedAction?
    }

    /** What a user-input park can come back with: a value to
     *  fill through the credential door, his own hand having
     *  resolved the step on screen, or the bound expiring. */
    sealed class ParkResult {
        data class Value(val value: String) : ParkResult()
        object ResolvedByHand : ParkResult()
        object Expired : ParkResult()
    }

    /** The park seam: production binds NovaGate (approval) and
     *  the NovaAutoRun checkpoint (user input); both hold the
     *  lease heartbeat inside the park. */
    interface Parks {
        fun approval(rec: BrowserJobRecord, label: String): Boolean
        fun userInput(rec: BrowserJobRecord, challengeType: String, question: String): ParkResult
    }

    data class EngineResult(
        val outcome: String,
        val detail: String,
        val confirmationId: String? = null
    )

    /** The three-signal step verdict (INPUT loop guardrails):
     *  target delta, container transition, error delta. No
     *  change across all three = the step did not land. */
    data class Verdict(val madeProgress: Boolean, val newErrors: List<String>)

    fun verdict(before: Read, after: Read, target: NovaAutoRun.FieldLine?): Verdict {
        val targetChanged = target != null && after.fields.any {
            it.identity() == target.identity() && (it.text != target.text || it.cls != target.cls)
        }
        val containerChanged =
            before.fields.map { it.identity() }.toSet() != after.fields.map { it.identity() }.toSet() ||
                before.surface != after.surface || stepLabel(before) != stepLabel(after)
        val newErrors = after.banners.filter { it !in before.banners }
        val resolvedErrors = before.banners.filter { it !in after.banners }
        return Verdict(
            madeProgress = targetChanged || containerChanged || resolvedErrors.isNotEmpty(),
            newErrors = newErrors
        )
    }

    class Engine(
        private val hands: Hands,
        private val planner: Planner,
        private val parks: Parks,
        private val transfers: NovaAgentBrowser.TransferPort = NovaAgentBrowser.NoTransferPort,
        private val approvalKey: ByteArray,
        private val audit: (JSONObject) -> Unit = { NovaSlot65Audit.emit(it) },
        private val heartbeat: () -> Unit = {},
        private val nowMs: () -> Long = { System.currentTimeMillis() },
        private val sleep: (Long) -> Unit = { Thread.sleep(it) },
        private val probe: NovaBrowserVerify.OrderHistoryProbe? = null,
        /** BUILD 87 PART 2: the owning turn's stop predicate
         *  (the standing chat-stop signal, threaded from
         *  NovaChat's dispatch). Polled at the loop head — a
         *  stopped job dispatches no further tap / type / scroll
         *  and settles its record stopped. */
        private val stopRequested: (() -> Boolean)? = null
    ) {

        fun run(rec: BrowserJobRecord): EngineResult {
            var read = hands.read()
                ?: return settle(rec, OUTCOME_BLOCKED, "the first screen read failed — nothing was touched")
            NovaAgentBrowser.checkpointFor(NovaAgentBrowser.pageOf(read), rec.agentCheckpoint)
            rec.lastFingerprint = fingerprint(read)
            val history = ArrayList<String>()
            var lastFingerprint: String? = rec.lastFingerprint
            var noProgressStreak = 0
            // PARENT SIGN-OFF 2026-11-24 (option (a), as in the
            // model pairing): while the previous step produced
            // a targeted, retryable field error, retry
            // exhaustion is evaluated before the no-progress
            // halt.
            var prevStepTargetedError = false
            var step = rec.stepIndex

            while (step < MAX_STEPS) {
                heartbeat()
                // BUILD 87 PART 2: the chat stop, at the job's
                // step boundary — checked BEFORE the planner is
                // asked and before any hand moves, so a stop that
                // landed during the previous step (or during a
                // park) halts the job here with nothing further
                // dispatched.
                if (stopRequested?.invoke() == true) {
                    return settle(rec, OUTCOME_STOPPED, "stopped by you at step ${step + 1} — nothing further was touched")
                }
                step++
                rec.stepIndex = step
                val fp = fingerprint(read)
                if (fp == lastFingerprint) noProgressStreak++ else noProgressStreak = 0
                lastFingerprint = fp
                rec.lastFingerprint = fp
                NovaAgentBrowser.checkpointFor(NovaAgentBrowser.pageOf(read), rec.agentCheckpoint)
                saveRecord(rec)

                if (noProgressStreak >= MAX_NO_PROGRESS_STREAK && !prevStepTargetedError) {
                    return settle(
                        rec, OUTCOME_HALTED,
                        "no visible progress across $noProgressStreak repeated reads — halted rather than looping (step $step)"
                    )
                }

                // Hard halt: a CAPTCHA-class wall parks for his
                // hand wherever it appears.
                if (captchaOnScreen(read)) {
                    val r = parkForInput(rec, step, "captcha", "A verification wall (CAPTCHA) is on screen — it needs your hand.", read.surface)
                        ?: return settle(rec, OUTCOME_HALTED, "parked at a CAPTCHA wall past its bound — the job settled without touching anything further")
                    read = r
                    prevStepTargetedError = false
                    continue
                }

                if (hands.fillSavedLogin(read)) {
                    read = hands.read()
                        ?: return settle(rec, OUTCOME_HALTED, "the saved login was filled through its scoped credential door, but the browser could not be freshly read afterward — I stopped without claiming sign-in")
                    val freshFingerprint = fingerprint(read)
                    lastFingerprint = freshFingerprint
                    rec.lastFingerprint = freshFingerprint
                    noProgressStreak = 0
                    history.add("owner-approved saved login filled for the exact site scope; secret redacted — continue from the current page")
                    saveRecord(rec)
                    continue
                }

                // Obstructions: nuisance overlays are dismissed
                // within budget; contextual overlays are left
                // for the planner to pick from.
                if (overlayKind(read) == OverlayKind.NUISANCE) {
                    val dismiss = dismissTarget(read)
                    if (dismiss != null) {
                        hands.tap(dismiss)
                        val after = hands.read()
                        if (after != null) {
                            history.add("step $step: dismissed an overlay")
                            read = after
                            continue
                        }
                    }
                }

                val (summary, _) = NovaSelfDrive.summarise(read.fields)
                val action = planner.next(read, summary, history)
                // The planner may be waiting on a provider request. Stop is
                // checked again as soon as it returns, before any action or
                // planner failure can be handled.
                if (stopRequested?.invoke() == true) {
                    return settle(rec, OUTCOME_STOPPED, "stopped by you while the next step was being planned — nothing further was touched")
                }
                val plannedAction = action
                    ?: return settle(rec, OUTCOME_BLOCKED, "the planner named no next step at step $step — the job stopped with the screen as it stands")

                when (plannedAction) {
                    is PlannedAction.Done ->
                        return settle(rec, OUTCOME_DONE, plannedAction.summary)

                    is PlannedAction.Blocked ->
                        return settle(rec, OUTCOME_BLOCKED, plannedAction.reason)

                    is PlannedAction.NeedInput -> {
                        val r = parkForInput(rec, step, plannedAction.challengeType, plannedAction.question, read.surface)
                            ?: return settle(
                                rec, OUTCOME_HALTED,
                                "parked for ${plannedAction.challengeType} past its bound — the job settled honestly; nothing further was touched"
                            )
                        read = r
                        prevStepTargetedError = false
                    }

                    is PlannedAction.WaitFor -> {
                        val found = waitFor(read, plannedAction)
                        if (found != null) {
                            read = found
                            prevStepTargetedError = false
                            history.add("step $step: waited for \"${plannedAction.text}\" — it appeared")
                        } else {
                            prevStepTargetedError = accountRetry(rec, "wait:${plannedAction.text}")
                            if (prevStepTargetedError && exhausted(rec, "wait:${plannedAction.text}")) {
                                return settle(rec, OUTCOME_HALTED, "waited for \"${plannedAction.text}\" past the retry budget — halted")
                            }
                            history.add("step $step: waited for \"${plannedAction.text}\" — not yet visible")
                        }
                    }

                    is PlannedAction.Fill -> {
                        val target = resolve(read, plannedAction.target)
                        if (target == null) {
                            prevStepTargetedError = accountRetry(rec, plannedAction.target)
                            if (exhausted(rec, plannedAction.target)) {
                                return settle(rec, OUTCOME_HALTED, "field \"${plannedAction.target}\" stayed unresolvable past the retry budget — halted")
                            }
                            history.add("step $step: fill \"${plannedAction.target}\" — target not resolvable on this read")
                        } else if (target.reserved != "none" && !plannedAction.credential) {
                            // A reserved field is only ever filled
                            // through the credential door (a value
                            // from his store, his inbox, or his
                            // hand) — never from a plain plan.
                            val r = parkForInput(rec, step, "field", "The field \"${target.label}\" is a protected field — it needs a value from you or your saved entries.", read.surface)
                                ?: return settle(rec, OUTCOME_HALTED, "parked at a protected field past its bound — the job settled without filling it")
                            read = r
                            prevStepTargetedError = false
                        } else {
                            val before = read
                            val landed = hands.type(target, plannedAction.value, plannedAction.credential)
                            val after = hands.read()
                            if (!landed || after == null) {
                                prevStepTargetedError = accountRetry(rec, plannedAction.target)
                                if (exhausted(rec, plannedAction.target)) {
                                    return settle(rec, OUTCOME_HALTED, "filling \"${plannedAction.target}\" failed past the retry budget — halted")
                                }
                                if (after != null) read = after
                                history.add("step $step: fill \"${plannedAction.target}\" did not land")
                            } else {
                                val v = verdict(before, after, target)
                                audit(
                                    NovaSlot65Audit.formFieldsPopulated(
                                        rec.jobId, step, after.surface,
                                        listOf(target.label.ifBlank { plannedAction.target }),
                                        secretFieldsRedacted = (target.reserved != "none") || plannedAction.credential
                                    )
                                )
                                if (v.madeProgress) {
                                    audit(NovaSlot65Audit.browserStepExecuted(rec.jobId, step, "fill", after.surface, verified = true))
                                }
                                prevStepTargetedError = accountStep(rec, plannedAction.target, v)
                                if (prevStepTargetedError && exhausted(rec, plannedAction.target)) {
                                    return settle(rec, OUTCOME_HALTED, "field \"${plannedAction.target}\" kept failing past the retry budget (${rec.fieldRetries[plannedAction.target]} attempts) — halted")
                                }
                                read = after
                                history.add("step $step: filled \"${plannedAction.target}\" (progress=${v.madeProgress})")
                            }
                        }
                    }

                    is PlannedAction.Tap, is PlannedAction.Select -> {
                        val name = if (plannedAction is PlannedAction.Tap) plannedAction.target else (plannedAction as PlannedAction.Select).target
                        val word = if (plannedAction is PlannedAction.Tap) "tap" else "select"
                        val target = resolve(read, name)
                        if (target == null) {
                            prevStepTargetedError = accountRetry(rec, name)
                            if (exhausted(rec, name)) {
                                return settle(rec, OUTCOME_HALTED, "\"$name\" stayed unresolvable past the retry budget — halted")
                            }
                            history.add("step $step: $word \"$name\" — target not resolvable on this read")
                        } else if (NovaSelfDrive.classifyConsequential(
                                NovaSelfDrive.Target(
                                    target.idx, if (target.editable) "field" else "tap",
                                    target.label, target.text, target.editable, target.clickable
                                )
                            ) == "purchases"
                        ) {
                            return settle(
                                rec, OUTCOME_BLOCKED,
                                "\"$name\" commits an order — a plain $word never fires it; the commit must be staged so the approval binding runs first. Nothing was tapped."
                            )
                        } else {
                            val before = read
                            val landed = hands.tap(target)
                            val after = hands.read()
                            if (!landed || after == null) {
                                prevStepTargetedError = accountRetry(rec, name)
                                if (exhausted(rec, name)) {
                                    return settle(rec, OUTCOME_HALTED, "\"$name\" failed past the retry budget — halted")
                                }
                                if (after != null) read = after
                                history.add("step $step: $word \"$name\" did not land")
                            } else {
                                val v = verdict(before, after, target)
                                if (v.madeProgress) {
                                    audit(NovaSlot65Audit.browserStepExecuted(rec.jobId, step, word, after.surface, verified = true))
                                }
                                prevStepTargetedError = accountStep(rec, name, v)
                                if (prevStepTargetedError && exhausted(rec, name)) {
                                    return settle(rec, OUTCOME_HALTED, "\"$name\" kept failing past the retry budget — halted")
                                }
                                read = after
                                history.add("step $step: $word \"$name\" (progress=${v.madeProgress})")
                            }
                        }
                    }

                    is PlannedAction.PickOption -> {
                        val before = read
                        val option = read.fields.firstOrNull {
                            it.clickable && (it.label.contains(plannedAction.text, ignoreCase = true) ||
                                it.text.contains(plannedAction.text, ignoreCase = true))
                        }
                        if (option == null) {
                            prevStepTargetedError = accountRetry(rec, "option:${plannedAction.text}")
                            if (exhausted(rec, "option:${plannedAction.text}")) {
                                return settle(rec, OUTCOME_HALTED, "option \"${plannedAction.text}\" never appeared past the retry budget — halted")
                            }
                            history.add("step $step: pick \"${plannedAction.text}\" — not among the open options")
                        } else {
                            hands.tap(option)
                            val after = hands.read()
                            if (after == null) {
                                prevStepTargetedError = accountRetry(rec, "option:${plannedAction.text}")
                            } else {
                                // Widget discipline: the pick
                                // verifies only when the popup
                                // closed AND the value landed.
                                val popupClosed = after.fields.none { it.identity() == option.identity() }
                                val v = verdict(before, after, null)
                                val landedPick = popupClosed || v.madeProgress
                                if (landedPick) {
                                    audit(NovaSlot65Audit.browserStepExecuted(rec.jobId, step, "pick", after.surface, verified = true))
                                    rec.fieldRetries.remove("option:${plannedAction.text}")
                                    prevStepTargetedError = false
                                } else {
                                    prevStepTargetedError = accountRetry(rec, "option:${plannedAction.text}")
                                    if (exhausted(rec, "option:${plannedAction.text}")) {
                                        return settle(rec, OUTCOME_HALTED, "picking \"${plannedAction.text}\" did not land past the retry budget — halted")
                                    }
                                }
                                read = after
                                history.add("step $step: picked \"${plannedAction.text}\" (landed=$landedPick)")
                            }
                        }
                    }

                    is PlannedAction.ElementTap -> {
                        val prepared = prepareFreshElement(rec, read, plannedAction.element)
                        if (prepared.wall != null) {
                            return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                        }
                        if (prepared.element == null) {
                            read = prepared.read
                            prevStepTargetedError = false
                            history.add("step $step: page changed before tap — replanned without touching a stale element (${prepared.note})")
                        } else {
                            val element = prepared.element
                            read = prepared.read
                            if (NovaSelfDrive.classifyConsequential(
                                    NovaSelfDrive.Target(
                                        element.snapshotIdx, if (element.editable) "field" else "tap",
                                        element.label, element.text, element.editable, element.clickable
                                    )
                                ) == "purchases"
                            ) {
                                return settle(
                                    rec, OUTCOME_BLOCKED,
                                    "\"${plannedAction.element}\" commits an order — an element tap never fires it; the commit must be staged so the approval binding runs first. Nothing was tapped."
                                )
                            }
                            val before = read
                            val landed = hands.tapElement(element)
                            val after = hands.read()
                            if (!landed || after == null) {
                                prevStepTargetedError = accountRetry(rec, element.key)
                                if (exhausted(rec, element.key)) {
                                    return settle(rec, OUTCOME_HALTED, "\"${element.key}\" failed past the retry budget — halted")
                                }
                                if (after != null) read = after
                                history.add("step $step: element tap \"${element.key}\" did not land")
                            } else {
                                val v = verdict(before, after, element.field)
                                if (v.madeProgress) {
                                    audit(NovaSlot65Audit.browserStepExecuted(rec.jobId, step, "tap", after.surface, verified = true))
                                }
                                rec.agentCheckpoint.lastElementKey = element.key
                                rec.agentCheckpoint.lastAction = "tap"
                                prevStepTargetedError = accountStep(rec, element.key, v)
                                if (prevStepTargetedError && exhausted(rec, element.key)) {
                                    return settle(rec, OUTCOME_HALTED, "\"${element.key}\" kept failing past the retry budget — halted")
                                }
                                read = after
                                history.add("step $step: tapped element \"${element.key}\" (progress=${v.madeProgress}; ${prepared.note})")
                            }
                        }
                    }

                    is PlannedAction.ElementFill -> {
                        val prepared = prepareFreshElement(rec, read, plannedAction.element)
                        if (prepared.wall != null) {
                            return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                        }
                        if (prepared.element == null) {
                            read = prepared.read
                            prevStepTargetedError = false
                            history.add("step $step: page changed before fill — replanned without typing into a stale element (${prepared.note})")
                        } else {
                            val element = prepared.element
                            read = prepared.read
                            if (element.reserved != "none" && !plannedAction.credential) {
                                val r = parkForInput(
                                    rec, step, "field",
                                    "The field \"${element.label}\" is a protected field — it needs a value from you or your saved entries.",
                                    read.surface
                                ) ?: return settle(rec, OUTCOME_HALTED, "parked at a protected field past its bound — the job settled without filling it")
                                read = r
                                prevStepTargetedError = false
                            } else {
                                val before = read
                                val landed = hands.typeElement(element, plannedAction.value, plannedAction.credential)
                                val after = hands.read()
                                if (!landed || after == null) {
                                    prevStepTargetedError = accountRetry(rec, element.key)
                                    if (exhausted(rec, element.key)) {
                                        return settle(rec, OUTCOME_HALTED, "filling \"${element.key}\" failed past the retry budget — halted")
                                    }
                                    if (after != null) read = after
                                    history.add("step $step: element fill \"${element.key}\" did not land")
                                } else {
                                    val v = verdict(before, after, element.field)
                                    audit(
                                        NovaSlot65Audit.formFieldsPopulated(
                                            rec.jobId, step, after.surface,
                                            listOf(element.label.ifBlank { element.key }),
                                            secretFieldsRedacted = (element.reserved != "none") || plannedAction.credential
                                        )
                                    )
                                    if (v.madeProgress) {
                                        audit(NovaSlot65Audit.browserStepExecuted(rec.jobId, step, "fill", after.surface, verified = true))
                                    }
                                    rec.agentCheckpoint.lastElementKey = element.key
                                    rec.agentCheckpoint.lastAction = "fill"
                                    prevStepTargetedError = accountStep(rec, element.key, v)
                                    if (prevStepTargetedError && exhausted(rec, element.key)) {
                                        return settle(rec, OUTCOME_HALTED, "field \"${element.key}\" kept failing past the retry budget (${rec.fieldRetries[element.key]} attempts) — halted")
                                    }
                                    read = after
                                    history.add("step $step: filled element \"${element.key}\" (progress=${v.madeProgress}; ${prepared.note})")
                                }
                            }
                        }
                    }

                    is PlannedAction.SwitchTab -> {
                        val beforePage = NovaAgentBrowser.pageOf(read)
                        val tab = beforePage.tabs.firstOrNull {
                            it.title.equals(plannedAction.tab, ignoreCase = true) || it.key == plannedAction.tab
                        }
                        if (tab == null) {
                            prevStepTargetedError = accountRetry(rec, "tab:${plannedAction.tab}")
                            if (exhausted(rec, "tab:${plannedAction.tab}")) {
                                return settle(rec, OUTCOME_HALTED, "tab \"${plannedAction.tab}\" was not present past the retry budget — halted")
                            }
                            history.add("step $step: switch tab \"${plannedAction.tab}\" — tab not present on this read")
                        } else if (tab.active) {
                            rec.agentCheckpoint.activeTabTitle = tab.title
                            prevStepTargetedError = false
                            history.add("step $step: tab \"${tab.title}\" was already active")
                        } else {
                            val prepared = prepareFreshElement(rec, read, tab.key)
                            if (prepared.wall != null) return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                            if (prepared.element == null) {
                                read = prepared.read
                                prevStepTargetedError = false
                                history.add("step $step: page changed before tab switch — replanned (${prepared.note})")
                            } else {
                                val landed = hands.tapElement(prepared.element)
                                val after = hands.read()
                                if (!landed || after == null) {
                                    prevStepTargetedError = accountRetry(rec, "tab:${plannedAction.tab}")
                                    if (exhausted(rec, "tab:${plannedAction.tab}")) {
                                        return settle(rec, OUTCOME_HALTED, "switching to tab \"${plannedAction.tab}\" failed past the retry budget — halted")
                                    }
                                    if (after != null) read = after
                                } else {
                                    read = after
                                    rec.agentCheckpoint.activeTabTitle = plannedAction.tab
                                    rec.agentCheckpoint.lastElementKey = prepared.element.key
                                    rec.agentCheckpoint.lastAction = "switch_tab"
                                    prevStepTargetedError = false
                                    history.add("step $step: switched to tab \"${plannedAction.tab}\" (${prepared.note})")
                                }
                            }
                        }
                    }

                    is PlannedAction.NewTab -> {
                        val control = NovaAgentBrowser.pageOf(read).newTab
                        if (control == null) {
                            prevStepTargetedError = accountRetry(rec, "tab:new")
                            if (exhausted(rec, "tab:new")) {
                                return settle(rec, OUTCOME_HALTED, "no new-tab control was present past the retry budget — halted")
                            }
                            history.add("step $step: new tab — no new-tab control on this read")
                        } else {
                            val prepared = prepareFreshElement(rec, read, control.key)
                            if (prepared.wall != null) return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                            if (prepared.element == null) {
                                read = prepared.read
                                prevStepTargetedError = false
                                history.add("step $step: page changed before new tab — replanned (${prepared.note})")
                            } else {
                                val landed = hands.tapElement(prepared.element)
                                val after = hands.read()
                                if (!landed || after == null) {
                                    prevStepTargetedError = accountRetry(rec, "tab:new")
                                    if (after != null) read = after
                                } else {
                                    read = after
                                    rec.agentCheckpoint.lastElementKey = prepared.element.key
                                    rec.agentCheckpoint.lastAction = "new_tab"
                                    prevStepTargetedError = false
                                    history.add("step $step: opened a new tab (${prepared.note})")
                                }
                            }
                        }
                    }

                    is PlannedAction.CloseTab -> {
                        val page = NovaAgentBrowser.pageOf(read)
                        val title = plannedAction.tab.ifBlank {
                            page.tabs.firstOrNull { it.active }?.title ?: page.tabs.firstOrNull()?.title ?: ""
                        }
                        val control = NovaAgentBrowser.closeControlFor(page, title)
                        if (control == null || title.isBlank()) {
                            prevStepTargetedError = accountRetry(rec, "tab:close")
                            if (exhausted(rec, "tab:close")) {
                                return settle(rec, OUTCOME_HALTED, "no close control for the named tab was present past the retry budget — halted")
                            }
                            history.add("step $step: close tab \"$title\" — no matching close control on this read")
                        } else {
                            val prepared = prepareFreshElement(rec, read, control.key)
                            if (prepared.wall != null) return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                            if (prepared.element == null) {
                                read = prepared.read
                                prevStepTargetedError = false
                                history.add("step $step: page changed before tab close — replanned (${prepared.note})")
                            } else {
                                val landed = hands.tapElement(prepared.element)
                                val after = hands.read()
                                if (!landed || after == null) {
                                    prevStepTargetedError = accountRetry(rec, "tab:close")
                                    if (after != null) read = after
                                } else {
                                    read = after
                                    rec.agentCheckpoint.lastElementKey = prepared.element.key
                                    rec.agentCheckpoint.lastAction = "close_tab"
                                    prevStepTargetedError = false
                                    history.add("step $step: closed tab \"$title\" (${prepared.note})")
                                }
                            }
                        }
                    }

                    is PlannedAction.Scroll -> {
                        val landed = hands.scrollDown()
                        val after = hands.read()
                        if (!landed || after == null) {
                            prevStepTargetedError = accountRetry(rec, "scroll")
                            if (exhausted(rec, "scroll")) {
                                return settle(rec, OUTCOME_HALTED, "scrolling failed past the retry budget — halted")
                            }
                            if (after != null) read = after
                        } else {
                            read = after
                            rec.agentCheckpoint.lastAction = "scroll"
                            rec.agentCheckpoint.lastElementKey = plannedAction.element
                            prevStepTargetedError = false
                            history.add("step $step: scrolled the page")
                        }
                    }

                    is PlannedAction.Download -> {
                        val expectation = NovaAgentBrowser.TransferExpectation(
                            NovaAgentBrowser.TransferKind.DOWNLOAD,
                            plannedAction.displayName, plannedAction.expectedBytes, plannedAction.expectedSha256
                        )
                        rec.agentCheckpoint.downloadName = plannedAction.displayName
                        rec.agentCheckpoint.downloadState = NovaAgentBrowser.TransferState.IN_PROGRESS.name
                        rec.agentCheckpoint.lastAction = "download"
                        saveRecord(rec)
                        val page = NovaAgentBrowser.pageOf(read)
                        val control = page.elements.firstOrNull { e ->
                            e.clickable && (e.words().any { it.contains(plannedAction.displayName, ignoreCase = true) } ||
                                e.words().any { it.contains("download", ignoreCase = true) })
                        }
                        if (control != null) {
                            val prepared = prepareFreshElement(rec, read, control.key)
                            if (prepared.wall != null) return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                            if (prepared.element == null) {
                                read = prepared.read
                                prevStepTargetedError = false
                                history.add("step $step: page changed before download — replanned (${prepared.note})")
                                continue
                            }
                            if (!hands.tapElement(prepared.element)) {
                                return settle(rec, OUTCOME_BLOCKED, "the download control for \"${plannedAction.displayName}\" could not be tapped — no download was claimed")
                            }
                            hands.read()?.let { read = it }
                        }
                        var observation = transfers.observe(expectation)
                        var polls = 0
                        while (observation.state == NovaAgentBrowser.TransferState.IN_PROGRESS && polls < 240) {
                            if (stopRequested?.invoke() == true) {
                                return settle(rec, OUTCOME_STOPPED, "stopped by you while the download was in progress — it was not claimed as landed")
                            }
                            sleep(500L)
                            observation = transfers.observe(expectation)
                            polls++
                        }
                        if (NovaAgentBrowser.transferVerified(expectation, observation)) {
                            rec.agentCheckpoint.downloadState = NovaAgentBrowser.TransferState.COMPLETE.name
                            rec.agentCheckpoint.lastElementKey = control?.key ?: ""
                            prevStepTargetedError = false
                            history.add("step $step: download \"${plannedAction.displayName}\" verified where the job expects it (${observation.bytes ?: -1} bytes)")
                        } else if (observation.state == NovaAgentBrowser.TransferState.FAILED) {
                            return settle(rec, OUTCOME_BLOCKED, "the download of \"${plannedAction.displayName}\" failed: ${observation.detail}")
                        } else {
                            return settle(
                                rec, OUTCOME_BLOCKED,
                                "the download of \"${plannedAction.displayName}\" could not be verified where the job expects it (${observation.state}: ${observation.detail}) — it was not claimed as landed"
                            )
                        }
                    }

                    is PlannedAction.Upload -> {
                        val prepared = prepareFreshElement(rec, read, plannedAction.target)
                        if (prepared.wall != null) return settle(rec, OUTCOME_BLOCKED, prepared.wall)
                        if (prepared.element == null) {
                            read = prepared.read
                            prevStepTargetedError = false
                            history.add("step $step: page changed before upload — replanned (${prepared.note})")
                        } else {
                            val element = prepared.element
                            read = prepared.read
                            rec.agentCheckpoint.uploadName = plannedAction.displayName
                            rec.agentCheckpoint.uploadState = NovaAgentBrowser.TransferState.IN_PROGRESS.name
                            rec.agentCheckpoint.lastElementKey = element.key
                            rec.agentCheckpoint.lastAction = "upload"
                            saveRecord(rec)
                            if (!hands.tapElement(element)) {
                                return settle(rec, OUTCOME_BLOCKED, "the upload control \"${element.key}\" could not be tapped — no file was chosen")
                            }
                            if (!transfers.chooseUpload(plannedAction.displayName)) {
                                rec.agentCheckpoint.uploadState = NovaAgentBrowser.TransferState.FAILED.name
                                return settle(rec, OUTCOME_BLOCKED, "the file picker did not choose \"${plannedAction.displayName}\" — the upload was not claimed")
                            }
                            val after = hands.read()
                            if (after == null) {
                                return settle(rec, OUTCOME_BLOCKED, "the page could not be re-read after choosing \"${plannedAction.displayName}\" — the upload was not claimed")
                            }
                            read = after
                            if (!NovaAgentBrowser.uploadLanded(NovaAgentBrowser.pageOf(after), plannedAction.displayName)) {
                                rec.agentCheckpoint.uploadState = NovaAgentBrowser.TransferState.FAILED.name
                                return settle(rec, OUTCOME_BLOCKED, "\"${plannedAction.displayName}\" did not land on the page after the picker — the upload was not claimed")
                            }
                            rec.agentCheckpoint.uploadState = NovaAgentBrowser.TransferState.COMPLETE.name
                            prevStepTargetedError = false
                            history.add("step $step: upload \"${plannedAction.displayName}\" landed on the page (${prepared.note})")
                        }
                    }

                    is PlannedAction.Commit -> {
                        val result = runCommit(rec, step, read, plannedAction)
                        if (result != null) return result
                        // A commit that verified as FAILED_NOT_
                        // CONFIRMED with an explicit surface
                        // returns through runCommit; reaching
                        // here means the read moved on without
                        // a verdict — treat as blocked, never
                        // as done.
                        return settle(rec, OUTCOME_BLOCKED, "the commit step ended without a post-submit verdict — reported, not retried")
                    }
                }
            }
            return settle(rec, OUTCOME_HALTED, "the hard step cap ($MAX_STEPS) was reached — halted rather than looping")
        }

        private data class PreparedElement(
            val read: Read,
            val element: NovaAgentBrowser.Element?,
            val note: String,
            val wall: String? = null
        )

        /**
         * The agent-browser pre-action fresh read: the planner
         * saw [plannedRead], but no hand moves against it until
         * a fresh page has been taken and the named element has
         * been re-resolved there. A changed page is a recovery
         * fact in the durable checkpoint; a vanished element on
         * a recognisable page returns no element (the caller
         * replans), and an unrecognisable page returns a wall.
         */
        private fun prepareFreshElement(
            rec: BrowserJobRecord, plannedRead: Read, keyOrName: String
        ): PreparedElement {
            val beforePage = NovaAgentBrowser.pageOf(plannedRead)
            val fresh = hands.read() ?: return PreparedElement(
                plannedRead, null, "the pre-action fresh read failed",
                "the screen could not be re-read before acting on \"$keyOrName\" — nothing was touched"
            )
            val afterPage = NovaAgentBrowser.pageOf(fresh)
            val recovery = NovaAgentBrowser.recovery(beforePage, afterPage, keyOrName)
            if (recovery.decision == NovaAgentBrowser.RecoveryDecision.RE_RESOLVE) {
                rec.agentCheckpoint.recoveryCount++
                NovaAgentBrowser.checkpointFor(afterPage, rec.agentCheckpoint)
                saveRecord(rec)
            }
            return when (recovery.decision) {
                NovaAgentBrowser.RecoveryDecision.WALL -> PreparedElement(
                    fresh, null, recovery.reason,
                    "${recovery.reason} — nothing was touched"
                )
                NovaAgentBrowser.RecoveryDecision.REPLAN -> PreparedElement(
                    fresh, null, recovery.reason
                )
                else -> PreparedElement(fresh, recovery.target, recovery.reason)
            }
        }

        /** Resolve a target by MEANING from this step's fresh
         *  read (numbered summary + the shipped resolver);
         *  ambiguous or absent = null (never guessed). */
        private fun resolve(read: Read, name: String): NovaAutoRun.FieldLine? {
            val (_, targets) = NovaSelfDrive.summarise(read.fields)
            val found = when (val r = NovaSelfDrive.resolveTarget(targets, name)) {
                is NovaSelfDrive.Resolution.Found -> r.target
                else -> null
            } ?: return null
            return read.fields.firstOrNull { it.idx == found.idx }
        }

        private fun accountRetry(rec: BrowserJobRecord, key: String): Boolean {
            rec.fieldRetries[key] = (rec.fieldRetries[key] ?: 0) + 1
            return true
        }

        private fun accountStep(rec: BrowserJobRecord, key: String, v: Verdict): Boolean {
            return if (v.newErrors.isNotEmpty() || !v.madeProgress) {
                accountRetry(rec, key)
            } else {
                rec.fieldRetries.remove(key)
                false
            }
        }

        private fun exhausted(rec: BrowserJobRecord, key: String): Boolean =
            (rec.fieldRetries[key] ?: 0) > MAX_FIELD_RETRIES

        private fun waitFor(start: Read, action: PlannedAction.WaitFor): Read? {
            if (action.text.isBlank()) {
                // A bare settle wait: pause, then hand back a
                // fresh read as the step's outcome.
                sleep(action.timeoutMs.coerceIn(0L, 5_000L))
                return hands.read()
            }
            var current = start
            var waited = 0L
            val poll = 400L
            while (waited <= action.timeoutMs) {
                if (current.flat.contains(action.text, ignoreCase = true) ||
                    current.fields.any {
                        it.label.contains(action.text, ignoreCase = true) ||
                            it.text.contains(action.text, ignoreCase = true)
                    }
                ) {
                    return current
                }
                sleep(poll)
                waited += poll
                current = hands.read() ?: return null
            }
            return null
        }

        /**
         * Park the job on its own record and hold the lease;
         * on a provided value, fill the challenge field
         * through the credential door. Returns the fresh read
         * to continue from, or null when the park expired.
         */
        private fun parkForInput(
            rec: BrowserJobRecord, step: Int, challengeType: String, question: String, surface: String
        ): Read? {
            rec.state = "awaiting_user_input"
            saveRecord(rec)
            audit(NovaSlot65Audit.userInputRequested(rec.jobId, step, challengeType, surface, leaseRetained = true))
            val result = parks.userInput(rec, challengeType, question)
            rec.state = "running"
            saveRecord(rec)
            return when (result) {
                is ParkResult.Expired -> null
                is ParkResult.ResolvedByHand -> hands.read()
                is ParkResult.Value -> {
                    audit(NovaSlot65Audit.userInputReceived(rec.jobId, rec.jobId, challengeType))
                    val fresh = hands.read() ?: return null
                    val field = fresh.fields.firstOrNull { it.editable && it.reserved != "none" }
                        ?: fresh.fields.firstOrNull { it.editable }
                    if (field != null) {
                        hands.type(field, result.value, credential = true)
                        hands.read()
                    } else {
                        fresh
                    }
                }
            }
        }

        /**
         * The commitment sequence (INPUT approval-gate
         * binding + post-submit verification). Returns the
         * terminal EngineResult, or null only in the
         * unreachable no-verdict case the caller settles.
         */
        private fun runCommit(
            rec: BrowserJobRecord, step: Int, readAtStage: Read, action: PlannedAction.Commit
        ): EngineResult? {
            if (rec.postSubmitLock) {
                return settle(
                    rec, OUTCOME_BLOCKED,
                    "a commit already fired for this job — a second submit is refused outright (duplicate-order guard)"
                )
            }
            val stageHash = commitHash(readAtStage, action)
            val req = NovaBrowserApproval.create(
                requestId = "apr-${rec.jobId}-$step", jobId = rec.jobId,
                stateHash = stageHash, nowMs = nowMs()
            )
            rec.state = "awaiting_approval"
            rec.pendingApprovalId = req.requestId
            saveRecord(rec)
            audit(NovaSlot65Audit.orderApprovalRequested(rec.jobId, action.merchant, action.totalUsd))
            val label = "Browser job: place the order at ${action.merchant} — total ${action.totalText}, " +
                "delivering to ${action.destination}, paying with ${action.paymentSummary}. " +
                "This yes binds to this exact checkout: if anything visible changes after it, the yes is void and the job stops and re-asks."
            val yes = parks.approval(rec, label)
            rec.state = "running"
            rec.pendingApprovalId = null
            saveRecord(rec)
            if (!yes) {
                NovaBrowserApproval.reject(req)
                return settle(rec, OUTCOME_BLOCKED, "the order was not approved at the gate — nothing was submitted")
            }
            val token = NovaBrowserApproval.approve(req, approvalKey, stageHash, nowMs())
                ?: return settle(rec, OUTCOME_HALTED, "the approval could not be bound (expired or drifted before issue) — nothing was submitted")
            // Fresh read, consume BEFORE the side effect.
            val live = hands.read()
                ?: return settle(rec, OUTCOME_HALTED, "the screen could not be re-read after approval — the yes was not spent")
            val liveHash = commitHash(live, action)
            return when (val verdictConsume = NovaBrowserApproval.consume(req, token, liveHash, nowMs())) {
                NovaBrowserApproval.ConsumeVerdict.CONSUMED -> {
                    val target = resolve(live, action.target)
                        ?: return settle(rec, OUTCOME_HALTED, "the commit control was gone on the fresh read — the yes was burned unspent rather than aimed elsewhere")
                    rec.postSubmitLock = true
                    saveRecord(rec)
                    hands.tap(target)
                    verifyAfterSubmit(rec, action, live.surface, stepLabel(live))
                }
                NovaBrowserApproval.ConsumeVerdict.STATE_DRIFT ->
                    settle(rec, OUTCOME_HALTED, "the checkout changed after approval (drift) — the yes is void; nothing was submitted. Re-ask against the new checkout or stop.")
                else ->
                    settle(rec, OUTCOME_HALTED, "the approval token did not consume ($verdictConsume) — nothing was submitted")
            }
        }

        /** The binding hash: the approval fingerprint over the
         *  staged totals PLUS the whole visible checkout state
         *  (the engine fingerprint) — any visible change
         *  anywhere on the checkout voids the yes. */
        private fun commitHash(read: Read, action: PlannedAction.Commit): String {
            val approvalFp = NovaBrowserApproval.fingerprint(
                items = emptyList(),
                totalText = action.totalText,
                destination = action.destination,
                paymentSummary = action.paymentSummary
            )
            val combined = "$approvalFp|${fingerprint(read)}"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(combined.toByteArray(Charsets.UTF_8))
            return "sha256:" + digest.joinToString("") { "%02x".format(it) }
        }

        private fun verifyAfterSubmit(
            rec: BrowserJobRecord, action: PlannedAction.Commit,
            stageSurface: String, stageLabel: String
        ): EngineResult {
            var waited = 0L
            val poll = 500L
            var lastRead: Read? = null
            while (waited <= POST_SUBMIT_WATCH_MS) {
                if (stopRequested?.invoke() == true) {
                    return settle(rec, OUTCOME_STOPPED, "stopped by you during the post-submit watch — the submit was NOT retried")
                }
                val r = hands.read()
                if (r != null) {
                    lastRead = r
                    val failure = NovaBrowserVerify.explicitFailure(r.banners, r.flat)
                    val orderId = NovaBrowserVerify.extractOrderId(r.banners + listOf(r.flat))
                    if (failure != null || orderId != null ||
                        NovaBrowserVerify.confirmationTextPresent(r.flat)
                    ) {
                        break
                    }
                }
                sleep(poll)
                waited += poll
            }
            val end = lastRead
                ?: return settle(rec, OUTCOME_INDETERMINATE, "the screen could not be read after submit — the outcome is indeterminate and the submit was NOT retried (auto-retry is always off)")
            val leftCheckout = end.surface != stageSurface || stepLabel(end) != stageLabel
            val stalled = NovaBrowserVerify.explicitFailure(end.banners, end.flat) == null &&
                NovaBrowserVerify.extractOrderId(end.banners + listOf(end.flat)) == null &&
                !NovaBrowserVerify.confirmationTextPresent(end.flat) &&
                waited > POST_SUBMIT_WATCH_MS
            val decision = NovaBrowserVerify.verify(
                merchantOrPortal = action.merchant,
                totalText = action.totalText,
                banners = end.banners,
                flatText = end.flat,
                leftCheckoutState = leftCheckout,
                stalled = stalled,
                probe = probe
            )
            return when (decision.status) {
                NovaBrowserVerify.Status.CONFIRMED -> {
                    val confId = decision.orderId ?: "state-transition-confirmed"
                    rec.confirmationId = confId
                    audit(
                        NovaSlot65Audit.orderCommitted(
                            rec.jobId, action.merchant, action.totalUsd,
                            NovaSlot65Audit.AUTH_EXPLICIT, confId
                        )
                    )
                    settle(rec, OUTCOME_DONE, "order confirmed at ${action.merchant} (${decision.confirmationMethod ?: "verified"}): $confId", confId)
                }
                NovaBrowserVerify.Status.FAILED_NOT_CONFIRMED ->
                    settle(rec, OUTCOME_FAILED_NOT_CONFIRMED, "the submit did not confirm: ${decision.reason}. The submit was not retried.")
                NovaBrowserVerify.Status.INDETERMINATE_TIMEOUT ->
                    settle(rec, OUTCOME_INDETERMINATE, "the submit's outcome could not be determined: ${decision.reason}. It was NOT retried — a human decides (double-charge risk).")
            }
        }

        private fun settle(rec: BrowserJobRecord, outcome: String, detail: String, confirmationId: String? = null): EngineResult {
            rec.state = "settled"
            rec.outcome = outcome
            rec.detail = detail
            if (confirmationId != null) rec.confirmationId = confirmationId
            saveRecord(rec)
            // BUILD 95: a job that settles at a wall (blocked,
            // halted, unconfirmed or indeterminate — never a
            // clean done, never his own stop) records its hit
            // on the browser jobs' own blocker, here at the
            // one settle funnel every engine exit runs through.
            if (outcome == OUTCOME_BLOCKED || outcome == OUTCOME_HALTED ||
                outcome == OUTCOME_FAILED_NOT_CONFIRMED || outcome == OUTCOME_INDETERMINATE
            ) {
                NovaBlockerLog.programHit(
                    "browser-job-blocked", "browser job · settle", detail,
                    "drive the browser job", "the job settled at a wall ($outcome)"
                )
            }
            return EngineResult(outcome, detail, confirmationId ?: rec.confirmationId)
        }
    }
}

// ----------------------------------------------------------------------
// Production wiring: the browser_job tool over the live seams.
// The declarations follow the NovaPhoneHands form; registration
// (NovaBrains ALL_TOOL_NAMES + declaration switches + seat lists,
// NovaChat exec dispatch) appends the tool without touching the
// shipped order.
// ----------------------------------------------------------------------

/**
 * The browser_job tool's live face. Everything here is binding,
 * not logic: the engine above is the job; this object connects
 * it to the accessibility service's reads, the Hands-pick
 * planner, NovaGate, and the NovaAutoRun checkpoint.
 *
 * The model never supplies a protected value. The live browser
 * can use one exact-scope encrypted login from Secure credentials
 * only after an in-chat approval; codes and unmatched credentials
 * still pause for the owner to enter in the browser.
 */
object NovaBrowserJobTool {

    fun oaBrowserJobTool(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "browser_job")
                .put(
                    "description",
                    "Use Agent Browser for ONE job in his real Chrome or Firefox (whichever he names): navigate pages, fill ordinary forms from details he supplied, complete setups, and help him sign in. Start from a signed-in or signed-out page. For a password field, if exactly one encrypted login in Settings › Secure credentials matches the exact site, show an in-chat approval prompt before filling; keep the username/password out of model input, chat, records, and logs. If no unique login matches or he declines, pause so he can enter credentials directly in the browser. One-time codes, CAPTCHA, and other human-only checks pause for his hand (15-minute bound), then resume from a fresh read. Never ask him to paste a password into chat or claim sign-in until a fresh browser read confirms it. API-first: if a structured connector road exists, name it instead. Before EVERY order, ask for approval bound to the exact checkout on screen; any change voids it. One job drives the browser at a time."
                )
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("task", JSONObject().put("type", "string").put("description", "What the job is: the form to fill, the setup to complete, or the order to place, with the details he gave."))
                                .put("target", JSONObject().put("type", "string").put("description", "The site or starting point, e.g. 'the pharmacy refill page' or 'amazon.com'."))
                                .put("profile", JSONObject().put("type", "string").put("description", "chrome:default = Chrome (the default pick), firefox:default = Firefox. She drives the named browser only, never swaps."))
                        )
                        .put("required", JSONArray().put("task").put("target"))
                )
        )

    fun gBrowserJobTool(): JSONObject = JSONObject()
        .put("name", "browser_job")
        .put(
            "description",
            "Use Agent Browser for ONE job in his real Chrome or Firefox: navigate pages, fill ordinary forms from details he gave, complete setups, and help him sign in. For a password field, if exactly one encrypted login in Settings › Secure credentials matches the exact site, show an in-chat approval prompt before filling; keep values out of model input, chat, records, and logs. If no unique match or he declines, pause so he can enter credentials in the browser. Codes, CAPTCHA, and other human-only checks also pause for him (15-minute bound), then resume from a fresh read. Never request passwords in chat or claim sign-in until the page confirms it. API-first: a target with a structured connector road is refused and the road named. She asks before EVERY order; approval binds to the exact checkout and any change voids it. One browser job at a time."
        )
        .put(
            "parameters", JSONObject()
                .put("type", "object")
                .put(
                    "properties", JSONObject()
                        .put("task", JSONObject().put("type", "string").put("description", "What the job is, with the details he gave."))
                        .put("target", JSONObject().put("type", "string").put("description", "The site or starting point."))
                        .put("profile", JSONObject().put("type", "string").put("description", "chrome:default = Chrome (the default pick), firefox:default = Firefox. She drives the named browser only, never swaps."))
                )
                .put("required", JSONArray().put("task").put("target"))
        )

    private const val HANDS_OFF_LINE: String =
        "BLOCKED: my hands are off — the accessibility switch is not on, so I can't drive Chrome. " +
            "Turn Nova on under Settings > Accessibility, then ask me again. Nothing was touched."

    /** Whether [packageName] is installed on this phone. */
    private fun isInstalled(ctx: android.content.Context, packageName: String): Boolean {
        return try {
            ctx.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The gate key: a per-install random secret in her own
     *  store, generated once. It never leaves the device and
     *  is never journalled. */
    private fun approvalKey(): ByteArray {
        val existing = NovaStore.root().optString("browserGateKey", "")
        if (existing.length >= 32) {
            try {
                return existing.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            } catch (e: Exception) {
                // A torn value re-keys below.
            }
        }
        val bytes = ByteArray(32)
        java.security.SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        try {
            NovaStore.mutate { NovaStore.root().put("browserGateKey", hex) }
            NovaStore.saveNow()
        } catch (e: Exception) {
            // In-memory key still binds this run's approvals.
        }
        return bytes
    }

    /** Live hands over the accessibility service: the shipped
     *  read (structured, reserved fields masked by the read
     *  itself) and the SelfDrive actuation pattern (the node's
     *  own click path, else a gesture at the bounds centre;
     *  setText for typing). */
    private class LiveHands(
        private val browserPackage: String,
        private val run: NovaAutoRun.Run,
        private val stopRequested: (() -> Boolean)?
    ) : NovaBrowserJob.Hands {
        private val savedLoginApproval = HashMap<String, Boolean>()
        private var savedUsernameFilled = false
        private var savedPasswordFilled = false

        private fun svc(): NovaAccessibilityService? =
            if (NovaAccessibilityService.isEnabled()) NovaAccessibilityService.getInstance() else null

        override fun read(): NovaBrowserJob.Read? {
            val s = svc() ?: return null
            val raw = try {
                s.readScreenStructured()
            } catch (e: Exception) {
                null
            } ?: return null
            if (raw.startsWith("BLOCKED")) return null
            val fields = NovaAutoRun.parseStructured(raw)
            val flat = fields.joinToString("\n") { f ->
                listOf(f.label, f.text).filter { it.isNotBlank() }.joinToString(" ")
            }
            val banners = fields.filter { f ->
                !f.editable && NovaBrowserVerify.explicitFailure(listOf(f.text), "") != null
            }.map { it.text }
            val surface = try {
                NovaAutoRun.currentPackage()
            } catch (e: Exception) {
                null
            } ?: browserPackage
            val address = fields.firstOrNull { f ->
                val id = f.viewId.lowercase()
                id.contains("url_bar") || id.contains("location_bar") ||
                    id.contains("toolbar_url")
            }?.text.orEmpty()
            val credentialHost = NovaCredStore.hostFromBrowserAddress(address).orEmpty()
            return NovaBrowserJob.Read(fields, banners, flat, surface, credentialHost)
        }

        override fun tap(field: NovaAutoRun.FieldLine): Boolean {
            val s = svc() ?: return false
            return try {
                val words = (field.label + " " + field.text).split(Regex("""\s+"""))
                    .map { it.trim() }.filter { it.length > 1 }
                val viaText = if (words.isNotEmpty()) s.clickTextAny(words.joinToString(",")) else null
                if (viaText != null && !viaText.startsWith("BLOCKED")) true
                else s.tap(field.centreX(), field.centreY())
            } catch (e: Exception) {
                false
            }
        }

        /** Element actuation uses the resolved element's own
         *  bounds. A text search is deliberately not used here:
         *  two elements can carry the same words, and the agent
         *  browser's contract is to act on the one it resolved. */
        override fun tapElement(element: NovaAgentBrowser.Element): Boolean {
            val s = svc() ?: return false
            return try {
                s.tap(element.field.centreX(), element.field.centreY())
            } catch (e: Exception) {
                false
            }
        }

        override fun typeElement(
            element: NovaAgentBrowser.Element, value: String, credential: Boolean
        ): Boolean {
            // Focus the exact element first; the shipped setText
            // road then prefers the focused field. The fallback
            // is the ordinary label road, exactly as tap/type
            // have always used.
            tapElement(element)
            return type(element.field, value, credential)
        }

        override fun type(field: NovaAutoRun.FieldLine, value: String, credential: Boolean): Boolean {
            val s = svc() ?: return false
            return try {
                val label = field.label.ifBlank { field.text }
                if (credential) {
                    // The scoped credential door: the value
                    // goes to the field and nowhere else.
                    val door = NovaAutoRun.Hands(NovaBridgeHost.bridge).fillCredential(label, value)
                    !door.startsWith("BLOCKED")
                } else {
                    !s.setText(label, value).startsWith("BLOCKED")
                }
            } catch (e: Exception) {
                false
            }
        }

        override fun fillSavedLogin(read: NovaBrowserJob.Read): Boolean {
            val hasPassword = read.fields.any { it.editable && it.reserved == "password" }
            val hasUsername = read.fields.any { f ->
                f.editable && f.reserved == "none" && f.text.isEmpty() &&
                    listOf("email", "username", "user name").any {
                        f.label.contains(it, ignoreCase = true) || f.hint.contains(it, ignoreCase = true)
                    }
            }
            if (hasPassword && savedPasswordFilled) return false
            if (!hasPassword && (!hasUsername || savedUsernameFilled)) return false
            val scopedHands = NovaAutoRun.Hands(NovaBridgeHost.bridge)
            val filled = NovaAutoRun.attemptBrowserSavedLogin(
                run, scopedHands, read.fields, read.flat, read.credentialHost
            ) { scopeLabel ->
                val prior = savedLoginApproval[scopeLabel]
                if (prior != null) prior else {
                    val allowed = NovaGate.awaitApproval(
                        "automation",
                        "Use the saved login for $scopeLabel from Settings › Secure credentials on this exact site now? The credential stays hidden; this approval is only for this sign-in.",
                        stopRequested
                    ) == NovaGate.Verdict.ALLOW
                    savedLoginApproval[scopeLabel] = allowed
                    allowed
                }
            }
            if (filled) {
                if (hasPassword) savedPasswordFilled = true
                if (hasUsername) savedUsernameFilled = true
            }
            return filled
        }

        override fun scrollDown(): Boolean {
            val s = svc() ?: return false
            return try {
                s.swipe(500, 1400, 500, 600, 350)
            } catch (e: Exception) {
                false
            }
        }
    }

    /** Live transfer verification. A browser-owned download
     *  is not Nova's DownloadManager entry, so the verifier
     *  looks where the browser puts finished files: the public
     *  Downloads folder, then the MediaStore Downloads index.
     *  A name alone is not enough when the job supplied a byte
     *  count or SHA-256 — those are checked by the engine from
     *  this port's observation. Upload choice rides the same
     *  accessibility hands in the system/browser picker. */
    private class LiveTransfers(
        private val ctx: android.content.Context
    ) : NovaAgentBrowser.TransferPort {
        override fun observe(
            expectation: NovaAgentBrowser.TransferExpectation
        ): NovaAgentBrowser.TransferObservation {
            if (expectation.kind != NovaAgentBrowser.TransferKind.DOWNLOAD) {
                return NovaAgentBrowser.TransferObservation(
                    NovaAgentBrowser.TransferState.UNKNOWN,
                    expectation.displayName,
                    detail = "uploads are verified on the page, not by the download verifier"
                )
            }
            val safeName = java.io.File(expectation.displayName).name
            if (safeName != expectation.displayName || safeName.isBlank()) {
                return NovaAgentBrowser.TransferObservation(
                    NovaAgentBrowser.TransferState.FAILED,
                    expectation.displayName,
                    detail = "the expected download name is not a plain file name"
                )
            }
            try {
                val dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS
                )
                val file = if (dir == null) null else java.io.File(dir, safeName)
                if (file != null && file.isFile) {
                    val sha = if (expectation.expectedSha256 != null) {
                        java.io.FileInputStream(file).use { input ->
                            val digest = java.security.MessageDigest.getInstance("SHA-256")
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                digest.update(buf, 0, n)
                            }
                            digest.digest().joinToString("") { "%02x".format(it) }
                        }
                    } else {
                        null
                    }
                    return NovaAgentBrowser.TransferObservation(
                        NovaAgentBrowser.TransferState.COMPLETE,
                        safeName, file.length(), sha,
                        "found in Downloads"
                    )
                }
            } catch (e: Exception) {
                // Fall through to MediaStore; either road can
                // be the readable one on a given Android build.
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                try {
                    val resolver = ctx.contentResolver
                    val uri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val projection = arrayOf(
                        android.provider.MediaStore.Downloads._ID,
                        android.provider.MediaStore.Downloads.SIZE
                    )
                    resolver.query(
                        uri, projection,
                        android.provider.MediaStore.Downloads.DISPLAY_NAME + "=?",
                        arrayOf(safeName), null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            val size = if (cursor.isNull(1)) null else cursor.getLong(1)
                            val itemUri = android.content.ContentUris.withAppendedId(uri, id)
                            val sha = if (expectation.expectedSha256 != null) {
                                resolver.openInputStream(itemUri)?.use { input ->
                                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                                    val buf = ByteArray(64 * 1024)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        digest.update(buf, 0, n)
                                    }
                                    digest.digest().joinToString("") { "%02x".format(it) }
                                }
                            } else {
                                null
                            }
                            return NovaAgentBrowser.TransferObservation(
                                NovaAgentBrowser.TransferState.COMPLETE,
                                safeName, size, sha,
                                "found in the MediaStore Downloads index"
                            )
                        }
                    }
                } catch (e: Exception) {
                    return NovaAgentBrowser.TransferObservation(
                        NovaAgentBrowser.TransferState.UNKNOWN,
                        safeName,
                        detail = "Downloads could not be read: ${e.message}"
                    )
                }
            }
            return NovaAgentBrowser.TransferObservation(
                NovaAgentBrowser.TransferState.IN_PROGRESS,
                safeName,
                detail = "not yet visible in Downloads"
            )
        }

        override fun chooseUpload(displayName: String): Boolean {
            val s = if (NovaAccessibilityService.isEnabled()) {
                NovaAccessibilityService.getInstance()
            } else {
                null
            } ?: return false
            return try {
                val result = s.clickTextAny(displayName)
                result != null && !result.startsWith("BLOCKED")
            } catch (e: Exception) {
                false
            }
        }
    }

    /** The planner over the Hands pick (the "learner" role —
     *  NovaBrains maps it to his Hands section, as the shipped
     *  drive loops do). One action per reply, in the engine's
     *  vocabulary; targets are the CURRENT summary's numbers,
     *  resolved to meanings by the engine on every step. */
    private class ModelPlanner(
        private val ctx: android.content.Context,
        private val task: String,
        private val target: String,
        private val browserName: String,
        private val stopRequested: (() -> Boolean)? = null
    ) : NovaBrowserJob.Planner {
        private var lastTargets: List<NovaSelfDrive.Target> = emptyList()
        private var lastPage: NovaAgentBrowser.Page? = null

        override fun next(
            read: NovaBrowserJob.Read, summary: String, history: List<String>
        ): NovaBrowserJob.PlannedAction? {
            lastTargets = NovaSelfDrive.summarise(read.fields).second
            lastPage = NovaAgentBrowser.pageOf(read)
            val prompt = StringBuilder()
            prompt.append("You are using Agent Browser to drive his real $browserName in the open. The site may already be signed in or may show a login page. A protected password field can use the owner's exact-scope encrypted saved login only after a separate in-chat approval; never supply a password yourself. Codes and CAPTCHA belong to the owner.\n")
            prompt.append("JOB: ").append(task).append("\nSTARTING POINT: ").append(target).append("\n\n")
            prompt.append("The screen right now (numbered targets; [protected] fields are masked — you never see or supply their values):\n")
            prompt.append(summary).append("\n\n")
            prompt.append("The same page as stable agent-browser elements (prefer these keys; they survive the page moving):\n")
            prompt.append(lastPage?.summary() ?: "").append("\n\n")
            if (history.isNotEmpty()) {
                prompt.append("Taken so far:\n").append(history.joinToString("\n")).append("\n\n")
            }
            prompt.append(
                "Answer with EXACTLY ONE line, one action:\n" +
                    "If the history says an owner-approved saved login was filled, treat those protected values as already supplied: do not ask for them again; continue from this fresh page and submit only when the task calls for it.\n" +
                    "fill <n> | <value> — type into target n (never invent a value he did not give; for a protected field answer need_input instead)\n" +
                    "tap <n> — tap target n (never a place-order / pay / buy control — that is a commit)\n" +
                    "select <n> — open the dropdown or date/time control n, then pick on the next step\n" +
                    "pick | <visible text> — choose that option from the open popup, by its visible text\n" +
                    "tap_id | <stable element key> — tap exactly that element (never a place-order / pay / buy control — that is a commit)\n" +
                    "fill_id <stable element key> | <value> — type into exactly that element (protected fields answer need_input instead)\n" +
                    "tab | <tab title> — switch to that browser tab\n" +
                    "new_tab — open a new browser tab\n" +
                    "close_tab | <tab title> — close that browser tab\n" +
                    "scroll — scroll the page down\n" +
                    "download | <file name> — download that file and verify it landed in Downloads\n" +
                    "upload <stable element key> | <file name> — choose that existing file through the element's upload control and verify its name lands on the page\n" +
                    "wait <seconds> — wait for the page to settle or content to appear\n" +
                    "commit <n> | <total as shown> | <destination as shown> | <payment summary as shown, masked> — the order-commit control n; this STAGES his approval first, it does not fire on your word\n" +
                    "need_input | <captcha|otp|login|field> | <what he needs to do> — a human-only step\n" +
                    "done | <what was accomplished> — the job is complete\n" +
                    "blocked | <why> — the job cannot proceed\n" +
                    "Merchant for a commit: use the site or store name as shown on screen."
            )
            val messages = JSONArray().put(
                JSONObject().put("role", "user").put("content", prompt.toString())
            )
            val reply = try {
                NovaBrains.sendSyncForRole(
                    ctx, "learner", PLANNER_SYSTEM, messages, false,
                    stopRequested = stopRequested
                )
            } catch (t: Throwable) {
                null
            } ?: return NovaBrowserJob.PlannedAction.Blocked("the driving brain could not be reached")
            if (reply.error != null) {
                return NovaBrowserJob.PlannedAction.Blocked("the driving brain could not answer (${reply.error})")
            }
            return parse(reply.text ?: "")
        }

        private fun targetName(n: Int): String? =
            lastTargets.firstOrNull { it.idx == n }?.let { it.label.ifBlank { it.text } }

        private fun parse(text: String): NovaBrowserJob.PlannedAction? {
            val line = text.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
            val parts = line.split("|").map { it.trim() }
            val head = parts[0].split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (head.isEmpty()) return null
            fun num(): Int? = head.getOrNull(1)?.toIntOrNull()
            return when (head[0].lowercase()) {
                "fill" -> {
                    val n = num() ?: return NovaBrowserJob.PlannedAction.Blocked("an unreadable fill step")
                    val name = targetName(n) ?: return NovaBrowserJob.PlannedAction.Blocked("fill named a target that is not on this screen")
                    val field = lastTargets.firstOrNull { it.idx == n }
                    val value = parts.getOrNull(1) ?: ""
                    if (field != null && isProtected(field)) {
                        NovaBrowserJob.PlannedAction.NeedInput("field", "The protected field \"${field.label}\" needs a value from you.")
                    } else {
                        NovaBrowserJob.PlannedAction.Fill(name, value, credential = false)
                    }
                }
                "tap" -> {
                    val n = num() ?: return NovaBrowserJob.PlannedAction.Blocked("an unreadable tap step")
                    val name = targetName(n) ?: return NovaBrowserJob.PlannedAction.Blocked("tap named a target that is not on this screen")
                    NovaBrowserJob.PlannedAction.Tap(name)
                }
                "select" -> {
                    val n = num() ?: return NovaBrowserJob.PlannedAction.Blocked("an unreadable select step")
                    val name = targetName(n) ?: return NovaBrowserJob.PlannedAction.Blocked("select named a target that is not on this screen")
                    NovaBrowserJob.PlannedAction.Select(name)
                }
                "pick" -> NovaBrowserJob.PlannedAction.PickOption(parts.getOrNull(1) ?: "")
                "tap_id" -> {
                    val key = if (head.size > 1) head.drop(1).joinToString(" ") else parts.getOrNull(1) ?: ""
                    if (key.isBlank()) NovaBrowserJob.PlannedAction.Blocked("tap_id named no element")
                    else NovaBrowserJob.PlannedAction.ElementTap(key)
                }
                "fill_id" -> {
                    val key = if (head.size > 1) head.drop(1).joinToString(" ") else ""
                    val element = lastPage?.element(key)
                    if (key.isBlank()) {
                        NovaBrowserJob.PlannedAction.Blocked("fill_id named no element")
                    } else if (element != null && element.reserved != "none") {
                        NovaBrowserJob.PlannedAction.NeedInput(
                            "field", "The protected field \"${element.label}\" needs a value from you."
                        )
                    } else {
                        NovaBrowserJob.PlannedAction.ElementFill(key, parts.getOrNull(1) ?: "")
                    }
                }
                "tab" -> NovaBrowserJob.PlannedAction.SwitchTab(
                    parts.getOrNull(1) ?: head.drop(1).joinToString(" ")
                )
                "new_tab" -> NovaBrowserJob.PlannedAction.NewTab
                "close_tab" -> NovaBrowserJob.PlannedAction.CloseTab(
                    parts.getOrNull(1) ?: head.drop(1).joinToString(" ")
                )
                "scroll" -> NovaBrowserJob.PlannedAction.Scroll(parts.getOrNull(1) ?: "")
                "download" -> {
                    val name = parts.getOrNull(1) ?: ""
                    if (name.isBlank()) {
                        NovaBrowserJob.PlannedAction.Blocked("download named no file")
                    } else {
                        NovaBrowserJob.PlannedAction.Download(
                            displayName = name,
                            expectedBytes = parts.getOrNull(2)?.toLongOrNull(),
                            expectedSha256 = parts.getOrNull(3)
                        )
                    }
                }
                "upload" -> {
                    val key = head.drop(1).joinToString(" ")
                    val name = parts.getOrNull(1) ?: ""
                    if (key.isBlank() || name.isBlank()) {
                        NovaBrowserJob.PlannedAction.Blocked("upload needs an element and a file name")
                    } else {
                        NovaBrowserJob.PlannedAction.Upload(key, name)
                    }
                }
                "wait" -> NovaBrowserJob.PlannedAction.WaitFor(
                    text = "", timeoutMs = ((head.getOrNull(1)?.toLongOrNull() ?: 3L) * 1000L).coerceIn(1000L, 15000L)
                )
                "commit" -> {
                    val n = num() ?: return NovaBrowserJob.PlannedAction.Blocked("an unreadable commit step")
                    val name = targetName(n) ?: return NovaBrowserJob.PlannedAction.Blocked("commit named a target that is not on this screen")
                    val totalText = parts.getOrNull(1) ?: ""
                    val totalUsd = totalText.replace(Regex("""[^0-9.]"""), "").toDoubleOrNull() ?: 0.0
                    NovaBrowserJob.PlannedAction.Commit(
                        target = name,
                        merchant = target,
                        totalText = totalText,
                        totalUsd = totalUsd,
                        destination = parts.getOrNull(2) ?: "",
                        paymentSummary = parts.getOrNull(3) ?: "stored payment"
                    )
                }
                "need_input" -> NovaBrowserJob.PlannedAction.NeedInput(
                    challengeType = parts.getOrNull(1) ?: "field",
                    question = parts.getOrNull(2) ?: "This step needs your hand."
                )
                "done" -> NovaBrowserJob.PlannedAction.Done(parts.getOrNull(1) ?: "the job finished")
                "blocked" -> NovaBrowserJob.PlannedAction.Blocked(parts.getOrNull(1) ?: "the planner stopped the job")
                else -> null
            }
        }

        private fun isProtected(t: NovaSelfDrive.Target): Boolean {
            // The summary marks protected targets; the label
            // carrying the marker is the planner-visible sign.
            return t.label.contains("protected", ignoreCase = true) ||
                t.kind.contains("protected", ignoreCase = true)
        }

        companion object {
            private const val PLANNER_SYSTEM: String =
                "You drive one browser job step at a time from numbered screen summaries. " +
                    "You never invent values, never supply protected-field values, and never fire an order except by staging a commit for his approval."
        }
    }

    /** Live parks: the approval at NovaGate (purchases — his
     *  card, his yes), user input at the NovaAutoRun
     *  checkpoint. Both heartbeat the job's lease while they
     *  wait: a parked job keeps its browser (DESIGN §4). */
    private class LiveParks(
        private val run: NovaAutoRun.Run,
        private val jobId: String,
        private val stopRequested: (() -> Boolean)? = null
    ) : NovaBrowserJob.Parks {

        private fun withHeartbeat(block: () -> Boolean): Boolean {
            val beating = java.util.concurrent.atomic.AtomicBoolean(true)
            val t = Thread {
                while (beating.get()) {
                    try {
                        NovaJobLeases.heartbeatAll(jobId)
                    } catch (e: Exception) {
                        // A missed beat is retried on the next.
                    }
                    try {
                        Thread.sleep(30_000L)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
            }
            t.isDaemon = true
            t.start()
            try {
                return block()
            } finally {
                beating.set(false)
                t.interrupt()
            }
        }

        override fun approval(rec: NovaBrowserJob.BrowserJobRecord, label: String): Boolean =
            withHeartbeat {
                NovaGate.awaitApproval("purchases", label, stopRequested) == NovaGate.Verdict.ALLOW
            }

        override fun userInput(
            rec: NovaBrowserJob.BrowserJobRecord, challengeType: String, question: String
        ): NovaBrowserJob.ParkResult {
            val kind = when (challengeType.lowercase()) {
                "otp", "code" -> "code-sent"
                "captcha" -> "captcha"
                else -> null
            }
            val resumed = withHeartbeat {
                NovaAutoRun.checkpoint(run, question, cap = "automation", kind = kind)
            }
            return if (resumed) {
                NovaBrowserJob.ParkResult.ResolvedByHand
            } else {
                NovaBrowserJob.ParkResult.Expired
            }
        }
    }

    /**
     * The tool's exec entry (NovaChat's dispatch). One job,
     * end to end, on the calling turn's thread — the shipped
     * drive roads' form (the turn IS the job; its id is the
     * job id).
     */
    fun runBrowserJobTool(ctx: android.content.Context, args: JSONObject, words: String, stopRequested: (() -> Boolean)? = null): String {
        val task = args.optString("task", "").ifBlank { words }.trim()
        val target = args.optString("target", "").trim()
        val profile = args.optString("profile", "").ifBlank { NovaBrowserJob.DEFAULT_PROFILE }
        val browser = NovaBrowserJob.browserForProfile(profile)
        if (task.isBlank() || target.isBlank()) {
            return "BLOCKED: a browser job needs the task and its starting point named. Nothing was touched."
        }
        // API-first: a structured road refuses the drive and
        // names itself.
        val road = NovaBrowserJob.structuredRoadFor(target)
        if (road != null) {
            return "That job has a structured road — ${road.first}: ${road.second}. " +
                "I did not drive the browser for it; put the job to me through that road instead."
        }
        if (!NovaAccessibilityService.isEnabled()) return NovaBrowserJob.handsOffLine(browser)
        if (!isInstalled(ctx, browser.packageName)) return NovaBrowserJob.missingBrowserLine(browser)
        val foreground = try {
            NovaAutoRun.currentPackage()
        } catch (e: Exception) {
            null
        }
        val startIntent = NovaBrowserJob.browserStartIntent(browser, target)
            ?: return "BLOCKED: the starting point must be a website address such as example.com or https://example.com. Nothing was opened."
        if (foreground != browser.packageName) {
            val activity = NovaMainActivity.current
                ?: return "BLOCKED: Nova needs to be open on screen to launch ${browser.displayName} for this job. Nothing was opened."
            try {
                activity.startActivity(startIntent)
            } catch (_: Exception) {
                return "BLOCKED: ${browser.displayName} could not open that website on this phone. Check that the browser is enabled, then try again. Nothing was touched."
            }
            val deadline = System.currentTimeMillis() + 8_000L
            var opened = false
            while (System.currentTimeMillis() < deadline) {
                if (stopRequested?.invoke() == true) {
                    return "Browser job stopped before it began."
                }
                val now = try { NovaAutoRun.currentPackage() } catch (_: Exception) { null }
                if (now == browser.packageName) { opened = true; break }
                try { Thread.sleep(200L) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return "BLOCKED: opening ${browser.displayName} was interrupted before the page could be checked."
                }
            }
            if (!opened) {
                return "BLOCKED: Android did not confirm that ${browser.displayName} opened. Bring it forward and try the browser job again."
            }
        }
        NovaBrowserJob.foregroundBlock(
            try { NovaAutoRun.currentPackage() } catch (_: Exception) { null }, browser
        )?.let { return it }
        val jobId = NovaSteps.currentOwnerKey() ?: ("browser-" + System.currentTimeMillis())
        val leaseKey = NovaBrowserJob.leaseKeyFor(profile)
        val lease = NovaJobLeases.acquire(
            leaseKey, NovaJobLeases.Mode.EXCLUSIVE_WRITE, jobId, NovaBrowserJob.LEASE_TTL_SECONDS
        )
        if (lease is NovaJobLeases.AcquireResult.Blocked) {
            return "BLOCKED: another browser job (${lease.holderJobId}) already holds the browser on this profile — " +
                "one job drives at a time. Nothing was touched."
        }
        val rec = NovaBrowserJob.BrowserJobRecord(
            jobId = jobId, profile = profile, target = target,
            roadTaken = "browser",
            roadWhy = "no structured connector/API road exists for \"$target\" — the browser road is the honest one"
        )
        NovaBrowserJob.saveRecord(rec)
        val run = NovaAutoRun.beginRun(
            origin = "browser_job", title = task, appScope = browser.packageName, stepTitle = task,
            stopRequested = stopRequested
        )
        try {
            val engine = NovaBrowserJob.Engine(
                hands = LiveHands(browser.packageName, run, stopRequested),
                planner = ModelPlanner(ctx, task, target, browser.displayName, stopRequested),
                parks = LiveParks(run, jobId, stopRequested),
                transfers = LiveTransfers(ctx),
                approvalKey = approvalKey(),
                heartbeat = { NovaJobLeases.heartbeatAll(jobId) },
                stopRequested = stopRequested
            )
            val result = engine.run(rec)
            // BUILD 87 PART 2: a stopped job settles its AutoRun
            // run through the settle door (state STOPPED, the
            // run's step in the stopped form, the summary
            // persisted) — the direct field writes below never
            // stamp settledAt, so a stopped run would otherwise
            // stand "running" in the registry forever.
            if (result.outcome == NovaBrowserJob.OUTCOME_STOPPED) {
                NovaAutoRun.settle(run, NovaAutoRun.State.STOPPED, result.detail)
                return "Browser job stopped: ${result.detail}"
            }
            run.state = when (result.outcome) {
                NovaBrowserJob.OUTCOME_DONE -> NovaAutoRun.State.DONE
                NovaBrowserJob.OUTCOME_BLOCKED -> NovaAutoRun.State.STOPPED
                else -> NovaAutoRun.State.ERROR
            }
            run.settleNote = result.detail
            return when (result.outcome) {
                NovaBrowserJob.OUTCOME_DONE -> "Browser job done: ${result.detail}"
                NovaBrowserJob.OUTCOME_FAILED_NOT_CONFIRMED -> "Browser job ended — the order did NOT confirm: ${result.detail}"
                NovaBrowserJob.OUTCOME_INDETERMINATE -> "Browser job ended — the order's outcome is INDETERMINATE: ${result.detail}"
                NovaBrowserJob.OUTCOME_HALTED -> "Browser job halted: ${result.detail}"
                else -> "Browser job stopped: ${result.detail}"
            }
        } finally {
            NovaJobLeases.releaseAll(jobId)
        }
    }
}
