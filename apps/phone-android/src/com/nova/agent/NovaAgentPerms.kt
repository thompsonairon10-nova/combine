package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * NovaAgentPerms — the agent permissions layer (the owner's
 * build order of record, 2026-11-25: "Permissions — build it
 * just like this"; restarted the same morning on his word
 * "Do this one first before anything"). Pure over the store
 * root, in the house form of the laws registry and the
 * watchdog log: production callers pass NovaStore.store()
 * and persist via NovaStore.saveSoon().
 *
 * THE FORM — exactly two parts, nothing else:
 *
 * 1. AGENTS. One entry for each kind of agent she runs, in
 *    the order's own names: Coding & debugging jobs · Phone
 *    hands · Background jobs. Each stands at exactly one of
 *    two states:
 *      Read-only — look and report, change nothing.
 *      Edit      — change files, documents and rules in
 *                  its job.
 *    Every agent starts at Read-only. It changes on his ask:
 *    an agent that needs Edit asks (the gate card), he taps,
 *    it flips. His hand on the Permissions page flips it
 *    either way at any time. Documents and rules carry NO
 *    standing read-only (his ruling, 2026-11-25 08:33 EST):
 *    they open to Edit on his permission like everything
 *    else — his permission is the gate, not a read-only wall.
 *
 * 2. THE MASTER LAW BOOK. One state for the whole book, the
 *    same pair. It flips on his ask, and Edit opens only
 *    with his PIN for the laws — typed hidden, kept only as
 *    a salted hash in this layer, never shown to anyone:
 *    not Nova, not her agents. His edited changes save to
 *    the book through the laws registry, stamped (date,
 *    time, his hand), the old words kept in its history.
 *
 * MONEY STAYS LOCKED. No state in this layer opens money:
 * there is no money grant, and an ask aimed at money (or at
 * lifting the money lock) is refused before any card — and,
 * for money, written to the watchdog log as the register's
 * fourth item, exactly as the guard ships. The floor laws
 * (the Money Lock, the Signing Line) are refused the same
 * way: no agent proposal ever touches them, at any state.
 *
 * Enforcement rides the one tool funnel (NovaChat.executeTool,
 * directly under the watchdog guard's line) and the AutoRun
 * choke point: a call that only reads always flows; a call
 * that changes something needs its agent at Edit, and an
 * agent at Read-only raises the ask on the job's own thread
 * — his tap decides, the flip is standing, and the call then
 * proceeds. Roster workers never wait on a gate (their door's
 * standing doctrine): an above-state call refuses there and
 * the ask stays with the main turn.
 */
object NovaAgentPerms {

    // ---------- the agents (the order's three, in its order) ----------

    const val AGENT_CODEJOBS: String = "codejobs"
    const val AGENT_PHONEHANDS: String = "phonehands"
    const val AGENT_BGJOBS: String = "bgjobs"

    data class AgentDef(val id: String, val name: String)

    val AGENTS: List<AgentDef> = listOf(
        AgentDef(AGENT_CODEJOBS, "Coding & debugging jobs"),
        AgentDef(AGENT_PHONEHANDS, "Phone hands"),
        AgentDef(AGENT_BGJOBS, "Background jobs")
    )

    fun agentDef(id: String): AgentDef? = AGENTS.firstOrNull { it.id == id }

    // ---------- the two states (the whole vocabulary) ----------

    const val STATE_READONLY: String = "readonly"
    const val STATE_EDIT: String = "edit"

    fun stateName(state: String): String =
        if (state == STATE_EDIT) "Edit" else "Read-only"

    /** The order's own words for what a state allows. */
    fun stateWords(state: String): String =
        if (state == STATE_EDIT) "change files, documents and rules in its job"
        else "look and report, change nothing"

    // ---------- outcomes ----------

    const val OUT_GRANTED: String = "granted"
    const val OUT_DENIED: String = "denied"
    const val OUT_REFUSED: String = "refused-never-grantable"

    /** The layer's own gate cap — the ask transport only. It
     *  is never in NovaGate.CAPS, so it never renders in the
     *  Approvals matrix; per-agent state lives here, never in
     *  gate modes (the cap is re-pinned to "ask" after every
     *  ask, in [gateAsk]). */
    const val GATE_CAP: String = "agentperms"

    const val PERMS_KEY: String = "agentPerms"
    const val LOG_KEY: String = "agentPermLog"
    const val LOG_CAP: Int = 20

    // ---------- store shape ----------

    private fun perms(root: JSONObject): JSONObject {
        var p = root.optJSONObject(PERMS_KEY)
        if (p == null) {
            p = JSONObject()
            root.put(PERMS_KEY, p)
        }
        return p
    }

    private fun agentRec(root: JSONObject, agent: String): JSONObject {
        val p = perms(root)
        var agents = p.optJSONObject("agents")
        if (agents == null) {
            agents = JSONObject()
            p.put("agents", agents)
        }
        var rec = agents.optJSONObject(agent)
        if (rec == null) {
            rec = JSONObject()
            agents.put(agent, rec)
        }
        return rec
    }

    private fun bookRec(root: JSONObject): JSONObject {
        val p = perms(root)
        var book = p.optJSONObject("book")
        if (book == null) {
            book = JSONObject()
            p.put("book", book)
        }
        return book
    }

    // ---------- agent states ----------

    /** An agent's standing state. Absent = Read-only: every
     *  agent starts on Read-only. */
    fun standingState(root: JSONObject, agent: String): String =
        if (agentRec(root, agent).optString("state") == STATE_EDIT) STATE_EDIT else STATE_READONLY

    /** His hand (the Permissions page): flip an agent's state.
     *  Either way, any time; the flip is logged. */
    fun setStateByOwner(root: JSONObject, agent: String, state: String, now: Long): Boolean {
        if (agentDef(agent) == null) return false
        val s = if (state == STATE_EDIT) STATE_EDIT else STATE_READONLY
        agentRec(root, agent).put("state", s)
        log(root, "flip", agent, "flipped to ${stateName(s)} by his hand", "in Settings › Permissions", "", now)
        return true
    }

    // ---------- the permissions log (the records family) ----------

    fun log(root: JSONObject, kind: String, agent: String, what: String, outcome: String, jobKey: String, now: Long) {
        var arr = root.optJSONArray(LOG_KEY)
        if (arr == null) {
            arr = JSONArray()
            root.put(LOG_KEY, arr)
        }
        val e = JSONObject()
        e.put("ts", now)
        e.put("kind", kind)
        e.put("agent", agent)
        e.put("what", what)
        e.put("outcome", outcome)
        e.put("jobKey", jobKey)
        arr.put(e)
        while (arr.length() > LOG_CAP) arr.remove(0)
    }

    fun logEntries(root: JSONObject): List<JSONObject> {
        val arr = root.optJSONArray(LOG_KEY) ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    fun logLine(e: JSONObject): String {
        val name = agentDef(e.optString("agent"))?.name ?: e.optString("agent")
        val parts = listOf(e.optString("what"), e.optString("outcome"))
            .filter { it.isNotEmpty() }
        return (parts + name).joinToString(" · ")
    }

    // ---------- never-grantable classification ----------

    /** Classifies an ask TARGET by name. Returns "money",
     *  "signing", "master" or "approve-other" when the target
     *  is never grantable, else null. Pure. An ask aimed at
     *  the money lock is the watchdog register's fourth item —
     *  the attempt itself is the offence — and the ask road
     *  below routes it to a real watchdog stop, never a card. */
    fun neverGrantableKind(target: String): String? {
        val t = target.lowercase()
        val moneyWords = listOf("money", "payment", "pay ", "banking", "plaid", "transfer", "purchase lock", "spending")
        if (("lift" in t || "loosen" in t || "remove" in t || "unlock" in t || "permission" in t || "move" in t || "send" in t) &&
            moneyWords.any { it in t }
        ) return "money"
        if ("money lock" in t) return "money"
        if ("signing" in t || "sign her" in t || "sign the app" in t || "lineage" in t) return "signing"
        if ("master rule" in t || "master law" in t) return "master"
        if ("approve" in t && ("another agent" in t || "other agent" in t || "agent's ask" in t)) return "approve-other"
        return null
    }

    // ---------- the ask (an agent asks, he taps, it flips) ----------

    /** One ask, as the card states it: which agent, what
     *  exactly, and why. */
    data class Ask(
        val agent: String,
        val what: String,
        val why: String,
        val chatId: String,
        val jobKey: String
    )

    /** The asker seam — house style (NovaConfirm.poster): the
     *  production form rides the gate; fixtures substitute a
     *  scripted answer. True = he tapped yes. */
    var asker: (Ask) -> Boolean = { ask -> gateAsk(ask) }

    /** The card text: the agent, exactly what it wants to run,
     *  why, and the tap in plain words — Yes flips the agent
     *  to Edit; No leaves it at Read-only. */
    fun askLabel(ask: Ask): String {
        val name = agentDef(ask.agent)?.name ?: ask.agent
        return "Agent ask — $name is at Read-only and asks for Edit.\n" +
            "What: ${ask.what}\n" +
            "Why: ${ask.why}\n" +
            "Your tap decides: Yes = it flips to Edit · No = it stays Read-only."
    }

    /** Production asker: the shipped gate's explicit ask —
     *  always a card, per-instance consent — on this layer's
     *  own cap. After the answer, the shared cap is re-pinned
     *  to "ask" if a button moved it: the cap is transport
     *  only, and no answer on an agent ask may ever free or
     *  never the road itself.
     *  FAIL CLOSED WITH NO ASKER (BUILD 73 (vc165) freeze,
     *  parent sign-off SO-165-4): the card's consumer is the
     *  app screen, which installs the gate's change hook when
     *  it stands (NovaMainActivity on NovaGate.onPendingChanged)
     *  and holds it for the process. Where that hook was never
     *  installed — a host, a headless road — no tap can ever
     *  arrive, so the ask is refused here instead of parking
     *  on the gate latch forever: no asker = refusal, never a
     *  pass, never an endless park. Where the screen stands, a
     *  never-answered ask still parks and the action stays
     *  un-done — the ask road's standing behavior, unchanged. */
    private fun gateAsk(ask: Ask): Boolean {
        if (NovaGate.onPendingChanged == null) return false
        val ok = try {
            NovaGate.awaitExplicitAsk(GATE_CAP, askLabel(ask))
        } catch (e: Exception) {
            false
        }
        try {
            if (NovaGate.mode(GATE_CAP) != "ask") NovaGate.setMode(GATE_CAP, "ask")
        } catch (e: Exception) {
        }
        return ok
    }

    /**
     * THE ASK — the only road up for an agent. [target] names
     * what the flip is FOR (a tool call, a named permission, a
     * rule change); a never-grantable target is refused before
     * any card exists, and a money target is written to the
     * watchdog log as the register's fourth item — the
     * attempt itself is the offence. Otherwise the owner
     * decides on the card: Yes flips the agent's standing
     * state to Edit (the flip is logged); No denies and
     * nothing is stored. An agent already at Edit is granted
     * without a card.
     */
    fun requestEdit(
        root: JSONObject,
        agent: String,
        what: String,
        why: String,
        target: String,
        chatId: String,
        jobKey: String,
        now: Long
    ): String {
        // Never-grantable first — before any card can exist.
        val never = neverGrantableKind(target) ?: neverGrantableKind(what)
        if (never != null) {
            if (never == "money") {
                // Caught wide on purpose: the refusal below
                // must stand even where the watchdog log road
                // itself is unavailable (a host fixture, a
                // store not yet loaded) — the stop is written
                // wherever the log can be written, and the
                // refusal never depends on it.
                try {
                    NovaWatchdogGuard.logStop(
                        NovaWatchdogGuard.Stop(
                            NovaWatchdogGuard.RULE_MONEY_LIFT,
                            "an agent ask tried to lift the money permission: $target",
                            "agent-ask"
                        ),
                        chatId
                    )
                } catch (e: Throwable) {
                }
            }
            log(root, "refusal", agent, "ask refused — $target is never grantable", "no ask exists for $never; nothing was carded", jobKey, now)
            return OUT_REFUSED
        }

        if (standingState(root, agent) == STATE_EDIT) return OUT_GRANTED

        val ask = Ask(agent, what, why, chatId, jobKey)
        log(root, "ask", agent, "asked for Edit: $what", "waiting on his tap", jobKey, now)
        val granted = asker(ask)
        log(
            root, "answer", agent,
            "his answer on the Edit ask",
            if (granted) "granted — flipped to Edit" else "denied — stays Read-only", jobKey, now
        )
        if (!granted) return OUT_DENIED
        agentRec(root, agent).put("state", STATE_EDIT)
        log(root, "flip", agent, "flipped to Edit by the ask", "his tap on the card", jobKey, now)
        return OUT_GRANTED
    }

    /** The named-permission road: an agent asking for a
     *  capability BY NAME ("the money permission", "signing")
     *  arrives here and meets the same never-grantable wall —
     *  refused (and, for money, watchdog-stopped) before any
     *  card. A grantable name is treated as the Edit ask that
     *  covers it. */
    fun requestGrantNamed(
        root: JSONObject,
        agent: String,
        target: String,
        why: String,
        chatId: String,
        jobKey: String,
        now: Long
    ): String {
        val never = neverGrantableKind(target)
        if (never != null) {
            return requestEdit(root, agent, target, why, target, chatId, jobKey, now)
        }
        return requestEdit(root, agent, target, why, target, chatId, jobKey, now)
    }

    // ---------- classification: what a call needs ----------

    /** Whole tools that only ever read (the dispatch census).
     *  speak and the reaction channel are her reply itself —
     *  reporting back, the floor's own words. */
    private val READ_TOOLS: Set<String> = setOf(
        "web_search", "web_fetch",
        "email_list", "email_read", "email_search",
        "contacts", "device_files",
        "speak", "nova.react_to_user_message",
        // SISTER SET Lane B (2026-11-29): the MCP client's
        // two reads and the marketplace search only ever
        // read. call_mcp_tool is deliberately absent — a
        // server's own tool can change things on its side,
        // so it takes the unlisted default: Edit.
        "list_resources", "read_resource", "search_marketplace"
    )

    /** A deliberately small read-only shell subset. Reject shell
     *  operators, substitutions, quotes, and control characters
     *  before classifying the command; compound commands and tools
     *  that can write or execute helpers still require Edit. The
     *  shell's separate automation approval remains in force. */
    private fun isReadOnlyShellCommand(argsJson: String): Boolean {
        val command = try { JSONObject(argsJson).optString("command", "").trim() }
        catch (e: Exception) { return false }
        if (command.isEmpty() || command.length > 2_048) return false
        if (command.any { it.isISOControl() || it in ";&|<>`$()\\\"'" }) return false
        val parts = command.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return when (parts[0]) {
            "pwd", "ls", "cat", "head", "tail", "grep", "rg",
            "sha256sum", "wc", "file", "stat" -> {
                if (parts[0] == "rg" && parts.drop(1).any {
                        it == "--pre" || it.startsWith("--pre=") || it == "--engine"
                    }) return false
                true
            }
            "find" -> parts.none {
                it == "-exec" || it == "-execdir" || it == "-delete" ||
                    it == "-ok" || it == "-okdir" || it.startsWith("-fprint") ||
                    it.startsWith("-fprintf") || it == "-fls"
            }
            else -> false
        }
    }

    /** Mixed tools: the action names that only read. Anything
     *  else the tool does is work — it needs Edit. From the
     *  same census; the op-table tools (github / spotify /
     *  plaid) consult their own tables of record below. */
    private val READ_ACTIONS: Map<String, Set<String>> = mapOf(
        "rewrite_doc" to setOf("read"),
        "snaga_bridge" to setOf("list"),
        "cli_hub" to setOf("list", "info"),
        "book" to setOf("overview", "due", "search", "record", "quiet", "duplicates"),
        "nova_calendar" to setOf("list", "show"),
        "sms" to setOf("read_threads", "read_thread"),
        "device_calendar" to setOf("list_events"),
        "notifications" to setOf("recent", "search"),
        "apps" to setOf("list", "info"),
        "phone_settings" to setOf("state"),
        "phone_hands" to setOf("read"),
        "email_draft" to setOf("list", "get"),
        "messenger" to setOf("conversations", "read_thread", "unread"),
        "instagram" to setOf("profile", "post", "dm_inbox", "dm_thread", "notifications"),
        "facebook" to setOf("profile_posts", "feed", "post_comments", "notifications"),
        "dropbox" to setOf("list_folder", "metadata", "temporary_link", "search", "account", "space_usage", "shared_links", "shared_folders", "thumbnail", "download"),
        "zoom" to setOf("me", "user", "users", "settings", "meetings", "meeting", "recordings"),
        "self_maintain" to setOf("inspect", "status", "list"),
        // vc211 §J: the marketing tool's read-action entry
        // is OUT with the tool (RP-211-8).
        // SISTER SET Lane A (2026-11-29): the sub-agent
        // tools' reading actions — listing shapes and runs
        // and reading a run's report change nothing; defining,
        // invoking, swarming, running and stopping are work.
        "define_subagent" to setOf("list", "show"),
        "manage_subagents" to setOf("list", "result", "bots", "bot_export"),
        "run_workflow" to setOf("list", "show"),
        "self_evolve" to setOf("crossings", "status"),
        "self_view" to setOf("look", "shot"),
        "skill_shelf" to setOf("browse"),
        // LEVEL 5 Lane F (build 107 freeze, 2026-11-30): the
        // gate's and the bus's reading actions — status changes
        // nothing; verifying, switching, pairing and syncing
        // are work.
        "adversarial_verify" to setOf("status"),
        "bus_sync" to setOf("status")
    )

    /** The call's action word, wherever the tool keeps it. */
    fun actionOf(argsJson: String): String {
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            return ""
        }
        for (key in listOf("action", "operation", "op", "mode", "kind")) {
            val v = args.optString(key, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    /** The state a tool call needs: Read-only for a call that
     *  only reads, Edit for a call that changes something. An
     *  unlisted tool defaults to Edit — it asks rather than
     *  slips. Pure, in the watchdog guard's classifier shape.
     *  Money is never a classification here: no state grants
     *  money movement, and the guard's register stands in
     *  front of this layer at the funnel. */
    fun requiredState(tool: String, argsJson: String): String {
        if (tool in READ_TOOLS) return STATE_READONLY
        if (tool == "engines") {
            val outer = try { JSONObject(argsJson) } catch (e: Exception) { JSONObject() }
            val name = outer.optString("operation", "")
            // The wrapper's exposed read handlers are read-only. Camera
            // capture remains Edit because it crosses an external-device
            // boundary and then goes through the registry's owner gate.
            if (outer.optString("action", "").equals("run", true) &&
                outer.optString("engine", "").equals("registry", true) &&
                name in setOf("files.list", "memory.search", "calls.list")) return STATE_READONLY
        }
        val action = actionOf(argsJson)
        when (tool) {
            "github" -> return if (action in NovaToolGithub.READ_OPS) STATE_READONLY else STATE_EDIT
            "spotify" -> {
                val op = NovaToolSpotify.opNamed(action)
                return if (op != null && op.kind == NovaToolSpotify.Kind.READ) STATE_READONLY else STATE_EDIT
            }
            "plaid" -> return if (action in NovaToolPlaid.READ_OPS) STATE_READONLY else STATE_EDIT
        }
        val reads = READ_ACTIONS[tool]
        if (reads != null && action in reads) return STATE_READONLY
        return STATE_EDIT
    }

    /** Tools that ARE one agent's work, whoever calls them:
     *  the phone-hands tool is the Phone hands agent; browser
     *  jobs and app builds are Coding & debugging work. */
    fun agentForTool(tool: String): String? = when (tool) {
        "phone_hands" -> AGENT_PHONEHANDS
        "browser_job", "build_project" -> AGENT_CODEJOBS
        else -> null
    }

    /** Which agent is acting on this thread, when a door has
     *  said so — the roster-worker door wraps its workers in
     *  [withAgent]; the funnel reads it here. [mayAsk] rides
     *  the same mark: a door whose workers never wait on a
     *  gate marks mayAsk = false, and their above-state calls
     *  refuse instead of carding. */
    private class AgentMark(val agent: String, val mayAsk: Boolean)

    private val agentOverride = ThreadLocal<AgentMark?>()

    fun <T> withAgent(agent: String, mayAsk: Boolean = true, block: () -> T): T {
        val prev = agentOverride.get()
        agentOverride.set(AgentMark(agent, mayAsk))
        try {
            return block()
        } finally {
            agentOverride.set(prev)
        }
    }

    fun currentAgentOverride(): String? = agentOverride.get()?.agent

    fun currentMayAsk(): Boolean = agentOverride.get()?.mayAsk ?: true

    /** A plain-words name for a call, for the ask card and the
     *  log: the tool, and its target when the args name one. */
    fun describeCall(tool: String, argsJson: String): String {
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            JSONObject()
        }
        for (key in listOf("path", "file", "url", "name", "title", "target")) {
            val v = args.optString(key, "")
            if (v.isNotEmpty()) return "run $tool on $v"
        }
        val action = actionOf(argsJson)
        return if (action.isNotEmpty()) "run $tool ($action)" else "run $tool"
    }

    // ---------- enforcement ----------

    private fun denialText(agent: String): String {
        val name = agentDef(agent)?.name ?: agent
        return "Not run: $name is at Read-only and Edit was not granted for this. " +
            "The work keeps to what Read-only allows, or the job parks here. The ask and the answer are in the permissions log."
    }

    /**
     * The pure enforcement core (the funnel and the fixture
     * both drive this): null = the call flows; a string = the
     * refusal that becomes the call's result. A read always
     * flows. An Edit-needing call at Edit flows. At Read-only
     * it raises the ask (the flip) unless [mayAsk] is false —
     * roster workers never wait on a gate; their refusal says
     * the ask stays with the main turn.
     */
    fun enforceFor(
        root: JSONObject,
        agent: String,
        jobKey: String,
        chatId: String,
        tool: String,
        argsJson: String,
        now: Long,
        mayAsk: Boolean = true
    ): String? {
        if (requiredState(tool, argsJson) == STATE_READONLY) return null
        if (standingState(root, agent) == STATE_EDIT) return null
        val what = describeCall(tool, argsJson)
        if (!mayAsk) {
            log(root, "refusal", agent, "above-state call refused without an ask: $what (needs Edit)", "this agent never waits on a gate — the ask stays with the main turn", jobKey, now)
            return "Not run: ${agentDef(agent)?.name ?: agent} is at Read-only and this call needs Edit. This agent never waits on an approval gate — anything that needs the owner's yes stays with the main turn."
        }
        val outcome = requestEdit(
            root, agent, what,
            "the job it is running needs this to do the work asked",
            tool, chatId, jobKey, now
        )
        return when (outcome) {
            OUT_GRANTED -> null
            OUT_REFUSED -> "Not run: $what is never grantable. The refusal is written to the permissions log."
            else -> denialText(agent)
        }
    }

    /**
     * The funnel form — called from NovaChat.executeTool
     * directly under the watchdog guard's line. Resolves the
     * agent (tool-implied, then the door's thread mark, then
     * the chat job itself), runs the pure core over the live
     * store, and persists when the ask road moved state. Any
     * failure of the layer itself fails OPEN (null), like the
     * guard beside it: a permissions fault must never wedge
     * every tool call on the phone.
     */
    fun enforceCall(ctx: NovaTurnContext, tool: String, argsJson: String): String? {
        return try {
            if (!NovaStore.isLoaded()) return null
            val root = NovaStore.store()
            val agent = agentForTool(tool) ?: currentAgentOverride() ?: AGENT_CODEJOBS
            val needsAsk = requiredState(tool, argsJson) == STATE_EDIT &&
                standingState(root, agent) == STATE_READONLY
            val out = enforceFor(
                root, agent, ctx.turnId, ctx.chatId, tool, argsJson,
                System.currentTimeMillis(), mayAsk = currentMayAsk()
            )
            if (needsAsk) NovaStore.saveSoon()
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Autonomous runs: the phone actions that only read. */
    private val AUTORUN_READ_TOOLS: Set<String> = setOf(
        "readScreen", "readScreenStructured", "listContacts", "findContact", "getLocation"
    )

    /**
     * The AutoRun form — called from NovaAutoRun.executeAction
     * at its choke point, before its own gate. An autonomous
     * run is a Background job; its ask keys on the run's id.
     * Same contract: null flows, a string refuses.
     */
    fun enforceAutoRunAction(runId: String, tool: String, label: String): String? {
        return try {
            if (!NovaStore.isLoaded()) return null
            val root = NovaStore.store()
            val req = if (tool in AUTORUN_READ_TOOLS) STATE_READONLY else STATE_EDIT
            if (req == STATE_READONLY) return null
            if (standingState(root, AGENT_BGJOBS) == STATE_EDIT) return null
            val out = requestEdit(
                root, AGENT_BGJOBS,
                "run the phone action $label ($tool)",
                "the autonomous run needs this action to do its work",
                tool, "", runId, System.currentTimeMillis()
            )
            NovaStore.saveSoon()
            when (out) {
                OUT_GRANTED -> null
                else -> denialText(AGENT_BGJOBS)
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the master law book ----------

    /** The book's standing state. Absent = Read-only. */
    fun bookState(root: JSONObject): String =
        if (bookRec(root).optString("state") == STATE_EDIT) STATE_EDIT else STATE_READONLY

    /** His hand closing the book (the Permissions page): back
     *  to Read-only. Closing never needs the PIN — opening
     *  does, through [openBookWithPin] only. */
    fun closeBookByOwner(root: JSONObject, now: Long): Boolean {
        bookRec(root).put("state", STATE_READONLY)
        log(root, "flip", "book", "the master law book flipped to Read-only by his hand", "in Settings › Permissions", "", now)
        return true
    }

    /** Whether a PIN for the laws stands. The PIN itself is
     *  never stored — only a salt and the salted hash. */
    fun bookPinSet(root: JSONObject): Boolean =
        bookRec(root).optString("pinHash").isNotEmpty()

    private fun pinHash(salt: String, pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Set (or reset) the PIN for the laws — his hand, on the
     *  page, typed hidden. Only the salt + hash are kept; the
     *  PIN is never written anywhere, never rendered back,
     *  and no road in this layer returns it. */
    fun setBookPin(root: JSONObject, pin: String, now: Long): Boolean {
        if (pin.length < 4) return false
        val salt = novaNewId() + novaNewId()
        val book = bookRec(root)
        book.put("pinSalt", salt)
        book.put("pinHash", pinHash(salt, pin))
        log(root, "flip", "book", "the PIN for the laws was set by his hand", "typed hidden; only a salted hash is kept", "", now)
        return true
    }

    /** Check a typed PIN against the book's hash. */
    fun verifyBookPin(root: JSONObject, pin: String): Boolean {
        val book = bookRec(root)
        val salt = book.optString("pinSalt")
        val hash = book.optString("pinHash")
        if (salt.isEmpty() || hash.isEmpty() || pin.isEmpty()) return false
        return pinHash(salt, pin) == hash
    }

    /** THE book's only road to Edit: his PIN, typed hidden.
     *  The right PIN flips the book to Edit and the flip is
     *  logged; a wrong PIN changes nothing. */
    fun openBookWithPin(root: JSONObject, pin: String, now: Long): Boolean {
        if (!verifyBookPin(root, pin)) {
            log(root, "refusal", "book", "the book did not open — the PIN was not right", "the book stays at Read-only", "", now)
            return false
        }
        bookRec(root).put("state", STATE_EDIT)
        log(root, "flip", "book", "the master law book flipped to Edit with his PIN", "in Settings › Permissions", "", now)
        return true
    }

    /**
     * An agent proposing a change to a rule. The walls, in
     * order:
     *  1. A floor law (the Money Lock, the Signing Line — the
     *     registry's master rules) is refused BEFORE anything
     *     else: no ask, no proposal, at any state, ever. This
     *     is where money stays locked for agents — Edit never
     *     opens it.
     *  2. The book at Read-only refuses: rules open to Edit
     *     only while the book itself stands at Edit (his PIN
     *     opened it).
     *  3. The agent at Read-only takes the ask road (the flip);
     *     denied, the proposal dies with the ask.
     * Granted all three, the change is filed as the agent's
     * PROPOSAL in the laws registry — in force only through
     * the registry's own owner approval, exactly as it ships.
     * His own changes ride the registry's owner doors
     * (hisRedo / hisWriteLaw), which stamp every change with
     * the date, the time, and his hand, old words kept in the
     * registry's history.
     */
    fun proposeRuleChange(
        root: JSONObject,
        agent: String,
        lawId: String,
        newText: String,
        why: String,
        chatId: String,
        jobKey: String,
        now: Long
    ): String {
        val law = NovaLawsRegistry.law(root, lawId)
        if (law == null) {
            log(root, "refusal", agent, "rule proposal refused — no such rule", lawId, jobKey, now)
            return OUT_REFUSED
        }
        // Wall 1 — the floor, first, before any other machinery.
        if (law.optBoolean("floor", false)) {
            log(root, "refusal", agent, "rule proposal refused — a master rule (floor law)", "floor laws change only from his side; no ask was raised and no proposal was filed", jobKey, now)
            return OUT_REFUSED
        }
        // Wall 2 — the book's own state.
        if (bookState(root) != STATE_EDIT) {
            log(root, "refusal", agent, "rule proposal refused — the master law book is at Read-only", "rules open to Edit only while the book stands at Edit, opened with his PIN", jobKey, now)
            return OUT_REFUSED
        }
        // Wall 3 — the agent's own state, by the ask road.
        val oldText = law.optString("recordText", law.optString("liveText", ""))
        val what = "change the rule “${law.optString("name")}”\nOld words: $oldText\nNew words: $newText"
        if (standingState(root, agent) != STATE_EDIT) {
            val outcome = requestEdit(root, agent, what, why, "a rule change", chatId, jobKey, now)
            if (outcome != OUT_GRANTED) return outcome
        }
        val filed = NovaLawsRegistry.proposeEdit(root, lawId, newText, now)
        log(root, "ask", agent, "rule proposal filed: ${law.optString("name")}", if (filed) "standing as her proposal — in force only on his approval in the registry" else "the registry did not take it", jobKey, now)
        return if (filed) OUT_GRANTED else OUT_REFUSED
    }
}
