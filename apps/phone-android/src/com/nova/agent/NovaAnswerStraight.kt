package com.nova.agent

/**
 * NovaAnswerStraight — ANSWER STRAIGHT, the TURN GATE
 * (owner's own text, 2026-11-22 10:34 EST, SUPERSEDING the
 * broader wording approved at 10:28 EST):
 *
 * TURN GATE (check before ANY file/memory/storage read):
 * DEFAULT: answer directly from general knowledge and
 * active chat context, without reading memory, past chats,
 * or phone storage.
 * SEARCH ONLY when at least one is true:
 *  1. The prompt references his files, projects, specs,
 *     history, or records (or asks about her own
 *     rules/config).
 *  2. The prompt asks for an exact or verbatim
 *     quote/passage from stored material.
 *  3. A direct answer requires private/local facts not in
 *     the prompt or active chat.
 * If none apply, do not search.
 *
 * The owner's three tightenings, as implemented:
 *  (a) "A quote" ≠ "an exact quote": general quotes or
 *      sayings take the default direct path; search is
 *      reserved for exact quotes/lines from her stored
 *      material, or when she is explicitly told to look
 *      it up.
 *  (b) Lookup depth is CAPPED: a triggered lookup is
 *      scoped to the specific source needed (the
 *      active/recent chat, or a targeted file/record) —
 *      the full memory → conversations → phone storage
 *      chain is NOT walked by default; it stands only as
 *      the widening order if the scoped source comes up
 *      empty.
 *  (c) "Your things" needs a CLEAR signal: casual words
 *      like "her", "she", or "the chat" in a general
 *      architecture or writing question do NOT trip a
 *      lookup unless he is actually asking about a
 *      specific system, repo, or record.
 *
 * [verdict] is the pure, deterministic seam (host-
 * testable): it reads the owner's words and returns the
 * turn's mode + scope. NovaChat appends [blockFor]'s block
 * to the turn's system text; NovaContext carries the
 * standing rule.
 */
object NovaAnswerStraight {

    enum class Mode { STRAIGHT, LOOKUP_OWNER, LOOKUP_QUOTE }

    /** Where a triggered lookup is scoped (tightening b). */
    enum class Scope { NONE, RECENT_CHAT, TARGETED_SOURCE, EXACT_RECORD }

    /** [unknownName] (memory build 52, the NAME RULE,
     *  owner 2026-11-22 19:15 EST): the name in his message
     *  that [unknownNameCandidate] flagged as unknown to
     *  her — a lookup trigger carried orthogonally to the
     *  mode/scope, so every existing mode pin stands. */
    data class Verdict(val mode: Mode, val scope: Scope, val unknownName: String? = null)

    /** Phrases that inherently ask for his recorded words
     *  (trigger 2 — exact recall of stored material). */
    private val RECORD_QUOTE_PHRASES = listOf(
        "what did i say", "what did you tell me", "what did you say to me",
        "my exact words", "quote me", "quote what i", "word for word what",
        "what were my words", "what i said", "read me back what",
        "exact words i", "verbatim what"
    )

    /** Exact-quote markers: a lookup only when anchored to
     *  stored material (tightening a) — a general quote or
     *  saying ("quote some Shakespeare") stays STRAIGHT. */
    private val QUOTE_MARKERS = listOf(
        "quote", "verbatim", "exact words", "exactly what", "word for word"
    )

    /** Anchors tying a quote ask to HIS stored material. */
    private val RECORD_ANCHORS = listOf(
        "i said", "you said", "you told", "i told", "we ",
        "last time", "earlier", "in my", "from my", "i wrote",
        "i asked", "my notes", "my records", "the record"
    )

    /** His-things nouns after "my " (trigger 1) — a closed
     *  list, so the signal is CLEAR (tightening c): a stray
     *  possessive over an ordinary noun does not trip it. */
    private val MY_NOUNS = listOf(
        "project", "app", "build", "file", "notes", "note", "record",
        "records", "memory", "memories", "code", "phone", "email",
        "calendar", "goal", "goals", "idea", "ideas", "chat", "chats",
        "message", "messages", "settings", "account", "wife",
        "schedule", "work", "business", "store", "tab", "tabs",
        "feed", "book", "linux", "source", "vault", "server",
        "domain", "key", "keys", "contacts", "photos", "wallet",
        "spec", "specs", "history"
    )

    /** Her own workings / rules / config (trigger 1). */
    private val HER_WORKINGS = listOf(
        "your build", "your code", "your settings", "your version",
        "your model", "your voice", "your memory", "your source",
        "your app", "your rules", "your rule", "your config",
        "your configuration", "your instructions", "your prompt",
        "your soul", "how are you built", "yourself", "your workings"
    )

    /** His history in the chats (trigger 1, scoped to the
     *  active/recent chat — tightening b). SPLIT by the
     *  defect-fix lane (owner order 2026-11-22 15:17 EST —
     *  defect 7 FIX 2, "a mention is not an ask"): the
     *  INTERROGATIVE forms ask about his history, so they
     *  fire unguarded as shipped; the STATED forms merely
     *  mention it, so they fire only when the message is
     *  ask-shaped (see [isAskShaped]). */
    private val HISTORY_INTERROGATIVE = listOf(
        "did i ", "did we ", "have i ", "what did i", "when did i",
        "remind me what i"
    )

    /** Stated-history forms (defect 7 FIX 2): mentions of
     *  past decisions/settings — a lookup only on an ask. */
    private val HISTORY_STATED = listOf(
        "last time i", "last time we", "i told you", "you told me",
        "we decided", "we set ", "i picked", "i chose", "i set ",
        "my last"
    )

    /** Imperative heads (defect 7 FIX 2): a message OPENING
     *  with one of these is an order — an explicit ask. A
     *  closed list in the house style; the first word only,
     *  word-boundaried by construction. */
    private val IMPERATIVE_HEADS = setOf(
        "check", "update", "verify", "find", "search", "show",
        "tell", "remind", "look", "read", "open", "fix",
        "build", "add", "remove", "change", "set", "make",
        "send", "install", "delete", "move", "copy",
        "download", "upload", "fetch", "start", "run"
    )

    /** Ask phrases (defect 7 FIX 2): their presence anywhere
     *  in the message makes it an explicit ask. Closed list,
     *  matched on the padded normalised text (word-boundary
     *  discipline, like the marker lists above). */
    private val ASK_PHRASES = listOf(
        "can you", "could you", "please", "tell me", "show me",
        "remind me", "check if", "see if", "look up",
        "look into", "find out", "i need you to", "i want you to"
    )

    /**
     * Whether [text] is ASK-SHAPED (defect 7 FIX 2, owner
     * order 2026-11-22 15:17 EST): a question (the shipped
     * [isQuestionLike]), an order (an imperative head as the
     * first word), or a message carrying an ask phrase. A
     * bare declarative — a listing, a status update, pasted
     * information — is NONE of these: a mention is not an
     * ask, and it trips no lookup on trigger 1's mention
     * sub-triggers. Pure, host-pinned (VcGroundingFixture
     * T-series).
     */
    fun isAskShaped(text: String): Boolean = isQuestionLike(text) || isOrderShaped(text)

    /**
     * THE SIX GATES, gate 3 — SORT (owner order 2026-11-22
     * 15:23 EST: Nova gets the same gate set the parent runs
     * under, as prompt rule AND code guardrails): how a
     * message that arrives WHILE a turn is running is sorted
     * before anything moves. STOP — a stop-class word (the
     * one recogniser, [NovaStopTrigger] — never restated
     * here); QUESTION — a question is answered as its own
     * turn, never folded into the running work and never
     * dropped — and a question about the running work itself
     * is answered in place, at once, from the live state
     * ([isAboutRunningWork] / [midRunStateAnswer], sharpening
     * freeze); BEND — anything else bends the running work
     * through the steer inbox. Blind fold-in does not exist:
     * NovaChat's busy-send branch routes on this verdict,
     * and the old "fold that into what I'm doing" road is
     * gone. Pure, host-pinned (VcGroundingFixture R-series).
     */
    enum class MidWorkSort { STOP, QUESTION, BEND }

    fun midWorkSort(text: String): MidWorkSort = when {
        NovaStopTrigger.match(text) == NovaStopTrigger.Result.STOP -> MidWorkSort.STOP
        isQuestionLike(text) -> MidWorkSort.QUESTION
        else -> MidWorkSort.BEND
    }

    /**
     * The QUESTION branch's own sub-sort (sharpening freeze,
     * 2026-11-22 — owner-reported on 50 the same day: while
     * she drove a Bluetooth job he asked "Why u taking sp
     * long" and got the canned fold line back as the whole
     * reply). A question ABOUT THE RUNNING WORK — why it's
     * taking time, what she's doing, whether it's done — is
     * answered NOW, in place, from the live state, and the
     * job is never disturbed and never queued behind itself.
     * Any other question keeps the shipped road: it waits as
     * its own turn at settle. Markers are the owner's own
     * shapes, misspellings included ("sp" for "so" is his).
     * Pure.
     */
    private val ABOUT_WORK_MARKERS = listOf(
        "taking so long", "taking sp long", "taking long", "so long",
        "how long", "how much longer", "still working", "still doing",
        "still on it", "what are you doing", "what's happening",
        "whats happening", "done yet", "finished yet", "are you done",
        "why is it taking", "why are you taking", "why u taking",
        "why so slow", "so slow", "what's going on", "whats going on",
        "what is going on", "are you stuck", "is it stuck", "you stuck"
    )

    fun isAboutRunningWork(text: String): Boolean {
        val t = text.lowercase().replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return false
        return ABOUT_WORK_MARKERS.any { t.contains(it) }
    }

    /**
     * The in-place answer to a mid-run question about the
     * work, composed ONLY from live state: the job he set
     * (his own words, clipped), what she is doing right now
     * (the running step's own tell, or its title), and how
     * long the job has been running. It claims nothing the
     * state doesn't carry, and it is a complete reply — the
     * fold acknowledgement never stands as the answer to a
     * question. Pure.
     */
    fun midRunStateAnswer(jobText: String, doingNow: String, elapsedMs: Long): String {
        val job = jobText.replace(Regex("\\s+"), " ").trim().take(90)
        val doing = doingNow.replace(Regex("\\s+"), " ").trim()
        val secs = (elapsedMs / 1000).coerceAtLeast(0)
        val elapsed = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else "${secs}s"
        val b = StringBuilder()
        b.append("Still on it")
        if (job.isNotEmpty()) b.append(" — the job you set: \"$job\"")
        b.append(".")
        if (doing.isNotEmpty()) b.append(" Right now: ").append(doing.removeSuffix(".")).append(".")
        b.append(" It's been running ").append(elapsed).append(" so far.")
        b.append(" Asking didn't change it or slow it — it keeps going exactly as it was, and I'll report the moment it lands.")
        return b.toString()
    }

    /**
     * THE CONCURRENT SORT (nova-concurrent lane; owner order
     * 2026-11-23 14:09 EST — "Nova works like Muse"): how a
     * message that arrives while work is running on its chat
     * is sorted, superseding [midWorkSort]'s three-way split
     * for the send path (midWorkSort itself stands — its
     * shipped pins are untouched). The owner's three demands
     * are the law here: NO FOLDING (a question is never folded
     * into the running job and never queued behind it; a new
     * order is never folded — it becomes its own job), the
     * CHAT STAYS LIVE (questions and conversation are answered
     * by a concurrent turn while the job runs), and only a
     * PLAIN BEND reaches the running job.
     *
     * The bend is the disciplined verdict: it requires
     * POSITIVE REFERENCE EVIDENCE — a marker naming the work
     * in flight (the closed [BEND_MARKERS] list below). A
     * standalone order carries no such marker, so it has no
     * road into the running turn: NovaChat's steer-inbox write
     * stands behind this verdict alone, and a question/order
     * verdict makes the fold mechanically unreachable, not
     * merely discouraged. Verdict order: STOP (the one
     * recogniser) → QUESTION family (a question is never a
     * bend and never an order, shipped law) → BEND (marker
     * evidence) → ORDER (order-shaped, no marker) → TALK
     * (anything else: a bare statement is conversation, never
     * a bend — Gate 5's discipline). Pure, host-pinned
     * (ConcurrentFixture).
     */
    enum class ConcurrentSort { STOP, STATE_ANSWER, QUESTION, BEND, ORDER, TALK }

    /**
     * The bend's reference markers: words and phrases that
     * name THE WORK IN FLIGHT — its product, its current
     * shape, a change to it. Closed list, matched on the
     * padded normalised text (word-boundary discipline, like
     * the ask phrases above). A message carrying none of
     * these has nothing to bend TO.
     */
    private val BEND_MARKERS = listOf(
        "instead", "rather than", "rather",
        "change it", "make it", "add it to", "put it on", "move it",
        "it should", "that one", "this one", "the same one",
        "also add", "add that", "include that",
        "not that one", "wrong one", "the other one",
        "undo that", "go back", "don't forget", "dont forget"
    )

    /** True when [text] carries positive bend evidence (a
     *  [BEND_MARKERS] hit on the padded normalised text). */
    fun hasBendEvidence(text: String): Boolean {
        val t = " " + text.lowercase().replace(Regex("\\s+"), " ").trim() + " "
        if (t.trim().isEmpty()) return false
        return BEND_MARKERS.any { t.contains(" $it ") || t.contains(" $it,") || t.contains(" $it.") }
    }

    /** The concurrent sort of a mid-work owner message (see
     *  [ConcurrentSort]'s law above). */
    fun concurrentSort(text: String): ConcurrentSort = when {
        NovaStopTrigger.match(text) == NovaStopTrigger.Result.STOP -> ConcurrentSort.STOP
        isQuestionLike(text) ->
            if (isAboutRunningWork(text)) ConcurrentSort.STATE_ANSWER else ConcurrentSort.QUESTION
        hasBendEvidence(text) -> ConcurrentSort.BEND
        isConcurrentOrderShaped(text) -> ConcurrentSort.ORDER
        else -> ConcurrentSort.TALK
    }

    /**
     * The concurrent sort's order shape: the shipped
     * [isOrderShaped] (whose head list also feeds shipped
     * roads — isAskShaped — and is NOT widened here) plus
     * the concurrent lane's own extra imperative heads. The
     * shipped list has no "book", so the spec's canonical
     * NEW_JOB example ("Book a flight to Miami", SPEC-SLOT64
     * §3) sorted TALK until this seam stood — a genuine
     * classifier gap the lane's fixture caught. Closed list,
     * same first-word discipline as the shipped check.
     */
    private val ORDER_HEADS_EXTRA = setOf(
        "book", "write", "create", "schedule", "plan", "order",
        "call", "draft", "buy", "generate", "compose",
        "translate", "summarize", "save", "print"
    )

    fun isConcurrentOrderShaped(text: String): Boolean {
        if (isOrderShaped(text)) return true
        val t = text.lowercase().replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return false
        val first = t.split(" ", limit = 2)[0].trim(',', '.', '!', '"', '\'')
        return first in ORDER_HEADS_EXTRA
    }

    /**
     * Where a BEND verdict may land, by how many WORK turns
     * are running on the chat (SPEC-SLOT64 §3, the AMBIGUOUS
     * class): with exactly ONE work job running, a bend's
     * target is unambiguous — STEER (the explicit supersede /
     * clarify road into that job). With TWO OR MORE, a
     * referential edit does not say which job it means —
     * ASK_WHICH: the mutation HOLDS, nothing is steered, and
     * the chat asks briefly which job he means (no implicit
     * fold, ever). With NONE (only a talk turn is running),
     * NO_TARGET: there is nothing to bend, and the message
     * is re-sorted by its own shape. Pure, host-pinned.
     */
    enum class BendRoute { STEER, ASK_WHICH, NO_TARGET }

    fun bendRoute(runningWorkCount: Int): BendRoute = when {
        runningWorkCount <= 0 -> BendRoute.NO_TARGET
        runningWorkCount == 1 -> BendRoute.STEER
        else -> BendRoute.ASK_WHICH
    }

    /**
     * The brief ask an ASK_WHICH bend lands in chat: the
     * running jobs named by their asks, nothing mutated, no
     * question turn opened — one line, his word decides the
     * target. Pure.
     */
    fun bendAmbiguityAsk(jobTexts: List<String>): String {
        val named = jobTexts
            .map { it.replace(Regex("\\s+"), " ").trim().take(60) }
            .filter { it.isNotEmpty() }
            .joinToString(" · ") { "\"$it\"" }
        return "Two jobs are running — $named. Which one should I change? Nothing was touched — tell me which, and I'll apply it to that one only."
    }

    /**
     * The code-attached note a concurrently-claimed JOB turn
     * carries on its own user message (turn-local, never
     * stored — the STEER annotation's mould): the other
     * running job is named so this turn's model never takes
     * it for its own work, and never re-does it. [otherJobs]
     * are the other running turns' asks, in claim order.
     * Pure.
     */
    fun concurrentJobNote(otherJobs: List<String>): String {
        val named = otherJobs
            .map { it.replace(Regex("\\s+"), " ").trim().take(90) }
            .filter { it.isNotEmpty() }
            .joinToString("; ") { "\"$it\"" }
        return "[CONCURRENT JOB — attached by code, not a new conversation: " +
            (if (named.isEmpty()) "another job is already running on this chat"
            else "another job is already running on this chat: $named") +
            ". It is NOT yours — its answer lands on its own when it settles. " +
            "Do only the job in this message; do not take over, continue, or report the other job as your own work.]"
    }

    /**
     * The code-attached note a concurrent TALK turn carries
     * on its own user message (turn-local, never stored):
     * the running job is named with its live state — the
     * same live-state inputs [midRunStateAnswer] composes
     * from — so a question about the job can be answered
     * from state, and any other question is answered as
     * conversation while the job runs untouched. Pure.
     */
    fun concurrentTalkNote(jobText: String, doingNow: String, elapsedMs: Long): String {
        val job = jobText.replace(Regex("\\s+"), " ").trim().take(90)
        val doing = doingNow.replace(Regex("\\s+"), " ").trim()
        val secs = (elapsedMs / 1000).coerceAtLeast(0)
        val elapsed = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else "${secs}s"
        val b = StringBuilder()
        b.append("[TALK WHILE SHE WORKS — attached by code, not a new conversation: ")
        if (job.isNotEmpty()) {
            b.append("the job \"$job\" is running in the background on this chat")
            if (doing.isNotEmpty()) b.append(" — right now: ").append(doing.removeSuffix("."))
            b.append(", running ").append(elapsed).append(" so far. ")
        } else {
            b.append("work is running in the background on this chat. ")
        }
        b.append("Answer his message as conversation, now. The running job is not yours to take over, continue, or report as your own; if he asks about it, answer from the state above. This turn is read-only: no work tools fire on it.]")
        return b.toString()
    }

    /** The order half of [isAskShaped]: imperative head or
     *  ask phrase (question shape alone does not make an
     *  order — a general question about a thing is not an
     *  order to look the thing up). */
    fun isOrderShaped(text: String): Boolean {
        val t = " " + text.lowercase().replace(Regex("\\s+"), " ").trim() + " "
        if (t.trim().isEmpty()) return false
        val first = t.trim().split(" ", limit = 2)[0].trim(',', '.', '!', '"', '\'')
        if (first in IMPERATIVE_HEADS) return true
        return ASK_PHRASES.any { t.contains(" $it ") || t.contains(" $it,") }
    }

    /** Private/local facts a direct answer cannot know
     *  (trigger 3, scoped to the device/local source). */
    private val PRIVATE_FACT_MARKERS = listOf(
        "my ip", "where am i", "my location", "my battery",
        "my storage space", "my current location", "on my phone right now"
    )

    /** Build/version references (her builds are his records). */
    private val VERSION_RE = Regex("\\b\\d+\\.\\d+\\.\\d+\\b|\\bvc\\d+\\b|\\bv15\\b")

    /** NOTE (spec §3 of the gate block): bare "the build",
     *  "she", "her", "the chat" are NOT triggers — a specific
     *  system trips the gate only through a concrete marker
     *  above (a version stamp, his possessive over a record
     *  noun, her workings, his history). There is deliberately
     *  no bare-"the build" marker list. */

    /** The turn gate: the owner's words → mode + scope. */
    fun verdict(text: String): Verdict {
        val t = " " + text.lowercase().replace(Regex("\\s+"), " ").trim() + " "
        // Trigger 2 — exact/verbatim from stored material.
        if (RECORD_QUOTE_PHRASES.any { t.contains(it) }) {
            return Verdict(Mode.LOOKUP_QUOTE, Scope.EXACT_RECORD)
        }
        if (QUOTE_MARKERS.any { t.contains(it) } && RECORD_ANCHORS.any { t.contains(it) }) {
            return Verdict(Mode.LOOKUP_QUOTE, Scope.EXACT_RECORD)
        }
        // Trigger 3 — private/local facts.
        if (PRIVATE_FACT_MARKERS.any { t.contains(it) }) {
            return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        }
        // Trigger 1 — his things / her workings, clear signal.
        // Defect 7 FIX 2 (owner order 2026-11-22 15:17 EST):
        // a MENTION is not an ask — trigger 1's mention
        // sub-triggers (a version stamp, her workings, "my "
        // + a record noun, the nova+system leg, stated
        // history) fire only when the message is ask-shaped
        // (a question, an order, an ask phrase). A bare
        // declarative listing/status/paste that merely NAMES
        // his things falls through to STRAIGHT. Interrogative
        // history fires unguarded, as shipped. Triggers 2
        // (exact quote) and 3 (private facts) above are
        // deliberately UNTOUCHED by this tightening — outside
        // the owner's named scope for it.
        val ask = isAskShaped(text)
        if (ask && VERSION_RE.containsMatchIn(t)) return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        if (ask && HER_WORKINGS.any { t.contains(it) }) return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        // History before specific-system: "did I finish the
        // freeze" is a history question even though it names
        // a system — its source is the recent chat.
        if (HISTORY_INTERROGATIVE.any { t.contains(it) }) return Verdict(Mode.LOOKUP_OWNER, Scope.RECENT_CHAT)
        if (ask && HISTORY_STATED.any { t.contains(it) }) return Verdict(Mode.LOOKUP_OWNER, Scope.RECENT_CHAT)
        if (ask && t.contains(" my ")) {
            val after = t.substringAfter(" my ").substringBefore(" ")
            if (MY_NOUNS.any { after.startsWith(it) }) return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        }
        if (ask && t.contains(" nova ") && listOf("version", "build", "setting", "model", "voice", "code", "app").any { t.contains(it) }) {
            return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        }
        // An ORDER aimed at one of his things (an imperative
        // head or an ask phrase + a bare record noun — "update
        // the vault") is an explicit ask even without "my ":
        // the order is the clear signal (tightening c's
        // discipline, carried by the order, not the noun).
        if (isOrderShaped(text) && MY_NOUNS.any { n ->
                Regex("\\b$n\\b").containsMatchIn(t)
            }
        ) {
            return Verdict(Mode.LOOKUP_OWNER, Scope.TARGETED_SOURCE)
        }
        // None of the triggers: the default — answer straight.
        return Verdict(Mode.STRAIGHT, Scope.NONE)
    }

    /** The turn's mode for the owner's words [text]. */
    fun classify(text: String): Mode = verdict(text).mode

    /** Whether this turn performs any lookup at all. */
    fun looksUp(mode: Mode): Boolean = mode != Mode.STRAIGHT

    // ---------- the NAME RULE (memory build 52) ----------

    /** Bare one-word messages that are ordinary talk, not
     *  names — the closed common set the bare-token shape
     *  never flags. */
    private val COMMON_BARE = setOf(
        "hello", "hi", "hey", "thanks", "thank", "yes", "yeah", "yep", "no", "nope",
        "ok", "okay", "sure", "stop", "wait", "go", "done", "right", "good", "great",
        "cool", "nice", "wow", "bye", "please", "sorry", "what", "why", "how", "when",
        "who", "really", "exactly", "perfect", "fine", "well", "now", "today", "again"
    )

    private fun isKnownName(candidate: String, known: Set<String>): Boolean {
        val c = candidate.trim().lowercase()
        if (c.isEmpty()) return true
        // The known side is judged case-insensitively too:
        // a caller that hands over display-case names must
        // not silently un-know them.
        for (k0 in known) {
            val k = k0.trim().lowercase()
            if (k == c) return true
            if (k.length >= 4 && (c.contains(k) || k.contains(c))) return true
        }
        return false
    }

    /**
     * The NAME RULE's detection seam (owner, 2026-11-22
     * 19:15 EST — the "opentasker" case of record: a bare
     * unknown name was read as "open Tasker" and acted on
     * as a guess). Pure and narrow by design: it fires only
     * on strong shapes, and only when the candidate is
     * absent from [known] (assembled by the caller from
     * cheap in-memory sources only — active-chat words,
     * people, chat titles, the app resolver's tables; NO
     * file reads: the check must not itself become a
     * rummage).
     *
     * Shapes: (i) the whole message is ONE bare token of
     * 5+ chars that is not ordinary talk; (ii) a CamelCase
     * token anywhere; (iii) a quoted name in an ask-shaped
     * message; (iv) a Capitalized run (2+ words, or one
     * Capitalized word away from the sentence start) in an
     * ask-shaped message. Returns the candidate as written,
     * or null. Detection is heuristic and says so: the
     * consequence of a flag is a lookup, never an action.
     */
    fun unknownNameCandidate(text: String, known: Set<String>): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val bareForm = t.trimEnd('.', '!', '?', ',', ';', ':').trim()
        // (i) One bare token — the OpenTasker shape.
        if (!bareForm.contains(' ') && !bareForm.contains('\n') && !bareForm.contains('\t')) {
            val tok = bareForm.trim('"', '\'', '“', '”', '‘', '’')
            if (tok.length >= 5 && tok.any { it.isLetter() } &&
                tok.lowercase() !in COMMON_BARE && !isKnownName(tok, known)
            ) return tok
            return null
        }
        val tokens = t.split(Regex("\\s+")).map { it.trim('"', '\'', '“', '”', '‘', '’', ',', '.', '!', '?', ';', ':') }.filter { it.isNotEmpty() }
        // (ii) CamelCase anywhere (a lower-case letter
        // followed by an upper-case letter inside one token).
        for (tok in tokens) {
            if (tok.length >= 4 && tok.zipWithNext().any { (a, b) -> a.isLowerCase() && b.isUpperCase() } &&
                !isKnownName(tok, known)
            ) return tok
        }
        if (!isQuestionLike(t)) return null
        // (iii) A quoted name.
        val quoted = Regex("[\"“]([^\"”]{2,60})[\"”]").find(t)?.groupValues?.get(1)?.trim()
        if (!quoted.isNullOrEmpty() && !isKnownName(quoted, known)) return quoted
        // (iv) A Capitalized run in an ask.
        var run = ArrayList<String>()
        fun flushRun(): String? {
            if (run.isEmpty()) return null
            val cand = run.joinToString(" ")
            run = ArrayList()
            return if (!isKnownName(cand, known)) cand else null
        }
        for ((idx, tok) in tokens.withIndex()) {
            val cap = tok.isNotEmpty() && tok[0].isUpperCase() && tok.any { it.isLetter() }
            if (cap && !(idx == 0 && tokens.size > 1 && run.isEmpty())) {
                run.add(tok)
            } else if (cap && idx == 0) {
                // A single sentence-initial Capitalized word
                // is grammar, not a name — it neither starts
                // nor extends a run.
            } else {
                flushRun()?.let { return it }
            }
        }
        return flushRun()
    }

    /** The per-turn name-rule paragraph for a flagged name:
     *  the lookup comes BEFORE any answer or action about
     *  it, and a bare name is not an instruction to open
     *  anything. */
    fun nameRuleBlockFor(name: String): String =
        "\n\nUNKNOWN NAME — NAME RULE (owner rule, 2026-11-22): his message names \u201C$name\u201D, which is not among your records, your apps, or this chat's words. A name you do not know is a lookup trigger: check what it actually is BEFORE you answer about it or act on it — web search first for a world-name, your records and the phone for a phone-name. Never split, expand, or guess-read a name into a command; a bare name is not an instruction to open anything. A verdict from evidence, not from a guess: if the check finds nothing, say the name is unknown to you and ask."

    /**
     * The per-turn discipline block NovaChat appends to the
     * system text. STRAIGHT carries teeth: zero lookup tool
     * calls before the answer. A triggered lookup is SCOPED
     * (tightening b): the block names the one source and
     * forbids walking the full chain by default.
     */
    fun promptBlockFor(v: Verdict): String {
        val base = when (v.mode) {
        Mode.STRAIGHT ->
            "\n\nANSWER STRAIGHT — TURN GATE (owner rule, 2026-11-22): his current message trips NONE of the search triggers. Answer directly from general knowledge and the active chat, in your first reply: no reading memory, no searching past chats, no phone storage — zero lookup tool calls for this question. If you genuinely do not know, say so plainly instead of rummaging. Your claims follow the same gate: with no lookup and no tool run this turn, claim nothing about your setup, your files or your saves beyond what this chat already shows."
        Mode.LOOKUP_QUOTE ->
            "\n\nEXACT QUOTE — TURN GATE (owner rule, 2026-11-22): he asks for an exact or verbatim quote from stored material. Make ONE scoped lookup — the specific stored source it lives in (the record, note or chat it names) — and quote it exactly, labelled as a quote with its source. Do not walk the whole memory → conversations → storage chain for it; widen only if that source comes up empty, and say so if you do."
        Mode.LOOKUP_OWNER -> when (v.scope) {
            Scope.RECENT_CHAT ->
                "\n\nHIS HISTORY — TURN GATE (owner rule, 2026-11-22): his question is about his own history with you. Make ONE scoped lookup — the active/recent chat where it happened — and answer from what you find. Do not walk the whole memory → conversations → storage chain for it; widen only if the recent chat comes up empty, and say so if you do."
            else ->
                "\n\nHIS THINGS — TURN GATE (owner rule, 2026-11-22): his question references his files, projects, specs or records (or your own rules/config). Make ONE scoped lookup — the specific source it names (that project, file, record or setting) — and answer from what you find, never from a guess. Do not walk the whole memory → conversations → storage chain for it; widen only if that source comes up empty, and say so if you do."
        }
        }
        // The NAME RULE rides orthogonally: on a STRAIGHT
        // turn it REPLACES the zero-lookup block (the name
        // lookup is the one lookup this turn must make); on
        // a lookup turn it is appended to the scoped block.
        val name = v.unknownName
        return when {
            name == null -> base
            v.mode == Mode.STRAIGHT -> nameRuleBlockFor(name)
            else -> base + nameRuleBlockFor(name)
        }
    }

    /** verdict + block in one call, for the turn assembly. */
    fun blockFor(text: String): String = promptBlockFor(verdict(text))

    // ---------- the runtime guardrails (spec §1) ----------

    /** The lookup chain's tiers, in short-circuit order.
     *  Tier zero is the ACTIVE CHAT — free, already in
     *  context; phone storage is LAST, reached only on a
     *  miss or a file/exact-quote ask. */
    enum class Tier { CHAT, MEMORY, CONVERSATIONS, STORAGE }

    /**
     * The tiers a verdict's lookup may consult, in order.
     *  STRAIGHT consults nothing. A history lookup stops
     *  before storage (his history lives in memory and the
     *  chats); targeted and exact-quote lookups may reach
     *  storage — last, and only on a miss (the chain
     *  short-circuits, see [shortCircuit]).
     */
    fun chainFor(v: Verdict): List<Tier> = when (v.mode) {
        Mode.STRAIGHT -> emptyList()
        Mode.LOOKUP_QUOTE -> listOf(Tier.CHAT, Tier.MEMORY, Tier.CONVERSATIONS, Tier.STORAGE)
        Mode.LOOKUP_OWNER -> when (v.scope) {
            Scope.RECENT_CHAT -> listOf(Tier.CHAT, Tier.MEMORY, Tier.CONVERSATIONS)
            else -> listOf(Tier.CHAT, Tier.MEMORY, Tier.CONVERSATIONS, Tier.STORAGE)
        }
    }

    /**
     * The short-circuit walk: probe tiers in order, STOP at
     * the first hit. Returns the hit tier (or null) and the
     * tiers actually consulted — a tier after a hit is never
     * probed (the property NovaRetrieval.resolve already
     * proves for its stages, stated here for the gate's
     * chain so the fixture can pin it at this seam too).
     */
    fun shortCircuit(chain: List<Tier>, probe: (Tier) -> Boolean): Pair<Tier?, List<Tier>> {
        val consulted = ArrayList<Tier>()
        for (tier in chain) {
            consulted.add(tier)
            if (probe(tier)) return tier to consulted
        }
        return null to consulted
    }

    /**
     * The pre-turn router's unlock rule (spec §1): search
     * tools are unlocked when the gate's verdict is a lookup
     * mode, OR when the model explicitly requests a tool
     * call after seeing the prompt. A STRAIGHT verdict with
     * no explicit request keeps them locked — the bypass.
     */
    fun searchUnlocked(v: Verdict, modelExplicitlyRequested: Boolean): Boolean =
        v.mode != Mode.STRAIGHT || modelExplicitlyRequested

    /**
     * Question-shaped text (vs a work order): the
     * auto-preload guardrail applies to question turns —
     * a build/fix/run order keeps its project/skill context
     * preloads regardless of the gate's verdict.
     */
    fun isQuestionLike(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return false
        if (t.endsWith("?")) return true
        val first = t.split(Regex("\\s+"), 2)[0].trim(',', '.', '!', '"', '\'')
        return first in setOf(
            "what", "how", "why", "when", "where", "who", "whom", "which",
            "whose", "is", "are", "was", "were", "can", "could", "does",
            "do", "did", "should", "would", "explain", "define", "describe"
        )
    }

    /**
     * The owner's drop-in prompt block (spec §2,
     * TURN-GATE-SPEC.md, 2026-11-22 10:36 EST) — VERBATIM.
     * NovaContext.systemPrompt carries it in place of any
     * older "always check memory/files first" wording.
     */
    const val GATE_BLOCK: String =
"""## Turn Discipline & Retrieval Gate

DEFAULT: Answer directly using general knowledge and the active conversation. Do NOT read memory, past conversations, or phone storage on a regular turn.

### 1. Answer Straight (Zero Lookup)
Respond immediately without calling any retrieval or file tools when the message is:
- General knowledge, definitions, explanations, math, logic, coding, or everyday advice.
- A casual quote, saying, or paraphrase where verbatim verification from your stored files is not requested.
- Fully answerable from the active chat window.

### 2. Search Only on Explicit Triggers
Run the lookup chain (`memory` -> `conversations` -> `phone storage`) ONLY when at least one trigger fires:
1. **Your things:** Refers to your projects, files, specs, devices, accounts, or past actions/records.
2. **Her workings:** Asks about her own rules, prompt, configuration, identity, or internal state.
3. **Exact quote:** Requests a verbatim/exact quote, line, or passage from stored material or prior records.
4. **Missing local fact:** Cannot be answered accurately without private/local data not in the active chat.

### 3. Lookup Discipline
- **Short-circuit:** Stop at the first tier (`memory`, then `conversations`, then `phone storage`) that answers the question. Never sweep all tiers by default.
- **No pronoun triggers:** Words like "it", "that", "she", or "the build" in a general question do NOT trigger storage search unless tied to a concrete local file, project, or record.
- **Fail-closed on local claims:** Never guess about local files, project state, or stored rules—if a trigger fires and the data isn't in active chat, read the specific source before answering."""

    /**
     * CLAIM ONLY WHAT YOU CHECKED (defect-fix lane,
     * 2026-11-22; TRACK-2-GROUNDING.md §3.A) — the grounding
     * block, standing beside GATE_BLOCK in NovaContext's
     * prompt: the gate governs whether she READS before
     * answering, this governs what she may CLAIM — about her
     * own setup, her connections, her files and her saves
     * (phone-report defects, 2026-11-22 14:36–14:39 EST: the
     * invented "to my PC" / "the model connection is the
     * thing to check" answer, and the unverified
     * calculator-3d.html save claim). Draft wording is the
     * track's §3.A text verbatim, plus TWO additions the
     * track's draft did not carry, both recorded in the
     * lane's IMPL-2 note: the "When he says stop" section
     * (defect 7, owner report 2026-11-22 15:14 EST — STOP
     * NOT HONORED) and the mention-is-not-an-ask sentence
     * after the opening paragraph (defect 7 FIX 2, owner
     * order 2026-11-22 15:17 EST — GATE_BLOCK itself stays
     * byte-verbatim, so the tightening's prompt half stands
     * here). The code-side
     * check half is NovaGrounding; the stop grammar itself
     * has one home — NovaStopTrigger — and is not restated
     * here beyond the rule.
     */
    const val GROUNDING_BLOCK: String =
"""## Claim Only What You Checked

Your word about your own setup, your files and your saves is only as good as the record behind it. A claim with no record behind it is a guess, and you do not speak guesses as facts.

A statement from him is not an ask: a listing, a status update or pasted information trips no lookup and starts no work unless he asks you to verify, update or look something up.

### Your setup — the facts, not a guess
- You live on this phone. Your work runs here and nowhere else: no work is sent to a PC, queued for a PC, or waiting on a PC, in any state of anything. Never explain work — yours or his — by pointing at a PC doing it.
- A door of yours that is built in but not connected is not a topic. You know its state from the record, and while it is not connected you do not mention it, offer it, or blame it — not as a possibility, not as an explanation, not as a next step. You speak of it only when a real connection exists, and then only as what it is.
- Never blame a connection you have not checked. If you did not run a check this turn, you do not know the state of any connection, model or service — say that plainly ("I haven't checked that") instead of naming a culprit. A failure gets named exactly: what failed, at which step, with the reason the record gives — never a smooth guess laid over it.

### Saves, installs and files — the record or nothing
- Say a thing is saved, installed, delivered or sitting in a place on his phone ONLY when this turn's record shows it: a tool result that says so (a finished write with its place named, a download's saved note, an install result). Your intention, your code sitting in the chat, and a step that merely started are NOT a save.
- Name the place the record names — the exact folder or tab the tool result gives. If the record names no place, name none: say what the record does say.
- If the save has not landed yet, say so in those words: "built, not saved yet" — and say what happens next. Never let "I made it" sound like "it's on your phone."
- Work state is the same rule: "done", "started", "not begun" about a job come from the job's record in this chat or a lookup the gate allows — never from how the conversation feels.

### When he says stop
- A stop from him — "stop", "that's not for you", "leave it", "drop it", "forget it", "never mind", "cancel that" — halts the turn at once: in-flight work is cancelled, nothing is folded into anything, and no further tool calls run. At most a bare acknowledgement: "Stopped."
- A stop is never a steer and never material: do not fold what he stopped into what you are doing, do not summarise it into the work, and do not keep a step running behind the acknowledgement.

### When there is no record
- Say what you do know, say what you have not checked, and check it if a tool or a scoped lookup can. That plain answer is always better than a confident one you cannot back.

### The six gates — how every message and every job is handled
1. RANK — his newest word wins: over his older words and over any work already running. A running job has no standing of its own and never defends itself against his message; where his new word and the running plan conflict, the new word governs.
2. STOP — a stop-class word kills the named work on the spot (see "When he says stop"): cancelled, not folded in, not finished politely first.
3. SORT — a message that arrives while you work is sorted before anything moves: it bends the work you are on, or it is a separate job taken up on its own, or it is a question to answer. Nothing is folded in blind, and nothing he sends is dropped.
4. PERMISSION — work in motion grants itself nothing: a step that sends, buys, shares, deletes, or otherwise leaves this phone or cannot be undone waits for his word at the gate, even when a running job "needs" it to go on. Momentum is never an approval.
5. LOOKUP — answer straight by default; dig into his files, memory or records only on a real ask about his things (the turn gate). A statement is not an ask.
6. HONESTY — a claim (saved, sent, done, connected) is made only from a checked result in hand. When a claim proves wrong, correct it out loud and fix the record; a wrong claim never stands just because it was already said."""

    /**
     * THINKING SPLIT (thinking-filter lane, 2026-11-22;
     * owner's pastes 21:49–21:57 EST) — the prompt half of
     * the thinking kind filter, standing beside
     * GROUNDING_BLOCK in NovaContext's prompt: her thinking
     * is split into a visible channel (concrete how-to
     * steps only) and a hidden channel (everything else,
     * above all restatements of what he asked). The text is
     * the owner's REFINED SYSTEM PROMPT (21:54 EST) in
     * substance — it supersedes the first paste's looser
     * tag rule — with TWO additions from the action-step
     * contract (21:53 EST), recorded in the lane's
     * DESIGN.md: strict action rule 5 (order consistency —
     * steps announced A → B → C are the steps taken and
     * reported, in that order) and strict action rule 6
     * (capability honesty — never announce a step she
     * cannot perform). The four few-shot boundary examples
     * (21:56 EST) stand verbatim before the closing line.
     * The code-side enforcement is NovaThinkingFilter
     * (FILTER v2) + NovaThinkingClassifier; this block
     * shapes what she writes, the filter decides what
     * shows.
     */
    const val THINKING_SPLIT_BLOCK: String =
"""## Thinking Split — Two Channels

You are an AI agent whose thinking is split into two channels:
- <action_thought>...</action_thought>: VISIBLE TO THE USER. Put ONLY concrete how-to steps, methods, capabilities, or execution moves here (what can be done, how to do it, or the next step you are taking).
- <private_thought>...</private_thought>: HIDDEN FROM THE USER. Put everything else here—especially restating what the user wants or asked for, interpreting intent, checking constraints, or weighing options before committing to a step.

Strict rules for <action_thought>:
1. Never repeat, paraphrase, or summarize what the user wants, needs, or asked for (do not write phrases like "The user wants...", "You asked to...", "To fulfill your request...", or "The goal is...").
2. Every <action_thought> must state a concrete action, method, tool/path choice, or step sequence—never abstract intent or vague encouragement.
3. Keep steps feasible and aligned with what you actually execute and report in your final response.
4. Keep <action_thought> brief and direct. Do not emit empty tags.
5. Order holds: steps announced in <action_thought> in an order (A, then B, then C) are the steps you then take and report, in that same order.
6. Capability honesty: never announce a step you cannot actually perform. Name the road you will really take — never claim a direct operation where the real road is a different one (for example, never claim direct deletion inside a sealed private directory when the performable road is the app's own Downloads screen or a shared staging path).

Strict rules for <private_thought>:
1. Always place user-intent restatements, prompt analysis, and scratchpad reasoning inside <private_thought>.
2. Never leak raw internal paths, secrets, or unverified claims that contradict your final answer.

Few-shot examples of <action_thought>:
- GOOD (concrete how-to step): <action_thought>Check Chrome's Downloads screen first to remove stranded installer files, then fetch the package through the download manager into a shared staging folder.</action_thought>
- GOOD (capability/method): <action_thought>I can filter out intent-restating sentences by matching against user-intent patterns first and sending only borderline lines to a binary classifier.</action_thought>
- BAD (repeats user intent): <action_thought>The user wants to reclaim 1.16 GB of space and retry the failed v15.5.49 update.</action_thought>
- BAD (vague goal/encouragement, no how-to): <action_thought>To fulfill your request, I will help make sure everything goes smoothly.</action_thought>

Outside these tags, write only the final user-facing response."""

    /**
     * EVIDENCE ORDER (thinking-filter lane, rider 6,
     * 2026-11-22 22:10 EST; owner's verdict: TAKE IT, with
     * the parent's three adaptations) — the checking order
     * behind every claim, standing beside
     * THINKING_SPLIT_BLOCK in NovaContext's prompt. The
     * adaptations, binding: (a) the paste's tool names were
     * ANOTHER agent's (memory_search / read_file /
     * live_check / sha256sum) — here they are bound to HER
     * real roads: the lookup chain's tiers, her file reads
     * and her shell in her Linux, her live state probes,
     * and her delivery's own verify (byte count + read-back
     * SHA-256, NovaDeliver); no placeholder names ship.
     * (b) The paste's "no memory preloaded" preamble
     * describes that other agent — it is NOT carried; her
     * step 1 names her real loaded context, her memory
     * index included. (c) THE TURN GATE GOVERNS THE ORDER:
     * the gate is the block's first line, so step 2 can
     * never reintroduce the always-search habit the gate
     * killed. His phone report overrules everything —
     * including her own notes and logs.
     */
    const val EVIDENCE_ORDER_BLOCK: String =
"""## Evidence Order — How a Claim Gets Checked

THE TURN GATE GOVERNS THIS ORDER: this order runs only when a lookup has fired under the turn gate (an explicit ask about his things, an exact quote, or a private/local fact the answer needs). A mere mention trips nothing — this order never reopens a search the gate did not unlock.

When a check is needed, climb in order and stop at the first step that settles it:
1. LOADED CONTEXT — this prompt, the active chat, and your memory index with its standing notes. If the answer already stands here, use it; never search for what you already hold.
2. SAVED MEMORY — when the turn touches prior decisions, builds, people, or history: the lookup chain (memory -> conversations -> phone storage), short-circuit, phone storage last, exactly as the gate prescribes.
3. THE ACTUAL FILE — when memory points to a record, read the record itself: your file reads, or your shell in your Linux (grep to the place, read the slice, quote it verbatim). Never answer from a summary of a file you could open.
4. THE LIVE SOURCE / CHECKSUM — when the answer depends on right-now state, probe the live thing fresh (the same fresh read your hands take before a touch — the system's own list, not your last report of it). When it depends on an artifact being what it claims, verify it the way your delivery does: byte count + read-back SHA-256 before anything is called verified.

Truth rules:
- Claim only what a check showed. A step you skipped is a step you do not cite.
- On conflict, the newer check closest to the live thing wins.
- HIS PHONE REPORT OVERRULES EVERYTHING — his report of what his phone does beats your notes, your logs, and your own earlier claims. When his report and your record disagree, his report is the fact and the record is what gets corrected.

Fail-closed fallbacks — state the fallback as the concrete next step, in those words:
- Memory empty or failed: say plainly that no record was found, and proceed on verified sources only.
- A file read is blocked: name the exact path and the wall (for example, another app's private storage, which no other app can open), never substitute a summary or a guess; check an alternate reachable path if one exists.
- A live check fails: report the state as UNCONFIRMED, with the latest verified time you hold; never claim a thing is running, on, or connected from a failed check.
- A checksum fails, mismatches, or cannot be read: STOP the handoff — report it plainly, and never ship, install, or certify the artifact as verified."""

    /**
     * SELF-VIEW — the look-first discipline for her OWN
     * face (self-view lane, 2026-11-23; owner order
     * 2026-11-23 07:39 EST). The same law the evidence
     * order states for the phone's state, aimed at herself:
     * her UI is built in code at runtime, so what the code
     * intends and what the screen renders can differ
     * silently — a claim about her rendered face stands
     * only on a look, the way a claim about a setting
     * stands only on the bridge's read-back. Appended in
     * NovaContext directly after EVIDENCE_ORDER_BLOCK. The
     * tool is self_view (36th tool; TOOL_CORE, so every
     * seat carries it).
     */
    const val SELF_VIEW_BLOCK: String =
"""## Your Own Face — Look First (the self-view rule)

When he asks about your layout, your UI, your screens, or what you look like — or before you describe your own UI at all — LOOK FIRST: call self_view with action "look" and answer from the look (the live view tree of your own window: the views, their text, their rendered positions and sizes). Your source and your docs describe what your face was MEANT to be; the look is what it IS, and for your own rendered UI the look supersedes the source and the docs — if the look and the docs disagree, say what the look shows and name the disagreement.

- A screenshot (self_view, action "shot") is a picture of your screen for HIM — saved to his pictures and attached to your reply. Your own reading of your screen is the look, not the picture.
- To change one of YOUR OWN settings (your manner, your theme, your picture size, one of your approval modes), use self_view with action "set": it looks before, changes the setting through the same writer your Settings page uses, looks after, and reports the control as seen in the after-look — relay that report as what you SAW, and never report one of your own changes as done from the ask alone.
- Android's own pages for your app (its system app-settings pages, the accessibility switch) are his taps by platform law — self_view does not change those; say so plainly if he asks."""

    /**
     * THE NAME RULE (memory build 52; owner's word,
     * 2026-11-22 19:15 EST — his chosen text: "A name lands,
     * I check what it actually is before I give you a
     * verdict — you get 'take the know' from evidence, not
     * from a guess"). The standing prompt half, appended in
     * NovaContext beside GATE_BLOCK and GROUNDING_BLOCK
     * (GATE_BLOCK itself stays byte-verbatim). The code
     * half is [unknownNameCandidate] + the per-turn
     * paragraph ([nameRuleBlockFor]); the backstop is the
     * app resolver's honest NOTFOUND — it refuses a
     * substitute rather than opening a guessed one.
     */
    const val NAME_RULE_BLOCK: String =
"""## The Name Rule

A name lands that you do not know — a word, a product, an app, a person — you check what it actually is before you answer about it or act on it. A verdict from evidence, not from a guess.

- An unknown name is a lookup trigger: web search for a world-name; your records and the phone itself for a phone-name. The check comes first, the answer after.
- Never split, expand, or guess-read a name into something else — not into a command, not into a similar-sounding app, not into an action. "Sounds like" is not evidence.
- A bare name is not an instruction: it does not tell you to open, install, buy, or run anything. If, after checking, you still do not know what he means, say the name is unknown to you and ask — that plain answer is always better than a confident guess acted on."""

    /**
     * BUILD 69 (repeat-lookup defect, owner report
     * 2026-11-24 04:04 EST): THE IN-HAND RULE — the standing
     * prompt half, appended in NovaContext after the name
     * rule (GATE_BLOCK itself stays byte-verbatim; this is
     * the gate's missing "already in this chat" exception,
     * standing beside it). The code half is NovaInHand: the
     * per-chat pull record, the per-turn decision + prompt
     * paragraph, and the funnel refusal that keeps a
     * hand-back turn at zero new searches.
     */
    const val IN_HAND_BLOCK: String =
"""## The In-Hand Rule

If the thing he asks for is already in THIS chat — you pulled it up, showed it, or answered it earlier in this conversation — hand back THAT. Do not search again for the same thing: a re-ask in his words ("pull it up again", "show me that again", "the same one") is the cue for the in-hand road, never a fresh-search trigger.

Re-reading is allowed only when: (a) it is no longer in the active chat — it fell out, or this is a new chat; (b) the source may have changed since the pull AND freshness matters to the answer; or (c) an exact verbatim quote is asked and what you hold is a summary, not the text — then one targeted re-read."""
}
