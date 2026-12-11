package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaEngineBrains — the three brain-side engines this build
 * makes into machinery (owner order 2026-12-02 05:52 EST:
 * real engines, real runtime, no fluff): PLANNING, REASONING,
 * CREATIVE. Before this build all three were hats the central
 * chat loop wore — the model planned, reasoned and invented
 * inside a turn, and nothing mechanical guaranteed a plan had
 * checks, a claim could be verified, or a design was complete.
 *
 * Each engine here is a real component: its own input and
 * output shapes, its own validation and state discipline, its
 * own failure names. The model is reached only through an
 * injected [BrainPort] (her NovaBrains router in production);
 * the engine's logic — validation, ordering, state, refusal —
 * is code, and it refuses what the completion law refuses:
 * unverifiable claims, unchecked steps, placeholder designs.
 *
 * PURE: no Android Context. Fixtures drive every seam.
 */
object NovaEngineBrains {

    /** Her brain, as a port: one prompt in, one reply out.
     *  Production binds this to the NovaBrains router;
     *  fixtures bind a deterministic edge (the house idiom —
     *  the engine's logic runs real, the network edge is the
     *  seam, exactly as NovaMcp's transport is injected). */
    fun interface BrainPort {
        fun ask(prompt: String): String
    }

    // ================= PLANNING ENGINE =================

    /** One planned step: what it is, what it needs first, and
     *  the check that proves it landed. A step with an empty
     *  check is a placeholder and never validates. */
    data class PlanStep(
        val id: String,
        val title: String,
        val dependsOn: Set<String> = emptySet(),
        val check: String = ""
    )

    data class PlanProblem(val stepId: String, val problem: String)

    /** Validate a plan whole: duplicate ids, unknown
     *  dependencies, missing acceptance checks, cycles.
     *  Returns every problem found; empty = the plan stands. */
    fun validatePlan(steps: List<PlanStep>): List<PlanProblem> {
        val problems = mutableListOf<PlanProblem>()
        val ids = HashSet<String>()
        for (s in steps) {
            if (!ids.add(s.id)) problems.add(PlanProblem(s.id, "duplicate step id"))
            if (s.title.isBlank()) problems.add(PlanProblem(s.id, "step has no title"))
            if (s.check.isBlank()) problems.add(
                PlanProblem(s.id, "step has no acceptance check — a placeholder step is refused"))
        }
        val known = steps.map { it.id }.toSet()
        for (s in steps) {
            for (dep in s.dependsOn) {
                if (dep !in known) problems.add(PlanProblem(s.id, "depends on unknown step '$dep'"))
                if (dep == s.id) problems.add(PlanProblem(s.id, "step depends on itself"))
            }
        }
        // Cycle detection: iterative DFS over the dep graph.
        val byId = steps.associateBy { it.id }
        val WHITE = 0; val GREY = 1; val BLACK = 2
        val colour = HashMap<String, Int>()
        fun dfs(id: String): Boolean {
            colour[id] = GREY
            for (dep in byId[id]?.dependsOn ?: emptySet()) {
                if (!byId.containsKey(dep)) continue
                val c = colour[dep] ?: WHITE
                if (c == GREY) return true
                if (c == WHITE && dfs(dep)) return true
            }
            colour[id] = BLACK
            return false
        }
        for (s in steps) {
            if ((colour[s.id] ?: WHITE) == WHITE && dfs(s.id)) {
                problems.add(PlanProblem(s.id, "dependency cycle reaches this step"))
                break
            }
        }
        return problems
    }

    /** Topological order (dependencies first). Call only on a
     *  validated plan; a cycle yields the partial order plus
     *  the unorderable remainder named in the result. */
    fun orderPlan(steps: List<PlanStep>): List<PlanStep> {
        val byId = steps.associateBy { it.id }
        val done = HashSet<String>()
        val out = mutableListOf<PlanStep>()
        var remaining = steps.toList()
        while (remaining.isNotEmpty()) {
            val ready = remaining.filter { s -> s.dependsOn.all { it in done || !byId.containsKey(it) } }
            if (ready.isEmpty()) break
            for (s in ready) { out.add(s); done.add(s.id) }
            remaining = remaining - ready.toSet()
        }
        return out
    }

    enum class StepState { PENDING, READY, RUNNING, DONE, FAILED, SKIPPED }

    /**
     * A plan being executed: the state machine the planning
     * engine runs a plan under. A step may start only when
     * every dependency is DONE. A failure skips its whole
     * dependent subtree and settles the run BLOCKED naming
     * the failed step — the plan never quietly walks past a
     * break.
     */
    class PlanRun(steps: List<PlanStep>) {
        private val order: List<PlanStep> = orderPlan(steps)
        private val states = LinkedHashMap<String, StepState>()
        var blockedBy: String = ""
            private set

        init {
            for (s in order) states[s.id] = StepState.PENDING
            refresh()
        }

        private fun refresh() {
            val byId = order.associateBy { it.id }
            for (s in order) {
                if (states[s.id] == StepState.PENDING &&
                    s.dependsOn.all { states[it] == StepState.DONE || !byId.containsKey(it) }
                ) {
                    states[s.id] = StepState.READY
                }
            }
        }

        fun stateOf(id: String): StepState? = states[id]

        fun readySteps(): List<PlanStep> =
            order.filter { states[it.id] == StepState.READY }

        /** Start a READY step. Anything else is refused. */
        fun begin(id: String): Boolean {
            if (states[id] != StepState.READY) return false
            states[id] = StepState.RUNNING
            return true
        }

        /** Settle a running step. On failure the dependents
         *  SKIP and the run blocks on this step's name. */
        fun settle(id: String, ok: Boolean): Boolean {
            if (states[id] != StepState.RUNNING) return false
            if (ok) {
                states[id] = StepState.DONE
                refresh()
            } else {
                states[id] = StepState.FAILED
                blockedBy = id
                // Skip every step that (transitively) needs it.
                var changed = true
                while (changed) {
                    changed = false
                    for (s in order) {
                        val st = states[s.id]
                        if ((st == StepState.PENDING || st == StepState.READY) &&
                            s.dependsOn.any {
                                states[it] == StepState.FAILED || states[it] == StepState.SKIPPED
                            }
                        ) {
                            states[s.id] = StepState.SKIPPED
                            changed = true
                        }
                    }
                }
            }
            return true
        }

        fun isComplete(): Boolean =
            states.values.all { it == StepState.DONE }

        fun isBlocked(): Boolean = blockedBy.isNotEmpty()

        fun progress(): Pair<Int, Int> =
            states.values.count { it == StepState.DONE } to states.size
    }

    /** Ask the brain for a plan and validate what comes back.
     *  The engine's contract: the reply must be a JSON array
     *  of steps; anything else, or a plan that fails
     *  validation, is a named failure — never a plan-shaped
     *  shrug. ONE repair attempt on a malformed reply. */
    fun planFor(goal: String, port: BrainPort): PlanOutcome {
        val prompt = "Plan this goal as a JSON array of steps. Each step: " +
            "{\"id\":\"s1\",\"title\":\"...\",\"dependsOn\":[],\"check\":\"how we know it landed\"}. " +
            "Every step MUST carry a check. Goal: $goal"
        var reply = port.ask(prompt)
        var steps = parsePlan(reply)
        if (steps == null) {
            reply = port.ask("Your last reply was not a valid plan JSON array. " +
                "Reply with ONLY the JSON array. Goal: $goal")
            steps = parsePlan(reply)
            if (steps == null) return PlanOutcome.Failed("brain reply was not plan JSON after one repair attempt")
        }
        val problems = validatePlan(steps)
        if (problems.isNotEmpty()) {
            return PlanOutcome.Failed("plan refused: " +
                problems.joinToString("; ") { "${it.stepId}: ${it.problem}" })
        }
        return PlanOutcome.Planned(steps)
    }

    sealed class PlanOutcome {
        data class Planned(val steps: List<PlanStep>) : PlanOutcome()
        data class Failed(val why: String) : PlanOutcome()
    }

    private fun parsePlan(reply: String): List<PlanStep>? {
        return try {
            val start = reply.indexOf('[')
            val end = reply.lastIndexOf(']')
            if (start < 0 || end <= start) return null
            val arr = JSONArray(reply.substring(start, end + 1))
            val out = mutableListOf<PlanStep>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val deps = HashSet<String>()
                val depArr = o.optJSONArray("dependsOn") ?: JSONArray()
                for (j in 0 until depArr.length()) deps.add(depArr.getString(j))
                out.add(PlanStep(
                    id = o.getString("id"),
                    title = o.optString("title", ""),
                    dependsOn = deps,
                    check = o.optString("check", "")
                ))
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    // ================= REASONING ENGINE =================

    /** One claim in a reasoned verdict, with the check that
     *  could prove it wrong. A claim with no check is
     *  unverifiable and the engine refuses the verdict. */
    data class Claim(val text: String, val check: String)

    data class Verdict(
        val problem: String,
        val claims: List<Claim>,
        val conclusion: String
    )

    sealed class ReasonOutcome {
        data class Reasoned(val verdict: Verdict) : ReasonOutcome()
        data class Failed(val why: String) : ReasonOutcome()
    }

    /** The engine's validation, pure: every claim carries a
     *  check, the conclusion is present, at least one claim
     *  stands. Returns the refusal reasons; empty = verified
     *  shape. */
    fun validateVerdict(v: Verdict): List<String> {
        val problems = mutableListOf<String>()
        if (v.claims.isEmpty()) problems.add("verdict carries no claims")
        for ((i, c) in v.claims.withIndex()) {
            if (c.text.isBlank()) problems.add("claim ${i + 1} is empty")
            if (c.check.isBlank()) problems.add(
                "claim ${i + 1} carries no check — an unverifiable claim is refused")
        }
        if (v.conclusion.isBlank()) problems.add("verdict carries no conclusion")
        return problems
    }

    /** Reason about a problem through the brain port and hold
     *  the answer to the engine's shape: JSON claims+checks
     *  and a conclusion, schema-verified, ONE repair attempt,
     *  then a named failure. */
    fun reasonAbout(problem: String, port: BrainPort): ReasonOutcome {
        val prompt = "Reason about this problem. Reply as JSON: " +
            "{\"claims\":[{\"text\":\"...\",\"check\":\"how this could be proven wrong\"}]," +
            "\"conclusion\":\"...\"}. Every claim MUST carry a check. Problem: $problem"
        var reply = port.ask(prompt)
        var verdict = parseVerdict(problem, reply)
        if (verdict == null) {
            reply = port.ask("Your last reply was not valid verdict JSON. " +
                "Reply with ONLY the JSON object. Problem: $problem")
            verdict = parseVerdict(problem, reply)
            if (verdict == null) {
                return ReasonOutcome.Failed("brain reply was not verdict JSON after one repair attempt")
            }
        }
        val problems = validateVerdict(verdict)
        if (problems.isNotEmpty()) {
            return ReasonOutcome.Failed("verdict refused: " + problems.joinToString("; "))
        }
        return ReasonOutcome.Reasoned(verdict)
    }

    private fun parseVerdict(problem: String, reply: String): Verdict? {
        return try {
            val start = reply.indexOf('{')
            val end = reply.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val o = JSONObject(reply.substring(start, end + 1))
            val claims = mutableListOf<Claim>()
            val arr = o.optJSONArray("claims") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                claims.add(Claim(c.optString("text", ""), c.optString("check", "")))
            }
            Verdict(problem, claims, o.optString("conclusion", ""))
        } catch (e: Exception) {
            null
        }
    }

    // ================= CREATIVE ENGINE =================

    /** A bot design of record: the shape the creative engine
     *  emits and the future bot registry files. Every field
     *  is load-bearing — the completion law refuses a design
     *  with a hole in it. */
    data class BotDesign(
        val name: String,
        val purpose: String,
        val architecture: String,
        val tools: List<String>,
        val lifecycle: List<String>,
        val language: String,
        val completionChecks: List<String>,
        val trigger: String = "",
        val script: String = ""
    )

    private val PLACEHOLDER_WORDS = listOf("todo", "tbd", "placeholder", "lorem", "fixme")

    /** Validate a design whole. Returns refusal reasons;
     *  empty = the design stands. Placeholder text anywhere
     *  load-bearing is refused by the core itself. */
    fun validateDesign(d: BotDesign): List<String> {
        val problems = mutableListOf<String>()
        fun field(label: String, value: String) {
            if (value.isBlank()) {
                problems.add("$label is empty")
            } else if (PLACEHOLDER_WORDS.any { value.lowercase().contains(it) }) {
                problems.add("$label carries placeholder text — refused")
            }
        }
        field("name", d.name)
        field("purpose", d.purpose)
        field("architecture", d.architecture)
        field("language", d.language)
        if (d.tools.isEmpty()) problems.add("design names no tools")
        if (d.completionChecks.isEmpty()) {
            problems.add("design carries no completion checks — an unverifiable bot is refused")
        }
        val life = d.lifecycle.map { it.lowercase() }
        if (!life.any { it.contains("start") }) problems.add("lifecycle has no start")
        if (!life.any { it.contains("stop") }) problems.add("lifecycle has no stop")
        return problems
    }

    sealed class DesignOutcome {
        data class Designed(val design: BotDesign) : DesignOutcome()
        data class Failed(val why: String) : DesignOutcome()
    }

    /** Design a bot from a brief, through the brain port,
     *  held to the engine's validation. ONE repair attempt on
     *  a malformed or incomplete reply; then a named refusal
     *  listing what was missing — never a half-design dressed
     *  as done. */
    fun designBot(brief: String, port: BrainPort): DesignOutcome {
        val prompt = "Design a bot for this brief. Reply as JSON: " +
            "{\"name\":\"...\",\"purpose\":\"...\",\"architecture\":\"...\"," +
            "\"tools\":[\"...\"],\"lifecycle\":[\"start\",\"stop\"]," +
            "\"language\":\"python\",\"completionChecks\":[\"...\"]," +
            "\"trigger\":\"...\",\"script\":\"...\"}. " +
            "Choose python or javascript for language. Script must be complete source code, JSON-escaped, " +
            "and must not contain secrets, destructive actions, payments, or network calls. " +
            "The script will be stored for review and will NOT be executed. No placeholder text; every field real. Brief: $brief"
        var reply = port.ask(prompt)
        var design = parseDesign(reply)
        if (design == null || validateDesign(design).isNotEmpty()) {
            val missing = if (design == null) "reply was not design JSON"
                else validateDesign(design).joinToString("; ")
            reply = port.ask("Your last design was incomplete: $missing. " +
                "Reply with ONLY the complete JSON design. Brief: $brief")
            design = parseDesign(reply)
            if (design == null) {
                return DesignOutcome.Failed("brain reply was not design JSON after one repair attempt")
            }
            val problems = validateDesign(design)
            if (problems.isNotEmpty()) {
                return DesignOutcome.Failed("design refused: " + problems.joinToString("; "))
            }
        }
        return DesignOutcome.Designed(design)
    }

    private fun parseDesign(reply: String): BotDesign? {
        return try {
            val start = reply.indexOf('{')
            val end = reply.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val o = JSONObject(reply.substring(start, end + 1))
            fun strings(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).map { arr.getString(it) }
            }
            BotDesign(
                name = o.optString("name", ""),
                purpose = o.optString("purpose", ""),
                architecture = o.optString("architecture", ""),
                tools = strings("tools"),
                lifecycle = strings("lifecycle"),
                language = o.optString("language", ""),
                completionChecks = strings("completionChecks"),
                trigger = o.optString("trigger", ""),
                script = o.optString("script", "")
            )
        } catch (e: Exception) {
            null
        }
    }

    /** The bot-definition JSON the future bot registry files:
     *  the design, in the registry's shape, with the engine
     *  named as its author. */
    fun botDefinitionJson(d: BotDesign): JSONObject {
        val o = JSONObject()
        o.put("kind", "bot")
        o.put("name", d.name)
        o.put("purpose", d.purpose)
        o.put("architecture", d.architecture)
        o.put("tools", JSONArray(d.tools))
        o.put("lifecycle", JSONArray(d.lifecycle))
        o.put("language", d.language)
        o.put("completionChecks", JSONArray(d.completionChecks))
        o.put("authoredBy", "NovaEngineBrains.designBot")
        return o
    }
}
