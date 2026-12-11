package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * NovaCliHub — CLI-Anything lane: the cli_hub door and its
 * pure core. Design: the lane's INSPECTION-AND-DESIGN.md §5.
 *
 * THE SHAPE (design §5.1): ONE tool, `cli_hub`, over the
 * CLI-Hub her Linux setup leg installs (NovaLinux
 * .ensureCliHubInstalled). Actions: list (what harnesses
 * exist + which are installed), info (one harness's facts),
 * run (an installed harness, arguments as an ARRAY), install
 * (a registry harness, through the hub). The door is NOT a
 * second shell: the model names a harness from the registry
 * and passes arguments as data — it never supplies a binary,
 * a path, or a shell string. Each argument is quoted
 * one-by-one by the pure core ([NovaCliHubCore.commandLine]
 * over NovaLinuxCore.shellQuote) before the line is built,
 * so an argument can never become shell syntax.
 *
 * DISCIPLINE (design §5.2): list/info are read-only and
 * ungated — info's optional probe runs ONLY the pinned
 * manifest's own probe arguments (never model-supplied
 * ones) against an already-installed harness. run/install
 * ride the shell door's discipline exactly: the dispatch's
 * step names the harness and subcommand before anything
 * runs, a NovaGate "automation" ask names the harness, the
 * run is a visible term job in her Linux, and the result is
 * the job's own outcome + output tail — a harness's own
 * failure (including its honest "the upstream is not here")
 * is surfaced verbatim, never rewritten into success.
 *
 * INSTALLS (design §5.3): exactly two roads exist — the
 * pinned bundle road at setup, and this door's gated road
 * (`cli-hub install <name>`, registry names only, the hub's
 * installed record is the only success witness). No silent
 * road exists; the hub's meta-skill autonomous-install
 * pattern is deliberately NOT wired. No key is baked,
 * stored, or passed by this door: a harness that needs one
 * reads its own environment at run time and fails honestly
 * without it.
 *
 * LD-3 JOINT (design §5.4, LANDED at the build 61 freeze):
 * [execute] is the single funnel the LD-3 guard binds for
 * the door's mutating runs — NovaAudit.familyOf maps
 * cli_hub's run/install to the FILES family (list/info stay
 * unguarded reads, on the calendar pattern), so the
 * dispatch guard binds the call's audit run before the run
 * lands, exactly as it binds the shell's. (The guard
 * minted a files snapshot inside the call until the
 * owner's 2026-11-26 snapshot removal; it mints none now.)
 * Runs remain term jobs under the shell door's discipline
 * (step-recorded, journalled, tool-recorded).
 */
object NovaCliHubCore {

    /** One harness, as the bundle's manifest names it. */
    data class Harness(
        val name: String,
        val displayName: String,
        val description: String,
        val launcher: String,
        val module: String,
        val version: String,
        val probe: List<String>,
        val audiences: List<String>
    )

    /** Parse the bundle manifest (harnesses.json). A text
     *  that does not parse yields an empty list — the door
     *  names that state rather than inventing entries. */
    fun parseManifest(text: String): List<Harness> {
        val out = ArrayList<Harness>()
        try {
            val arr = JSONObject(text).optJSONArray("harnesses") ?: return out
            for (i in 0 until arr.length()) {
                val h = arr.optJSONObject(i) ?: continue
                val probe = ArrayList<String>()
                val pa = h.optJSONArray("probe")
                if (pa != null) for (j in 0 until pa.length()) probe.add(pa.optString(j))
                val aud = ArrayList<String>()
                val aa = h.optJSONArray("audiences")
                if (aa != null) for (j in 0 until aa.length()) aud.add(aa.optString(j))
                out.add(
                    Harness(
                        h.optString("name", ""), h.optString("display_name", ""),
                        h.optString("description", ""), h.optString("launcher", ""),
                        h.optString("module", ""), h.optString("version", ""),
                        probe, aud
                    )
                )
            }
        } catch (e: Exception) {
            return ArrayList()
        }
        return out
    }

    /** The hub's installed record (installed.json): the set
     *  of harness names it records as installed. A missing
     *  or unreadable record reads as the empty set — never
     *  as "everything installed". */
    fun parseInstalled(text: String?): Set<String> {
        if (text.isNullOrBlank()) return emptySet()
        return try {
            val obj = JSONObject(text)
            val keys = obj.keys()
            val out = HashSet<String>()
            while (keys.hasNext()) out.add(keys.next())
            out
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** Every harness name either registry snapshot names
     *  (the install door's allow-list): registry.json's and
     *  public_registry.json's "clis" arrays. */
    fun parseRegistryNames(registryText: String?, publicText: String?): Set<String> {
        val out = HashSet<String>()
        for (text in listOf(registryText, publicText)) {
            if (text.isNullOrBlank()) continue
            try {
                val arr = JSONObject(text).optJSONArray("clis") ?: continue
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name", "") ?: ""
                    if (name.isNotEmpty()) out.add(name)
                }
            } catch (e: Exception) {
                // A snapshot that does not parse contributes
                // no names — the door refuses by name rather
                // than widening the allow-list on a guess.
            }
        }
        return out
    }

    /** The one command-line builder: the launcher plus each
     *  argument, every token quoted on its own, so an
     *  argument containing spaces or shell metacharacters
     *  stays ONE argument. Pure — the fixture pins the
     *  metacharacter case. */
    fun commandLine(launcher: String, args: List<String>): String =
        (listOf(launcher) + args).joinToString(" ") { NovaLinuxCore.shellQuote(it) }

    /** The list action's text: the installed first set with
     *  its facts, then the count of further registry
     *  harnesses an install could bring in. */
    fun listText(harnesses: List<Harness>, installed: Set<String>, registryNames: Set<String>): String {
        val sb = StringBuilder()
        sb.append("CLI-Hub is in her Linux. Installed harnesses (${harnesses.count { it.name in installed }} of ${harnesses.size} bundled):")
        for (h in harnesses) {
            sb.append("\n- ${h.name}")
            if (h.name in installed) sb.append(" (installed)") else sb.append(" (bundled, not recorded installed)")
            sb.append(" — ${h.description}")
            if (h.audiences.isNotEmpty()) sb.append(" [for: ${h.audiences.joinToString(", ")}]")
        }
        val more = registryNames - harnesses.map { it.name }.toSet()
        sb.append("\nThe hub's registry names ${registryNames.size} harnesses in all; ${more.size} more can be installed through this door's install action (each install asks first). Nothing installs silently.")
        return sb.toString()
    }
}

object NovaCliHub {

    const val CLIHUB_DESC: String =
        "Her CLI-Hub door: agent-native command lines for real software, installed in her Linux. " +
            "action=list names the installed harnesses; action=info gives one harness's facts; " +
            "action=run runs an INSTALLED harness — name it in \"harness\" and pass its arguments as an ARRAY in \"args\" (each argument a separate string; never a shell command line); " +
            "action=install installs a harness the hub's registry names (it asks the owner first). " +
            "A harness whose upstream software is not on this phone says so itself — report that, never a workaround."

    private fun strOa(d: String): JSONObject = NovaToolSchema.strOa(d)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun arrOa(d: String): JSONObject = NovaToolSchema.arrOa(d)
        .put("items", JSONObject().put("type", "string"))
    private fun arrG(): JSONObject = NovaToolSchema.arrG()

    private fun actionOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("list", "info", "run", "install")) e.put(v)
        return JSONObject().put("type", "string").put("description", "What to do.").put("enum", e)
    }

    private fun actionG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("list", "info", "run", "install")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun oaCliHubTool(): JSONObject = oaTool(
        "cli_hub", CLIHUB_DESC,
        JSONObject()
            .put("action", actionOa())
            .put("harness", strOa("The harness's registry name (for info / run / install) — a name, never a path or a command."))
            .put("args", arrOa("For run: the harness's arguments, one string each."))
            .put("cwd", strOa("For run: an optional working folder under her Linux home.")),
        listOf("action")
    )

    fun gCliHubTool(): JSONObject = gTool(
        "cli_hub", CLIHUB_DESC,
        JSONObject()
            .put("action", actionG())
            .put("harness", strG())
            .put("args", arrG())
            .put("cwd", strG()),
        listOf("action")
    )

    private val seq = AtomicInteger(0)
    private const val WAIT_MS: Long = 120_000L
    private const val POLL_MS: Long = 2_000L

    /**
     * The executor. Failure leads begin "CLI-Hub: " (the
     * dispatch settles its step from that lead, the book
     * mould). Blocking — runs on the turn thread, like the
     * shell door.
     */
    fun execute(args: JSONObject): String {
        val action = args.optString("action", "").trim().lowercase()
        if (action !in setOf("list", "info", "run", "install")) {
            return "CLI-Hub: unknown action \"$action\" — the door's actions are list, info, run and install. Nothing was run."
        }
        val ctx = try {
            NovaChat.appCtx
        } catch (e: Exception) {
            return "CLI-Hub: I could not reach her Linux because reading Nova's app context failed — ${e.javaClass.simpleName}: ${e.message ?: "no message given"}. Nothing was run."
        }
        // The setup leg is marker-gated: a current hub costs
        // one marker read; a missing one is her setup to run,
        // here, not the owner's.
        try {
            NovaLinux.ensureCliHubInstalled(ctx)
        } catch (e: Exception) {
            // The leg journals its own failure; the read below
            // names the state.
        }
        if (!NovaLinux.isCliHubInstalled(ctx)) {
            val why = NovaLinux.lastCliHubError ?: "the CLI-Hub bundle is not extracted yet"
            return "CLI-Hub: her CLI-Hub is not in place — $why. Nothing was run."
        }
        val clihubDir = NovaLinux.clihubDir(ctx)
        val manifestText = try {
            File(clihubDir, "harnesses.json").readText(Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
        val harnesses = NovaCliHubCore.parseManifest(manifestText)
        val installedText = try {
            File(NovaLinux.homeDir(ctx), ".cli-hub/installed.json").readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
        val installed = NovaCliHubCore.parseInstalled(installedText)
        val registryNames = NovaCliHubCore.parseRegistryNames(
            try { File(clihubDir, "registry.json").readText(Charsets.UTF_8) } catch (e: Exception) { null },
            try { File(clihubDir, "public_registry.json").readText(Charsets.UTF_8) } catch (e: Exception) { null }
        )

        return when (action) {
            "list" -> NovaCliHubCore.listText(harnesses, installed, registryNames)
            "info" -> info(args, harnesses, installed, registryNames, ctx)
            "run" -> run(args, harnesses, installed, ctx)
            else -> install(args, registryNames, ctx)
        }
    }

    private fun info(
        args: JSONObject, harnesses: List<NovaCliHubCore.Harness>,
        installed: Set<String>, registryNames: Set<String>,
        ctx: android.content.Context
    ): String {
        val name = args.optString("harness", "").trim()
        if (name.isEmpty()) return "CLI-Hub: info needs a harness name. Nothing was run."
        val h = harnesses.firstOrNull { it.name == name }
        if (h == null) {
            return if (name in registryNames) {
                "CLI-Hub: \"$name\" is in the hub's registry but is not one of the bundled harnesses, and it is not installed. The install action can bring it in (it asks first)."
            } else {
                "CLI-Hub: no harness named \"$name\" — not in the bundled set and not in the hub's registry. Nothing was run."
            }
        }
        val sb = StringBuilder()
        sb.append("${h.displayName} (${h.name}, version ${h.version}) — ${h.description}")
        sb.append("\nLauncher: ${h.launcher}; runs as: python3 -m ${h.module}")
        if (h.audiences.isNotEmpty()) sb.append("\nFor: ${h.audiences.joinToString(", ")}")
        if (h.name !in installed) {
            sb.append("\nIt is bundled but the hub's record does not show it installed.")
            return sb.toString()
        }
        sb.append("\nInstalled. Its own help, from the harness itself:")
        // The probe is the PINNED manifest's own arguments —
        // never the model's — run bounded and ungated (the
        // design's read-only info probe).
        val probeOut = runJob(ctx, NovaCliHubCore.commandLine(h.launcher, h.probe), NovaLinux.homePath(ctx), gateLabel = null)
        sb.append("\n$probeOut")
        return sb.toString()
    }

    private fun run(
        args: JSONObject, harnesses: List<NovaCliHubCore.Harness>,
        installed: Set<String>, ctx: android.content.Context
    ): String {
        val name = args.optString("harness", "").trim()
        if (name.isEmpty()) return "CLI-Hub: run needs a harness name. Nothing was run."
        val h = harnesses.firstOrNull { it.name == name }
        val launcher: String = when {
            h != null -> h.launcher
            name in installed -> "cli-anything-$name"
            else -> return "CLI-Hub: \"$name\" is not installed — run works on installed harnesses only. The bundled set is ${harnesses.joinToString(", ") { it.name }}; anything else comes in through the install action (it asks first). Nothing was run."
        }
        if (h == null && !File(NovaLinux.prefixDir(ctx), "bin/$launcher").isFile) {
            return "CLI-Hub: \"$name\" is in the hub's installed record but no launcher for it was found in her bin — its install did not land whole. Nothing was run."
        }
        val argList = ArrayList<String>()
        val arr = args.optJSONArray("args")
        if (arr != null) for (i in 0 until arr.length()) argList.add(arr.optString(i))
        // cwd: under her HOME only — the door never runs a
        // harness from a folder outside her own storage.
        val homePath = NovaLinux.homePath(ctx)
        var cwd = homePath
        val cwdArg = args.optString("cwd", "").trim()
        if (cwdArg.isNotEmpty()) {
            val resolved = try {
                val f = if (File(cwdArg).isAbsolute) File(cwdArg) else File(NovaLinux.homeDir(ctx), cwdArg)
                f.canonicalPath
            } catch (e: Exception) {
                null
            }
            if (resolved == null || !(resolved == homePath || resolved.startsWith("$homePath/"))) {
                return "CLI-Hub: the working folder \"$cwdArg\" is not under her Linux home — the door runs harnesses from her own storage only. Nothing was run."
            }
            cwd = resolved
        }
        val sub = argList.firstOrNull() ?: ""
        val label = "Run the $name harness${if (sub.isNotEmpty()) " ($sub)" else ""} in her Linux"
        return runJob(ctx, NovaCliHubCore.commandLine(launcher, argList), cwd, gateLabel = label)
    }

    private fun install(
        args: JSONObject, registryNames: Set<String>,
        ctx: android.content.Context
    ): String {
        val name = args.optString("harness", "").trim()
        if (name.isEmpty()) return "CLI-Hub: install needs a harness name. Nothing was installed."
        if (name !in registryNames) {
            return "CLI-Hub: no harness named \"$name\" in the hub's registry — installs are registry names only, never a package or a path. Nothing was installed."
        }
        val out = runJob(
            ctx, NovaCliHubCore.commandLine("cli-hub", listOf("install", name)),
            NovaLinux.homePath(ctx), gateLabel = "Install the $name harness into her Linux through CLI-Hub"
        )
        // A gate refusal, a submit refusal or the job's own
        // failure already leads honestly — pass it through.
        if (out.startsWith("CLI-Hub: ")) return out
        // The hub's own record is the only success witness.
        val after = NovaCliHubCore.parseInstalled(
            try { File(NovaLinux.homeDir(ctx), ".cli-hub/installed.json").readText(Charsets.UTF_8) } catch (e: Exception) { null }
        )
        return if (name in after) {
            "Installed: the hub's record now names \"$name\" as installed.\n$out"
        } else {
            "CLI-Hub: the install job ended but the hub's record does not name \"$name\" as installed, so it is not counted as installed.\n$out"
        }
    }

    /**
     * One gated, visible term job: the shell door's
     * discipline in this door's words. [gateLabel] null skips
     * the gate (the pinned-probe path only — see [info]).
     */
    private fun runJob(
        ctx: android.content.Context, commandLine: String, cwd: String, gateLabel: String?
    ): String {
        if (gateLabel != null) {
            val turnCtx = NovaTurnRegistry.current()
            val verdict = NovaGate.awaitApproval(
                "automation", "You asked me to run this in my Linux on your phone: “$gateLabel”",
                stopRequested = { turnCtx?.stopRequested == true }
            )
            if (verdict == NovaGate.Verdict.DENY_STOPPED) {
                return "CLI-Hub: stopped at the gate — you stopped the turn while the approval ask was waiting, so nothing was run."
            }
            if (verdict != NovaGate.Verdict.ALLOW) {
                return "CLI-Hub: not approved — ${NovaGate.refusalText(verdict, "Phone automation")}. Nothing was run."
            }
        }
        val jobId = "clihub-" + seq.incrementAndGet()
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
            return "CLI-Hub: her Linux didn't accept that command — $reason. Nothing was started, so nothing ran."
        }
        NovaJournal.logAction("A CLI-Hub harness command was sent to her Linux", "done")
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
        return "The harness command is still running in her Linux — I waited and stopped waiting; it was NOT killed and keeps running there. Its full log is kept in her jobs folder as ${NovaLinuxCore.termLogFileName(jobId)}.$tailBlock"
    }

    private fun resultText(outcome: NovaLinuxCore.TermOutcome, tail: String): String {
        val tailBlock = if (tail.isBlank()) "" else "\nOutput (tail):\n${tail.takeLast(4000)}"
        return when (outcome.state) {
            NovaLinuxCore.TermState.OK -> "Harness command finished — exit 0.$tailBlock"
            NovaLinuxCore.TermState.FAILED -> {
                val code = outcome.exitCode?.let { "exit $it" } ?: "no exit code came back"
                val detail = if (outcome.detail.isNotEmpty()) " ${outcome.detail}" else ""
                "CLI-Hub: harness command failed — $code.$detail$tailBlock"
            }
            else -> "CLI-Hub: harness command was killed before it finished — no exit code came back.$tailBlock"
        }
    }
}
