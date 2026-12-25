package com.nova.agent

/**
 * NovaSlashRegistry — the slash-command list, GENERATED from her real
 * capability registry (PINNED-SLASH-COMMANDS' law of the list):
 *
 *  - One command per name in [NovaBrains.ALL_TOOL_NAMES], built by
 *    iterating that list at runtime — a tool that lands tomorrow gets
 *    its command tomorrow, with no edit here; a removed tool's command
 *    disappears with it. The list can never offer what she cannot run.
 *  - The seven connector tools (github, plaid, spotify, dropbox, zoom,
 *    instagram, facebook) are listed ONLY while their door reads
 *    CONNECTED — [NovaConnectorTools.connectedToolNames], the same live
 *    read the seats use.
 *  - The pre-existing slash doors (/model, /compress, /term, /systems
 *    alias /rules, /skills) and two page/self entries (/settings,
 *    /help alias /commands) are listed so the picker is complete; their
 *    dispatch stays with their own doors (see NovaSlashDispatch).
 *  - [META] is curation ONLY (pretty name, group, plain label, argument
 *    template). A tool with no META entry still appears — raw name,
 *    "More" group, generic template — so curation can hide nothing.
 *    A META entry for a name outside ALL_TOOL_NAMES is dead text and
 *    is never reached, so curation can invent nothing.
 *
 * Dispatch contract (NovaSlashDispatch): a TOOL command with arguments
 * expands its template into ONE ordinary user turn, which then runs the
 * normal turn path — same brain, same tool schemas, same NovaGate
 * approvals as asking in plain words. A TOOL command with NO arguments
 * never fires blank: it answers with an argument ask (a card / one-line
 * prompt naming args_hint), and the typed reply is a NEW message,
 * never a consumed flow answer (owner's standing flow law).
 */
object NovaSlashRegistry {

    enum class Route { TOOL, DOOR, PAGE, SELF }

    data class Command(
        val slash: String,
        val aliases: List<String> = emptyList(),
        val group: String,
        val label: String,
        val route: Route,
        val tool: String = "",       // Route.TOOL: the ALL_TOOL_NAMES entry
        val target: String = "",     // Route.DOOR/PAGE: the surface it opens
        val template: String = "",   // Route.TOOL: "{args}" is replaced verbatim
        val argsHint: String = "",
        val connectorGated: Boolean = false,
        val curated: Boolean = true
    )

    private data class Meta(
        val slash: String, val group: String, val label: String,
        val template: String, val argsHint: String,
        val connector: Boolean = false, val aliases: List<String> = emptyList()
    )

    // Curation for the 34 tools of the vc139 freeze — mirrors
    // tools/command_meta.json in the lane (nova-slashcommands), which the
    // lane's generator verifies 1:1 against ALL_TOOL_NAMES + contracts.
    private val META: Map<String, Meta> = mapOf(
        "web_search" to Meta("search", "Web", "Search the web", "Search the web for: {args}", "what to search for"),
        "web_fetch" to Meta("fetch", "Web", "Read a web page", "Fetch and read this page: {args}", "the page's web address"),
        "shell" to Meta("shell", "Linux & building", "Run a command in my Linux", "Run this in your Linux: {args}", "the command to run"),
        "download_file" to Meta("download", "Files & downloads", "Download a file to this phone", "Download this file to my phone: {args}", "the file's web address"),
        "device_files" to Meta("files", "Files & downloads", "Files & photos on this phone", "With my files and photos: {args}", "what to find or do"),
        "speak" to Meta("speak", "Pictures & voice", "Say it out loud", "Say this aloud: {args}", "what to say"),
        "edit_chat_message" to Meta("editmessage", "Chat", "Edit a message in this chat", "Edit a message in this chat: {args}", "which message and the new text"),
        "book" to Meta("book", "The Book", "The customer Book — records, deals, tasks", "In the Book: {args}", "what to log, find or change"),
        "phone_batch" to Meta("automate", "Phone & apps", "Run phone actions for me", "Do this on my phone: {args}", "what to do on the phone"),
        "phone_settings" to Meta("phonesettings", "Phone & apps", "Phone settings — read or switch", "Phone settings: {args}", "which setting"),
        "apps" to Meta("apps", "Phone & apps", "Apps — list, open, inspect", "Apps: {args}", "which app / what to do"),
        "notifications" to Meta("notifications", "Phone & apps", "Notifications I've captured", "My notifications: {args}", "what to look for (optional)"),
        "nova_calendar" to Meta("calendar", "Calendar & reminders", "My built-in calendar", "In your calendar: {args}", "what to add or check"),
        "device_calendar" to Meta("devicecalendar", "Calendar & reminders", "The phone's own calendar", "In the phone's calendar: {args}", "what to add or check"),
        "nova_tabs" to Meta("fileit", "Memory, ideas & goals", "File an idea, a goal, or a rule to remember", "File this: {args}", "what to file", aliases = listOf("tabs")),
        "skill_shelf" to Meta("skillshelf", "Skills", "Skill shelf — browse & use my skills", "From the skill shelf: {args}", "skill name or what I need"),
        "messenger" to Meta("messenger", "Calls, texts & messages", "Facebook Messenger", "On Messenger: {args}", "who / what to do"),
        "sms" to Meta("text", "Calls, texts & messages", "Text messages (SMS)", "Text messages: {args}", "who and what to say, or what to read"),
        "call_phone" to Meta("call", "Calls, texts & messages", "Phone calls", "Call: {args}", "who to call"),
        "contacts" to Meta("contacts", "Calls, texts & messages", "My contacts", "Find in my contacts: {args}", "who to find"),
        "generate_image" to Meta("image", "Pictures & voice", "Make or edit a picture", "Make a picture: {args}", "describe the picture"),
        "github" to Meta("github", "Connected accounts", "GitHub", "On GitHub: {args}", "what to do", connector = true),
        "plaid" to Meta("finance", "Connected accounts", "Finance (Plaid) — read-only, moves no money", "Check my finances (read-only): {args}", "what to check", connector = true),
        "spotify" to Meta("spotify", "Connected accounts", "Spotify", "On Spotify: {args}", "what to play or do", connector = true),
        "dropbox" to Meta("dropbox", "Connected accounts", "Dropbox", "On Dropbox: {args}", "what to do", connector = true),
        "zoom" to Meta("zoom", "Connected accounts", "Zoom", "On Zoom: {args}", "what to do", connector = true),
        "instagram" to Meta("instagram", "Connected accounts", "Instagram (drives the app)", "On Instagram: {args}", "what to do", connector = true),
        "facebook" to Meta("facebook", "Connected accounts", "Facebook (drives the app)", "On Facebook: {args}", "what to do", connector = true),
        // vc206 (Section C + G3): the eight new connector
        // tools, curated like the seven — listed only while
        // their doors read CONNECTED.
        "youtube" to Meta("youtube", "Connected accounts", "YouTube", "On YouTube: {args}", "what to do", connector = true),
        "x" to Meta("x", "Connected accounts", "X", "On X: {args}", "what to do", connector = true),
        "linkedin" to Meta("linkedin", "Connected accounts", "LinkedIn", "On LinkedIn: {args}", "what to do", connector = true),
        "slack" to Meta("slack", "Connected accounts", "Slack", "On Slack: {args}", "what to do", connector = true),
        "notion" to Meta("notion", "Connected accounts", "Notion", "On Notion: {args}", "what to do", connector = true),
        // vc206 (Section G3): curation for the tools that
        // joined after the vc139 freeze and stood raw in
        // "More" — every tool's command is curated now;
        // none stands raw.
        "phone_hands" to Meta("hands", "Phone & apps", "Her hands — drive the phone's apps", "Drive the phone: {args}", "what to do"),
        "self_view" to Meta("selfview", "Chat", "Her self-view — what she sees of herself", "Show me your self-view: {args}", "what to look at (optional)"),
        "cli_hub" to Meta("clihub", "Linux & building", "CLI hub — her command-line tools", "In the CLI hub: {args}", "what to run or find"),
        "snaga_bridge" to Meta("snaga", "Linux & building", "Snaga — make a tool on the spot", "With Snaga: {args}", "what to make or run"),
        "rewrite_doc" to Meta("rewrite", "Memory, ideas & goals", "Rewrite one of her documents", "Rewrite this document: {args}", "which document, and how"),
        "self_drive" to Meta("drive", "Phone & apps", "Drive her own app", "Drive your app: {args}", "what to do in the app"),
        "build_project" to Meta("buildproject", "Linux & building", "Build a project in her workshop", "Build this project: {args}", "which project / what to build"),
        "self_maintain" to Meta("maintain", "Linux & building", "Her self-maintenance bench", "Self-maintenance: {args}", "what to check or do"),
        "nova_update" to Meta("update", "Linux & building", "Her update road", "Update: {args}", "what to update"),
        "browser_job" to Meta("browserjob", "Web", "A browser job — pages worked for me", "Browser job: {args}", "what to do on the web"),
        "build_app" to Meta("buildapp", "Linux & building", "Build an app (APK road)", "Build this app: {args}", "what to build"),
        "verify_signed_app" to Meta("verifyapp", "Linux & building", "Verify a signed app", "Verify this signed app: {args}", "which app"),
        "invoke_subagent" to Meta("agent", "Agents", "Put one of her agents on a task", "Agent task: {args}", "which agent, and its task"),
        "define_subagent" to Meta("defineagent", "Agents", "Define one of her agent shapes", "Define an agent: {args}", "the agent's name and document"),
        "manage_subagents" to Meta("agents", "Agents", "Her agents — runs and results", "My agents: {args}", "what to check (optional)"),
        "swarm" to Meta("swarm", "Agents", "A swarm — her agents on parts of one job", "Swarm: {args}", "the job and its parts"),
        "run_workflow" to Meta("workflow", "Agents", "Run a workflow", "Run this workflow: {args}", "which workflow"),
        "call_mcp_tool" to Meta("mcp", "Connected accounts", "An MCP server's tool", "MCP tool: {args}", "which tool, and its input"),
        "read_resource" to Meta("mcpresource", "Connected accounts", "Read an MCP resource", "Read this MCP resource: {args}", "which resource"),
        "list_resources" to Meta("mcplist", "Connected accounts", "List MCP resources", "List MCP resources: {args}", "which server (optional)"),
        "search_marketplace" to Meta("marketplace", "Skills", "The skills marketplace", "In the marketplace: {args}", "what to find"),
        "self_evolve" to Meta("evolve", "Linux & building", "Her self-evolution bench", "Self-evolution: {args}", "what to try"),
        "bus_sync" to Meta("bus", "Chat", "The bus to the PC (Sister's road)", "Bus: {args}", "status, pair, switch or sync"),
        // vc218 §ENGINE-WIRING (F1): the engines door's
        // curation, added with the tool like every door
        // before it — it never stands raw in "More".
        "engines" to Meta("engines", "Linux & building", "Her engines — the registry and its jobs", "Engines: {args}", "list, run, stop or ledger"),
        // vc211 §J + §F-REVISED (RP-211-8/9): the marketing
        // + diff curation entries are OUT with their tools.
    )

    /** The connector-gated tools, from the ONE registry
     *  (NovaConnectorTools.CONNECTOR_TOOLS) — vc206: the
     *  local seven-name set is retired so the gating can
     *  never drift from the seats' own list (fifteen
     *  since Section C). */
    private val CONNECTOR_TOOLS: Set<String> =
        NovaConnectorTools.CONNECTOR_TOOLS.toSet()

    /** The doors/pages that complete the list. Dispatch for DOOR entries
     *  stays with the doors' own interceptors in NovaChat.sendUser —
     *  these entries exist so the picker offers them and a re-typed
     *  command resolves; NovaSlashDispatch routes them back to the
     *  same surfaces. */
    private val EXTRAS: List<Command> = listOf(
        Command("model", group = "Chat", label = "Pick the model", route = Route.DOOR, target = "model-picker"),
        Command("compress", group = "Chat", label = "Compact this chat", route = Route.DOOR, target = "compact"),
        Command("term", group = "Linux & building", label = "Terminal — run one command now", route = Route.DOOR, target = "terminal"),
        Command("systems", aliases = listOf("rules"), group = "Memory, ideas & goals", label = "Show my rulebook (Core)", route = Route.DOOR, target = "systems-sheet"),
        Command("skills", group = "Skills", label = "Skills I've learned", route = Route.DOOR, target = "skills-store"),
        Command("settings", group = "Chat", label = "Open Settings", route = Route.PAGE, target = "settings"),
        Command("help", aliases = listOf("commands"), group = "Chat", label = "Show all commands", route = Route.SELF, target = "picker"),
        // vc206 (Sections E + G3): the group sheet joins
        // the command list — /group opens the group sheet
        // through the seat's door leg. (The /sister command
        // that stood beside it is out with the PC message
        // conversation whole — build 31 §PC-MESSAGE-OUT,
        // owner 2026-12-02 21:10 EST.)
        Command("group", group = "Chat", label = "Open the group chat", route = Route.DOOR, target = "group-sheet"),
        Command("newchat", group = "Chat", label = "Start a new chat", route = Route.DOOR, target = "new-chat")
    )

    /** vc206 (Section G3): the app's screens as PAGE
     *  commands — generated, so a screen that lands later
     *  is added here once and the list stays complete.
     *  Targets are NovaMainActivity.show() names; settings
     *  pages ride the "setpage:<key>" form the seat splits. */
    private val SCREEN_PAGES: List<Command> = listOf(
        Command("chat", group = "Screens", label = "The chat", route = Route.PAGE, target = "chat"),
        Command("ideas", group = "Screens", label = "Ideas", route = Route.PAGE, target = "ideas"),
        Command("goals", group = "Screens", label = "Goals", route = Route.PAGE, target = "goals"),
        Command("feeds", group = "Screens", label = "Feeds", route = Route.PAGE, target = "feeds"),
        // The Book SCREEN's slash is "booktab": bare "book"
        // is the book TOOL's command (its working road) —
        // the two never share a name.
        Command("booktab", group = "Screens", label = "The Book (screen)", route = Route.PAGE, target = "book"),
        Command("video", group = "Screens", label = "Video", route = Route.PAGE, target = "video"),
        Command("people", group = "Screens", label = "People", route = Route.PAGE, target = "people"),
        Command("today", group = "Screens", label = "Today", route = Route.PAGE, target = "today"),
        Command("catalogue", group = "Screens", label = "The connector catalogue", route = Route.PAGE, target = "connectors"),
        Command("cabinet", group = "Screens", label = "The Cabinet", route = Route.PAGE, target = "setpage:cabinet")
    )

    /** vc206 (Section G3): one PAGE command per Settings
     *  category, GENERATED from NovaSettings.CATEGORIES —
     *  the list can never drift from the pages that stand.
     *  Two slashes are renamed off collisions, named here:
     *  the "notifications" category yields to the
     *  notifications TOOL's slash (its command is
     *  /notifsettings) and "help" yields to /help itself
     *  (its command is /support). */
    private fun settingsPageCommands(): List<Command> =
        NovaSettings.CATEGORIES.map { cat ->
            val slash = when (cat.key) {
                "notifications" -> "notifsettings"
                "help" -> "support"
                else -> cat.key
            }
            Command(slash, group = "Settings pages", label = "Settings › ${cat.label}",
                route = Route.PAGE, target = "setpage:${cat.key}")
        }

    /** The full list, live. vc206 (Section G2 — owner
     *  order 2026-11-30 07:51 EST): sorted ALPHABETICALLY
     *  by the command's shown name (its slash) — the
     *  ALL_TOOL_NAMES build order no longer shows through
     *  anywhere the list is read. Connector tools list
     *  only while their doors read CONNECTED, as before. */
    fun all(): List<Command> {
        val connected = try { NovaConnectorTools.connectedToolNames() } catch (e: Exception) { emptySet() }
        val out = ArrayList<Command>()
        for (name in NovaBrains.ALL_TOOL_NAMES) {
            val gated = name in CONNECTOR_TOOLS
            if (gated && name !in connected) continue
            val mt = META[name]
            out += if (mt != null) {
                Command(mt.slash, mt.aliases, mt.group, mt.label, Route.TOOL,
                    tool = name, template = mt.template, argsHint = mt.argsHint,
                    connectorGated = gated)
            } else {
                // Growth rule: an uncurated new tool still appears.
                Command(name.replace("_", ""), group = "More", label = name,
                    route = Route.TOOL, tool = name, template = "$name: {args}",
                    connectorGated = gated, curated = false)
            }
        }
        out += EXTRAS
        out += SCREEN_PAGES
        try { out += settingsPageCommands() } catch (e: Exception) { }
        // Skills become slash commands once the skill store has a
        // context. Host fixtures call this list with no context, so
        // the pinned command counts stay the tool and door census.
        val taken = out.flatMap { listOf(it.slash) + it.aliases }.map { it.lowercase() }.toSet()
        try { out += skillCommands(taken) } catch (e: Exception) { }
        return out.sortedBy { it.slash.lowercase() }
    }

    private fun skillCommands(taken: Set<String>): List<Command> {
        val out = ArrayList<Command>()
        for (rec in NovaSkillsStore.catalog()) {
            val slash = rec.name.trim().lowercase()
            if (!slash.matches(Regex("^[a-z0-9][a-z0-9_-]*$"))) continue
            if (slash in taken) continue
            val label = rec.description.ifBlank { "Use the ${rec.name} skill" }
            out += Command(
                slash,
                group = "Skills",
                label = label,
                route = Route.TOOL,
                tool = "skill",
                template = "Use the ${rec.name} skill for this request: {args}",
                argsHint = "what to do with this skill",
                curated = false
            )
        }
        return out
    }

    fun bySlash(name: String): Command? {
        val n = name.lowercase()
        return all().firstOrNull { it.slash == n || n in it.aliases }
    }

    /** Picker filtering: fragment matches slash, alias, label or group,
     *  prefix matches first, then substring — plain-words searchable.
     *  vc206 (Section G2): within each tier the order is
     *  alphabetical by the shown name, like everywhere the
     *  list is read. */
    fun filter(fragment: String): List<Command> {
        val f = fragment.lowercase()
        if (f.isEmpty()) return all()
        val scored = all().mapNotNull { c ->
            val fields = listOf(c.slash, c.label.lowercase(), c.group.lowercase()) + c.aliases
            when {
                c.slash.startsWith(f) || c.aliases.any { it.startsWith(f) } -> 0 to c
                fields.any { it.contains(f) } -> 1 to c
                else -> null
            }
        }
        return scored.sortedWith(compareBy({ it.first }, { it.second.slash.lowercase() })).map { it.second }
    }
}
