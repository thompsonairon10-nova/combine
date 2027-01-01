package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * NovaLoop — the unified loop's harness machinery (the unified
 * loop build, owner charter 2026-11-21 "Build it all"; design of
 * record: ~/workspace/nova-unified-loop/UNIFIED-LOOP.md).
 *
 * WHAT IT IS. One loop governs every coding and debugging turn —
 * ingest → attend/reason → emit text or a tool call → pause for
 * the tool output → resume → terminate. Nothing here is a second
 * loop: NovaChat's shipped round loop stays the loop. This file
 * carries the seven harness beats the design adds around it,
 * each a pure seam in the house mould (NovaTurnWall —
 * the fixture drives the pure functions directly):
 *
 *  (a) SEND CLASSIFICATION — a send (an upload, or a link with
 *      no work word) enters read-only: she reads it and reports,
 *      and work tools cannot fire on it. Tools fire on a send
 *      only when a work word lifts it. This classification is
 *      the named carrier of the removed mode gate's old job:
 *      a send is read-only until a work word, and that sorting
 *      is what keeps talk from becoming work — there is no
 *      mode to flip (owner rider, 2026-11-21).
 *  (b) THE PER-STEP DOOR — a tool whose call already repeated
 *      with the same result this turn is closed for the rest of
 *      the turn, mechanically, at the same funnel.
 *  (c) BOUNDED OBSERVATIONS — a tool result over the bound
 *      enters the model's context as head + fold line + tail;
 *      the full result is already captured whole in the tool
 *      record (NovaToolRecord, capture-before-append stands),
 *      so raw bulk has no road into the context or the chat.
 *  (d) TERMINATE CAPS — beside the shipped 8-round cap and
 *      300 s deadline: a step cap, and the no-progress stop
 *      (same call, same result = the loop is standing in a
 *      state it has already visited).
 *  (e) A SNAPSHOT AFTER EVERY STEP — a hash/reference record
 *      (step, round, message lengths, hashes), journalled by
 *      the wiring. Never a copy of messages or payload: her
 *      world is files and a 1.16 GiB payload, so loop snapshots
 *      record hashes and references. DISTINCT from the vc97
 *      store/files snapshots (NovaSnapshots) — different grain,
 *      different road.
 *  (f) ROLLBACK REWINDS THE MODEL TOO — a repeat rewinds the
 *      turn's message array to before the repeated call was
 *      first taken and truncates the later snapshots with it,
 *      so the model's context is the rolled-back state, not
 *      just the files'. The rewind discards the repeated step
 *      from her reasoning; it does not pretend to un-write a
 *      file or un-send a send (real-world effects are gated
 *      upstream by the ingest send classification and NovaGate
 *      approvals; file restore stays the vc97/vc96 road).
 *      Budgeted: at most [MAX_REWINDS] rewinds per turn —
 *      rewinding cannot
 *      become its own loop.
 *  (g) THE CODE-SIDE CLAIM CHECK — the turn's executed calls
 *      are recorded as outcomes (ran / failed / refused), and
 *      her closing completion claims are checked against that
 *      record in code at the settle seam. No model call checks
 *      her claims; the record does.
 *
 * WHAT IT MUST NOT TOUCH (the freeze-line non-goals): the
 * vc140 door valve and the vc108 Leg-4 advertised-set valve
 * (the advertised array stays the valve's business — these
 * doors refuse at the funnel), the wall/pivot seam (it reads
 * the full result before the append, as shipped), and
 * NovaEgm (its legs stand; the loop's findings JOIN them at
 * the settle, they do not replace them). The Plan/Build mode
 * gate is REMOVED (owner, 2026-11-21 — she works in one
 * mode): the loop's per-step gating stands on (a) the ingest
 * send classification above, now the named carrier of the
 * gate's old job, and (b) the shipped vc140 door valve alone.
 */
object NovaLoop {

    /** One turn's exact-query search guard. A repeated query is
     *  refused before network dispatch; only its first refusal
     *  gets a visible step, so a model that keeps asking the same
     *  question cannot flood the work feed. Different queries
     *  remain available. */
    class SearchQueryGuard {
        enum class Decision { NEW_QUERY, REPEAT_FIRST_NOTICE, REPEAT_SILENT }

        private val attempted = HashSet<String>()
        private val noticed = HashSet<String>()

        @Synchronized
        fun claim(query: String): Decision {
            val key = query.trim().lowercase().replace(Regex("\\s+"), " ")
            if (key.isEmpty() || attempted.add(key)) return Decision.NEW_QUERY
            return if (noticed.add(key)) Decision.REPEAT_FIRST_NOTICE else Decision.REPEAT_SILENT
        }
    }

    /** Marker kept at the tool boundary so the step engine does
     *  not invent a second row for a search that never ran. */
    const val REPEATED_SEARCH_REFUSAL_PREFIX = "web_search refused: this query was already searched"

    fun isRepeatedSearchRefusal(result: String): Boolean =
        result.startsWith(REPEATED_SEARCH_REFUSAL_PREFIX)

    /** One turn's exact-URL page-read guard — the web_fetch
     *  twin of [SearchQueryGuard]. A page already read in this
     *  turn is refused before another request is sent (its
     *  content already stands in the turn for reuse, and a page
     *  that could not be read — JavaScript-only, unreachable —
     *  would only fail the same way again); only the first
     *  refusal gets a visible step, later identical retries
     *  stay invisible. A different URL remains available. */
    class ReadUrlGuard {
        enum class Decision { NEW_URL, REPEAT_FIRST_NOTICE, REPEAT_SILENT }

        private val attempted = HashSet<String>()
        private val noticed = HashSet<String>()

        @Synchronized
        fun claim(url: String): Decision {
            val key = url.trim().lowercase().trimEnd('/')
            if (key.isEmpty() || attempted.add(key)) return Decision.NEW_URL
            return if (noticed.add(key)) Decision.REPEAT_FIRST_NOTICE else Decision.REPEAT_SILENT
        }
    }

    /** Marker kept at the tool boundary so the step engine does
     *  not invent a second row for a page read that never ran. */
    const val REPEATED_FETCH_REFUSAL_PREFIX = "web_fetch refused: this page was already read in this turn"

    fun isRepeatedFetchRefusal(result: String): Boolean =
        result.startsWith(REPEATED_FETCH_REFUSAL_PREFIX)

    /** One turn's trail of the HOSTS her searches actually
     *  returned, in order. [noteSearch] records one settled
     *  search's result hosts and answers whether that search
     *  brought back ONLY sources already in hand from earlier
     *  searches of this same turn — the same-source-again
     *  event the progress summary names and the search branch
     *  answers with its stop note. A search returning even one
     *  new host is never an all-repeat. */
    class SearchSourceTrail {
        private val seenHosts = LinkedHashSet<String>()
        private var searches = 0

        @Synchronized
        fun noteSearch(hosts: List<String>): Boolean {
            val fresh = hosts.map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }.distinct()
            val allRepeat = searches > 0 && fresh.isNotEmpty() &&
                fresh.all { it in seenHosts }
            seenHosts.addAll(fresh)
            searches++
            return allRepeat
        }
    }

    // ---------- (a) send classification ----------

    /** What a turn began as: an ordinary WORK turn, or a SEND
     *  (an upload or a link with no work word) that is
     *  read-only until a work word lifts it. */
    enum class SendClass { WORK, SEND_READ_ONLY }

    /** The closed work-word list: a send carrying any of these
     *  (word-boundary, case-insensitive) is a work order, not a
     *  send to merely read. Closed on purpose — a word not on
     *  this list never lifts a send. */
    val WORK_WORDS: Set<String> = setOf(
        "build", "fix", "change", "edit", "create", "install", "setup",
        "run", "send", "delete", "remove", "write", "update", "add",
        "make", "generate", "post", "publish", "move", "copy", "rename",
        "convert", "deploy", "implement", "code", "patch", "debug",
        "refactor", "test"
    )

    private val URL_RE = Regex("""https?://\S+""")
    private val BARE_DOMAIN_RE =
        Regex("""^(www\.)?[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(/\S*)?$""")

    /** True when [text] carries a link: an http(s) URL anywhere,
     *  or a whole message that is just a bare domain / path. */
    fun carriesLink(text: String): Boolean {
        val t = text.trim()
        if (URL_RE.containsMatchIn(t)) return true
        return BARE_DOMAIN_RE.matches(t)
    }

    /** True when [text] carries a work word from the closed
     *  list ("set up" counts as its phrase form). */
    fun carriesWorkWord(text: String): Boolean {
        val low = " " + text.lowercase() + " "
        if (low.contains(" set up ")) return true
        for (w in WORK_WORDS) {
            if (Regex("""(?<![a-z])$w(?![a-z])""").containsMatchIn(low)) return true
        }
        return false
    }

    /**
     * THE PURE CLASSIFIER. Machine sends are jobs (authored
     * work) — always WORK. An owner send is SEND_READ_ONLY iff
     * something was sent (an attachment rides, or the text
     * carries a link) AND no work word lifts it. No attachment
     * and no link → WORK: ordinary conversation is never
     * classified as a send.
     */
    fun classifySend(text: String, hasAttachment: Boolean, machine: Boolean): SendClass {
        if (machine) return SendClass.WORK
        val sent = hasAttachment || carriesLink(text)
        if (!sent) return SendClass.WORK
        return if (carriesWorkWord(text)) SendClass.WORK else SendClass.SEND_READ_ONLY
    }

    /** The reading tools: the only tools that may run on a
     *  read-only send turn — they fetch and read, they change
     *  nothing outside the conversation. */
    val READ_TOOLS: Set<String> = setOf(
        "web_search", "web_fetch", // reading the web, incl. the sent link itself
        "device_files", // read actions only exist
        "contacts", // search / list only exist
        "download_file", // brings information back; it cannot install
        "speak", // a spoken answer is an answer
        // SISTER SET Lane B (2026-11-29): the MCP client's
        // two reads and the marketplace search fetch and
        // read, and change nothing outside the conversation
        // — this set's own rule. call_mcp_tool is NOT here:
        // a server's tool can change things on its side.
        "list_resources", "read_resource", "search_marketplace"
    )

    /** The send refusal: a mechanical non-execution whose
     *  reason reaches the brain as the call's result (the
     *  mechanical refusal's shape — the don't-retry clause is
     *  load-bearing). Starts "Not run —" so [outcomeOk] reads
     *  it as a refusal. */
    const val SEND_REFUSAL_TEXT: String =
        "Not run — this turn began with a send (an upload or a link sent with no " +
            "work word), so it is read-only: read what was sent and report on it; " +
            "work tools don't fire on a send. The reading tools stay open. " +
            "Don't retry this call. If the owner wants work done on it, he can " +
            "say the work word (fix it, build it, change it)."

    /** The send door at the funnel: the refusal when this
     *  turn is a read-only send and [toolName] (aliases
     *  resolved here first, as the funnel resolves
     *  them) is not a reading tool; null when the call may
     *  proceed. */
    fun sendRefusalFor(sendClass: SendClass, toolName: String): String? {
        if (sendClass != SendClass.SEND_READ_ONLY) return null
        return if (NovaBrains.resolveToolName(toolName) in READ_TOOLS) null else SEND_REFUSAL_TEXT
    }

    /** The code-attached note a read-only send's turn carries
     *  in its (turn-local) messages — the STEER annotation's
     *  mould. The stored transcript never carries it. */
    const val SEND_NOTE: String =
        "[SEND — attached by code, not a new conversation: this turn began " +
            "with an upload or a link the owner sent without a work word. Read " +
            "what was sent and report on it. Work tools are closed on a send; " +
            "if the owner wants work done on it, he will say the work word.]"

    // ---------- (b) the per-step door ----------

    /** The door-closed refusal for [name]: the call already
     *  repeated with the same result this turn, so the tool is
     *  closed for the rest of the turn. Starts "Not run —" so
     *  [outcomeOk] reads it as a refusal. */
    fun doorClosedText(name: String): String =
        "Not run — $name is closed for the rest of this turn: it already " +
            "returned the same result for the same call in this turn, and " +
            "repeating it would not move the work forward. Don't retry this " +
            "call; choose a different action."

    /** The per-step door at the funnel: the refusal when
     *  [toolName] (resolved) stands in the turn's closed set;
     *  null when it may proceed. */
    fun doorRefusalFor(closed: Set<String>, toolName: String): String? {
        val resolved = NovaBrains.resolveToolName(toolName)
        return if (resolved in closed) doorClosedText(resolved) else null
    }

    /** The step's door set as a pure derivation: what was
     *  advertised, minus what the loop has closed. (The
     *  advertised array itself stays the valve's business;
     *  this states the set the funnel will honour.) */
    fun offeredNames(sent: Set<String>, closed: Set<String>): Set<String> =
        sent - closed

    // ---------- (c) bounded observations ----------

    /** The observation bound: a result at or under this rides
     *  into the model's context whole, as before. */
    const val OBSERVATION_LIMIT: Int = 4000
    const val OBSERVATION_HEAD: Int = 2400
    const val OBSERVATION_TAIL: Int = 800

    /** SHA-256 hex of [text] — the hash every loop record
     *  carries (state, results, goals). */
    fun sha256Hex(text: String): String = try {
        NovaSkills.sha256Hex(text)
    } catch (e: Exception) {
        "?"
    }

    /**
     * The form in which a tool result enters the model's
     * context. At or under the bound: [resultText] verbatim.
     * Over it: head + the fold line (the folded count, the
     * result's hash, the tool-record pointer in the house
     * form — NovaChat.toolResultPointer) + tail. The full
     * result is already in the tool record by the time this
     * runs (capture-before-append stands); this bounds only
     * the copy the model attends to.
     */
    fun observationFor(name: String, resultText: String, chatId: String, toolCallId: String): String {
        if (resultText.length <= OBSERVATION_LIMIT) return resultText
        val pointer = NovaChat.toolResultPointer(name, chatId, toolCallId, resultText)
        val folded = resultText.length - OBSERVATION_HEAD - OBSERVATION_TAIL
        val foldLine = "[Tool result folded — $name's result was ${resultText.length} characters; " +
            "$folded characters folded here. Result sha256:${sha256Hex(resultText).take(16)}. " +
            "Full output: $pointer.]"
        return resultText.substring(0, OBSERVATION_HEAD) + "\n" + foldLine + "\n" +
            resultText.substring(resultText.length - OBSERVATION_TAIL)
    }

    // ---------- (d) + (e) + (f) the guard ----------

    /** Checkpoint interval. The deadline still applies across all segments. */
    const val MAX_STEPS: Int = 32

    /** The rewind budget: at most this many context rewinds in
     *  one turn, so rewinding cannot become its own loop. */
    const val MAX_REWINDS: Int = 2

    /** The canonical form of a call's arguments: JSON with
     *  object keys sorted at every depth, so the same call
     *  hashes the same however the model ordered the keys.
     *  Unparseable args hash as their raw text. */
    fun canonicalArgs(argsJson: String): String {
        val parsed = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            return argsJson
        }
        val sb = StringBuilder()
        writeCanonical(parsed, sb)
        return sb.toString()
    }

    private fun writeCanonical(value: Any?, sb: StringBuilder) {
        when (value) {
            is JSONObject -> {
                sb.append('{')
                val keys = mutableListOf<String>()
                val it = value.keys()
                while (it.hasNext()) keys.add(it.next())
                keys.sort()
                var first = true
                for (k in keys) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(JSONObject.quote(k)).append(':')
                    writeCanonical(value.opt(k), sb)
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) sb.append(',')
                    writeCanonical(value.opt(i), sb)
                }
                sb.append(']')
            }
            is String -> sb.append(JSONObject.quote(value))
            null, JSONObject.NULL -> sb.append("null")
            else -> sb.append(value.toString())
        }
    }

    /** A call's identity: its resolved name + canonical args. */
    fun callKey(name: String, argsJson: String): String =
        sha256Hex(NovaBrains.resolveToolName(name) + "\n" + canonicalArgs(argsJson))

    /** The state the loop stands in after a step: the call
     *  that was made + the result it returned. The same state
     *  hash twice = a state already visited = no progress. */
    fun stateHash(callKey: String, resultHash: String): String =
        sha256Hex(callKey + "\n" + resultHash)

    /**
     * The per-turn guard: the step snapshots, the no-progress
     * rule, the rewind budget, the step cap. Pure state — the
     * wiring (NovaChat) performs the journal writes, the
     * message truncation and the settle; the guard decides.
     * One guard per turn, held on the turn's context.
     *
     * Snapshot form: hashes and message lengths only. The
     * snapshot list's index IS the step number (step 0 is the
     * loop's entry, before any call).
     */
    class Guard(val goalDigest: String) {

        /** One step's record. [msgsLengthBefore] is the turn's
         *  message count before this step's tool entry landed —
         *  the length a rewind to before this step truncates
         *  to. Step 0 carries the goal digest and empty hashes. */
        data class StepSnapshot(
            val step: Int,
            val round: Int,
            val msgsLengthBefore: Int,
            val msgsLengthAfter: Int,
            val callKey: String,
            val resultHash: String,
            val stateHash: String
        )

        /** What noting a step decided. */
        sealed class Verdict {
            object Continue : Verdict()
            /** A repeat: rewind to before [targetStep] (the
             *  step that first produced this state) and close
             *  [toolName] for the rest of the turn. */
            data class Rewind(val targetStep: Int, val toolName: String) : Verdict()
            /** A repeat with the rewind budget spent: the turn
             *  stops, naming [toolName]. */
            data class Stop(val toolName: String) : Verdict()
        }

        private val snapshotList = mutableListOf<StepSnapshot>()
        private val seenStates = mutableMapOf<String, Int>()
        private val repeatedAt = mutableMapOf<String, Int>()

        // Preserve the actual history. Retire just the duplicate until evidence advances.
        fun retainCheckpoint(step: Int) {
            val original = snapshotList.first { it.step == step }
            repeatedAt[original.callKey] = recovery.progressCount
            rewindsSpent++
        }

        fun repeatClosed(name: String, argsJson: String): Boolean =
            repeatedAt[callKey(name, argsJson)] == recovery.progressCount

        /** §LOOP-RECOVERY (vc216 amendment 2): the turn's
         *  progress-based recovery record — per-(tool, target)
         *  failure streaks measured against the WORLD's
         *  footprint, the closed approaches, and the turn's
         *  one recovery pivot (NovaLoopRecovery). Held here
         *  so it is born and dies with the turn by
         *  construction. Deliberately OUTSIDE [rollbackTo]:
         *  a rewind discards reasoning, but the attempts
         *  happened in the world, and un-seeing them would
         *  let a rewind launder a streak (RP-216-L5). */
        val recovery: NovaLoopRecovery.Tracker = NovaLoopRecovery.Tracker()
        private val verifiedFiles = mutableSetOf<String>()
        private val commandResults = mutableMapOf<String, Boolean>()

        fun recordShell(command: String, result: String) {
            if (command.isBlank()) return
            val head = result.lineSequence().firstOrNull()?.trim()
            commandResults[sha256Hex(command.trim())] = head == "Shell command finished — exit 0."
        }

        fun taskProven(ask: String): Boolean {
            if (deliveryProven(ask)) return true
            val requested = Regex("""(?i)(?:please +)?(?:run|execute) +(.+)""")
                .matchEntire(ask.trim())?.groupValues?.get(1) ?: return false
            return commandResults[sha256Hex(requested)] == true
        }
        fun recordDelivery(name: String, bytes: Long, digest: String, location: String) {
            if (bytes > 0 && digest.matches(Regex("[0-9a-fA-F]{64}")) && location.isNotBlank()) {
                verifiedFiles.add(name)
            }
        }
        // A delivery receipt proves delivery only. Never infer a complete build,
        // signature verification, installation or test run from an unrelated file.
        fun deliveryProven(ask: String): Boolean {
            val request = Regex("""(?i)(?:please +)?(?:deliver|save|send) +(?:me +)?([a-z0-9_.-]+[.][a-z0-9]+)(?: +to +(?:my +)?downloads)?[.!]?""")
            val name = request.matchEntire(ask.trim())?.groupValues?.get(1) ?: return false
            return name in verifiedFiles
        }

        /** Steps executed this turn (calls noted; step 0 is
         *  not a call). */
        var stepsTaken: Int = 0
            private set

        /** Rewinds spent this turn, against [MAX_REWINDS]. */
        var rewindsSpent: Int = 0
            private set

        /** The snapshots, in step order (index == step). */
        fun snapshots(): List<StepSnapshot> = snapshotList.toList()

        /** Record step 0 at loop entry: the state before any
         *  call — the goal digest + the message count the loop
         *  starts from. Called once, by the wiring. */
        fun begin(msgsLength: Int) {
            if (snapshotList.isNotEmpty()) return
            snapshotList.add(
                StepSnapshot(
                    step = 0, round = 0,
                    msgsLengthBefore = msgsLength, msgsLengthAfter = msgsLength,
                    callKey = "", resultHash = "", stateHash = goalDigest
                )
            )
        }

        private var checkpointStep = 0
        private var checkpointEvidence = 0

        fun capReached(): Boolean = stepsTaken - checkpointStep >= MAX_STEPS

        // Called before the pending call. Keep all snapshots, recovery state,
        // current messages and the original deadline across a rollover.
        fun advanceSegment(): Boolean {
            val evidence = recovery.progressCount
            if (!capReached() || evidence <= checkpointEvidence) return false
            checkpointStep = stepsTaken
            checkpointEvidence = evidence
            return true
        }

        /**
         * Note one executed step and decide. On Continue the
         * step's snapshot is recorded. On Rewind nothing is
         * recorded — the wiring calls [rollbackTo] with the
         * verdict's target step, truncates the messages, and
         * drops the round's remaining calls. On Stop the
         * wiring settles the turn.
         */
        fun noteStep(
            round: Int,
            msgsLengthBefore: Int,
            msgsLengthAfter: Int,
            name: String,
            argsJson: String,
            resultText: String
        ): Verdict {
            val ck = callKey(name, argsJson)
            val rh = sha256Hex(resultText)
            val sh = stateHash(ck, rh)
            val firstSeen = seenStates[sh]
            if (firstSeen != null) {
                return if (rewindsSpent < MAX_REWINDS) {
                    Verdict.Rewind(firstSeen, NovaBrains.resolveToolName(name))
                } else {
                    Verdict.Stop(NovaBrains.resolveToolName(name))
                }
            }
            val step = stepsTaken + 1
            snapshotList.add(
                StepSnapshot(step, round, msgsLengthBefore, msgsLengthAfter, ck, rh, sh)
            )
            seenStates[sh] = step
            stepsTaken = step
            return Verdict.Continue
        }

        /**
         * Roll the guard back to before [step]: later
         * snapshots are truncated with the state they recorded
         * (the wiring truncates the messages to the returned
         * length in the same motion — the model's context and
         * the guard's record rewind together, or the rewind is
         * theatre). Spends one rewind from the budget. Returns
         * the message length to truncate to, or null when
         * [step] names no recorded snapshot.
         */
        fun rollbackTo(step: Int): Int? {
            val target = snapshotList.firstOrNull { it.step == step } ?: return null
            val truncateTo = target.msgsLengthBefore
            while (snapshotList.size > step) snapshotList.removeAt(snapshotList.size - 1)
            seenStates.clear()
            for (s in snapshotList) {
                if (s.step > 0) seenStates[s.stateHash] = s.step
            }
            stepsTaken = maxOf(0, snapshotList.size - 1)
            rewindsSpent++
            return truncateTo
        }
    }

    /** The journal line for a recorded step (the wiring writes
     *  it under the "loop" kind): the step, its round, the
     *  tool, and the hashes that make the step provable. */
    fun stepJournalLine(snapshot: Guard.StepSnapshot, toolName: String): String =
        "Step ${snapshot.step} · round ${snapshot.round} · $toolName · " +
            "result sha256:${snapshot.resultHash.take(16)} · state sha256:${snapshot.stateHash.take(16)}"

    /** The code-attached observation a rewind leaves in the
     *  rewound conversation (the pivot directive's mould): the
     *  brain resumes from the rolled-back state and reads why. */
    fun rewindNote(toolName: String, targetStep: Int): String =
        "[LOOP — attached by code, not a new conversation: the $toolName call " +
            "just made returned the same result as step $targetStep of this " +
            "turn. Earlier results and diagnostics remain available. Inspect the failure " +
            "and choose a different action. The duplicate is closed until evidence changes.]"

    /** The no-progress stop line: the budget is spent and the
     *  loop is still circling, so the turn ends, naming the
     *  tool — never a generic cover line. */
    fun noProgressLine(toolName: String): String =
        "The same $toolName results kept recurring. I preserved the earlier work and diagnostics."

    fun stepCapLine(steps: Int): String =
        "After $steps calls, the latest $MAX_STEPS steps produced no new evidence. " +
            "The task is incomplete. Earlier results remain in the step history."

    // ---------- Episode 16 (the Cabinet build): the blank terminal ----------

    /** How many blank terminal replies one turn retries
     *  before it speaks instead. A terminal reply with no
     *  text and no calls is never a settle — that was the
     *  silent mid-diff halt: the model came back empty and
     *  the turn simply ended, no line, no reason, the live
     *  diff torn down with the turn. One retry (a fresh
     *  completion usually lands); a second blank names
     *  itself with [blankReplyLine]. */
    const val MAX_BLANK_RETRIES: Int = 1

    /** The blank-terminal decision, pure: "retry" while
     *  the turn still has rounds and the retry budget
     *  stands; "speak" otherwise — the turn then ends with
     *  the named line, never in silence. [blankTerminals]
     *  counts this turn's blank terminals INCLUDING the
     *  one being decided. */
    fun blankTerminalAction(blankTerminals: Int, roundsLeft: Boolean): String =
        if (roundsLeft && blankTerminals <= MAX_BLANK_RETRIES) "retry" else "speak"

    /** The blank-terminal stop line: what happened, in
     *  plain words, with the next step — the reason every
     *  stop on this road owes him. */
    fun blankReplyLine(): String =
        "Stopped — the model came back empty on that round, with no answer and no next step to run, " +
            "and it came back empty again when I asked once more. What the steps already did stands " +
            "in the record above — say the word and I'll pick the job up from there."

    // ---------- (g) the code-side claim check ----------

    /** One executed call's outcome, as the loop recorded it:
     *  the tool that ran and whether its result reads as
     *  success (not a wall, not a failure, not a refusal). */
    data class ToolOutcome(val name: String, val ok: Boolean)

    /** Whether a tool result reads as success: not a
     *  capability wall (NovaTurnWall's read), not a mechanical
     *  refusal (the "Not run —" / "Not done —" family — the
     *  send and door refusals all speak that way),
     *  and not the unknown-tool refusal. */
    fun outcomeOk(resultText: String): Boolean {
        // Structured execution state (JSON command results) decides first: only
        // the process outcome (status/exit code) says success — output text,
        // including an individual TAP "ok N" line, never does.
        NovaToolStatus.read(resultText)?.let { return it.state == NovaToolStatus.State.SUCCESS }
        val head = resultText.trimStart()
        if (head.startsWith("Shell command failed") || head.startsWith("Shell command was killed") ||
            head.startsWith("Shell command is still running") || head.startsWith("Error") ||
            head.startsWith("Failed") || head.startsWith("BLOCKED:") || head.startsWith("Loop harness")) return false
        if (NovaTurnWall.kindFor(resultText) != null) return false
        if (resultText.startsWith("Not run —")) return false
        if (resultText.startsWith("Not done —")) return false
        if (resultText.startsWith("Unknown tool:")) return false
        return true
    }

    /** The completion verbs of the claim check — the NovaEgm
     *  output check's family, so both checks speak of the same
     *  claims. */
    val COMPLETION_VERBS: List<String> = listOf(
        "built", "tested", "installed", "delivered", "sent", "saved", "created",
        "finished", "completed", "fixed", "shipped", "deployed"
    )

    private val CLAIM_RE = Regex(
        """\bI(?:’ve|'ve)?\s+(?:have\s+)?(""" +
            COMPLETION_VERBS.joinToString("|") + """)\b""",
        RegexOption.IGNORE_CASE
    )

    /** The first first-person completion claim's verb in
     *  [text], or null when the text claims no completion. */
    fun completionClaimVerb(text: String): String? =
        CLAIM_RE.find(text)?.groupValues?.get(1)?.lowercase()

    /**
     * THE PURE CLAIM CHECK. Findings (in the NovaEgm findings'
     * form — plain fragments the settle machinery journals and
     * records) when the answer claims a completion the turn's
     * tool record does not carry:
     *  - a claim with NO tool outcome this turn — nothing ran;
     *  - a claim where EVERY outcome failed or was refused.
     * A claim beside at least one successful outcome draws no
     * loop finding (what the successful tool actually did is
     * the brain's to narrate; NovaEgm's own legs stand as they
     * are). No outcomes and no claim → no findings.
     */
    fun claimFindings(answerText: String, outcomes: List<ToolOutcome>): List<String> {
        val verb = completionClaimVerb(answerText) ?: return emptyList()
        if (outcomes.isEmpty()) {
            return listOf(
                "the output claims a completion (\"$verb\") with no tool record " +
                    "in this turn — no tool ran, so the claim has nothing behind it"
            )
        }
        if (outcomes.none { it.ok }) {
            val names = outcomes.map { it.name }.distinct().joinToString(", ")
            return listOf(
                "the output claims a completion (\"$verb\") but every tool call " +
                    "in this turn failed or was refused ($names)"
            )
        }
        return emptyList()
    }
}
