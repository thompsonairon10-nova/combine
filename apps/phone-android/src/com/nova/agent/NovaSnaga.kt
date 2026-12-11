package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * NovaSnaga — Snaga (build 63 freeze): the snaga_bridge door
 * and its pure core. Design: DESIGN-Q3.md + Q3-IMPL-PLAN.md
 * in the lane record (the design's recommended fork:
 * CLI-first bridge, process isolation; the registry stays
 * standalone-testable).
 *
 * THE SHAPE: ONE tool, `snaga_bridge`, over the Snaga
 * registry her Linux setup leg extracts (NovaLinux
 * .ensureSnagaInstalled). Actions: list (the registry's own
 * list — the app keeps no second copy), create (write a new
 * tool into the registry: name, one-line description,
 * declared capabilities, source), invoke (run a created
 * tool with a JSON args object). The bridge shells to the
 * registry CLI exactly as it exists — `python3
 * runtime/nova_snaga.py list|create|invoke` — as visible
 * term jobs in her Linux, and returns the registry's verdict
 * in the registry's own terms.
 *
 * CAPABILITIES (DESIGN-Q3, the part that must not drift):
 * declared at create time, stored in the tool's manifest,
 * enforced by the registry/runner — never by the bridge and
 * never by the model's say-so at invoke time. The six names
 * are the whole vocabulary (NovaSnagaCore.ALL_CAPABILITIES).
 * The bridge adds ONE policy check of its own (the skill's
 * standing rule): a create declaring shell_exec or http_get
 * without a stated reason in the tool description is
 * refused at the bridge — the description must say
 * "because …". The registry allowlist stays the hard floor;
 * no new capability names are invented here. No credentials
 * cross this seam in either direction.
 *
 * THE CREATE'S SOURCE ROAD: the registry CLI takes source
 * from a file (--source-file), so the bridge writes the
 * model's source into one fixed scratch file in the
 * registry directory (.bridge-src.py, overwritten by every
 * create) as base64 through the same job, then runs the
 * create — one job, the write and the create chained, so a
 * source can never become shell syntax (it travels as data,
 * decoded by base64, never interpreted by the shell).
 *
 * FAILURE HONESTY (DESIGN-Q3's contract with the model):
 * every registry failure reaches the model as a failure, in
 * the registry's own words — validation rejections,
 * CapabilityDenied, ToolchainMissing — never translated
 * into a plausible success. The on-device runtime of record
 * is PYTHON: her Linux ships python3 and the Python runtime
 * is fully proven. A wasm tool registers as scaffolded and
 * its invoke reports the registry's own not-built words —
 * there is no wasmtime in her payload on this phone, and
 * the door says so rather than pretending otherwise.
 *
 * DISCIPLINE: list is a read-only registry read and rides
 * ungated; create and invoke ride the shell door's
 * discipline exactly — a NovaGate "automation" ask naming
 * the tool before anything runs (this freeze is the app
 * lane the design left the gate choice to; the choice is
 * recorded here and in the freeze report), a visible term
 * job, and the job's own outcome + output tail as the
 * result. Create's success witness is the registry itself:
 * after the job, the bridge re-reads registry.json and
 * counts the create only when the tool stands in it.
 */
object NovaSnagaCore {

    /** The registry's whole capability vocabulary, verbatim
     *  (nova_snaga.py's ALL_CAPABILITIES). No name outside
     *  this list exists at this seam. */
    val ALL_CAPABILITIES: List<String> =
        listOf("file_read", "file_write", "http_get", "kv_store", "logging", "shell_exec")

    /** The capabilities that need a stated reason in the
     *  tool description (the skill's rule, enforced at the
     *  bridge as policy — DESIGN-Q3). */
    val REASON_CAPABILITIES: Set<String> = setOf("shell_exec", "http_get")

    /** The bridge's one policy check, pure: a create
     *  declaring a reason-capability whose description does
     *  not state a reason (the word "because") is refused at
     *  the bridge. Returns the refusal text, or null when
     *  the create may proceed to the registry (whose own
     *  validation — name rules, the allowlist, the
     *  AST/injection scan — is the hard floor beneath this
     *  policy). */
    fun policyRefusal(description: String, capabilities: List<String>): String? {
        val needing = capabilities.filter { it in REASON_CAPABILITIES }
        if (needing.isEmpty()) return null
        if (description.contains("because", ignoreCase = true)) return null
        return "Snaga: refused at the bridge — the create declares ${needing.joinToString(", ")}, " +
            "and a create declaring shell_exec or http_get must state its reason in the tool " +
            "description (say what it is for, in the form \"… because …\"). Nothing was registered. " +
            "Re-issue the create with the reason in the description, or drop the capability."
    }

    /** One command line from quoted tokens: the python3
     *  binary, the registry CLI path, then the call's own
     *  tokens — every token quoted on its own by
     *  NovaLinuxCore.shellQuote, so a model-supplied name,
     *  description or args string can never become shell
     *  syntax. Pure. */
    fun commandLine(snagaPath: String, tokens: List<String>): String =
        (listOf("python3", "$snagaPath/runtime/nova_snaga.py") + tokens)
            .joinToString(" ") { NovaLinuxCore.shellQuote(it) }

    /** The list command: the registry's own list. Pure. */
    fun listCommand(snagaPath: String): String =
        commandLine(snagaPath, listOf("list"))

    /** The create command (no source — the registry
     *  scaffolds its template). Pure. */
    fun createCommand(
        snagaPath: String, name: String, description: String,
        capabilities: List<String>, runtime: String
    ): String = createCommand(snagaPath, name, description, capabilities, runtime, null)

    /** The create command; [sourcePath] non-null adds the
     *  --source-file the bridge's write leg produced. Pure. */
    fun createCommand(
        snagaPath: String, name: String, description: String,
        capabilities: List<String>, runtime: String, sourcePath: String?
    ): String {
        val tokens = ArrayList<String>()
        tokens.add("create")
        tokens.add(name)
        tokens.add(description)
        tokens.add("--caps")
        tokens.add(capabilities.joinToString(","))
        tokens.add("--runtime")
        tokens.add(runtime)
        if (sourcePath != null) {
            tokens.add("--source-file")
            tokens.add(sourcePath)
        }
        return commandLine(snagaPath, tokens)
    }

    /** The full create job line when the model supplied
     *  source: the base64 write of the one scratch file,
     *  chained (&&) into the create that reads it — the
     *  create runs only if the write landed whole. Pure. */
    fun createScript(
        snagaPath: String, name: String, description: String,
        capabilities: List<String>, runtime: String, sourceBase64: String
    ): String {
        val scratch = scratchSourcePath(snagaPath)
        val write = "printf %s ${NovaLinuxCore.shellQuote(sourceBase64)} | base64 -d > ${NovaLinuxCore.shellQuote(scratch)}"
        return write + " && " + createCommand(snagaPath, name, description, capabilities, runtime, scratch)
    }

    /** The one scratch source file every create writes
     *  (overwritten per create; it is the bridge's, not a
     *  tool's). Pure. */
    fun scratchSourcePath(snagaPath: String): String = "$snagaPath/.bridge-src.py"

    /** The invoke command: the tool name, its args as ONE
     *  quoted JSON string, and the registry timeout. Pure. */
    fun invokeCommand(snagaPath: String, name: String, argsJson: String, timeoutSec: Int): String =
        commandLine(
            snagaPath,
            listOf("invoke", name, "--args", argsJson, "--timeout", timeoutSec.toString())
        )

    /** The tool names a registry.json text names (create's
     *  success witness + the list lead's count). A text that
     *  does not parse yields an empty list — the door names
     *  that state rather than inventing entries. Pure. */
    fun parseToolNames(registryText: String?): List<String> {
        if (registryText.isNullOrBlank()) return emptyList()
        return try {
            val tools = JSONObject(registryText).optJSONObject("tools") ?: return emptyList()
            val out = ArrayList<String>()
            val keys = tools.keys()
            while (keys.hasNext()) out.add(keys.next())
            out.sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }
}

object NovaSnaga {

    const val SNAGA_DESC: String =
        "Her Snaga bridge: when no shipped tool fits, she writes the missing tool herself, in her Linux, and uses it in the same session. " +
            "action=list shows the registry of tools she has created; " +
            "action=create registers a new tool — give \"name\" (lowercase, letters/digits/underscores), a one-line \"description\", the \"capabilities\" it needs (only these exist: file_read, file_write, http_get, kv_store, logging, shell_exec — declare the minimum), its \"source\" (Python: a module defining run(args) -> dict, using the injected host.* for capability-checked services), and \"runtime\" (\"python\" unless told otherwise); " +
            "action=invoke runs a created tool — \"name\" plus \"args\" as a JSON object. " +
            "A create declaring shell_exec or http_get must state its reason in the description (\"… because …\") or the bridge refuses it. " +
            "Python is the runtime that runs on this phone; a wasm tool registers as scaffolded and honestly reports it is not built when invoked — never present that as a success. " +
            "Registry failures (bad name, unknown capability, a capability denied at run time) come back in the registry's own words — report them as failures, never as results."

    private fun strOa(d: String): JSONObject = NovaToolSchema.strOa(d)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun arrOa(d: String): JSONObject = NovaToolSchema.arrOa(d)
        .put("items", JSONObject().put("type", "string"))
    private fun arrG(): JSONObject = NovaToolSchema.arrG()

    private fun actionOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("list", "create", "invoke")) e.put(v)
        return JSONObject().put("type", "string").put("description", "What to do.").put("enum", e)
    }

    private fun actionG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("list", "create", "invoke")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun runtimeOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("python", "wasm")) e.put(v)
        return JSONObject().put("type", "string").put("description", "The tool's runtime. python runs on this phone; wasm registers as scaffolded only.").put("enum", e)
    }

    private fun runtimeG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("python", "wasm")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun oaSnagaTool(): JSONObject = oaTool(
        "snaga_bridge", SNAGA_DESC,
        JSONObject()
            .put("action", actionOa())
            .put("name", strOa("The tool's registry name (for create / invoke) — a name, never a path or a command."))
            .put("description", strOa("For create: the tool's one-line description. A create declaring shell_exec or http_get states its reason here, as \"… because …\"."))
            .put("capabilities", arrOa("For create: the capabilities the tool declares — only file_read, file_write, http_get, kv_store, logging, shell_exec exist. Declare the minimum."))
            .put("source", strOa("For create: the tool's source. For python, a module defining run(args) -> dict; use the injected host.* for capability-checked services. Omit to scaffold the registry's template."))
            .put("runtime", runtimeOa())
            .put("args", strOa("For invoke: the tool's arguments as a JSON object, as text — for example {\"text\": \"hello\"}.")),
        listOf("action")
    )

    fun gSnagaTool(): JSONObject = gTool(
        "snaga_bridge", SNAGA_DESC,
        JSONObject()
            .put("action", actionG())
            .put("name", strG())
            .put("description", strG())
            .put("capabilities", arrG())
            .put("source", strG())
            .put("runtime", runtimeG())
            .put("args", strG()),
        listOf("action")
    )

    private val seq = AtomicInteger(0)
    private const val WAIT_MS: Long = 120_000L
    private const val POLL_MS: Long = 2_000L

    /** The registry's own invoke timeout (seconds) the
     *  bridge passes: above the registry's 10s default, so a
     *  real tool's work fits; the job wait above it is
     *  [WAIT_MS]. */
    private const val INVOKE_TIMEOUT_SEC: Int = 60

    /**
     * The executor. Failure leads begin "Snaga: " (the
     * dispatch settles its step from that lead, the book
     * mould). Blocking — runs on the turn thread, like the
     * shell door.
     */
    fun execute(args: JSONObject): String {
        val action = args.optString("action", "").trim().lowercase()
        if (action !in setOf("list", "create", "invoke")) {
            return "Snaga: unknown action \"$action\" — the bridge's actions are list, create and invoke. Nothing was run."
        }
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "Snaga: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"}. Nothing was run."
        }
        // The setup leg is marker-gated: a current registry
        // costs one marker read; a missing one is her setup
        // to run, here, not the owner's.
        try {
            NovaLinux.ensureSnagaInstalled(ctx)
        } catch (e: Exception) {
            // The leg journals its own failure; the read below
            // names the state.
        }
        if (!NovaLinux.isSnagaInstalled(ctx)) {
            val why = NovaLinux.lastSnagaError ?: "the Snaga registry bundle is not extracted yet"
            return "Snaga: her tool registry is not in place — $why. Nothing was run."
        }
        val snagaPath = NovaLinux.snagaDir(ctx).absolutePath
        return when (action) {
            "list" -> list(snagaPath, ctx)
            "create" -> create(args, snagaPath, ctx)
            else -> invoke(args, snagaPath, ctx)
        }
    }

    private fun list(snagaPath: String, ctx: android.content.Context): String {
        // Read-only: the registry's own list, ungated — the
        // app keeps no second copy of what she has created.
        val out = runJob(ctx, NovaSnagaCore.listCommand(snagaPath), NovaLinux.homePath(ctx), gateLabel = null)
        if (out.startsWith("Snaga: ")) return out
        val names = NovaSnagaCore.parseToolNames(
            try { File(NovaLinux.snagaDir(ctx), "registry.json").readText(Charsets.UTF_8) } catch (e: Exception) { null }
        )
        val lead = if (names.isEmpty()) {
            "Her Snaga registry is in place and empty — she has not created any tools yet. The registry's own list:"
        } else {
            "Her Snaga registry names ${names.size} created tool(s): ${names.joinToString(", ")}. The registry's own list:"
        }
        return "$lead\n$out"
    }

    private fun create(args: JSONObject, snagaPath: String, ctx: android.content.Context): String {
        val name = args.optString("name", "").trim()
        if (name.isEmpty()) return "Snaga: create needs a tool name. Nothing was registered."
        val description = args.optString("description", "").trim()
        if (description.isEmpty()) return "Snaga: create needs the tool's one-line description. Nothing was registered."
        val caps = ArrayList<String>()
        val capArr = args.optJSONArray("capabilities")
        if (capArr != null) for (i in 0 until capArr.length()) {
            val c = capArr.optString(i).trim()
            if (c.isNotEmpty() && c !in caps) caps.add(c)
        }
        // The bridge's policy check stands before the gate
        // and before the registry: a reason-less power
        // capability never reaches either.
        NovaSnagaCore.policyRefusal(description, caps)?.let { return it }
        val runtime = args.optString("runtime", "python").trim().lowercase().ifEmpty { "python" }
        val source = args.optString("source", "")
        val line = if (source.isNotEmpty()) {
            val b64 = Base64.getEncoder().encodeToString(source.toByteArray(Charsets.UTF_8))
            NovaSnagaCore.createScript(snagaPath, name, description, caps, runtime, b64)
        } else {
            NovaSnagaCore.createCommand(snagaPath, name, description, caps, runtime)
        }
        val out = runJob(
            ctx, line, NovaLinux.homePath(ctx),
            gateLabel = "Create the tool $name in her Snaga registry"
        )
        if (out.startsWith("Snaga: ")) return out
        // The registry itself is the only success witness.
        val after = NovaSnagaCore.parseToolNames(
            try { File(NovaLinux.snagaDir(ctx), "registry.json").readText(Charsets.UTF_8) } catch (e: Exception) { null }
        )
        return if (name in after) {
            "Created and registered: \"$name\" now stands in her Snaga registry and can be invoked in this session and the next.\n$out"
        } else {
            "Snaga: the create job ended but her registry does not name \"$name\", so it is not counted as created.\n$out"
        }
    }

    private fun invoke(args: JSONObject, snagaPath: String, ctx: android.content.Context): String {
        val name = args.optString("name", "").trim()
        if (name.isEmpty()) return "Snaga: invoke needs a tool name. Nothing was run."
        val argsJson = args.optString("args", "").trim().ifEmpty { "{}" }
        try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            return "Snaga: invoke's args must be a JSON object (got \"$argsJson\"). Nothing was run."
        }
        val out = runJob(
            ctx, NovaSnagaCore.invokeCommand(snagaPath, name, argsJson, INVOKE_TIMEOUT_SEC),
            NovaLinux.homePath(ctx),
            gateLabel = "Run her created tool $name"
        )
        if (out.startsWith("Snaga: ")) return out
        return "Her created tool \"$name\" answered:\n$out"
    }

    /**
     * One term job in the shell door's discipline: [gateLabel]
     * non-null asks NovaGate under "automation" first (list
     * passes null — a read-only registry read); the job is
     * visible in her Linux; the result is the job's own
     * outcome + output tail, the registry's words verbatim.
     */
    private fun runJob(
        ctx: android.content.Context, commandLine: String, cwd: String, gateLabel: String?
    ): String {
        if (gateLabel != null) {
            val turnCtx = NovaTurnRegistry.current()
            val verdict = NovaGate.awaitApproval(
                "automation", "You asked me to use my Snaga tool registry in my Linux on your phone: “$gateLabel”",
                stopRequested = { turnCtx?.stopRequested == true }
            )
            if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                return "Snaga: stopped at the gate — you stopped the turn while the approval ask was waiting, so nothing was run."
            }
            if (verdict != NovaGate.Verdict.ALLOW) {
                return "Snaga: not approved — ${NovaGate.refusalText(verdict, "Phone automation")}. Nothing was run."
            }
        }
        val jobId = "snaga-" + seq.incrementAndGet()
        var sendError: Exception? = null
        val sent = try {
            NovaLinux.submitTermCommand(ctx, commandLine, cwd, jobId)
        } catch (e: Exception) {
            sendError = e
            -1
        }
        if (sent <= 0) {
            val reason = sendError?.let { "the submit threw ${it.javaClass.simpleName}: ${it.message ?: "no message given"}" }
                ?: NovaLinux.lastSendRefusal
                ?: "the executor returned no execution id and carried no reason"
            return "Snaga: her Linux didn't accept that command — $reason. Nothing was started, so nothing ran."
        }
        NovaJournal.logAction("A Snaga registry command was sent to her Linux", "done")
        val deadline = System.currentTimeMillis() + WAIT_MS
        var lastOutcome: NovaLinuxCore.TermOutcome? = null
        while (true) {
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                return runningText(ctx, jobId, lastOutcome)
            }
            if (NovaTurnRegistry.current()?.stopRequested == true) {
                return runningText(ctx, jobId, lastOutcome)
            }
            val outcome = try {
                NovaLinux.pollTerm(ctx, jobId)
            } catch (e: Exception) {
                null
            }
            if (outcome != null) {
                lastOutcome = outcome
                if (outcome.state != NovaLinuxCore.TermState.RUNNING) {
                    val tail = try {
                        NovaLinux.readTermLogTail(ctx, jobId)
                    } catch (e: Exception) {
                        ""
                    }
                    return resultText(outcome, tail)
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                return runningText(ctx, jobId, lastOutcome)
            }
        }
    }

    private fun runningText(
        ctx: android.content.Context, jobId: String, lastOutcome: NovaLinuxCore.TermOutcome?
    ): String {
        val tail = try {
            NovaLinux.readTermLogTail(ctx, jobId)
        } catch (e: Exception) {
            ""
        }
        val tailBlock = if (tail.isBlank()) "" else "\nOutput so far (tail):\n${tail.takeLast(2000)}"
        return "The registry command is still running in her Linux — I waited and stopped waiting; it was NOT killed and keeps running there. Its full log is kept in her jobs folder as ${NovaLinuxCore.termLogFileName(jobId)}.$tailBlock"
    }

    private fun resultText(outcome: NovaLinuxCore.TermOutcome, tail: String): String {
        val tailBlock = if (tail.isBlank()) "" else "\n${tail.takeLast(4000)}"
        return when (outcome.state) {
            NovaLinuxCore.TermState.OK -> "Registry command finished — exit 0.$tailBlock"
            NovaLinuxCore.TermState.FAILED -> {
                val code = outcome.exitCode?.let { "exit $it" } ?: "no exit code came back"
                val detail = if (outcome.detail.isNotEmpty()) " ${outcome.detail}" else ""
                "Snaga: registry command failed — $code.$detail$tailBlock"
            }
            else -> "Snaga: registry command was killed before it finished — no exit code came back.$tailBlock"
        }
    }
}
