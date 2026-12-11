package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaThinkingClassifier — the borderline stage of the
 * thinking filter (owner package, 2026-11-22 21:49–21:57
 * EST: classifier pastes + FILTER v2 + pipeline wiring).
 *
 * The pipeline's three-way decision, per sentence:
 *  1. Instant DROP — USER_INTENT_RE or VAGUE_FILLER_RE
 *     (NovaThinkingFilter). Zero model cost.
 *  2. Instant KEEP — HOW_TO_ACTION_RE (the shared
 *     concreteness definition). Zero model cost.
 *  3. BORDERLINE — everything else, batched into ONE
 *     classifier call per block, indices-only, temperature
 *     0, strict JSON schema.
 *
 * Decisions are recorded per original sentence index and
 * the kept sentences reassemble in the exact order she
 * wrote them — regex-kept and classifier-kept interleave
 * correctly.
 *
 * FAIL-CLOSED: any timeout, error, or malformed reply
 * yields an empty approval set — every borderline sentence
 * in the block drops. There is no retry inside the stream.
 *
 * The call rides HER OWN provider/router stack
 * ([RouterTransport] → NovaBrains.sendSyncForRole) — never
 * a separate OpenAI client.
 *
 * [ENABLED] is false in this preparation: the rules
 * pipeline is the shippable core, and the freeze decides
 * whether this stage ships enabled after judging its
 * latency. Async discipline for her stack (the owner's
 * wiring, translated): the call runs at block close, off
 * the answer path — text outside tags never waits on it —
 * on a worker thread, and a slow classifier delays only
 * that block's visible thinking, never her answer (see
 * NovaThinkingFilter.StreamFilter's async mode).
 */
object NovaThinkingClassifier {

    /** Ships disabled by default; the freeze flips this only on an explicit decision. */
    const val ENABLED: Boolean = false

    /** The role the classifier call dispatches under (an executor-tier role). */
    const val ROLE: String = "thinking-filter"

    val SYSTEM_PROMPT: String =
"""Classify each numbered thought sentence from an AI agent into one of two labels:
- ACTION_HOW: Describes what can be done, how to accomplish something, a concrete step/method/tool/approach, or a capability/option.
- OTHER: Restates what the user wants or asks, summarizes the prompt/goal, checks policy/constraints without proposing how to act, or is vague meta-commentary.

A sentence with action verbs but no named step, method, tool/path choice, target, or sequence step is OTHER.

Default to OTHER if a sentence mainly states user intent or is ambiguous. Do not rewrite or add commentary; return only JSON matching the schema."""

    /** The strict response schema of record: {results:[{index,label}]}. */
    fun schemaJson(): JSONObject = JSONObject()
        .put("type", "object")
        .put("additionalProperties", false)
        .put("required", JSONArray().put("results"))
        .put(
            "properties",
            JSONObject().put(
                "results",
                JSONObject()
                    .put("type", "array")
                    .put(
                        "items",
                        JSONObject()
                            .put("type", "object")
                            .put("additionalProperties", false)
                            .put("required", JSONArray().put("index").put("label"))
                            .put(
                                "properties",
                                JSONObject()
                                    .put("index", JSONObject().put("type", "integer").put("minimum", 1))
                                    .put(
                                        "label",
                                        JSONObject().put("type", "string")
                                            .put("enum", JSONArray().put("ACTION_HOW").put("OTHER"))
                                    )
                            )
                    )
            )
        )

    /** The user payload: numbered, quoted sentences, in order. */
    fun userPrompt(sentences: List<String>): String {
        val sb = StringBuilder("Classify these thought sentences in order:")
        sentences.forEachIndexed { i, s ->
            val esc = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
            sb.append('\n').append(i + 1).append(". \"").append(esc).append('"')
        }
        return sb.toString()
    }

    /**
     * Parse a classifier reply into the set of approved
     * 1-based indices. Malformed JSON, a missing results
     * array, an omitted index, or an out-of-range index all
     * fail closed: only indices explicitly labelled
     * ACTION_HOW are approved, and out-of-range values are
     * ignored.
     */
    fun parseActionIndices(raw: String?, sentenceCount: Int): Set<Int> {
        if (raw.isNullOrBlank()) return emptySet()
        return try {
            val results = JSONObject(raw).optJSONArray("results") ?: return emptySet()
            val out = HashSet<Int>()
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                if (item.optString("label") != "ACTION_HOW") continue
                val idx = item.optInt("index", -1)
                if (idx in 1..sentenceCount) out.add(idx)
            }
            out
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** The sentences a raw classifier reply approves, in their original order. */
    fun keepClassified(sentences: List<String>, rawReply: String?): List<String> {
        val approved = parseActionIndices(rawReply, sentences.size)
        return sentences.filterIndexed { i, _ -> (i + 1) in approved }
    }

    /** The classifier transport: one call, returns the raw reply text (or null on failure). */
    fun interface Transport {
        fun classify(sentences: List<String>): String?
    }

    /**
     * The production transport: a role-dispatched sync call
     * through NovaBrains — her own provider/router stack.
     * Temperature-0 and structured-output parameters are the
     * seam's contract; the generic role door does not carry
     * a response_format field, so the strict schema is
     * enforced by [parseActionIndices] on whatever returns.
     */
    class RouterTransport(private val ctx: Context) : Transport {
        override fun classify(sentences: List<String>): String? {
            val msgs = JSONArray().put(
                JSONObject().put("role", "user").put("content", userPrompt(sentences))
            )
            val reply = NovaBrains.sendSyncForRole(ctx, ROLE, SYSTEM_PROMPT, msgs, withTools = false)
            return if (reply.error == null) reply.text else null
        }
    }

    /** One sentence's pipeline decision, recorded at its original index. */
    data class SentenceDecision(
        val index: Int,
        val sentence: String,
        val outcome: String, // KEEP_RULE | DROP_RULE | KEEP_CLASSIFIER | DROP_CLASSIFIER | DROP_DISABLED
        val visibleText: String?
    )

    /** A judged block: the reassembled visible text + the per-index decisions. */
    data class BlockResult(val visibleText: String, val decisions: List<SentenceDecision>)

    /**
     * The pipeline wiring for one completed block (and, by
     * the shared definition, for any list of units):
     * instant drops and keeps first, then ONE classifier
     * call for the block's borderline sentences, then a
     * merge by original index. [enabled] defaults to the
     * build's [ENABLED]; fixtures pass it explicitly with
     * stub transports. Any transport failure — throw,
     * timeout, null, malformed — drops every borderline
     * sentence in the block; instant keeps survive.
     */
    fun judgeBlock(raw: String, transport: Transport?, enabled: Boolean = ENABLED): BlockResult =
        judgeSentences(NovaThinkingFilter.splitThoughtUnits(raw), transport, enabled)

    fun judgeSentences(
        units: List<String>,
        transport: Transport?,
        enabled: Boolean = ENABLED
    ): BlockResult {
        val visible = HashMap<Int, String>()
        val outcomes = HashMap<Int, String>()
        val borderline = ArrayList<Int>()
        units.forEachIndexed { i, u ->
            val extracted = NovaThinkingFilter.extractHowClause(u)
            when {
                extracted != null -> {
                    visible[i] = extracted
                    outcomes[i] = "KEEP_RULE"
                }
                NovaThinkingFilter.hasUserIntent(u) || NovaThinkingFilter.isVagueFiller(u) -> {
                    outcomes[i] = "DROP_RULE"
                }
                NovaThinkingFilter.matchesHowToAction(u) -> {
                    visible[i] = u
                    outcomes[i] = "KEEP_RULE"
                }
                else -> borderline.add(i)
            }
        }
        if (borderline.isNotEmpty()) {
            val borderlineUnits = borderline.map { units[it] }
            val approved: Set<Int> = if (enabled && transport != null) {
                try {
                    val raw = transport.classify(borderlineUnits)
                    // Indices in the reply are 1-based WITHIN
                    // the borderline sublist; map back to the
                    // block's original indices at the merge.
                    parseActionIndices(raw, borderlineUnits.size)
                } catch (e: Exception) {
                    emptySet()
                }
            } else {
                emptySet()
            }
            borderline.forEachIndexed { pos, origIdx ->
                if ((pos + 1) in approved) {
                    visible[origIdx] = units[origIdx]
                    outcomes[origIdx] = "KEEP_CLASSIFIER"
                } else {
                    outcomes[origIdx] = if (enabled && transport != null) "DROP_CLASSIFIER" else "DROP_DISABLED"
                }
            }
        }
        val decisions = units.mapIndexed { i, u ->
            SentenceDecision(i, u, outcomes[i] ?: "DROP_RULE", visible[i])
        }
        val text = visible.entries.sortedBy { it.key }.joinToString(" ") { it.value }
        return BlockResult(text, decisions)
    }
}
