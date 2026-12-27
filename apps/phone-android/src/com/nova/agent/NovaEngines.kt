package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaEngines — the REAL ENGINES registry (owner order
 * 2026-12-02 05:52 EST: "Make them real engines now, make
 * everything real with real runtime — no fluff, no demo, no
 * simulation, no mockups").
 *
 * WHAT THIS FILE IS. The one registry the loop addresses her
 * engines through. Before this build the Creative Bot Engine
 * table's 18 names were a mixture: 11 stood as real modules
 * (her Linux, her router, her learning code, her hands…),
 * 2 were real but scattered (deployment, plugin), and 4 were
 * hats her central loop wore (creative, reasoning, planning,
 * code generator). The audit of record is
 * ~/workspace/nova-vc218/AUDIT.md. This registry binds all 18
 * under one door with one job discipline; the four hats gain
 * their own machinery in NovaEngineBrains.kt and
 * NovaEngineCodegen.kt.
 *
 * THE JOB DISCIPLINE (every engine, no exceptions):
 *  - A job is a record in [EngineLedger]: id, engine, state,
 *    budget. States move QUEUED → RUNNING → DONE / FAILED /
 *    BLOCKED / STOPPED, and ONLY along those edges — an
 *    illegal transition is refused by the ledger, mechanically.
 *  - Budgets are admitted at the door: per-engine wall-clock
 *    budget + a concurrency cap. An over-budget settle fails
 *    as BUDGET, named — never silently absorbed.
 *  - STOP supremacy: [EngineLedger.stopAll] stops every
 *    running job. No engine has a road around a stop.
 *  - The ledger round-trips through JSON (her store's shape)
 *    so engine jobs persist across restarts like every other
 *    record of hers.
 *
 * PURE: no Android Context, no network. The Android glue that
 * constructs the registry with her live ports lives with the
 * callers; fixtures drive this file's seams directly.
 */
object NovaEngines {

    enum class EngineId {
        CREATIVE, REASONING, PLANNING, CODEGEN, TOOL_FACTORY,
        DEBUGGER, EXECUTION, BROWSER, SCREEN, API, MEMORY,
        LEARNING, MULTI_AGENT, SCHEDULER, DEPLOYMENT, RECOVERY,
        ROUTER, PLUGIN, UI_HARNESS, REVERSE_API
    }

    /** One engine's identity of record: what it is, what real
     *  machinery backs it, and whether a fixture can exercise
     *  the engine itself standalone (module-backed engines are
     *  exercised through their own shipped fixtures; the
     *  registry binds them, it does not re-prove them). */
    data class EngineDescriptor(
        val id: EngineId,
        val title: String,
        val backing: String,
        val standaloneCore: Boolean,
        val route: String = backing
    )

    val DESCRIPTORS: List<EngineDescriptor> = listOf(
        EngineDescriptor(EngineId.CREATIVE, "Creative engine",
            "NovaEngineBrains.designBot creates and enables manually invoked, read-only bot workers", true),
        EngineDescriptor(EngineId.REASONING, "Reasoning engine",
            "NovaEngineBrains.reasonAbout over the NovaBrains router port", true),
        EngineDescriptor(EngineId.PLANNING, "Planning engine",
            "NovaEngineBrains.planFor over the NovaBrains router port", true),
        EngineDescriptor(EngineId.CODEGEN, "Code generator",
            "NovaSelfMaintainDoor + NovaSourceWork (gated source editing and compile-check road)", false),
        EngineDescriptor(EngineId.TOOL_FACTORY, "Tool factory",
            "NovaSnaga + the Snaga registry in her Linux", false,
            "TOOL — snaga_bridge"),
        EngineDescriptor(EngineId.DEBUGGER, "Debugger",
            "NovaDebugEvidence (named Linux logs + carried source) + NovaDiagnose sessions + NovaLoopRecovery", false),
        EngineDescriptor(EngineId.EXECUTION, "Execution engine",
            "NovaLinux / NovaLinuxCore job machinery + NovaStepEngine", false,
            "TOOLS — shell and build_project"),
        EngineDescriptor(EngineId.BROWSER, "Browser engine",
            "NovaBrowserJob + NovaAgentBrowser + NovaWeb", false,
            "TOOL — browser_job; requires paired ADB and a supported foreground browser"),
        EngineDescriptor(EngineId.SCREEN, "Screen engine",
            "NovaAdbUi + NovaPhoneHands + NovaSelfDrive", false,
            "TOOLS — phone_hands and self_drive"),
        EngineDescriptor(EngineId.API, "API engine",
            "NovaConnectorTools + NovaMcp + NovaDirectApi", false,
            "TOOLS — connector actions and call_mcp_tool/read_resource/list_resources"),
        EngineDescriptor(EngineId.MEMORY, "Memory engine",
            "NovaMemoryVault + NovaCabinet + NovaRetrieval", false,
            "TOOLS — book, nova_tabs, and memory-backed app doors"),
        EngineDescriptor(EngineId.LEARNING, "Learning engine",
            "NovaLearning (checkpoint / closeJob cull / Verified: codec)", false,
            "MODULE — no dedicated engine action in this registry"),
        EngineDescriptor(EngineId.MULTI_AGENT, "Multi-agent engine",
            "NovaSubAgents + RosterExecutor + NovaSwarmGate + NovaGroupChat", false,
            "TOOLS — invoke_subagent, define_subagent, manage_subagents, swarm, run_workflow"),
        EngineDescriptor(EngineId.SCHEDULER, "Scheduler",
            "NovaCron + NovaCronMath + NovaDaemon / NovaWorkService", false,
            "MODULES — scheduled work is reached through its owning app/tool doors"),
        EngineDescriptor(EngineId.DEPLOYMENT, "Deployment engine",
            "NovaChatDoors build_project/build_app + NovaApkRoad + verified NovaDeliver publish", false),
        EngineDescriptor(EngineId.RECOVERY, "Recovery engine",
            "NovaRecovery + NovaLoopRecovery + NovaPivot", false,
            "TOOLS/MODULES — nova_update and self-maintenance recovery roads"),
        EngineDescriptor(EngineId.ROUTER, "Model router",
            "NovaBrains (pickChain / chainForRead / promotedChain)", false,
            "AUTOMATIC — model dispatch for chat and engine brain calls"),
        EngineDescriptor(EngineId.PLUGIN, "Plugin engine",
            "NovaSkills shelf + NovaMcp servers", false,
            "TOOLS — skill_shelf, MCP tools, and search_marketplace"),
        EngineDescriptor(EngineId.UI_HARNESS, "Native UI harness",
            "NovaUiHarness screen parse, diagnosis, and compatibility; Powers ui-status for the PC harness", false,
            "CORE — NovaUiHarness; MCP — nova_powers_interaction ui-status"),
        EngineDescriptor(EngineId.REVERSE_API, "Reverse API Engine",
            "Powers reverseAuthorizedApi through nova_powers_interaction action=reverse-api", false,
            "MCP — Nova-Powers PC nova_powers_interaction action=reverse-api")
    )

    fun descriptor(id: EngineId): EngineDescriptor =
        DESCRIPTORS.first { it.id == id }

    /** Per-engine budgets of record: wall-clock per job and
     *  how many jobs of that engine may run at once. */
    data class EngineBudget(val maxWallMs: Long, val maxConcurrent: Int)

    fun budgetFor(id: EngineId): EngineBudget = when (id) {
        EngineId.EXECUTION -> EngineBudget(600_000L, 2)
        EngineId.CODEGEN -> EngineBudget(600_000L, 1)
        EngineId.DEBUGGER -> EngineBudget(600_000L, 1)
        EngineId.MULTI_AGENT -> EngineBudget(600_000L, 4)
        EngineId.DEPLOYMENT -> EngineBudget(300_000L, 1)
        EngineId.BROWSER -> EngineBudget(300_000L, 2)
        EngineId.SCREEN -> EngineBudget(600_000L, 1)
        EngineId.SCHEDULER -> EngineBudget(120_000L, 4)
        EngineId.REVERSE_API -> EngineBudget(600_000L, 1)
        else -> EngineBudget(180_000L, 2)
    }

    enum class JobState { QUEUED, RUNNING, DONE, FAILED, BLOCKED, STOPPED }

    /** The legal edges of the job state machine. Terminal
     *  states (DONE / FAILED / BLOCKED / STOPPED) have no
     *  outgoing edges. */
    fun legalTransition(from: JobState, to: JobState): Boolean = when (from) {
        JobState.QUEUED -> to == JobState.RUNNING || to == JobState.STOPPED
        JobState.RUNNING -> to == JobState.DONE || to == JobState.FAILED ||
            to == JobState.BLOCKED || to == JobState.STOPPED
        else -> false
    }

    data class EngineJob(
        val jobId: String,
        val engine: EngineId,
        var state: JobState,
        val admittedAtMs: Long,
        var settledAtMs: Long = -1L,
        var note: String = ""
    )

    /**
     * The ledger: every engine job she runs, under the
     * discipline above. In-memory truth with a JSON
     * round-trip for her store; the wiring persists it, this
     * core never touches storage itself.
     */
    class EngineLedger {
        private val jobs = LinkedHashMap<String, EngineJob>()
        private var seq = 0

        /** Admit a job. Refused (null) when the engine is at
         *  its concurrency cap — the refusal is the answer,
         *  never a silent queue-jump. */
        @Synchronized
        fun admit(engine: EngineId, nowMs: Long): EngineJob? {
            val running = jobs.values.count {
                it.engine == engine && it.state == JobState.RUNNING
            }
            val queued = jobs.values.count {
                it.engine == engine && it.state == JobState.QUEUED
            }
            if (running + queued >= budgetFor(engine).maxConcurrent) return null
            seq += 1
            val job = EngineJob("eng-$seq", engine, JobState.QUEUED, nowMs)
            jobs[job.jobId] = job
            return job
        }

        /** Move a job along a legal edge. An illegal move
         *  returns false and changes nothing. A settle past
         *  the engine's wall budget lands FAILED with the
         *  BUDGET note, whatever the caller asked for. */
        @Synchronized
        fun transition(jobId: String, to: JobState, nowMs: Long, note: String = ""): Boolean {
            val job = jobs[jobId] ?: return false
            if (!legalTransition(job.state, to)) return false
            var target = to
            var finalNote = note
            if (job.state == JobState.RUNNING && target != JobState.STOPPED &&
                nowMs - job.admittedAtMs > budgetFor(job.engine).maxWallMs
            ) {
                target = JobState.FAILED
                finalNote = "BUDGET: job exceeded its " +
                    budgetFor(job.engine).maxWallMs + "ms wall budget"
            }
            job.state = target
            if (target == JobState.DONE || target == JobState.FAILED ||
                target == JobState.BLOCKED || target == JobState.STOPPED
            ) {
                job.settledAtMs = nowMs
            }
            if (finalNote.isNotEmpty()) job.note = finalNote
            return true
        }

        /** STOP supremacy: every queued or running job stops.
         *  Returns how many jobs were stopped. */
        @Synchronized
        fun stopAll(nowMs: Long): Int {
            var stopped = 0
            for (job in jobs.values) {
                if (job.state == JobState.QUEUED || job.state == JobState.RUNNING) {
                    job.state = JobState.STOPPED
                    job.settledAtMs = nowMs
                    job.note = "STOPPED at the owner's stop"
                    stopped += 1
                }
            }
            return stopped
        }

        @Synchronized
        fun job(jobId: String): EngineJob? = jobs[jobId]

        @Synchronized
        fun jobsFor(engine: EngineId): List<EngineJob> =
            jobs.values.filter { it.engine == engine }

        @Synchronized
        fun toJson(): JSONObject {
            val arr = JSONArray()
            for (job in jobs.values) {
                val o = JSONObject()
                o.put("jobId", job.jobId)
                o.put("engine", job.engine.name)
                o.put("state", job.state.name)
                o.put("admittedAtMs", job.admittedAtMs)
                o.put("settledAtMs", job.settledAtMs)
                o.put("note", job.note)
                arr.put(o)
            }
            val root = JSONObject()
            root.put("seq", seq)
            root.put("jobs", arr)
            return root
        }

        companion object {
            fun fromJson(root: JSONObject): EngineLedger {
                val ledger = EngineLedger()
                ledger.seq = root.optInt("seq", 0)
                val arr = root.optJSONArray("jobs") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val job = EngineJob(
                        jobId = o.getString("jobId"),
                        engine = EngineId.valueOf(o.getString("engine")),
                        state = JobState.valueOf(o.getString("state")),
                        admittedAtMs = o.optLong("admittedAtMs", 0L),
                        settledAtMs = o.optLong("settledAtMs", -1L),
                        note = o.optString("note", "")
                    )
                    ledger.jobs[job.jobId] = job
                }
                return ledger
            }
        }
    }
}
