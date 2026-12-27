package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * vc218 §ENGINE-WIRING (the 125 engines charter's forks F1 + F2,
 * moved into this build by the owner's word, 2026-12-02 07:30
 * EST: "the wiring is the heart of real").
 *
 * F2 — HER WORK TURNS ROUTE THROUGH THE ENGINES. On a turn's
 * first work call, the wiring asks the PLANNING engine
 * (NovaEngineBrains.planFor, over her router) for a plan of the
 * turn's goal: every step carrying its acceptance check, or the
 * plan is REFUSED by the engine and the reason is journalled —
 * it is not shown as a work step because no plan is being used.
 * A held plan is admitted to the registry ledger as a PLANNING
 * job and stands as a step record in the turn. At the
 * turn's settle, the REASONING engine (reasonAbout) judges the
 * work against the plan's checks from the turn's own record —
 * claims each carrying a check, schema-verified, or a named
 * refusal — and the plan run settles mechanically against the
 * recorded work (see settlePlanRun: successes land steps in
 * order, the first failure blocks the run naming the step it
 * died on, unrun steps are reported unrun). Her loop stays the
 * conductor throughout (charter §4): the engines hold, check
 * and record; they never drive.
 *
 * F1 — THE CHAT TOOL DOOR. The `engines` tool addresses the
 * registry from chat: list the 18 engines, run an allowlisted
 * task, stop a real task job (or all), read the ledger. The
 * legacy `start` action refuses without creating a fake record.
 *
 * STOP: a stopped turn settles its plan job STOPPED and makes
 * NO verdict call. The wiring never breaks a round: every shell
 * is guarded at its NovaChat seam, and the cores are pure over
 * (ledger, brain port, clock) so the fixture exercises the
 * whole circuit without a device.
 */
object NovaEngineWiring {

    // ---------- the brain port (her router) ----------

    private const val PORT_SYSTEM =
        "You are Nova's engine room. Answer only what the engine asks, in the exact shape it asks for — no prose around it."

    /** A brain port that also carries the router's own record
     *  of which model served its last call — BrainReply.dispatch
     *  names the answering slot, fallthrough included. §SHOW-USAGE
     *  reads the display's model name from this record only. */
    interface ServedModelPort {
        val lastServedModel: String
    }

    /** Her router as the engines' brain port: one sync round
     *  trip through NovaBrains, no tools offered. An errored
     *  call answers empty — the engines name that as a failed
     *  reply, never as content. Every reply's dispatch record
     *  updates [lastServedModel] — the model that actually
     *  served, even when the walk fell through to it. */
    class RouterPort(private val stopRequested: () -> Boolean) :
        NovaEngineBrains.BrainPort, ServedModelPort {
        @Volatile
        override var lastServedModel: String = ""
            private set

        override fun ask(prompt: String): String {
            if (stopRequested()) return ""
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
            val reply = NovaBrains.sendSync(PORT_SYSTEM, msgs, false, null, stopRequested)
            reply.dispatch?.model?.takeIf { it.isNotEmpty() }?.let { lastServedModel = it }
            return if (reply.error != null) "" else reply.text
        }
    }

    fun routerPort(stopRequested: () -> Boolean): RouterPort = RouterPort(stopRequested)

    /** §SHOW-USAGE: an engine step's usage string — the
     *  engine's name from the registry's own descriptor (for
     *  the plan step, the LEDGER JOB's engine field is what
     *  gets passed here — the job record's own name for its
     *  engine) and the serving model from the port's dispatch
     *  record. A fact with no record behind it is left out,
     *  never filled in. */
    fun usageVia(engine: NovaEngines.EngineId, port: NovaEngineBrains.BrainPort): String {
        val title = NovaEngines.descriptor(engine).title
        val model = (port as? ServedModelPort)?.lastServedModel?.takeIf { it.isNotEmpty() }
        return if (model != null) "$title · $model" else title
    }

    // ---------- the shared ledger (persisted in her settings) ----------

    private const val LEDGER_KEY = "enginesLedger.v1"

    @Volatile
    private var ledgerCache: NovaEngines.EngineLedger? = null

    /** The one registry ledger, loaded from her settings on
     *  first touch and saved on every change — engine jobs
     *  persist across restarts like every other record of hers
     *  (charter §1). */
    @Synchronized
    fun ledger(): NovaEngines.EngineLedger {
        ledgerCache?.let { return it }
        val loaded = try {
            val raw = NovaStore.settings().optString(LEDGER_KEY, "")
            if (raw.isEmpty()) NovaEngines.EngineLedger()
            else NovaEngines.EngineLedger.fromJson(JSONObject(raw))
        } catch (e: Exception) {
            NovaEngines.EngineLedger()
        }
        // Older builds let the chat door mark a registry-only
        // admission RUNNING with this exact note, without ever
        // invoking the named engine. Close those stale records
        // so the corrected ledger does not keep claiming live work.
        var migrated = false
        val nowMs = System.currentTimeMillis()
        for (id in NovaEngines.EngineId.values()) {
            for (job in loaded.jobsFor(id)) {
                if (job.note == "started from chat" &&
                    (job.state == NovaEngines.JobState.QUEUED || job.state == NovaEngines.JobState.RUNNING)
                ) {
                    loaded.transition(
                        job.jobId,
                        NovaEngines.JobState.STOPPED,
                        nowMs,
                        "closed during registry fix: the old start action recorded a job but did not run the engine"
                    )
                    migrated = true
                }
            }
        }
        ledgerCache = loaded
        if (migrated) saveLedger()
        return loaded
    }

    @Synchronized
    fun saveLedger() {
        try {
            NovaStore.settings().put(LEDGER_KEY, ledger().toJson().toString())
            NovaStore.saveSoon()
        } catch (e: Exception) { }
    }

    // ---------- F2 cores: the plan gate ----------

    /** What the plan gate settled for one turn. [lines] are
     *  journalled in every outcome; only Held lines are shown
     *  in the chat's work steps. */
    sealed class PlanGate {
        data class Held(
            val run: NovaEngineBrains.PlanRun,
            val steps: List<NovaEngineBrains.PlanStep>,
            val jobId: String,
            val lines: List<String>,
            /** §SHOW-USAGE: engine (from the ledger job's own
             *  record) + serving model (from the dispatch
             *  record), for the plan step's display. */
            val via: String = ""
        ) : PlanGate()

        data class Refused(val why: String, val lines: List<String>) : PlanGate()
    }

    /** The plan gate, pure: ask the planning engine for the
     *  turn's plan; a validated plan is admitted to the ledger
     *  as a RUNNING PLANNING job and held as a PlanRun; a
     *  refusal admits nothing and names itself. */
    fun planGate(
        goal: String,
        port: NovaEngineBrains.BrainPort,
        ledger: NovaEngines.EngineLedger,
        nowMs: Long
    ): PlanGate {
        return when (val outcome = NovaEngineBrains.planFor(goal, port)) {
            is NovaEngineBrains.PlanOutcome.Failed -> PlanGate.Refused(
                outcome.why,
                listOf("The planning engine refused this turn's plan: ${outcome.why} — the turn works without an engine-held plan.")
            )
            is NovaEngineBrains.PlanOutcome.Planned -> {
                val job = ledger.admit(NovaEngines.EngineId.PLANNING, nowMs)
                if (job == null) {
                    return PlanGate.Refused(
                        "the planning engine is at its job cap",
                        listOf("The planning engine is at its job cap — the turn works without an engine-held plan.")
                    )
                }
                ledger.transition(job.jobId, NovaEngines.JobState.RUNNING, nowMs, "turn plan: ${goal.take(120)}")
                val lines = ArrayList<String>()
                lines.add("Plan held by the planning engine — ${outcome.steps.size} steps, each with its check:")
                for (s in outcome.steps) lines.add("• ${s.title} — check: ${s.check}")
                PlanGate.Held(
                    NovaEngineBrains.PlanRun(outcome.steps), outcome.steps, job.jobId, lines,
                    via = usageVia(job.engine, port)
                )
            }
        }
    }

    // ---------- F2 cores: the settle (verdict + plan run) ----------

    /** One recorded work call of the turn, in order. */
    data class WorkOutcome(val tool: String, val ok: Boolean)

    /** Settle a held plan run against the turn's recorded
     *  work, mechanically and honestly: steps land in run
     *  order, one per successful call; the first failed call
     *  fails the next step (the run blocks on it, its
     *  dependents skip); steps the work never reached stay
     *  unrun and are counted as unrun — never dressed as done.
     *  Returns (done, total, blockedByStepTitle). */
    fun settlePlanRun(
        run: NovaEngineBrains.PlanRun,
        steps: List<NovaEngineBrains.PlanStep>,
        outcomes: List<WorkOutcome>
    ): Triple<Int, Int, String> {
        val byId = steps.associateBy { it.id }
        var successesLeft = outcomes.count { it.ok }
        val firstFailure = outcomes.firstOrNull { !it.ok }
        var failureSpent = false
        var guard = 0
        while (guard++ < 64) {
            val ready = run.readySteps()
            if (ready.isEmpty()) break
            val step = ready.first()
            // Decide BEFORE beginning: a step the record cannot
            // settle is never begun — it stays READY (unrun),
            // which is the truth the counts below report.
            when {
                successesLeft > 0 -> {
                    if (!run.begin(step.id)) break
                    run.settle(step.id, true)
                    successesLeft--
                }
                firstFailure != null && !failureSpent -> {
                    if (!run.begin(step.id)) break
                    run.settle(step.id, false)
                    failureSpent = true
                }
                else -> break
            }
        }
        val (done, total) = run.progress()
        val blockedBy = if (run.isBlocked()) byId[run.blockedBy]?.title ?: run.blockedBy else ""
        return Triple(done, total, blockedBy)
    }

    /** What the settle settled. [lines] are the record lines. */
    sealed class SettleGate {
        data class Judged(
            val conclusion: String,
            val claimLines: List<String>,
            val planDone: Int,
            val planTotal: Int,
            val blockedBy: String,
            val lines: List<String>,
            /** §SHOW-USAGE: the reasoning engine's name from
             *  the registry descriptor + the model the dispatch
             *  record says served the verdict call. */
            val via: String = ""
        ) : SettleGate()

        data class VerdictRefused(
            val why: String,
            val planDone: Int,
            val planTotal: Int,
            val blockedBy: String,
            val lines: List<String>
        ) : SettleGate()
    }

    /** The settle gate, pure: the reasoning engine judges the
     *  turn (goal + the plan's checks + the recorded work);
     *  the plan run settles against the same record; the
     *  ledger job lands DONE only when the plan completed AND
     *  a checked verdict stands, BLOCKED otherwise, with the
     *  note carrying both halves. */
    fun settleGate(
        goal: String,
        held: PlanGate.Held,
        outcomes: List<WorkOutcome>,
        port: NovaEngineBrains.BrainPort,
        ledger: NovaEngines.EngineLedger,
        nowMs: Long
    ): SettleGate {
        val evidence = StringBuilder()
        evidence.append("Goal: ").append(goal.take(400)).append('\n')
        evidence.append("The plan the planning engine held:\n")
        for (s in held.steps) evidence.append("- ").append(s.title).append(" — check: ").append(s.check).append('\n')
        evidence.append("The work record:\n")
        if (outcomes.isEmpty()) evidence.append("- no tool calls ran\n")
        for (o in outcomes) evidence.append("- ").append(o.tool).append(if (o.ok) " landed" else " FAILED").append('\n')
        evidence.append("Judge the work against the plan's checks, claim by claim.")
        val (done, total, blockedBy) = settlePlanRun(held.run, held.steps, outcomes)
        val planComplete = held.run.isComplete()
        return when (val outcome = NovaEngineBrains.reasonAbout(evidence.toString(), port)) {
            is NovaEngineBrains.ReasonOutcome.Failed -> {
                ledger.transition(
                    held.jobId, NovaEngines.JobState.BLOCKED, nowMs,
                    "verdict refused: ${outcome.why}; plan $done/$total${if (blockedBy.isNotEmpty()) ", blocked at: $blockedBy" else ""}"
                )
                SettleGate.VerdictRefused(
                    outcome.why, done, total, blockedBy,
                    listOf(
                        "The reasoning engine refused its verdict on this turn: ${outcome.why}",
                        "Plan: $done of $total steps landed${if (blockedBy.isNotEmpty()) "; blocked at: $blockedBy" else ""}."
                    )
                )
            }
            is NovaEngineBrains.ReasonOutcome.Reasoned -> {
                val v = outcome.verdict
                ledger.transition(
                    held.jobId,
                    if (planComplete) NovaEngines.JobState.DONE else NovaEngines.JobState.BLOCKED,
                    nowMs,
                    "verdict: ${v.conclusion.take(160)}; plan $done/$total${if (blockedBy.isNotEmpty()) ", blocked at: $blockedBy" else ""}"
                )
                val claimLines = v.claims.map { "• ${it.text} (check: ${it.check})" }
                SettleGate.Judged(
                    v.conclusion, claimLines, done, total, blockedBy,
                    listOf("Engine verdict: ${v.conclusion}") + claimLines +
                        listOf("Plan: $done of $total steps landed${if (blockedBy.isNotEmpty()) "; blocked at: $blockedBy" else ""}."),
                    via = usageVia(NovaEngines.EngineId.REASONING, port)
                )
            }
        }
    }

    /** Settle a held plan job as STOPPED — no verdict call,
     *  no further engine work (STOP supremacy). */
    fun stopGate(held: PlanGate.Held, ledger: NovaEngines.EngineLedger, nowMs: Long) {
        ledger.transition(held.jobId, NovaEngines.JobState.STOPPED, nowMs, "the turn was stopped")
    }

    // ---------- F1 core: the chat tool door ----------

    fun engineByName(raw: String): NovaEngines.EngineId? {
        val cleaned = raw.trim().lowercase()
            .replace('-', ' ')
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
        if (cleaned in setOf("reverse api", "reverse api engine", "api reverse")) {
            return NovaEngines.EngineId.REVERSE_API
        }
        if (cleaned in setOf("ui harness", "native ui harness", "harness", "mika")) {
            return NovaEngines.EngineId.UI_HARNESS
        }
        val norm = cleaned.uppercase().replace(' ', '_')
        return NovaEngines.EngineId.values().firstOrNull { it.name == norm }
    }

    /** The task operations the workshop may offer. Kept beside
     *  the route table so the UI cannot advertise an unconnected
     *  action. Scheduler and router remain loop services. */
    fun operationsFor(engine: NovaEngines.EngineId): List<String> = when (engine) {
        NovaEngines.EngineId.CREATIVE -> listOf("design")
        NovaEngines.EngineId.REASONING -> listOf("reason")
        NovaEngines.EngineId.PLANNING -> listOf("plan")
        NovaEngines.EngineId.CODEGEN -> listOf("inspect", "prepare", "build")
        NovaEngines.EngineId.TOOL_FACTORY -> listOf("list", "create", "invoke")
        NovaEngines.EngineId.DEBUGGER -> listOf("diagnose")
        NovaEngines.EngineId.EXECUTION -> listOf("shell")
        NovaEngines.EngineId.BROWSER -> listOf("job", "search", "fetch")
        NovaEngines.EngineId.SCREEN -> listOf("phone", "drive", "view")
        NovaEngines.EngineId.API -> listOf("call", "read", "list")
        NovaEngines.EngineId.MEMORY -> listOf("save", "files")
        NovaEngines.EngineId.LEARNING -> listOf("skills")
        NovaEngines.EngineId.MULTI_AGENT -> listOf("invoke", "swarm", "workflow", "define", "manage")
        NovaEngines.EngineId.SCHEDULER, NovaEngines.EngineId.ROUTER -> emptyList()
        NovaEngines.EngineId.DEPLOYMENT -> listOf("project", "app", "verify")
        NovaEngines.EngineId.RECOVERY -> listOf("maintain", "evolve", "fetch", "install", "status", "cancel")
        NovaEngines.EngineId.PLUGIN -> listOf("marketplace", "api", "resource")
        NovaEngines.EngineId.UI_HARNESS -> listOf("status", "read", "powers")
        NovaEngines.EngineId.REVERSE_API -> listOf("reverse")
    }

    /** Map one workshop operation to its existing tool door.
     *  Null means it is a direct core or an internal service. */
    fun toolFor(engine: NovaEngines.EngineId, operation: String): String? = when (engine) {
        NovaEngines.EngineId.CODEGEN -> mapOf("inspect" to "self_maintain", "prepare" to "self_maintain", "build" to "self_maintain")[operation]
        NovaEngines.EngineId.TOOL_FACTORY -> if (operation in setOf("list", "create", "invoke")) "snaga_bridge" else null
        NovaEngines.EngineId.DEBUGGER -> null
        NovaEngines.EngineId.EXECUTION -> if (operation == "shell") "shell" else null
        NovaEngines.EngineId.BROWSER -> mapOf("job" to "browser_job", "search" to "web_search", "fetch" to "web_fetch")[operation]
        NovaEngines.EngineId.SCREEN -> mapOf("phone" to "phone_hands", "drive" to "self_drive", "view" to "self_view")[operation]
        NovaEngines.EngineId.API -> mapOf("call" to "call_mcp_tool", "read" to "read_resource", "list" to "list_resources")[operation]
        NovaEngines.EngineId.MEMORY -> mapOf("save" to "nova_tabs", "files" to "device_files")[operation]
        NovaEngines.EngineId.LEARNING -> if (operation == "skills") "skill_shelf" else null
        NovaEngines.EngineId.MULTI_AGENT -> mapOf("invoke" to "invoke_subagent", "swarm" to "swarm", "workflow" to "run_workflow", "define" to "define_subagent", "manage" to "manage_subagents")[operation]
        NovaEngines.EngineId.DEPLOYMENT -> mapOf("project" to "build_project", "app" to "build_app", "verify" to "verify_signed_app")[operation]
        NovaEngines.EngineId.RECOVERY -> mapOf("maintain" to "self_maintain", "evolve" to "self_evolve", "fetch" to "nova_update", "install" to "nova_update", "status" to "nova_update", "cancel" to "nova_update")[operation]
        NovaEngines.EngineId.PLUGIN -> mapOf("marketplace" to "search_marketplace", "api" to "call_mcp_tool", "resource" to "read_resource")[operation]
        NovaEngines.EngineId.UI_HARNESS -> if (operation == "powers") "call_mcp_tool" else null
        NovaEngines.EngineId.REVERSE_API -> if (operation == "reverse") "call_mcp_tool" else null
        NovaEngines.EngineId.CREATIVE, NovaEngines.EngineId.REASONING,
        NovaEngines.EngineId.PLANNING, NovaEngines.EngineId.SCHEDULER,
        NovaEngines.EngineId.ROUTER -> null
    }

    /** The shared workshop census records real use as it happens;
     *  opening the screen never fabricates a live engine heartbeat. */
    fun recordWorkshopActivity(engine: NovaEngines.EngineId, turnId: String, jobId: String, operation: String, state: String, nowMs: Long) {
        try {
            val id = engine.name.lowercase()
            val title = NovaEngines.descriptor(engine).title
            NovaOmegaCore.register(id, title, nowMs)
            NovaOmegaCore.heartbeat(id, "$state · job $jobId", nowMs)
            NovaOmegaCore.boardWrite(turnId, id, "job.$jobId", "$state · $operation", nowMs)
        } catch (e: Exception) { }
    }

    /** The `engines` tool's registry logic, pure over the ledger:
     *  list / legacy start refusal / stop / ledger. Task execution is bound at
     *  NovaChat because it needs the live router and tool doors. */
    fun toolCore(action: String, engineName: String, jobId: String, ledger: NovaEngines.EngineLedger, nowMs: Long): String {
        return when (action.trim().lowercase()) {
            "list" -> {
                val sb = StringBuilder("Her engines — the registry of record (${NovaEngines.DESCRIPTORS.size}):\n")
                for (d in NovaEngines.DESCRIPTORS) {
                    val jobs = ledger.jobsFor(d.id)
                    val live = jobs.count { it.state == NovaEngines.JobState.RUNNING || it.state == NovaEngines.JobState.QUEUED }
                    sb.append("• ").append(d.id.name.lowercase()).append(" — ").append(d.title)
                        .append(" (").append(d.backing).append("; route: ").append(d.route).append(")")
                    if (live > 0) sb.append(" — ").append(live).append(" job(s) live")
                    sb.append('\n')
                }
                sb.append("Run a task with action=run, engine=<name>, operation=<supported operation>, task=<goal or problem>, and optional arguments=<JSON object>. Stop with action=stop and job=<id> (or engine=<name>, or job=all).")
                sb.toString().trim()
            }
            "start" -> {
                "No engine job was started or recorded: starting needs a task to execute. Use action=run with engine=<name>, operation=<name>, and task=<goal> so the engine's real route runs."
            }
            "stop" -> {
                if (jobId.trim().equals("all", ignoreCase = true)) {
                    val n = ledger.stopAll(nowMs)
                    return "Stopped $n engine job(s) — every queued or running job in the ledger now stands STOPPED."
                }
                if (jobId.isNotBlank()) {
                    val job = ledger.job(jobId.trim())
                        ?: return "No engine job \"${jobId.trim()}\" stands in the ledger — action=ledger reads what stands."
                    if (!ledger.transition(job.jobId, NovaEngines.JobState.STOPPED, nowMs, "stopped from chat")) {
                        return "Job ${job.jobId} already stands ${job.state.name.lowercase()} — a settled job cannot be stopped."
                    }
                    return "Stopped engine job ${job.jobId} (${job.engine.name.lowercase()})."
                }
                val engine = engineByName(engineName)
                    ?: return "Name the job (job=<id>), the engine (engine=<name>), or job=all — action=ledger reads what stands."
                val live = ledger.jobsFor(engine).filter {
                    it.state == NovaEngines.JobState.RUNNING || it.state == NovaEngines.JobState.QUEUED
                }
                if (live.isEmpty()) return "No live job of the ${engine.name.lowercase()} engine stands to stop."
                var n = 0
                for (j in live) if (ledger.transition(j.jobId, NovaEngines.JobState.STOPPED, nowMs, "stopped from chat")) n++
                "Stopped $n live job(s) of the ${engine.name.lowercase()} engine."
            }
            "ledger" -> {
                val all = NovaEngines.EngineId.values().flatMap { ledger.jobsFor(it) }
                    .sortedBy { it.admittedAtMs }
                if (all.isEmpty()) return "The engine ledger stands empty — no engine job has been admitted yet."
                val sb = StringBuilder("The engine ledger — ${all.size} job(s):\n")
                for (j in all) {
                    sb.append("• ").append(j.jobId).append(" — ").append(j.engine.name.lowercase())
                        .append(" — ").append(j.state.name.lowercase())
                    if (j.note.isNotEmpty()) sb.append(" — ").append(j.note)
                    sb.append('\n')
                }
                sb.toString().trim()
            }
            else -> "The engines door takes action=list, action=run (engine=<name>, operation=<name>, task=<text>, optional arguments=<JSON object>), action=stop (job=<id>, engine=<name>, or job=all), or action=ledger. Legacy action=start is refused and creates no record."
        }
    }

    /** Run the real creative design core over Nova's router and
     *  record its actual lifecycle. This produces a validated
     *  bot definition only; it does not deploy or activate it. */
    fun runCreativeDesign(
        brief: String,
        stopRequested: () -> Boolean = { false },
        storeDir: java.io.File? = null,
        fileAsBot: Boolean = false
    ): String {
        val cleanBrief = brief.trim()
        if (cleanBrief.isEmpty()) return "Creative engine refused: give it a brief to design from."
        if (!NovaBrains.routerCanRun()) return "Creative engine unavailable: Nova's model router is not ready."
        val engineLedger = ledger()
        val job = engineLedger.admit(NovaEngines.EngineId.CREATIVE, System.currentTimeMillis())
            ?: return "Creative engine is at its job cap; no design was started."
        engineLedger.transition(job.jobId, NovaEngines.JobState.RUNNING, System.currentTimeMillis(), "design request")
        saveLedger()
        val port = routerPort(stopRequested)
        val result = try {
            if (stopRequested()) NovaEngineBrains.DesignOutcome.Failed("stopped before design")
            else NovaEngineBrains.designBot(cleanBrief, port)
        } catch (e: Exception) {
            NovaEngineBrains.DesignOutcome.Failed(e.message ?: "design failed")
        }
        val finishedAt = System.currentTimeMillis()
        if (engineLedger.job(job.jobId)?.state == NovaEngines.JobState.STOPPED) {
            saveLedger()
            return "Creative engine stopped; its result was not returned as a completed design."
        }
        val response = when (result) {
            is NovaEngineBrains.DesignOutcome.Designed -> {
                if (stopRequested()) {
                    engineLedger.transition(job.jobId, NovaEngines.JobState.STOPPED, finishedAt, "stopped before the design was returned")
                    "Creative engine stopped before returning its design."
                } else if (fileAsBot) {
                    val root = storeDir
                    if (root == null) {
                        engineLedger.transition(job.jobId, NovaEngines.JobState.BLOCKED, finishedAt, "no local bot store was available")
                        "Bot creation failed: Nova's local bot store is unavailable; nothing was filed."
                    } else {
                        val design = result.design
                        val problems = NovaBotRegistry.validateChatCreatedBot(design, design.script, design.trigger)
                        if (problems.isNotEmpty()) {
                            engineLedger.transition(job.jobId, NovaEngines.JobState.BLOCKED, finishedAt, problems.joinToString("; "))
                            "Bot creation refused: ${problems.joinToString("; ")}. Nothing was filed."
                        } else {
                            val id = NovaBotRegistry.slugOf(design.name)
                            if (id.isEmpty() || NovaBotRegistry.bot(root, id) != null) {
                                engineLedger.transition(job.jobId, NovaEngines.JobState.BLOCKED, finishedAt, "bot id is empty or already exists")
                                "Bot creation refused: its name has no usable id or a bot with that id already exists. Nothing was overwritten."
                            } else {
                                val saved = NovaBotRegistry.fileBot(root, design, design.script, design.trigger, finishedAt)
                                if (saved == null) {
                                    engineLedger.transition(job.jobId, NovaEngines.JobState.BLOCKED, finishedAt, "validated bot could not be filed")
                                    "Bot creation failed while saving the validated design; no completed bot is claimed."
                                } else {
                                    engineLedger.transition(job.jobId, NovaEngines.JobState.DONE, finishedAt, "bot definition and script saved locally")
                                    "Created and saved ${saved.name} (id ${saved.id}, version ${saved.version}, state DEFINED) in Nova's local bot registry. Its source is stored for review; it has not been run."
                                }
                            }
                        }
                    }
                } else {
                    engineLedger.transition(job.jobId, NovaEngines.JobState.DONE, finishedAt, "validated design returned")
                    NovaEngineBrains.botDefinitionJson(result.design).toString(2)
                }
            }
            is NovaEngineBrains.DesignOutcome.Failed -> {
                val target = if (stopRequested()) NovaEngines.JobState.STOPPED else NovaEngines.JobState.BLOCKED
                engineLedger.transition(job.jobId, target, finishedAt, result.why)
                "Creative engine refused the design: ${result.why}"
            }
        }
        saveLedger()
        return response
    }

    /** The tool shell: run the core over the shared ledger,
     *  persist, answer. */
    fun toolEngines(
        args: JSONObject,
        stopRequested: () -> Boolean = { false },
        storeDir: java.io.File? = null
    ): String {
        val action = args.optString("action", "list").trim().lowercase()
        if (action == "design" || action == "create_bot") {
            return runCreativeDesign(args.optString("brief", ""), stopRequested, storeDir, fileAsBot = action == "create_bot")
        }
        if (action == "list_bots" || action == "show_bot") {
            val root = storeDir ?: return "Bot registry unavailable: no local store was provided."
            val bots = NovaBotRegistry.bots(root)
            if (action == "list_bots") {
                if (bots.isEmpty()) return "No custom bots are saved in Nova's local registry yet."
                return bots.joinToString("\n") { "${it.id} — ${it.name} — ${it.state} — v${it.version}" }
            }
            val id = args.optString("bot_id", "").trim()
            val bot = bots.firstOrNull { it.id == id }
                ?: return "No saved bot with id \"$id\" was found. Use action=list_bots to read saved ids."
            return "${bot.name} (id ${bot.id}) — ${bot.state}, version ${bot.version}\nPurpose: ${bot.definition.optString("purpose", "not recorded")}\nTrigger: ${bot.trigger}\nLanguage: ${bot.definition.optString("language", "not recorded")}\nSource is saved locally for review; no execution path is enabled."
        }
        val out = toolCore(
            action,
            args.optString("engine", ""),
            args.optString("job", ""),
            ledger(),
            System.currentTimeMillis()
        )
        saveLedger()
        return out
    }

    // ---------- F2 shells: the turn circuit ----------

    private class TurnWire(val goal: String) {
        var gate: PlanGate? = null
        val outcomes = ArrayList<WorkOutcome>()
        var planning = false
        var planAttempted = false
    }

    /** Informational reads can run immediately. Planning is
     *  reserved for calls that change state or execute work. */
    fun needsPlan(toolName: String): Boolean = toolName !in setOf(
        "web_search", "web_fetch", "read_file", "list_files", "search_files",
        "nova_tabs", "skill_shelf",
        "contacts", "device_calendar", "notifications", "sms", "download_file"
    )

    private val turns = java.util.concurrent.ConcurrentHashMap<String, TurnWire>()

    /** The failure read the loop's own daemon uses — the same
     *  markers, so the wiring's record never disagrees with
     *  the turn's other records about what failed. */
    fun outcomeOk(resultText: String): Boolean {
        // Structured execution state (JSON command results) decides first.
        NovaToolStatus.read(resultText)?.let { return it.state == NovaToolStatus.State.SUCCESS }
        return !(resultText.contains(" failed — ") || resultText.contains(" failed: ") ||
            resultText.contains("not made —") || resultText.contains(" is not connected") ||
            resultText.startsWith("Unknown ") || resultText.contains(" refused") ||
            resultText.contains("not opened") || resultText.contains("not found"))
    }

    /** Seam 1 (NovaChat, at the work-call funnel): the turn's
     *  first work call runs the plan gate; every work call is
     *  recorded by name. Guarded by the caller; never throws
     *  into the round. */
    fun onWorkCall(ctx: NovaTurnContext, toolName: String) {
        val wire = turns.getOrPut(ctx.turnId) { TurnWire(ctx.userText) }
        if (wire.gate == null && !wire.planning && !wire.planAttempted && needsPlan(toolName)) {
            wire.planning = true
            wire.planAttempted = true
            try {
                if (!ctx.stopRequested && NovaBrains.routerCanRun()) {
                    val gate = planGate(ctx.userText, routerPort { ctx.stopRequested || ctx.stale() }, ledger(), System.currentTimeMillis())
                    wire.gate = gate
                    saveLedger()
                    val lines = when (gate) {
                        is PlanGate.Held -> gate.lines
                        is PlanGate.Refused -> gate.lines
                    }
                    for (line in lines) journal(line)
                    if (gate is PlanGate.Held) {
                        val step = NovaSteps.emit(
                            "tool", "plan", "Plan held by the planning engine",
                            lines.firstOrNull()?.take(300) ?: "",
                            tell = lines.drop(1).joinToString("\n").take(1200)
                        )
                        // §SHOW-USAGE: a held plan's step names the
                        // engine + serving model from their records.
                        if (gate.via.isNotEmpty()) step.via = gate.via
                        step.done()
                    }
                }
            } catch (e: Exception) { }
            wire.planning = false
        }
    }

    /** Seam 2 (NovaChat, after the call's result): record the
     *  outcome against the turn's work record. */
    fun onWorkResult(ctx: NovaTurnContext, toolName: String, resultText: String) {
        val wire = turns[ctx.turnId] ?: return
        synchronized(wire.outcomes) { wire.outcomes.add(WorkOutcome(toolName, outcomeOk(resultText))) }
    }

    /** Seam 3 (NovaChat, at the settle's head): a planned turn
     *  is judged + settled here, before its record is captured;
     *  a stopped turn settles STOPPED with no verdict call; an
     *  unplanned turn passes untouched. */
    fun onTurnSettle(ctx: NovaTurnContext) {
        val wire = turns.remove(ctx.turnId) ?: return
        val gate = wire.gate ?: return
        if (gate !is PlanGate.Held) return
        try {
            if (ctx.stopRequested || ctx.stale()) {
                stopGate(gate, ledger(), System.currentTimeMillis())
                saveLedger()
                journal("The turn was stopped — its engine plan job ${gate.jobId} settled STOPPED; no verdict was called.")
                return
            }
            val outcomes = synchronized(wire.outcomes) { ArrayList(wire.outcomes) }
            val settled = settleGate(
                wire.goal, gate, outcomes,
                routerPort { ctx.stopRequested || ctx.stale() },
                ledger(), System.currentTimeMillis()
            )
            saveLedger()
            val lines = when (settled) {
                is SettleGate.Judged -> settled.lines
                is SettleGate.VerdictRefused -> settled.lines
            }
            for (line in lines) journal(line)
            val step = NovaSteps.emit(
                "tool", "brain",
                "Engine verdict on this turn",
                lines.firstOrNull()?.take(300) ?: "",
                tell = lines.drop(1).joinToString("\n").take(1200)
            )
            // §SHOW-USAGE: a judged verdict's step names the
            // reasoning engine + its serving model, from the
            // registry descriptor + the dispatch record.
            if (settled is SettleGate.Judged && settled.via.isNotEmpty()) step.via = settled.via
            step.done()
        } catch (e: Exception) { }
    }

    private fun journal(line: String) {
        try {
            NovaJournal.write("engines", "wiring", line)
        } catch (e: Exception) { }
    }
}
