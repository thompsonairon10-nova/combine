package com.nova.agent

/**
 * NovaThinkingFilter — the kind filter for Nova's thinking
 * (owner design, 2026-11-22 21:49–21:57 EST; FILTER v2).
 *
 * Her thinking streams live, renders as regular text with no
 * label, and persists. This filter decides WHICH thought
 * units enter that record:
 *
 *  - SHOW concrete how-to/action thoughts — a step, method,
 *    tool/path choice, capability, or sequence move she can
 *    actually perform (the action-step contract's one shared
 *    definition of a "how step").
 *  - HIDE meta / user-parroting thoughts — restatements of
 *    his ask, intent analysis, constraint talk with no
 *    method, and vague filler.
 *
 * Three layers, in the owner's order:
 *  1. The prompt rule (NovaAnswerStraight
 *     .THINKING_SPLIT_BLOCK) asks her to tag visible thinking
 *     as <action_thought> and everything else as
 *     <private_thought>.
 *  2. [StreamFilter] enforces the tags on the live stream.
 *     FILTER v2 sanitizes INSIDE a completed action block:
 *     the block is split into sentences and each sentence is
 *     judged on its own — intent sentences drop, filler
 *     sentences drop, how-to sentences are kept and
 *     re-joined in order. A mixed block is cleaned, not
 *     discarded.
 *  3. Text with no tags goes through the untagged fallback:
 *     the same sentence split and the same USER_INTENT /
 *     HOW_TO_ACTION pattern sets, at unit level.
 *
 * Fail-closed throughout: a unit the rules cannot affirm as
 * a concrete how-to is not shown. [Decision.BORDERLINE]
 * units are the classifier seam's only input
 * (NovaThinkingClassifier); with the classifier disabled
 * they stay hidden.
 *
 * EPISODE 39 (owner order, 2026-11-26 07:17 EST): the kind
 * filter judges a sentence by its SHAPE, never by its
 * provenance — a document written in how-to form (a runbook
 * he pastes, a page she reads) passes the how-to test word
 * for word, and a model parroting it would land the
 * document itself in her thinking record, standing as her
 * thought. The echo guard below is the provenance test the
 * kind filter lacks: [dropEchoes] checks every visible
 * unit against the turn's read corpus (his message and the
 * contents the turn put in front of her) and drops any
 * unit that is a verbatim run of that content. Her own
 * reasoning — paraphrase included — passes untouched; only
 * verbatim source text drops. The guard stands on the
 * thinking feeds only (NovaChat's thoughtGuarded): the
 * answer path and the turn gate's exact-quote road carry
 * no guard, so his exact words still land in her ANSWER
 * when he asks for them there.
 */
object NovaThinkingFilter {

    enum class Decision { KEEP, DROP, BORDERLINE }

    // ---------- the owner's pattern sets (FILTER v2) ----------

    /**
     * USER_INTENT_RE (v2, broadened): a sentence carrying any
     * of these is restating what he wants/asked, or analysing
     * intent — it drops. Unanchored on purpose: the block
     * sanitizer judges whole sentences, and an intent clause
     * anywhere in the sentence marks it.
     */
    private val USER_INTENT_PATTERNS = listOf(
        Regex("""\b(the\s+user|user)\s+(wants?|is\s+asking|asked|needs?|is\s+trying\s+to)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bthey\s+(want|wants|need|needs|asked)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bthey\s+want\s+me\s+to\b""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+(asked|wanted|needed|requested)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(the\s+user'?s|your)\s+(goal|request|intent|question)\s+is\b""", RegexOption.IGNORE_CASE),
        Regex("""\bto\s+(fulfill|meet|address|answer)\s+your\s+request\b""", RegexOption.IGNORE_CASE),
        Regex("""\blet'?s\s+see\s+what\s+(the\s+user|they|you)\s+(want|mean|need|asked)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bthe\s+goal\s+is\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmy\s+goal\s+is\s+to\s+help\s+the\s+user\b""", RegexOption.IGNORE_CASE),
        Regex("""\byou\s+asked\s+to\b""", RegexOption.IGNORE_CASE)
    )

    /**
     * The guardrail form of the same set, anchored at a
     * block's opening (the v1 stream filter's catch, kept in
     * v2 and broadened with rider 2's named leak phrases:
     * "you asked to", "to fulfill your request", "the goal
     * is").
     */
    private val META_OPENING_RE = Regex(
        """^\s*(the\s+user\s+(wants|is\s+asking|asked|needs)|user\s+(wants|asks)|they\s+want\s+me\s+to|my\s+goal\s+is\s+to\s+help\s+the\s+user|you\s+asked\s+to|to\s+fulfill\s+your\s+request|the\s+goal\s+is)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * VAGUE_FILLER_RE (v2, new): whole-sentence filler with
     * no step in it. A sentence that is only this drops.
     */
    private val VAGUE_FILLER_PATTERNS = listOf(
        Regex("""^\s*i'?ll\s+help\s+you\s+with\s+that\W*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*i\s+will\s+help\s+you\s+with\s+that\W*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(i'?ll|i\s+will)\s+help\s+(you\s+)?make\s+sure\s+everything\s+goes\s+smoothly\W*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*happy\s+to\s+help\W*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*sure\s+thing\W*$""", RegexOption.IGNORE_CASE),
        Regex("""^\s*no\s+problem\W*$""", RegexOption.IGNORE_CASE)
    )

    /**
     * HOW_TO_ACTION_RE (v2): the concreteness test's pattern
     * set — the shared definition for both passes. A unit
     * matches only when it carries BOTH an action/how signal
     * (these patterns) AND a concrete step (see
     * [hasConcreteStep]): action verbs alone, with no named
     * step, method, tool/path choice, target, or sequence
     * position, are not enough.
     */
    private val ACTION_SIGNAL_PATTERNS = listOf(
        // capability phrasing
        Regex("""\b(i\s+can|we\s+can|could|can\s+be\s+done|way\s+to\s+do\s+this|approach\s+is|method\s+is|another\s+way\s+is|one\s+way\s+is)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(i'?ll|i\s+will|let\s+me|we\s+should)\s+(check|inspect|delete|clear|fetch|retry|run|search|filter|split|use|build|open|read|verify|compare|remove|stage|send|classify|score|reclaim|install)\b""", RegexOption.IGNORE_CASE),
        // by-gerund methods
        Regex("""\bby\s+(checking|clearing|deleting|using|running|filtering|buffering|staging|matching|sending)\b""", RegexOption.IGNORE_CASE),
        // instead-of constructions
        Regex("""\binstead\s+of\b.*\b(i\s+can|use|do)\b""", RegexOption.IGNORE_CASE),
        // verb-led steps, incl. sequence-led (first/next/then/finally + verb)
        Regex("""^\s*(check|inspect|delete|clear|fetch|retry|run|search|filter|split|use|build|open|read|verify|compare|remove|stage|send|classify|score|reclaim|install)\b""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(first|next|then|finally),?\s+(check|inspect|delete|clear|fetch|retry|run|search|filter|split|use|build|open|read|verify|compare|remove|stage|send|classify|score|reclaim|install)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(first|next|then|finally),?\s+(check|inspect|delete|clear|fetch|retry|run|search|filter|split|use|build|open|read|verify|compare|remove|stage|send|classify|score|reclaim|install)\b""", RegexOption.IGNORE_CASE)
    )

    /** Execution verbs that can carry a concrete step. */
    private val EXECUTION_VERB_RE = Regex(
        """\b(check|inspect|delete|clear|fetch|retry|run|search|filter|split|use|build|open|read|verify|compare|remove|stage|send|classify|score|match|matching|reclaim|install|trigger|keep|drop)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Named targets / methods / sequence positions that make a step concrete. */
    private val CONCRETE_TARGET_RE = Regex(
        """\b(chrome|downloads?|screen|folder|directory|path|files?|package|installer|download\s+manager|staging|cache|classifier|patterns?|sentences?|lines?|json|schema|tool|button|settings|storage|updates?|entries|request|rules?|indices|batch|manager|staging\s+folder|gb|mb|kb|v\d+(\.\d+)*)\b""",
        RegexOption.IGNORE_CASE
    )

    private val SEQUENCE_RE = Regex("""\b(first|next|then|finally)\b""", RegexOption.IGNORE_CASE)

    // ---------- pure judgements ----------

    /** True when [text]'s opening trips the meta guardrail. */
    fun isMetaOpening(text: String): Boolean = META_OPENING_RE.containsMatchIn(text)

    /** True when [unit] carries a user-intent/restatement signal anywhere in it. */
    fun hasUserIntent(unit: String): Boolean =
        USER_INTENT_PATTERNS.any { it.containsMatchIn(unit) }

    /** True when [unit] is whole-sentence vague filler with no step. */
    fun isVagueFiller(unit: String): Boolean =
        VAGUE_FILLER_PATTERNS.any { it.matches(unit.trim()) }

    /** The action/how signal half of HOW_TO_ACTION_RE. */
    fun hasActionSignal(unit: String): Boolean =
        ACTION_SIGNAL_PATTERNS.any { it.containsMatchIn(unit) }

    /**
     * The concreteness half of HOW_TO_ACTION_RE (the
     * action-step contract's test): an execution verb plus a
     * named target/method, or a sequence position tying the
     * verb to a step in a run. "I should help get the storage
     * sorted out for the user" fails it — help/sort name no
     * performable step and no method. "Open Chrome's
     * Downloads screen and remove the stranded update
     * entries first" passes it.
     */
    fun hasConcreteStep(unit: String): Boolean {
        if (!EXECUTION_VERB_RE.containsMatchIn(unit)) return false
        return CONCRETE_TARGET_RE.containsMatchIn(unit) || SEQUENCE_RE.containsMatchIn(unit)
    }

    /** HOW_TO_ACTION_RE as one judgement: signal AND concreteness. */
    fun matchesHowToAction(unit: String): Boolean =
        hasActionSignal(unit) && hasConcreteStep(unit)

    /**
     * Split raw thinking into thought units on sentence
     * boundaries and newlines — never on commas (the owner's
     * over-splitting gotcha: a comma-chopped step loses the
     * context that makes it judgeable).
     */
    fun splitThoughtUnits(raw: String): List<String> =
        raw.replace("\r\n", "\n")
            .split(Regex("""\n+|(?<=[.!?])\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /**
     * The action-step contract's mixed-sentence rule: when a
     * unit mixes a restatement with a how-clause and the two
     * split cleanly at a causal/sequential hinge, return ONLY
     * the how-clause; otherwise null. The trailing clause
     * must independently pass HOW_TO_ACTION_RE, and the
     * leading part must actually carry the restatement —
     * ordinary compound action sentences are never cut.
     */
    fun extractHowClause(unit: String): String? {
        val hinges = listOf(", so ", "; so ", ", then ", "; then ", " and then ", " — then ")
        for (h in hinges) {
            val idx = unit.indexOf(h, ignoreCase = true)
            if (idx <= 0) continue
            val lead = unit.substring(0, idx)
            val tail = unit.substring(idx + h.length).trim()
            if (tail.isEmpty()) continue
            if ((hasUserIntent(lead) || isMetaOpening(lead)) && matchesHowToAction(tail)) {
                return tail.replaceFirstChar { it.uppercase() }
            }
        }
        return null
    }

    /**
     * Judge ONE untagged thought unit.
     *
     * Order: a clean how-clause extraction wins first (the
     * mixed-sentence rule); an intent-carrying unit with no
     * extractable how-clause drops; filler drops; a
     * HOW_TO_ACTION unit keeps; a concrete-but-unpatterned
     * unit is BORDERLINE (the classifier seam's input); the
     * rest drop — action verbs with no concrete step are
     * OTHER under the concreteness test, not borderline.
     */
    fun classifyUnit(unit: String): Decision {
        val u = unit.trim()
        if (u.isEmpty()) return Decision.DROP
        if (extractHowClause(u) != null) return Decision.KEEP
        if (hasUserIntent(u)) return Decision.DROP
        if (isVagueFiller(u)) return Decision.DROP
        if (matchesHowToAction(u)) return Decision.KEEP
        if (hasConcreteStep(u)) return Decision.BORDERLINE
        return Decision.DROP
    }

    /** The visible form of one untagged unit, or null when it does not show. */
    fun visibleTextForUnit(unit: String): String? {
        val u = unit.trim()
        if (u.isEmpty()) return null
        extractHowClause(u)?.let { return it }
        return if (classifyUnit(u) == Decision.KEEP) u else null
    }

    /** The kept units of an untagged block, in source order. */
    fun filterUntaggedUnits(raw: String): List<String> =
        splitThoughtUnits(raw).mapNotNull { visibleTextForUnit(it) }

    /** The kept text of an untagged block, units re-joined with one space. */
    fun filterUntagged(raw: String): String =
        filterUntaggedUnits(raw).joinToString(" ")

    /**
     * FILTER v2's block sanitizer: judge a completed
     * <action_thought> block sentence by sentence. Intent
     * sentences drop, filler sentences drop, how-to
     * sentences are kept and re-joined in order — a mixed
     * block is cleaned, not discarded. A clean how-clause
     * inside a mixed sentence is still extracted first (the
     * action-step contract's rule). Returns "" when nothing
     * in the block may show.
     */
    fun sanitizeActionBlock(raw: String): String {
        val kept = ArrayList<String>()
        for (unit in splitThoughtUnits(raw)) {
            extractHowClause(unit)?.let { kept.add(it); continue }
            if (hasUserIntent(unit)) continue
            if (isVagueFiller(unit)) continue
            if (matchesHowToAction(unit)) kept.add(unit)
        }
        return kept.joinToString(" ")
    }

    /** Filter a complete (non-streamed) thinking text through a fresh [StreamFilter]. */
    fun filterComplete(raw: String): String {
        val f = StreamFilter()
        return (f.feed(raw) + f.finish()).trim()
    }

    /**
     * The units of [raw] the rules leave BORDERLINE — no
     * extractable how-clause, no intent/filler signal, no
     * HOW_TO_ACTION match. These are the classifier seam's
     * only input.
     */
    fun borderlineUnits(raw: String): List<String> =
        splitThoughtUnits(raw).filter { u ->
            extractHowClause(u) == null && !hasUserIntent(u) && !isVagueFiller(u) && !matchesHowToAction(u)
        }

    // ---------- the stream filter (FILTER v2) ----------

    /**
     * The stateful stream filter. Feed provider chunks with
     * [feed]; call [finish] at stream end.
     *
     * Modes: UNTAGGED (text outside tags — judged by the
     * untagged fallback, buffered to sentence end), ACTION
     * (inside <action_thought> — buffered whole, sanitized
     * at the close tag), PRIVATE (inside <private_thought>
     * — discarded). Partial tags at a chunk boundary are
     * held and never shown. SAFE STREAM END (v2): [finish]
     * flushes only untagged-mode text; an unclosed action or
     * private fragment is discarded whole.
     */
    class StreamFilter(
        private val classifierTransport: NovaThinkingClassifier.Transport? = null,
        private val classifierEnabled: Boolean = NovaThinkingClassifier.ENABLED,
        private val onAsyncVisible: ((String) -> Unit)? = null
    ) {
        private enum class Mode { UNTAGGED, ACTION, PRIVATE }

        private var mode = Mode.UNTAGGED
        private var buffer = ""
        private var actionBuffer = ""
        @Volatile private var needsSeparator = false

        // ---- async classifier wiring (the owner's pipeline
        // wiring, translated to her stack): active only when
        // the classifier stage is enabled AND a transport +
        // callback are seated. A completed block carrying
        // borderline sentences is judged on a single worker
        // thread at block close; results return through
        // [onAsyncVisible] in original block order (the
        // sequence gate below), so a slow classifier delays
        // only that block's visible thinking — the answer
        // path (text outside tags, fed through [feed] on the
        // caller's thread) never waits on it. With the stage
        // disabled (the preparation default) every block is
        // judged synchronously by the rules alone and
        // borderline sentences drop.
        private val asyncMode: Boolean =
            classifierEnabled && classifierTransport != null && onAsyncVisible != null
        private val executor: java.util.concurrent.ExecutorService? =
            if (asyncMode) {
                java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                    Thread(r, "nova-thinking-classifier").apply { isDaemon = true }
                }
            } else {
                null
            }
        private val blockLock = Object()
        private var blockSeq = 0L
        private var emitSeq = 0L
        private val readyBlocks = HashMap<Long, String>()

        /** Release the classifier worker, if one was created. */
        fun shutdown() {
            executor?.shutdown()
        }

        /** Store a judged block at [seq]; collect every block now emittable, in order. */
        private fun storeAndCollectLocked(seq: Long, text: String): List<String> {
            readyBlocks[seq] = text
            val out = ArrayList<String>()
            while (true) {
                val t = readyBlocks.remove(emitSeq) ?: break
                emitSeq++
                if (t.isNotEmpty()) out.add(t)
            }
            return out
        }

        /**
         * Judge one completed action block. Rules-only mode:
         * sanitized inline. Async mode: instant blocks pass
         * the sequence gate inline; a block with borderline
         * sentences goes to the classifier worker and its
         * kept text returns through [onAsyncVisible].
         */
        private fun handleCompletedBlock(raw: String, out: StringBuilder) {
            if (!asyncMode) {
                val kept = sanitizeActionBlock(raw)
                if (kept.isNotEmpty()) appendVisible(out, kept)
                return
            }
            val seq = synchronized(blockLock) { blockSeq++ }
            if (borderlineUnits(raw).isEmpty()) {
                val kept = sanitizeActionBlock(raw)
                val texts = synchronized(blockLock) { storeAndCollectLocked(seq, kept) }
                texts.forEach { appendVisible(out, it) }
                return
            }
            val transport = classifierTransport!!
            val callback = onAsyncVisible!!
            executor!!.execute {
                val kept = try {
                    NovaThinkingClassifier.judgeBlock(raw, transport, enabled = true).visibleText
                } catch (e: Exception) {
                    // judgeBlock already fails closed per
                    // sentence; a throw here must never reach
                    // the stream — the block shows nothing.
                    ""
                }
                val texts = synchronized(blockLock) { storeAndCollectLocked(seq, kept) }
                if (texts.isNotEmpty()) {
                    val emit = StringBuilder()
                    texts.forEach { t ->
                        if (needsSeparator) emit.append(' ')
                        emit.append(t)
                        needsSeparator = true
                    }
                    callback(emit.toString())
                }
            }
        }

        fun feed(chunk: String): String {
            if (chunk.isEmpty()) return ""
            buffer += chunk
            return drain(final = false)
        }

        fun finish(): String = drain(final = true)

        private fun appendVisible(out: StringBuilder, text: String) {
            val t = text.trim()
            if (t.isEmpty()) return
            if (needsSeparator) out.append(' ')
            out.append(t)
            needsSeparator = true
        }

        /** Length of [text]'s suffix that is a proper prefix of any of [tags]. */
        private fun partialTagTail(text: String, tags: List<String>): Int {
            var best = 0
            val maxLen = tags.maxOf { it.length }
            for (len in 1 until minOf(text.length, maxLen)) {
                val suffix = text.substring(text.length - len)
                if (tags.any { it.startsWith(suffix) }) best = len
            }
            return best
        }

        /**
         * Emit the complete untagged units in [text]; returns
         * the unjudged remainder (an incomplete sentence, or —
         * when [final] — the last unit judged whole).
         */
        private fun drainUntagged(text: String, out: StringBuilder, final: Boolean): String {
            var rest = text
            while (rest.isNotEmpty()) {
                val end = sentenceEnd(rest)
                if (end < 0) {
                    if (final) {
                        visibleTextForUnit(rest)?.let { appendVisible(out, it) }
                        return ""
                    }
                    return rest
                }
                val unit = rest.substring(0, end)
                visibleTextForUnit(unit)?.let { appendVisible(out, it) }
                rest = rest.substring(end).trimStart()
            }
            return ""
        }

        /** Index just past the first sentence terminator in [text], or -1. */
        private fun sentenceEnd(text: String): Int {
            for (i in text.indices) {
                val c = text[i]
                if (c == '\n') return i + 1
                if ((c == '.' || c == '!' || c == '?') &&
                    (i == text.lastIndex || text[i + 1].isWhitespace())
                ) return i + 1
            }
            return -1
        }

        private fun drain(final: Boolean): String {
            val out = StringBuilder()
            var looping = true
            while (looping) {
                looping = false
                when (mode) {
                    Mode.UNTAGGED -> {
                        val idxAct = buffer.indexOf(OPEN_ACTION)
                        val idxPriv = buffer.indexOf(OPEN_PRIVATE)
                        val candidates = listOfNotNull(
                            if (idxAct >= 0) idxAct to Mode.ACTION else null,
                            if (idxPriv >= 0) idxPriv to Mode.PRIVATE else null
                        )
                        if (candidates.isEmpty()) {
                            if (final) {
                                buffer = drainUntagged(buffer, out, final = true)
                            } else {
                                val hold = partialTagTail(buffer, ALL_TAGS)
                                val processable = buffer.dropLast(hold)
                                val rest = drainUntagged(processable, out, final = false)
                                buffer = rest + buffer.takeLast(hold)
                            }
                        } else {
                            val (idx, next) = candidates.minByOrNull { it.first }!!
                            val before = buffer.substring(0, idx)
                            if (before.isNotBlank()) {
                                // A tag boundary completes the
                                // untagged segment in front of it.
                                for (u in splitThoughtUnits(before)) {
                                    visibleTextForUnit(u)?.let { appendVisible(out, it) }
                                }
                            }
                            buffer = buffer.substring(idx + (if (next == Mode.ACTION) OPEN_ACTION else OPEN_PRIVATE).length)
                            mode = next
                            if (next == Mode.ACTION) actionBuffer = ""
                            looping = true
                        }
                    }
                    Mode.ACTION -> {
                        val idx = buffer.indexOf(CLOSE_ACTION)
                        if (idx < 0) {
                            if (final) {
                                // SAFE STREAM END: an unclosed
                                // action fragment is discarded
                                // whole.
                                buffer = ""
                                actionBuffer = ""
                                mode = Mode.UNTAGGED
                            } else {
                                val hold = partialTagTail(buffer, listOf(CLOSE_ACTION))
                                actionBuffer += buffer.dropLast(hold)
                                buffer = buffer.takeLast(hold)
                            }
                        } else {
                            actionBuffer += buffer.substring(0, idx)
                            buffer = buffer.substring(idx + CLOSE_ACTION.length)
                            mode = Mode.UNTAGGED
                            val completed = actionBuffer
                            actionBuffer = ""
                            handleCompletedBlock(completed, out)
                            looping = true
                        }
                    }
                    Mode.PRIVATE -> {
                        val idx = buffer.indexOf(CLOSE_PRIVATE)
                        if (idx < 0) {
                            if (final) {
                                // SAFE STREAM END: an unclosed
                                // trailing private block is
                                // stripped whole.
                                buffer = ""
                                mode = Mode.UNTAGGED
                            } else {
                                val hold = partialTagTail(buffer, listOf(CLOSE_PRIVATE))
                                buffer = buffer.takeLast(hold)
                            }
                        } else {
                            buffer = buffer.substring(idx + CLOSE_PRIVATE.length)
                            mode = Mode.UNTAGGED
                            looping = true
                        }
                    }
                }
            }
            return out.toString()
        }

        companion object {
            const val OPEN_ACTION = "<action_thought>"
            const val CLOSE_ACTION = "</action_thought>"
            const val OPEN_PRIVATE = "<private_thought>"
            const val CLOSE_PRIVATE = "</private_thought>"
            private val ALL_TAGS = listOf(OPEN_ACTION, CLOSE_ACTION, OPEN_PRIVATE, CLOSE_PRIVATE)
        }
    }

    // ---------- EPISODE 39: the echo guard ----------

    /**
     * The smallest normalized run that counts as an echo.
     * Below it, shared words are just shared words — her
     * reasoning about his ask reuses its terms freely and
     * must never be eaten for it.
     */
    private const val ECHO_MIN_CHARS = 20

    /**
     * One turn's read corpus, pre-normalized: [joined] is
     * every source's full normalized text (a verbatim run
     * anywhere in a source matches against it, across the
     * source's own sentence boundaries); [sentences] is
     * each source sentence of echo size, for the converse
     * test (a source sentence carried inside a longer unit
     * of hers still marks the unit as an echo).
     */
    class EchoCorpus internal constructor(
        val joined: String,
        val sentences: List<String>
    )

    /** Builds the corpus from the turn's read sources —
     *  his message and the contents he and the tools put
     *  in front of her this turn. */
    fun echoCorpusOf(sources: List<String>): EchoCorpus {
        val joined = sources
            .map { normalizeEcho(it) }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        val sentences = ArrayList<String>()
        for (s in sources) {
            for (u in splitThoughtUnits(s)) {
                val n = normalizeEcho(u)
                if (n.length >= ECHO_MIN_CHARS) sentences.add(n)
            }
        }
        return EchoCorpus(joined, sentences)
    }

    /**
     * The echo test's normal form: case folded, every
     * non-alphanumeric run (markdown marks, punctuation,
     * newlines) collapsed to one space. Two texts that
     * differ only in dress normalize equal.
     */
    fun normalizeEcho(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex(" +"), " ")

    /**
     * Drops the echo units from [visible] — the text the
     * kind filter has already let through — against
     * [corpus]. A unit drops when its normalized form (at
     * echo size) stands verbatim in the corpus, or when it
     * carries a corpus sentence (at echo size) inside it.
     * When nothing drops, [visible] returns byte-identical:
     * the guard never re-dresses her own words.
     */
    fun dropEchoes(visible: String, corpus: EchoCorpus): String {
        if (visible.isEmpty()) return visible
        if (corpus.joined.isEmpty() && corpus.sentences.isEmpty()) return visible
        val units = splitThoughtUnits(visible)
        if (units.isEmpty()) return visible
        var dropped = false
        val kept = ArrayList<String>()
        for (u in units) {
            val n = normalizeEcho(u)
            val echo = n.length >= ECHO_MIN_CHARS && (
                corpus.joined.contains(n) ||
                    corpus.sentences.any { n.contains(it) }
                )
            if (echo) dropped = true else kept.add(u)
        }
        return if (!dropped) visible else kept.joinToString(" ")
    }
}
