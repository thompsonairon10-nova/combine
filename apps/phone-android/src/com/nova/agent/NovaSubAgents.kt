package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSubAgents — sub-agents and workflows inside her unified
 * loop (Sister set, Lane A, owner word "Yes build now please",
 * 2026-11-29). The model-facing doors onto the shipped roster
 * worker machinery (vc92 Lane I): where roster staffing is
 * Nova's own automatic call on a stated need, these tools are
 * HER deliberate hand — she invokes a worker on a bounded task,
 * defines a worker shape of her own, runs several workers as
 * one swarm, and runs a named workflow as one job.
 *
 * THE SHAPE OF THE ROAD. A sub-agent is a roster worker: a
 * bounded brain loop on the WORKER seat (NovaChat's
 * runRosterWorker), read-only by the sealed worker door — a
 * worker never acts in the owner's name, never waits on a UI
 * gate, and its result lands back in her loop as tool output,
 * under the standing evidence order: a worker's say is a tool
 * result, never proof on its own. Nothing here is a second
 * loop: the workers ride the shipped executor
 * ([RosterExecutor]) and the shipped worker loop; this file is
 * the pure core (shapes, workflow definitions, the run
 * registry, the workflow engine, the report composer) plus the
 * NovaStore glue and the tool declarations. The Android-side
 * runtime that drives real workers lives in NovaChat beside
 * runRosterWorker, where the worker loop lives.
 *
 * RUNS ARE HANDLES, NOT ANSWERS. invoke / swarm / run_workflow
 * open a run in [Registry] and return its id at once; the work
 * runs on the sub-agent pool. manage_subagents reads the run
 * back: a run still going says so plainly — running is not
 * done, and a part that failed or was stopped is named in its
 * own slot, never folded away (the RosterExecutor fold
 * discipline, carried to the report).
 *
 * SHAPES ARE HERS TO DEFINE, IN HER STORE. A defined shape is
 * a name + a specialist document, kept in her settings beside
 * the shipped roster; a shape's slug is namespaced
 * ("agent-<slug>") so it can never shadow a shipped roster
 * slug. A shape runs through the same executor: the runtime
 * merges shape entries into the roster entries and serves a
 * shape's document from the store where the executor asks the
 * asset loader for "roster/<slug>.md".
 */
object NovaSubAgents {

    // ---------- caps (the roster worker caps, carried) ----------

    /** A shape's document cap — the roster worker's own cap
     *  (NovaChat's ROSTER_INSTRUCTIONS_CAP), so a defined shape
     *  and a shipped specialist ride the same bound. */
    const val INSTRUCTIONS_CAP = 8000

    /** One bounded task's cap: a sub-agent's job is a part of
     *  a job, stated in a paragraph, not a book. */
    const val TASK_CAP = 4000

    /** The most parts one swarm runs as one piece. */
    const val MAX_SWARM_PARTS = 6

    /** The most steps one workflow definition carries. */
    const val MAX_WORKFLOW_STEPS = 12

    /** How much of the earlier steps' results rides into the
     *  next workflow step's task — head + fold + tail, the
     *  bounded-observation grain (NovaLoop beat (c)). */
    const val STEP_CONTEXT_CAP = 3000

    /** Settled runs the registry keeps for reading back. */
    const val MAX_KEPT_RUNS = 50

    const val SHAPES_KEY = "subagentShapes.v1"
    const val WORKFLOWS_KEY = "subagentWorkflows.v1"

    /** The slug namespace every defined shape wears, so a
     *  shape can never shadow a shipped roster slug. */
    const val SHAPE_PREFIX = "agent-"

    /** The division a defined shape files under unless its
     *  definition names another. */
    const val SHAPE_DIVISION = "Sub-agents"

    // ---------- shapes ----------

    data class Shape(
        val slug: String,
        val name: String,
        val division: String,
        val instructions: String
    )

    /** A name's slug: lowercase, runs of non-alphanumerics to
     *  one hyphen, trimmed, capped — "" when nothing usable
     *  stands in the name. */
    fun slugify(name: String): String {
        val sb = StringBuilder()
        var lastDash = true
        for (ch in name.trim().lowercase()) {
            when {
                ch.isLetterOrDigit() -> {
                    sb.append(ch); lastDash = false
                }
                !lastDash -> {
                    sb.append('-'); lastDash = true
                }
            }
        }
        return sb.toString().trim('-').take(48).trim('-')
    }

    /** The shapes root inside a settings-shaped JSON object:
     *  { "shapes": { "<slug>": {name, division, instructions} } }. */
    fun shapesRoot(root: JSONObject): JSONObject {
        val out = root.optJSONObject("shapes")
        if (out != null) return out
        val fresh = JSONObject()
        root.put("shapes", fresh)
        return fresh
    }

    fun listShapes(root: JSONObject): List<Shape> {
        val shapes = root.optJSONObject("shapes") ?: return emptyList()
        val out = ArrayList<Shape>()
        val keys = shapes.keys()
        while (keys.hasNext()) {
            val slug = keys.next()
            val o = shapes.optJSONObject(slug) ?: continue
            out.add(
                Shape(
                    slug = slug,
                    name = o.optString("name", slug),
                    division = o.optString("division", SHAPE_DIVISION),
                    instructions = o.optString("instructions", "")
                )
            )
        }
        return out.sortedBy { it.slug }
    }

    fun shapeFor(root: JSONObject, slug: String): Shape? =
        listShapes(root).firstOrNull { it.slug == slug }

    /** Define (or redefine) a shape. Returns the shape, or
     *  null with [error] set when the definition cannot stand:
     *  no usable name, no document, or a document past the cap
     *  (refused whole, never silently cut — the worker reads
     *  what she defined, not a truncation of it). */
    fun defineShape(
        root: JSONObject,
        name: String,
        instructions: String,
        division: String = ""
    ): Pair<Shape?, String?> {
        val base = slugify(name)
        if (base.isEmpty()) return null to "a shape needs a name with letters or numbers in it — nothing was defined."
        val doc = instructions.trim()
        if (doc.isEmpty()) return null to "a shape needs its document — the instructions the worker runs under. Nothing was defined."
        if (doc.length > INSTRUCTIONS_CAP) {
            return null to "that document is ${doc.length} characters — a worker's document is capped at $INSTRUCTIONS_CAP, the same bound the shipped specialists ride. Nothing was defined; shorten it and define again."
        }
        val slug = SHAPE_PREFIX + base
        val shape = Shape(
            slug = slug,
            name = name.trim().take(80),
            division = division.trim().ifEmpty { SHAPE_DIVISION }.take(60),
            instructions = doc
        )
        shapesRoot(root).put(
            slug,
            JSONObject()
                .put("name", shape.name)
                .put("division", shape.division)
                .put("instructions", shape.instructions)
        )
        return shape to null
    }

    fun removeShape(root: JSONObject, slug: String): Boolean {
        val shapes = root.optJSONObject("shapes") ?: return false
        if (!shapes.has(slug)) return false
        shapes.remove(slug)
        return true
    }

    /** A shape as a roster entry, so the shipped executor
     *  runs it beside the shipped specialists. Rank stands
     *  past the shipped census (100) — shapes never enter the
     *  roster's scored shortlist; they run when named. */
    fun entryFor(shape: Shape, index: Int): NovaRoster.Entry {
        val firstLine = shape.instructions.lineSequence().firstOrNull { it.isNotBlank() }?.take(120) ?: ""
        return NovaRoster.Entry(
            rank = 1000 + index,
            name = shape.name,
            slug = shape.slug,
            division = shape.division,
            description = "A sub-agent shape defined in her own store: $firstLine"
        )
    }

    fun shapeEntries(root: JSONObject): List<NovaRoster.Entry> =
        listShapes(root).mapIndexed { i, s -> entryFor(s, i) }

    /** The asset path the executor asks the loader for when a
     *  shape runs — the runtime's loader serves the shape's
     *  document from the store for exactly this path. */
    fun assetPathFor(slug: String): String = NovaRoster.FILE_PREFIX + slug + ".md"

    // ---------- workflows ----------

    data class WorkflowStep(val agent: String, val task: String)

    data class Workflow(
        val slug: String,
        val name: String,
        val steps: List<WorkflowStep>
    )

    fun workflowsRoot(root: JSONObject): JSONObject {
        val out = root.optJSONObject("workflows")
        if (out != null) return out
        val fresh = JSONObject()
        root.put("workflows", fresh)
        return fresh
    }

    fun listWorkflows(root: JSONObject): List<Workflow> {
        val wfs = root.optJSONObject("workflows") ?: return emptyList()
        val out = ArrayList<Workflow>()
        val keys = wfs.keys()
        while (keys.hasNext()) {
            val slug = keys.next()
            val o = wfs.optJSONObject(slug) ?: continue
            val steps = ArrayList<WorkflowStep>()
            val arr = o.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                steps.add(WorkflowStep(s.optString("agent", ""), s.optString("task", "")))
            }
            out.add(Workflow(slug, o.optString("name", slug), steps))
        }
        return out.sortedBy { it.slug }
    }

    fun workflowFor(root: JSONObject, slug: String): Workflow? =
        listWorkflows(root).firstOrNull { it.slug == slug }

    /** Define (or redefine) a workflow from raw step objects
     *  ({agent, task}). Every step must name an agent and
     *  carry a task; the agent's existence is the RUN's
     *  business (a missing agent lands, named, in that step's
     *  slot when the workflow runs — the executor's fold
     *  discipline), not the definition's. */
    fun defineWorkflow(
        root: JSONObject,
        name: String,
        stepsJson: JSONArray
    ): Pair<Workflow?, String?> {
        val base = slugify(name)
        if (base.isEmpty()) return null to "a workflow needs a name with letters or numbers in it — nothing was defined."
        if (stepsJson.length() == 0) return null to "a workflow needs at least one step — nothing was defined."
        if (stepsJson.length() > MAX_WORKFLOW_STEPS) {
            return null to "that is ${stepsJson.length()} steps — a workflow carries at most $MAX_WORKFLOW_STEPS. Nothing was defined."
        }
        val steps = ArrayList<WorkflowStep>()
        for (i in 0 until stepsJson.length()) {
            val s = stepsJson.optJSONObject(i)
                ?: return null to "step ${i + 1} is not an object with an agent and a task — nothing was defined."
            val agent = s.optString("agent", "").trim()
            val task = s.optString("task", "").trim()
            if (agent.isEmpty()) return null to "step ${i + 1} names no agent — nothing was defined."
            if (task.isEmpty()) return null to "step ${i + 1} carries no task — nothing was defined."
            if (task.length > TASK_CAP) return null to "step ${i + 1}'s task is ${task.length} characters — a step's task is capped at $TASK_CAP. Nothing was defined."
            steps.add(WorkflowStep(agent, task))
        }
        val slug = "flow-" + base
        val wf = Workflow(slug, name.trim().take(80), steps)
        val arr = JSONArray()
        for (st in steps) {
            arr.put(JSONObject().put("agent", st.agent).put("task", st.task))
        }
        workflowsRoot(root).put(
            slug,
            JSONObject().put("name", wf.name).put("steps", arr)
        )
        return wf to null
    }

    fun removeWorkflow(root: JSONObject, slug: String): Boolean {
        val wfs = root.optJSONObject("workflows") ?: return false
        if (!wfs.has(slug)) return false
        wfs.remove(slug)
        return true
    }

    // ---------- swarm parsing ----------

    /** Parse a swarm call's parts ([{agent, task}]) into
     *  executor subtasks. An agent named by a defined shape's
     *  PLAIN slug or display name resolves to the shape's
     *  namespaced slug here; a shipped roster slug stands as
     *  named; anything else stands as typed and lands, named,
     *  in its fold slot when the executor finds no such worker
     *  (never a silent substitution). Returns null + error on
     *  a malformed call. */
    fun parseParts(
        partsJson: JSONArray,
        shapes: List<Shape>,
        resolve: (String) -> String = { resolveAgent(it, shapes) }
    ): Pair<List<RosterExecutor.Subtask>?, String?> {
        if (partsJson.length() == 0) return null to "a swarm needs at least one part — an agent and its task."
        if (partsJson.length() > MAX_SWARM_PARTS) {
            return null to "that is ${partsJson.length()} parts — a swarm runs at most $MAX_SWARM_PARTS as one piece. Nothing was started."
        }
        val out = ArrayList<RosterExecutor.Subtask>()
        for (i in 0 until partsJson.length()) {
            val p = partsJson.optJSONObject(i)
                ?: return null to "part ${i + 1} is not an object with an agent and a task — nothing was started."
            val agent = p.optString("agent", "").trim()
            val task = p.optString("task", "").trim()
            if (agent.isEmpty()) return null to "part ${i + 1} names no agent — nothing was started."
            if (task.isEmpty()) return null to "part ${i + 1} carries no task — nothing was started."
            if (task.length > TASK_CAP) return null to "part ${i + 1}'s task is ${task.length} characters — a part's task is capped at $TASK_CAP. Nothing was started."
            out.add(RosterExecutor.Subtask(resolve(agent), task))
        }
        return out to null
    }

    /** Resolve an agent as named in a call: a defined shape —
     *  by its namespaced slug, its plain slug, or its display
     *  name — resolves to the shape; anything else stands as
     *  typed (a shipped roster slug, or a name the executor
     *  will refuse in its slot). */
    fun resolveAgent(agent: String, shapes: List<Shape>): String {
        val a = agent.trim()
        for (s in shapes) {
            if (a == s.slug || a == s.slug.removePrefix(SHAPE_PREFIX) ||
                a.equals(s.name, ignoreCase = true)
            ) return s.slug
        }
        return a
    }

    // ---------- the run registry ----------

    enum class Kind { INVOKE, SWARM, WORKFLOW }

    enum class State { RUNNING, DONE, DONE_WITH_FAILURES, STOPPED, FAILED }

    /** One run's record. Parts land as the run settles (a
     *  swarm's and an invoke's at once; a workflow's step by
     *  step, so a read mid-run shows the steps already home). */
    class Run(
        val id: String,
        val kind: Kind,
        val title: String,
        val createdMs: Long
    ) {
        @Volatile
        var state: State = State.RUNNING

        @Volatile
        var stopRequested: Boolean = false

        @Volatile
        var settledMs: Long = 0L

        @Volatile
        var note: String = ""

        /** NovaJobs record tracking this actual run, when the
         *  chat runtime opened one. Empty in pure/test runs. */
        @Volatile
        var durableJobId: String = ""

        @Volatile
        var durableAccountScope: String = ""

        /** The chat that opened this run ("" in pure/test runs). The
         *  composer STOP stops the visible chat's running runs, the
         *  same scope rule the turn flags use. */
        @Volatile
        var chatId: String = ""

        /** Optional live stop signal (the owning turn's stop flag). */
        @Volatile
        var stopPredicate: (() -> Boolean)? = null

        private val partsLock = Object()
        private val partsList = ArrayList<RosterExecutor.WorkerResult>()

        fun addPart(part: RosterExecutor.WorkerResult) {
            synchronized(partsLock) { partsList.add(part) }
        }

        fun parts(): List<RosterExecutor.WorkerResult> =
            synchronized(partsLock) { ArrayList(partsList) }

        fun isStopRequested(): Boolean =
            stopRequested || try { stopPredicate?.invoke() == true } catch (e: Exception) { false }
    }

    object Registry {
        private val lock = Object()
        private val runs = LinkedHashMap<String, Run>()
        private var counter = 0

        /** Open a run and return it. Ids are short and spoken
         *  plainly ("sa-3") — she names the handle back to the
         *  owner, so it reads like a job number, not a hash. */
        fun open(kind: Kind, title: String, nowMs: Long): Run {
            synchronized(lock) {
                counter++
                val run = Run("sa-$counter", kind, title, nowMs)
                runs[run.id] = run
                while (runs.size > MAX_KEPT_RUNS) {
                    val eldest = runs.entries.firstOrNull { it.value.state != State.RUNNING }
                    if (eldest == null) break
                    runs.remove(eldest.key)
                }
                return run
            }
        }

        fun get(id: String): Run? = synchronized(lock) { runs[id] }

        fun list(): List<Run> = synchronized(lock) { ArrayList(runs.values) }

        /** Ask a run to stop. True when the run stands and was
         *  still running; a settled run's stop is a no-op the
         *  caller names honestly. */
        fun requestStop(id: String): Boolean {
            val run = get(id) ?: return false
            if (run.state != State.RUNNING) return false
            run.stopRequested = true
            return true
        }

        /** Composer STOP: stop every RUNNING run opened by this chat.
         *  Another chat's runs are never reached (same scope rule as the
         *  turn flags). Returns how many runs were asked to stop. */
        fun requestStopChat(chatId: String): Int {
            if (chatId.isEmpty()) return 0
            var n = 0
            synchronized(lock) {
                for (r in runs.values) {
                    if (r.state == State.RUNNING && r.chatId == chatId && !r.stopRequested) {
                        r.stopRequested = true
                        n++
                    }
                }
            }
            return n
        }

        /** Settle a run from its parts: the state is derived,
         *  never asserted — all parts home and ok is DONE; any
         *  part failed is DONE_WITH_FAILURES (the failures stand
         *  in their slots in the report); a stop the run
         *  honoured is STOPPED, named over the parts. */
        fun settle(run: Run, nowMs: Long, stopped: Boolean, note: String = "") {
            run.settledMs = nowMs
            run.note = note
            run.state = when {
                stopped -> State.STOPPED
                run.parts().isEmpty() -> State.FAILED
                run.parts().any { !it.ok } -> State.DONE_WITH_FAILURES
                else -> State.DONE
            }
        }

        /** A run that could not even start (no such agent, an
         *  unreadable document) settles FAILED with the reason
         *  as its note — named, never a silent empty. */
        fun fail(run: Run, nowMs: Long, why: String) {
            run.settledMs = nowMs
            run.note = why
            run.state = State.FAILED
        }

        /** Test seam: wipe the registry between fixture legs. */
        fun clearForTest() {
            synchronized(lock) {
                runs.clear()
                counter = 0
            }
        }
    }

    // ---------- reports (her voice, the fold discipline) ----------

    fun stateWord(state: State): String = when (state) {
        State.RUNNING -> "still running"
        State.DONE -> "done"
        State.DONE_WITH_FAILURES -> "done, with failures named in their slots"
        State.STOPPED -> "stopped before it finished"
        State.FAILED -> "failed before it could run"
    }

    fun kindWord(kind: Kind): String = when (kind) {
        Kind.INVOKE -> "sub-agent"
        Kind.SWARM -> "swarm"
        Kind.WORKFLOW -> "workflow"
    }

    /** The one-line list entry for a run. */
    fun listLine(run: Run): String {
        val parts = run.parts()
        val partBit = if (parts.isEmpty()) "" else
            " — ${parts.count { it.ok }} of ${parts.size} part(s) back"
        return "${run.id} · ${kindWord(run.kind)} · ${run.title} · ${stateWord(run.state)}$partBit"
    }

    /** The full read of one run: what it is, where it stands,
     *  and every part's result in its slot — a running run's
     *  read says the parts still out are not back, in the
     *  shipped worker voice (unfinished is not done). */
    fun reportFor(run: Run): String {
        val sb = StringBuilder()
        sb.append("Run ${run.id} — ${kindWord(run.kind)}: ${run.title}\n")
        sb.append("State: ${stateWord(run.state)}")
        if (run.state == State.RUNNING) {
            sb.append(" — read its parts again with manage_subagents once it settles; what is not back yet is not done.")
        }
        sb.append("\n")
        if (run.note.isNotEmpty()) sb.append("${run.note}\n")
        val parts = run.parts()
        if (parts.isNotEmpty()) {
            sb.append("\n")
            sb.append(RosterExecutor.foldText(parts))
        } else if (run.state == State.RUNNING) {
            sb.append("\nNo part has reported back yet.")
        }
        return sb.toString().trim()
    }

    /** manage list: every run standing, oldest first, plus
     *  the defined shapes and workflows by name so one read
     *  shows her whole hand. */
    fun listText(
        runs: List<Run>,
        shapes: List<Shape>,
        workflows: List<Workflow>
    ): String {
        val sb = StringBuilder()
        sb.append("Sub-agent runs:\n")
        if (runs.isEmpty()) sb.append("  none yet\n")
        for (r in runs) sb.append("  ").append(listLine(r)).append("\n")
        sb.append("Defined shapes:\n")
        if (shapes.isEmpty()) sb.append("  none — define one with define_subagent\n")
        for (s in shapes) sb.append("  ${s.slug} · ${s.name} (${s.division})\n")
        sb.append("Workflows:\n")
        if (workflows.isEmpty()) sb.append("  none — define one with run_workflow, action define\n")
        for (w in workflows) sb.append("  ${w.slug} · ${w.name} — ${w.steps.size} step(s)\n")
        return sb.toString().trim()
    }

    // ---------- the workflow engine (pure) ----------

    /** One workflow step's runner: the runtime plugs the real
     *  worker road in; fixtures plug a fake. A step's result
     *  is a WorkerResult under the step's own slot — its slug
     *  field carries "step-<n>". */
    fun interface StepRunner {
        fun run(step: WorkflowStep, context: String, index: Int): RosterExecutor.WorkerResult
    }

    /** The bounded context a step receives: the workflow's
     *  earlier steps' results folded, head + fold + tail past
     *  the cap (the bounded-observation grain). */
    fun stepContext(parts: List<RosterExecutor.WorkerResult>): String {
        if (parts.isEmpty()) return ""
        val folded = RosterExecutor.foldText(parts)
        if (folded.length <= STEP_CONTEXT_CAP) return folded
        val head = folded.substring(0, STEP_CONTEXT_CAP / 2)
        val tail = folded.substring(folded.length - STEP_CONTEXT_CAP / 2)
        return head + "\n[… ${folded.length - STEP_CONTEXT_CAP} characters folded — the full results stand in this run's report …]\n" + tail
    }

    /** Run a workflow's steps IN ORDER as one job. Each step's
     *  result lands in its own slot; a failed step does not
     *  stop the job — its failure rides, named, in the context
     *  the next steps read (the fold discipline: the deciding
     *  mind reads failures in their slots). A stop asked
     *  between steps ends the run: the steps not run are
     *  recorded as not-run parts, named as such — never as
     *  done. Returns the parts; the caller settles the run. */
    fun runWorkflowSteps(
        wf: Workflow,
        runner: StepRunner,
        stopRequested: () -> Boolean
    ): Pair<List<RosterExecutor.WorkerResult>, Boolean> {
        val parts = ArrayList<RosterExecutor.WorkerResult>()
        var stopped = false
        for ((i, step) in wf.steps.withIndex()) {
            if (stopRequested()) {
                stopped = true
                for (j in i until wf.steps.size) {
                    val s = wf.steps[j]
                    parts.add(
                        RosterExecutor.WorkerResult(
                            "step-${j + 1}", s.agent, s.task, false,
                            "Step ${j + 1} (${s.agent}) was not run — the workflow was stopped before it."
                        )
                    )
                }
                break
            }
            val result = try {
                runner.run(step, stepContext(parts), i)
            } catch (e: Exception) {
                RosterExecutor.WorkerResult(
                    "step-${i + 1}", step.agent, step.task, false,
                    "Step ${i + 1} (${step.agent}) failed — ${e.message ?: e.javaClass.simpleName}"
                )
            }
            parts.add(result)
        }
        return parts to stopped
    }

    // ---------- the store glue ----------

    fun shapesStoreRoot(): JSONObject {
        val root = NovaStore.settings().optJSONObject(SHAPES_KEY)
        val out = root ?: JSONObject().also { NovaStore.settings().put(SHAPES_KEY, it) }
        return out
    }

    fun workflowsStoreRoot(): JSONObject {
        val root = NovaStore.settings().optJSONObject(WORKFLOWS_KEY)
        if (root != null) return root
        val fresh = JSONObject()
        NovaStore.settings().put(WORKFLOWS_KEY, fresh)
        return fresh
    }

    fun saveDefinitions() {
        try {
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    // ---------- tool declarations ----------

    const val INVOKE_DESC: String =
        "Put one sub-agent or read-only script bot on one bounded task and get a run handle back at once. Name a roster specialist, a shape you defined with define_subagent, or a script-language bot by name or id. Bots run as read-only AI workers; their stored scripts are instructions and are never executed as code. Supported arrival triggers use the shared event router to nudge Nova; they do not run bot code or reply to messages. Results land in the run — read it with manage_subagents. A worker's result is a tool result, not proof."

    const val DEFINE_DESC: String =
        "Create, list, show or remove your own read-only agent shapes. To create a persistent bot record, run the Creative engine with a bot design brief; supported SMS/text, email, missed-call, or phone-notification arrival triggers bind automatically to Nova's shared notification event route, while unsupported triggers stay manual-only. Bot records can be listed and managed with manage_subagents. Stored bot scripts are instructions, never executable code."

    const val MANAGE_DESC: String =
        "Manage sub-agent runs and persistent read-only bot workers. Actions: list runs, result, stop a run; bots (list), bot_start, bot_pause, bot_resume, bot_stop, bot_delete, and bot_export. Bot workers run only when manually invoked; no stored script is executed."

    const val SWARM_DESC: String =
        "Run several sub-agents or read-only script bots at once as one piece: give each part an agent (a roster slug, a defined shape, or a script-language bot name/id) and its bounded task. Bots run as read-only AI workers; stored scripts are not executed. One run handle covers the whole swarm; the parts run in parallel and their results land together in the run — read them with manage_subagents."

    const val WORKFLOW_DESC: String =
        "Define and run workflows. A workflow is a named list of steps, each naming a roster specialist, defined shape, or read-only script-language bot and its task; bot scripts are instructions, never executed code. Running works the steps in order as one job — each step reads earlier results — and every result or failure has its own slot. Actions: define, run, list, show, remove."

    fun oaInvokeTool(): JSONObject = NovaToolSchema.oaTool(
        "invoke_subagent", INVOKE_DESC,
        JSONObject()
            .put("agent", NovaToolSchema.strOa("The worker: roster slug, defined shape name/slug, or read-only script-language bot name/id."))
            .put("task", NovaToolSchema.strOa("The bounded task for this worker — one part of a job, stated plainly, with what it should bring back.")),
        listOf("agent", "task")
    )

    fun gInvokeTool(): JSONObject = NovaToolSchema.gTool(
        "invoke_subagent", INVOKE_DESC,
        JSONObject()
            .put("agent", NovaToolSchema.strG())
            .put("task", NovaToolSchema.strG()),
        listOf("agent", "task")
    )

    fun oaDefineTool(): JSONObject = NovaToolSchema.oaTool(
        "define_subagent", DEFINE_DESC,
        JSONObject()
            .put("action", NovaToolSchema.oaEnum("define", "list", "show", "remove"))
            .put("name", NovaToolSchema.strOa("For define: the shape's name. For show / remove: the shape's name or slug."))
            .put("instructions", NovaToolSchema.strOa("For define: the specialist document the worker runs under — its role, its method, what it brings back."))
            .put("division", NovaToolSchema.strOa("For define, optional: the shelf the shape files under. Defaults to Sub-agents.")),
        listOf("action")
    )

    fun gDefineTool(): JSONObject = NovaToolSchema.gTool(
        "define_subagent", DEFINE_DESC,
        JSONObject()
            .put("action", NovaToolSchema.gEnum("define", "list", "show", "remove"))
            .put("name", NovaToolSchema.strG())
            .put("instructions", NovaToolSchema.strG())
            .put("division", NovaToolSchema.strG()),
        listOf("action")
    )

    fun oaManageTool(): JSONObject = NovaToolSchema.oaTool(
        "manage_subagents", MANAGE_DESC,
        JSONObject()
            .put("action", NovaToolSchema.oaEnum("list", "result", "stop", "bots", "bot_start", "bot_pause", "bot_resume", "bot_stop", "bot_delete", "bot_export"))
            .put("run", NovaToolSchema.strOa("For result / stop: the run's id, as invoke_subagent, swarm or run_workflow returned it (for example sa-3)."))
            .put("bot", NovaToolSchema.strOa("For bot lifecycle actions: the bot's name or id.")),
        listOf("action")
    )

    fun gManageTool(): JSONObject = NovaToolSchema.gTool(
        "manage_subagents", MANAGE_DESC,
        JSONObject()
            .put("action", NovaToolSchema.gEnum("list", "result", "stop", "bots", "bot_start", "bot_pause", "bot_resume", "bot_stop", "bot_delete", "bot_export"))
            .put("run", NovaToolSchema.strG())
            .put("bot", NovaToolSchema.strG()),
        listOf("action")
    )

    fun oaSwarmTool(): JSONObject = NovaToolSchema.oaTool(
        "swarm", SWARM_DESC,
        JSONObject()
            .put(
                "parts",
                JSONObject()
                    .put("type", "array")
                    .put("description", "The swarm's parts: one object per worker with agent (roster slug, defined shape, or read-only script-language bot) and task (its bounded part). At most 6 parts.")
                    .put(
                        "items",
                        JSONObject()
                            .put("type", "object")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("agent", JSONObject().put("type", "string"))
                                    .put("task", JSONObject().put("type", "string"))
                            )
                            .put("required", JSONArray().put("agent").put("task"))
                    )
            ),
        listOf("parts")
    )

    fun gSwarmTool(): JSONObject = NovaToolSchema.gTool(
        "swarm", SWARM_DESC,
        JSONObject()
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
                                    .put("task", JSONObject().put("type", "STRING"))
                            )
                    )
            ),
        listOf("parts")
    )

    fun oaWorkflowTool(): JSONObject = NovaToolSchema.oaTool(
        "run_workflow", WORKFLOW_DESC,
        JSONObject()
            .put("action", NovaToolSchema.oaEnum("define", "run", "list", "show", "remove"))
            .put("name", NovaToolSchema.strOa("The workflow's name (for define) or its name or slug (for run / show / remove)."))
            .put(
                "steps",
                JSONObject()
                    .put("type", "array")
                    .put("description", "For define: the steps in order, each an object with agent (a roster slug or a defined shape) and task. At most 12 steps.")
                    .put(
                        "items",
                        JSONObject()
                            .put("type", "object")
                            .put(
                                "properties",
                                JSONObject()
                                    .put("agent", JSONObject().put("type", "string"))
                                    .put("task", JSONObject().put("type", "string"))
                            )
                            .put("required", JSONArray().put("agent").put("task"))
                    )
            ),
        listOf("action")
    )

    fun gWorkflowTool(): JSONObject = NovaToolSchema.gTool(
        "run_workflow", WORKFLOW_DESC,
        JSONObject()
            .put("action", NovaToolSchema.gEnum("define", "run", "list", "show", "remove"))
            .put("name", NovaToolSchema.strG())
            .put(
                "steps",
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
                                    .put("task", JSONObject().put("type", "STRING"))
                            )
                    )
            ),
        listOf("action")
    )
}
