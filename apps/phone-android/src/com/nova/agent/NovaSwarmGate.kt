package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSwarmGate — the ADVERSARIAL SWARM gate (Level 5,
 * Lane F, owner order 2026-11-29: "build everything we just
 * said"). Her sub-agents check each other's work BEFORE a
 * result stands: every worker result that would be folded
 * into a deciding turn as standing work first goes to a
 * DIFFERENT worker — never its own maker — whose whole job
 * is to attack it: check its claims against the task it was
 * given, hunt invented facts, missed parts and
 * contradictions, and end with one verdict line.
 *
 * THE DISCIPLINE (fail-closed, the fold discipline carried
 * one step further):
 *  - A result stands ONLY on a verifier's PASS. A FAIL, a
 *    verifier that could not run, a reply with no verdict
 *    line, and a part no other worker was available to
 *    check all land the same way: the result does NOT
 *    stand, and the rejection is NAMED in the fold in the
 *    part's own slot, with the verifier's reason and the
 *    returned text still visible under the rejection —
 *    named and returned, never silently passed and never
 *    silently dropped.
 *  - A worker never verifies its own part (assignment
 *    skips the maker's slug; when the only candidate is
 *    the maker, the part goes unverdicted and does not
 *    stand — nobody marks their own work here).
 *  - A part that already failed (WorkerResult.ok false)
 *    never stood and is not verified into standing: it
 *    rides the fold as the failure it landed as.
 *
 * THE SHAPE OF THE ROAD. The gate core is pure over the
 * shipped roster machinery ([RosterExecutor.WorkerResult])
 * — the same part shape Lane A's sub-agent registry
 * (NovaSubAgents) settles runs into, so at the merge the
 * gate takes a settled run's parts exactly as they land.
 * Running the verifiers is a seam ([verifyParts]' run
 * argument): production plugs RosterExecutor.execute with
 * NovaChat's worker runner (the shipped worker road, the
 * same one Lane A's runtime rides); fixtures plug the
 * same executor with a fake brain. Nothing here is a
 * second loop and no worker here acts in the owner's
 * name — verifiers run on the sealed read-only worker
 * door like every roster worker.
 *
 * THE SWITCH. His switch, in her settings under
 * [GATE_KEY]: the gate stands ON by default. Off, the
 * automatic gate in the loop does not run and the
 * adversarial_verify tool refuses by name — unverified
 * work is never dressed as verified.
 */
object NovaSwarmGate {

    const val GATE_KEY = "swarmGate.v1"

    /** The most parts one gate pass checks — Lane A's
     *  MAX_SWARM_PARTS, carried: a swarm is at most six
     *  parts as one piece, so its gate is too. */
    const val MAX_PARTS = 6

    /** A candidate result past this cap is refused whole
     *  at the tool door, never silently cut — a truncated
     *  result cannot be honestly verified. */
    const val RESULT_CAP = 6000

    /** A task past this cap is refused whole at the tool
     *  door — Lane A's TASK_CAP, carried. */
    const val TASK_CAP = 4000

    const val VERDICT_LINE = "VERDICT:"

    // ---------- verdicts ----------

    data class Verdict(
        val verifierSlug: String,
        val verifierName: String,
        val targetSlug: String,
        val pass: Boolean,
        val reason: String,
        val raw: String
    )

    data class ParsedVerdict(val pass: Boolean, val reason: String)

    /** Parse a verifier's reply for its verdict. The LAST
     *  line opening with VERDICT: decides (a verifier may
     *  quote the instruction's sample lines while it works;
     *  its own verdict is the one it ends on). Fail-closed:
     *  no verdict line is a FAIL — unverdicted work does
     *  not stand. */
    fun parseVerdict(text: String): ParsedVerdict {
        var found: ParsedVerdict? = null
        for (line in text.lines()) {
            val t = line.trim()
            if (!t.startsWith(VERDICT_LINE, ignoreCase = true)) continue
            val rest = t.substring(VERDICT_LINE.length).trim()
            found = when {
                rest.startsWith("PASS", ignoreCase = true) ->
                    ParsedVerdict(true, rest.substring(4).trim().trim('—', '-', ':', ' '))
                rest.startsWith("FAIL", ignoreCase = true) ->
                    ParsedVerdict(
                        false,
                        rest.substring(4).trim().trim('—', '-', ':', ' ')
                            .ifEmpty { "the verifier failed it without stating a reason" }
                    )
                else -> ParsedVerdict(false, "the verifier's verdict line was malformed: \"$t\"")
            }
        }
        return found ?: ParsedVerdict(
            false,
            "the verifier returned no verdict line — unverdicted work does not stand"
        )
    }

    /** The adversarial brief a verifier worker runs under:
     *  the maker's task and its returned result, and the
     *  charge to attack it. The verdict line is demanded
     *  in exactly the form [parseVerdict] reads. */
    fun verificationTask(part: RosterExecutor.WorkerResult): String =
        "Adversarial check — you did NOT do this work; another worker did. Your job is to try to break its result before it stands.\n\n" +
            "The task the worker was given:\n${part.task}\n\n" +
            "What the worker (${part.name}, ${part.slug}) returned:\n${part.text}\n\n" +
            "Check it hard against the task: every claim you can test, any fact that looks invented or unsupported, " +
            "any part of the task missed, any contradiction inside the result. Do not redo the whole job and do not " +
            "grade effort — judge only whether THIS result can stand as the answer to THIS task.\n\n" +
            "End your reply with exactly one verdict line, in this form:\n" +
            "VERDICT: PASS\n" +
            "or\n" +
            "VERDICT: FAIL — <the reason, in one line>"

    /** Assign one verifier per part, adversarially: the
     *  verifier is never the part's own maker. The work
     *  is spread — the least-drawn eligible candidate
     *  takes each part (ties broken by a search order
     *  that rotates with the part index), so one verifier
     *  does not draw every part while others stand idle.
     *  A part that already failed needs no verifier
     *  (null); a part with no eligible verifier also
     *  gets null — and goes unverdicted, which the gate
     *  treats as not standing, named. */
    fun assignVerifiers(
        parts: List<RosterExecutor.WorkerResult>,
        candidates: List<String>
    ): List<String?> {
        val clean = candidates.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val used = HashMap<String, Int>()
        return parts.mapIndexed { i, part ->
            if (!part.ok) null
            else {
                var chosen: String? = null
                var chosenUsed = Int.MAX_VALUE
                for (k in clean.indices) {
                    val cand = clean[(i + k) % clean.size]
                    if (cand == part.slug) continue
                    val u = used[cand] ?: 0
                    if (u < chosenUsed) {
                        chosen = cand
                        chosenUsed = u
                    }
                }
                if (chosen != null) used[chosen] = chosenUsed + 1
                chosen
            }
        }
    }

    // ---------- the gate ----------

    /** One part after the gate: the part as it landed, and
     *  its verdict — null only for a part that never stood
     *  (ok false), which carries no verdict because there
     *  was nothing to verify into standing. */
    data class CheckedPart(
        val part: RosterExecutor.WorkerResult,
        val verdict: Verdict?
    )

    class Outcome(val checked: List<CheckedPart>) {
        /** Parts that stand: landed ok AND verified PASS. */
        val standing: List<RosterExecutor.WorkerResult> =
            checked.filter { it.part.ok && it.verdict?.pass == true }.map { it.part }

        /** Parts that landed ok but do NOT stand — each
         *  with the verdict that stopped it. */
        val rejected: List<CheckedPart> =
            checked.filter { it.part.ok && it.verdict?.pass != true }

        /** Parts that landed as failures; they never stood. */
        val failedParts: List<RosterExecutor.WorkerResult> =
            checked.filter { !it.part.ok }.map { it.part }

        val allStanding: Boolean = rejected.isEmpty()
    }

    /** Run the gate over [parts]. [runVerifiers] runs
     *  verifier subtasks and returns their results IN
     *  SUBTASK ORDER (RosterExecutor.execute's contract).
     *  Every part that landed ok leaves with a verdict —
     *  a real one, or the gate's own named verdict when no
     *  verifier could be assigned or the verifier could
     *  not run. Nothing is silently passed. */
    fun verifyParts(
        parts: List<RosterExecutor.WorkerResult>,
        candidates: List<String>,
        runVerifiers: (List<RosterExecutor.Subtask>) -> List<RosterExecutor.WorkerResult>
    ): Outcome {
        val assignments = assignVerifiers(parts, candidates)
        val subtasks = ArrayList<RosterExecutor.Subtask>()
        val subtaskPartIndex = ArrayList<Int>()
        parts.forEachIndexed { i, part ->
            val v = assignments[i]
            if (part.ok && v != null) {
                subtasks.add(RosterExecutor.Subtask(v, verificationTask(part)))
                subtaskPartIndex.add(i)
            }
        }
        val verifierResults: List<RosterExecutor.WorkerResult> =
            if (subtasks.isEmpty()) emptyList()
            else try {
                runVerifiers(subtasks)
            } catch (e: Exception) {
                subtasks.map {
                    RosterExecutor.WorkerResult(
                        it.slug, it.slug, it.task, false,
                        "the verifier could not run — ${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        val resultByPart = HashMap<Int, RosterExecutor.WorkerResult>()
        subtaskPartIndex.forEachIndexed { k, partIndex ->
            verifierResults.getOrNull(k)?.let { resultByPart[partIndex] = it }
        }
        val checked = parts.mapIndexed { i, part ->
            if (!part.ok) return@mapIndexed CheckedPart(part, null)
            val verifierSlug = assignments[i]
            val verdict = when {
                verifierSlug == null -> Verdict(
                    "", "the gate", part.slug, false,
                    "no other worker was available to check this part — a result nobody checked does not stand",
                    ""
                )
                else -> {
                    val vr = resultByPart[i]
                    when {
                        vr == null -> Verdict(
                            verifierSlug, verifierSlug, part.slug, false,
                            "the verifier returned nothing — unverdicted work does not stand", ""
                        )
                        !vr.ok -> Verdict(
                            verifierSlug, vr.name, part.slug, false,
                            "the verifier could not run: ${vr.text}", vr.text
                        )
                        else -> {
                            val parsed = parseVerdict(vr.text)
                            Verdict(verifierSlug, vr.name, part.slug, parsed.pass, parsed.reason, vr.text)
                        }
                    }
                }
            }
            CheckedPart(part, verdict)
        }
        return Outcome(checked)
    }

    /** The fold the deciding turn reads after the gate:
     *  standing parts as ordinary worker results (through
     *  the shipped fold), failed parts as the failures
     *  they landed as, and every rejected part NAMED in
     *  its slot — rejected by whom, why, and what it had
     *  returned, so the deciding mind sees the rejection
     *  and the rejected work, and can never mistake one
     *  for standing work. */
    fun foldText(outcome: Outcome): String {
        val blocks = outcome.checked.map { cp ->
            val part = cp.part
            when {
                !part.ok -> "Worker result — ${part.name} (${part.slug}):\n${part.text}"
                cp.verdict?.pass == true ->
                    "Worker result — ${part.name} (${part.slug}) — verified standing by ${cp.verdict.verifierName}:\n${part.text}"
                else -> {
                    val v = cp.verdict
                    "Worker result — ${part.name} (${part.slug}): REJECTED by ${v?.verifierName ?: "the gate"} — " +
                        "${v?.reason ?: "no verdict"}.\nThis result does NOT stand. What it returned was:\n${part.text}"
                }
            }
        }
        return blocks.joinToString("\n\n")
    }

    /** The gate's own report, in her voice: how many
     *  stood, how many were rejected and by whom, how
     *  many had already failed — nothing folded away. */
    fun reportFor(outcome: Outcome): String {
        val total = outcome.checked.size
        val sb = StringBuilder()
        sb.append(
            "Adversarial swarm gate: ${outcome.standing.size} of $total part(s) verified standing"
        )
        if (outcome.failedParts.isNotEmpty()) {
            sb.append("; ${outcome.failedParts.size} part(s) had already failed and never stood")
        }
        sb.append(".")
        for (cp in outcome.rejected) {
            val v = cp.verdict
            sb.append(
                "\nRejected — ${cp.part.name} (${cp.part.slug}), checked by ${v?.verifierName ?: "the gate"}: " +
                    (v?.reason ?: "no verdict")
            )
        }
        return sb.toString()
    }

    // ---------- the tool door's argument seam ----------

    /** Parse an adversarial_verify call's parts
     *  ([{agent, name, task, result}]) into worker
     *  results to be gated. Refused whole, named, on a
     *  malformed call — nothing is silently cut or
     *  substituted. */
    fun parsePartsArg(partsJson: JSONArray): Pair<List<RosterExecutor.WorkerResult>?, String?> {
        if (partsJson.length() == 0) return null to "adversarial_verify needs at least one part — the agent, its task and the result it returned."
        if (partsJson.length() > MAX_PARTS) {
            return null to "that is ${partsJson.length()} parts — one gate pass checks at most $MAX_PARTS. Nothing was verified."
        }
        val out = ArrayList<RosterExecutor.WorkerResult>()
        for (i in 0 until partsJson.length()) {
            val p = partsJson.optJSONObject(i)
                ?: return null to "part ${i + 1} is not an object with agent, task and result — nothing was verified."
            val agent = p.optString("agent", "").trim()
            val name = p.optString("name", "").trim().ifEmpty { agent }
            val task = p.optString("task", "").trim()
            val result = p.optString("result", "")
            if (agent.isEmpty()) return null to "part ${i + 1} names no agent — nothing was verified."
            if (task.isEmpty()) return null to "part ${i + 1} carries no task — nothing was verified."
            if (task.length > TASK_CAP) return null to "part ${i + 1}'s task is ${task.length} characters — a part's task is capped at $TASK_CAP. Nothing was verified."
            if (result.isBlank()) return null to "part ${i + 1} carries no result — there is nothing to verify. Nothing was verified."
            if (result.length > RESULT_CAP) {
                return null to "part ${i + 1}'s result is ${result.length} characters — a result past $RESULT_CAP cannot be honestly verified and is never silently cut. Nothing was verified."
            }
            out.add(RosterExecutor.WorkerResult(agent, name, task, true, result))
        }
        return out to null
    }

    // ---------- the store glue (his switch) ----------

    fun gateRoot(): JSONObject {
        val root = NovaStore.settings().optJSONObject(GATE_KEY)
        if (root != null) return root
        val fresh = JSONObject().put("enabled", true)
        NovaStore.settings().put(GATE_KEY, fresh)
        return fresh
    }

    /** The gate stands ON unless he switched it off. */
    fun gateEnabled(): Boolean =
        NovaStore.settings().optJSONObject(GATE_KEY)?.optBoolean("enabled", true) ?: true

    fun setGateEnabled(on: Boolean) {
        gateRoot().put("enabled", on)
        try {
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    fun statusText(): String =
        if (gateEnabled()) {
            "The adversarial swarm gate is ON: a sub-agent's result stands only when a different worker has checked it and passed it. Rejections are named in their slots."
        } else {
            "The adversarial swarm gate is OFF (your switch): sub-agent results land unverified, and nothing here will call them verified."
        }

    // ---------- tool declarations ----------

    const val VERIFY_DESC: String =
        "Run the adversarial swarm gate over worker results before they stand. Give the parts a sub-agent produced (agent, its task, the result it returned) and, optionally, the verifier workers to check them — each part is checked by a DIFFERENT worker whose job is to break the result: invented facts, missed parts, contradictions. A part stands only on its verifier's PASS; a rejection comes back named, with the reason, in the part's slot. A worker never checks its own part. Actions: verify, status, switch."

    fun oaVerifyTool(): JSONObject = NovaToolSchema.oaTool(
        "adversarial_verify", VERIFY_DESC,
        JSONObject()
            .put("action", NovaToolSchema.oaEnum("verify", "status", "switch"))
            .put(
                "parts",
                JSONObject()
                    .put("type", "array")
                    .put("description", "For verify: the parts to gate — one object per worker result, each with agent (its roster slug or defined shape), task (the task it was given) and result (what it returned). At most 6 parts; a result is capped at 6000 characters and is refused whole past it, never cut.")
                    .put(
                        "items",
                        JSONObject()
                            .put("type", "object")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("agent", JSONObject().put("type", "string"))
                                    .put("name", JSONObject().put("type", "string"))
                                    .put("task", JSONObject().put("type", "string"))
                                    .put("result", JSONObject().put("type", "string"))
                            )
                            .put("required", JSONArray().put("agent").put("task").put("result"))
                    )
            )
            .put(
                "verifiers",
                JSONObject()
                    .put("type", "array")
                    .put("description", "For verify, optional: the worker slugs to check with. Left empty, every roster worker and defined shape except a part's own maker is eligible.")
                    .put("items", JSONObject().put("type", "string"))
            )
            .put("state", NovaToolSchema.oaEnum("on", "off")),
        listOf("action")
    )

    fun gVerifyTool(): JSONObject = NovaToolSchema.gTool(
        "adversarial_verify", VERIFY_DESC,
        JSONObject()
            .put("action", NovaToolSchema.gEnum("verify", "status", "switch"))
            .put(
                "parts",
                JSONObject()
                    .put("type", "ARRAY")
                    .put(
                        "items",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("agent", JSONObject().put("type", "STRING"))
                                    .put("name", JSONObject().put("type", "STRING"))
                                    .put("task", JSONObject().put("type", "STRING"))
                                    .put("result", JSONObject().put("type", "STRING"))
                            )
                    )
            )
            .put(
                "verifiers",
                JSONObject()
                    .put("type", "ARRAY")
                    .put("items", JSONObject().put("type", "STRING"))
            )
            .put("state", NovaToolSchema.gEnum("on", "off")),
        listOf("action")
    )
}
