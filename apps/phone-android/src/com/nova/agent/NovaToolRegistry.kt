package com.nova.agent

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * vc225 (build 34) — LEG 3 TOOL DISPATCH (bundle
 * nova-setup/RUNTIME.md §Agent and tool execution).
 *
 * NovaToolRegistry: the validated registry for the small
 * set of structured adapters that have a safe, real runtime
 * route. The ordinary Nova tools retain their established
 * per-file dispatch until they are migrated deliberately.
 * Each registered tool records its name, input/output schema,
 * required permission, timeout, side effects, execution
 * location and cancellation support — exactly the fields
 * the contract names. Existing per-file oaTool/gTool
 * declarations keep their shape; this registry currently
 * records only the four safe adapters registered below.
 *
 * Rules the registry keeps, from the bundle:
 *  - Arguments + identity are validated OUTSIDE the
 *    model, against the schema, before anything runs.
 *    Web/file content is untrusted data, never authority:
 *    a tool call's arguments are data, and no content a
 *    tool reads can grant a permission (ACCEPTANCE.md #10).
 *  - Explicit approval for destructive, financial,
 *    credential, installation and externally-visible
 *    actions, through the standing gate
 *    (NovaGate.awaitApproval, bound to the exact action:
 *    the ask names the tool + its arguments, and a
 *    rejected action never executes — ACCEPTANCE.md #13).
 *  - Tool results carry the REAL exit status + evidence +
 *    errors + artifact ids. Success is never reported from
 *    model text alone (ACCEPTANCE.md #8).
 *  - Never replay destructive calls automatically; a
 *    timeout or a failure is reported, not retried blind.
 *
 * Dispatch must run OFF the main thread: an approval ask
 * parks on the gate's latch until the owner answers.
 * Handlers run on the registry's worker with their
 * declared timeout; a timeout ends the WAIT (exit status
 * 124) and says so — it never poses as a result.
 */
object NovaToolRegistry {

    /** Where the tool executes (contract's "execution
     *  location"). */
    enum class Location { ON_DEVICE, LINUX_BRIDGE, REMOTE_PC, SERVER }

    /** What the tool can do to the world (contract's
     *  "side effects"). The sensitive five need explicit
     *  owner approval before they run. */
    enum class SideEffect { READ, WRITE, DESTRUCTIVE, FINANCIAL, CREDENTIAL, INSTALL, EXTERNAL }

    /** A tool's result: the real outcome. [exitStatus] is
     *  the handler's own status (0 = done, 1 = failed, 2 =
     *  denied at the gate, 3 = invalid arguments, 124 =
     *  timed out, -1 = could not start). [evidence] is the
     *  verifiable fact (a job id, a file fingerprint, a
     *  count) — never model text. For async jobs, ok=true
     *  means "accepted and started", and [evidence] names
     *  the job id whose completion is tracked separately. */
    data class ToolResult(
        val ok: Boolean,
        val exitStatus: Int,
        val evidence: String,
        val artifactIds: List<String> = emptyList(),
        val error: String? = null
    )

    /** Who is calling, and with what authority. [approved]
     *  is set by the dispatch itself after the gate answers
     *  — a handler must never trust a caller-supplied true. */
    data class ToolContext(
        val conversationId: String,
        val caller: String,
        val ctx: Context? = null,
        val approved: Boolean = false
    )

    data class Registration(
        val name: String,
        val description: String,
        val inputSchema: JSONObject,
        val outputSchema: JSONObject?,
        val permission: String?,
        val timeoutMs: Long,
        val sideEffects: Set<SideEffect>,
        val location: Location,
        val cancellable: Boolean,
        val handler: (JSONObject, ToolContext) -> ToolResult
    )

    private val registry = LinkedHashMap<String, Registration>()

    /** The sensitive side effects: approval is mandatory. */
    private val NEEDS_APPROVAL = setOf(
        SideEffect.DESTRUCTIVE, SideEffect.FINANCIAL, SideEffect.CREDENTIAL,
        SideEffect.INSTALL, SideEffect.EXTERNAL
    )

    fun register(reg: Registration) {
        registry[reg.name] = reg
    }

    fun registered(name: String): Registration? = registry[name]

    fun names(): List<String> = registry.keys.toList()

    fun clearForTests() {
        registry.clear()
    }

    /**
     * Validate [args] against an oaTool/gTool-style schema
     * (properties + required + types). Returns the first
     * problem, or null when the arguments are valid.
     * Unknown extra keys are refused too — a call may only
     * carry what its schema declares. Types are matched
     * case-insensitively ("string"/"STRING", "integer"/
     * "INTEGER", "boolean"/"BOOLEAN", "array"/"ARRAY") and
     * enum values are checked.
     */
    fun validateArgs(schema: JSONObject, args: JSONObject): String? {
        val params = schema.optJSONObject("function")?.optJSONObject("parameters")
            ?: schema.optJSONObject("parameters")
            ?: return "the tool has no parameters schema"
        val props = params.optJSONObject("properties") ?: JSONObject()
        val required = params.optJSONArray("required")
        if (required != null) {
            for (i in 0 until required.length()) {
                val key = required.optString(i)
                if (!args.has(key) || args.isNull(key)) return "missing required argument: $key"
            }
        }
        val keys = args.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!props.has(key)) return "unknown argument: $key"
            val prop = props.optJSONObject(key) ?: continue
            val want = prop.optString("type", "").lowercase()
            if (want.isEmpty()) continue
            val v = args.opt(key)
            val ok = when (want) {
                "string" -> v is String
                "integer" -> v is Int || v is Long || (v is Number && v.toDouble() == v.toLong().toDouble())
                "number" -> v is Number
                "boolean" -> v is Boolean
                "array" -> v is JSONArray
                "object" -> v is JSONObject
                else -> true
            }
            if (!ok) return "argument $key must be $want"
            if (prop.has("enum")) {
                val allowed = prop.optJSONArray("enum")
                var found = false
                for (i in 0 until (allowed?.length() ?: 0)) {
                    if (allowed?.optString(i) == args.optString(key)) {
                        found = true
                        break
                    }
                }
                if (!found) return "argument $key must be one of ${allowed.toString()}"
            }
        }
        return null
    }

    /** Join an argument ARRAY into one command line with
     *  each argument single-quoted (embedded quotes
     *  escaped) — the remote adapters use argument arrays,
     *  never shell interpolation (RUNTIME.md §Workshop). */
    fun joinArgs(args: List<String>): String {
        val sb = StringBuilder()
        for ((i, a) in args.withIndex()) {
            if (i > 0) sb.append(' ')
            sb.append('\'').append(a.replace("'", "'\\''")).append('\'')
        }
        return sb.toString()
    }

    /**
     * Dispatch a tool call. The order is fixed: unknown
     * tool → validate arguments → approval for sensitive
     * side effects → run with timeout → result. A denied
     * action never reaches its handler. A handler's
     * exception becomes a failed result (exit status 1),
     * never a crash in the caller.
     */
    fun dispatch(name: String, args: JSONObject, ctx: ToolContext): ToolResult {
        val reg = registry[name]
            ?: return ToolResult(false, 3, "", error = "unknown tool: $name")
        validateArgs(reg.inputSchema, args)?.let { problem ->
            return ToolResult(false, 3, "", error = "invalid arguments for $name: $problem")
        }
        reg.permission?.let { permission ->
            val app = ctx.ctx ?: return ToolResult(false, 1, "", error = "$name needs Android permission $permission, but no app context was supplied")
            if (app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                return ToolResult(false, 2, "", error = "$name refused: Android permission $permission has not been granted; no handler ran")
            }
        }
        if (reg.sideEffects.any { it in NEEDS_APPROVAL }) {
            val label = "$name ${args.toString().take(200)}"
            val verdict = try {
                NovaGate.awaitApproval("tool:$name", label)
            } catch (e: Exception) {
                return ToolResult(false, 1, "", error = "the approval gate failed: ${e.message}")
            }
            if (verdict != NovaGate.Verdict.ALLOW) {
                return ToolResult(
                    false, 2, "",
                    error = "the owner did not approve $name ($verdict) — the action never ran"
                )
            }
        }
        val execCtx = ctx.copy(approved = true)
        val pool = Executors.newSingleThreadExecutor()
        return try {
            val future = pool.submit<ToolResult> { reg.handler(args, execCtx) }
            try {
                future.get(reg.timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                future.cancel(true)
                ToolResult(false, 124, "", error = "$name timed out after ${reg.timeoutMs} ms — the wait ended, the work was not confirmed done")
            } catch (e: Exception) {
                ToolResult(false, 1, "", error = "$name failed: ${e.cause?.message ?: e.message}")
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /** A schema object for one string property (oa style). */
    fun strProp(desc: String): JSONObject = NovaToolSchema.strOa(desc)

    /** Build an oaTool-style schema for [props] + [required]. */
    fun schema(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    /**
     * Register the builtins — one per adapter the bundle
     * names, each reusing the adapter that already exists:
     *  - files.list: the in-hand held files (NovaInHandFiles)
     *  - memory.search: the vault's notes by kind (NovaMemoryVault)
     *  - calls.list: stored handled-call history only; no call is made or recorded here
     *  - live.capture: a consent-gated camera/screen capture
     *    (NovaLiveCapture)
     * The old linux.submit and jobs.create records are not
     * registered: they bypass the shell funnel or create a job
     * with no executor. Call once at boot (and once in fixtures
     * after [clearForTests]).
     */
    fun registerBuiltins() {
        register(
            Registration(
                name = "files.list",
                description = "List the files Nova currently holds in-hand for the active chat.",
                inputSchema = schema("files.list", "List held files.", JSONObject(), null),
                outputSchema = null,
                permission = null,
                timeoutMs = 10_000,
                sideEffects = setOf(SideEffect.READ),
                location = Location.ON_DEVICE,
                cancellable = false,
                handler = { _, _ ->
                    val held = try {
                        NovaInHandFiles.heldFilesOf(NovaChat.activeChat())
                    } catch (e: Exception) {
                        return@Registration ToolResult(false, 1, "", error = "could not list held files: ${e.message}")
                    }
                    val names = held.map { it.id + " (" + it.textTotal + " bytes)" }
                    ToolResult(true, 0, "held files: ${held.size} — " + names.joinToString("; ").take(500))
                }
            )
        )
        register(
            Registration(
                name = "memory.search",
                description = "Search Nova's vault notes of one kind for a query.",
                inputSchema = schema(
                    "memory.search", "Search vault notes.",
                    JSONObject()
                        .put("kind", NovaToolSchema.oaEnum("people", "projects", "skills", "memory", "decisions"))
                        .put("query", strProp("Text to match in the note's title or id.")),
                    listOf("kind", "query")
                ),
                outputSchema = null,
                permission = null,
                timeoutMs = 10_000,
                sideEffects = setOf(SideEffect.READ),
                location = Location.ON_DEVICE,
                cancellable = false,
                handler = { args, ctx ->
                    val storeDir = ctx.ctx?.filesDir ?: return@Registration ToolResult(
                        false, 1, "", error = "memory.search needs the app's files dir"
                    )
                    val kind = args.optString("kind")
                    val query = args.optString("query")
                    val notes = try {
                        NovaMemoryVault.scanKind(storeDir, kind)
                    } catch (e: Exception) {
                        return@Registration ToolResult(false, 1, "", error = "vault scan failed: ${e.message}")
                    }
                    val hits = notes.filter {
                        it.id.contains(query, ignoreCase = true) ||
                            it.relPath.contains(query, ignoreCase = true) ||
                            it.l0.contains(query, ignoreCase = true) ||
                            it.body.contains(query, ignoreCase = true)
                    }
                    ToolResult(true, 0, "vault $kind: ${hits.size} hit(s) for '$query' — " + hits.take(5).joinToString("; ") { it.id })
                }
            )
        )
        register(
            Registration(
                name = "calls.list",
                description = "Read stored handled-call history only. This operation does not place, handle, or record calls.",
                inputSchema = schema("calls.list", "Read stored call history; this does not place or record calls.", JSONObject(), null),
                outputSchema = null,
                permission = null,
                timeoutMs = 10_000,
                sideEffects = setOf(SideEffect.READ),
                location = Location.ON_DEVICE,
                cancellable = false,
                handler = { _, _ ->
                    val records = NovaCallRecords.listRecords()
                    val summary = if (records.isEmpty()) {
                        "No handled-call records are stored. This history reader does not place, handle, or record calls."
                    } else {
                        "Stored handled-call records: ${records.size} — " + records.take(5).joinToString("; ") { it.optString("sid", "?") } +
                            ". This history reader does not place, handle, or record calls."
                    }
                    ToolResult(true, 0, summary)
                }
            )
        )
        register(
            Registration(
                name = "live.capture",
                description = "Take a camera photo or a screen snapshot inside a user-started, consented live session.",
                inputSchema = schema(
                    "live.capture", "Capture inside a consented live session.",
                    JSONObject()
                        .put("kind", NovaToolSchema.oaEnum("camera", "screen")),
                    listOf("kind")
                ),
                outputSchema = null,
                permission = "android.permission.CAMERA",
                timeoutMs = 30_000,
                sideEffects = setOf(SideEffect.READ, SideEffect.EXTERNAL),
                location = Location.ON_DEVICE,
                cancellable = true,
                handler = { args, ctx ->
                    val kind = args.optString("kind")
                    val ok = NovaLiveCapture.requestCapture(ctx.ctx, kind)
                    if (!ok) {
                        return@Registration ToolResult(
                            false, 2, "",
                            error = if (kind == "screen") {
                                "screen capture refused: this build has no MediaProjection consent flow; no capture was requested"
                            } else {
                                "capture refused: no consented live camera session is running"
                            }
                        )
                    }
                    ToolResult(true, 0, "camera capture requested inside the consented live session")
                }
            )
        )
    }
}
