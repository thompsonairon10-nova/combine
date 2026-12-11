package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import android.content.Context
import android.provider.Telephony
import java.io.File
import java.time.Instant

/**
 * NovaBotRegistry — the bot registry (build 127, vc219):
 * her designed bots (NovaEngineBrains.BotDesign, filed in
 * the creative engine's bot-definition JSON shape) as
 * first-class citizens in her cabinet.
 *
 * Store layout, under the vault root
 * (NovaMemoryVault.rootDir(storeDir)):
 *
 *     bots/index.md               one line per live bot +
 *                                 tombstone lines for deleted
 *     bots/<botId>/record.json    the record envelope
 *     bots/<botId>/script.txt     the bot's script (the seat
 *                                 reads it from here)
 *     bots/<botId>/memory.md      the bot's work memory —
 *                                 dated appended lines
 *     bots/<botId>/versions/v<n>.json
 *                                 archived record envelopes
 *
 * Record envelope JSON: {id, name, state, version,
 * createdMs, updatedMs, trigger, script, definition}.
 * States: DEFINED, RUNNING, PAUSED, STOPPED, under the
 * legal edges only — an illegal transition returns false
 * and changes nothing.
 *
 * THE MONEY FENCE (the owner's pinned law): a bot whose
 * script, trigger, tools or purpose carries a money step
 * is refused at filing — a bot with no money step can
 * never spend.
 *
 * PURE: no Android Context. Pure Kotlin + org.json +
 * java.io.File, the NovaLearning filing idiom — dir-based
 * on storeDir, nothing throws into a caller.
 */
object NovaBotRegistry {

    const val STATE_DEFINED = "DEFINED"
    const val STATE_RUNNING = "RUNNING"
    const val STATE_PAUSED = "PAUSED"
    const val STATE_STOPPED = "STOPPED"

    /** Bot event routes are names, never free-form code. New
     *  routes are added here and connected at the event source;
     *  an unrecognized trigger stays manual-only. */
    const val ROUTE_MANUAL = "manual"
    const val ROUTE_NOTIFICATION = "notification"
    const val ROUTE_INBOUND_MESSAGE = "inbound_message"
    const val ROUTE_SMS = "sms"

    data class BotRecord(
        val id: String,
        val name: String,
        val state: String,
        val version: Int,
        val createdMs: Long,
        val updatedMs: Long,
        val trigger: String,
        val script: String,
        val definition: JSONObject
    )

    // ---------- layout ----------

    private fun botsDir(storeDir: File): File =
        File(NovaMemoryVault.rootDir(storeDir), "bots")

    private fun botDir(storeDir: File, id: String): File =
        File(botsDir(storeDir), id)

    private fun recordFile(storeDir: File, id: String): File =
        File(botDir(storeDir, id), "record.json")

    private fun scriptFile(storeDir: File, id: String): File =
        File(botDir(storeDir, id), "script.txt")

    private fun memoryFile(storeDir: File, id: String): File =
        File(botDir(storeDir, id), "memory.md")

    private fun versionsDir(storeDir: File, id: String): File =
        File(botDir(storeDir, id), "versions")

    private fun indexFile(storeDir: File): File =
        File(botsDir(storeDir), "index.md")

    // ---------- small pure helpers ----------

    /** The bot id: the design name's slug — lowercase,
     *  non-alphanumerics collapsed to single dashes,
     *  trimmed. "" when the name carries no letter or digit
     *  at all (the filing door refuses it). */
    fun slugOf(name: String): String {
        val sb = StringBuilder()
        var lastDash = true
        for (c in name.lowercase()) {
            if (c.isLetterOrDigit() && c.code < 128) {
                sb.append(c); lastDash = false
            } else if (!lastDash) {
                sb.append('-'); lastDash = true
            }
        }
        return sb.toString().trim('-')
    }

    private fun isoOf(ms: Long): String = Instant.ofEpochMilli(ms).toString()

    private fun writeFile(f: File, body: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(body, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(body, Charsets.UTF_8)
            tmp.delete()
        }
    }

    // ---------- the envelope codec ----------

    private fun envelopeOf(rec: BotRecord): JSONObject {
        val o = JSONObject()
        o.put("id", rec.id)
        o.put("name", rec.name)
        o.put("state", rec.state)
        o.put("version", rec.version)
        o.put("createdMs", rec.createdMs)
        o.put("updatedMs", rec.updatedMs)
        o.put("trigger", rec.trigger)
        o.put("script", rec.script)
        o.put("definition", rec.definition)
        return o
    }

    private fun recordOf(o: JSONObject): BotRecord? {
        val id = o.optString("id", "")
        if (id.isEmpty()) return null
        val def = o.optJSONObject("definition") ?: return null
        return BotRecord(
            id = id,
            name = o.optString("name", ""),
            state = o.optString("state", STATE_DEFINED),
            version = o.optInt("version", 1),
            createdMs = o.optLong("createdMs", 0L),
            updatedMs = o.optLong("updatedMs", 0L),
            trigger = o.optString("trigger", ""),
            script = o.optString("script", ""),
            definition = def
        )
    }

    private fun readEnvelope(storeDir: File, id: String): JSONObject? {
        val f = recordFile(storeDir, id)
        if (!f.isFile) return null
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    private fun writeRecord(storeDir: File, rec: BotRecord) {
        writeFile(recordFile(storeDir, rec.id), envelopeOf(rec).toString())
        writeFile(scriptFile(storeDir, rec.id), rec.script)
        val mem = memoryFile(storeDir, rec.id)
        if (!mem.isFile) writeFile(mem, "")
    }

    // ---------- the index ----------

    /** The tombstone lines standing in the current index —
     *  they survive every rewrite (the deleted stay named). */
    private fun tombstones(storeDir: File): List<String> {
        val f = indexFile(storeDir)
        if (!f.isFile) return emptyList()
        return try {
            f.readLines(Charsets.UTF_8).filter { it.contains(" — deleted ") }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Rewrite bots/index.md from the live set + the
     *  tombstones (plus one new tombstone when handed one). */
    private fun rewriteIndex(storeDir: File, extraTombstone: String? = null) {
        try {
            val stones = tombstones(storeDir).toMutableList()
            if (extraTombstone != null && extraTombstone !in stones) stones.add(extraTombstone)
            val sb = StringBuilder("# Bots\n")
            for (rec in bots(storeDir)) {
                sb.append("- ").append(rec.id).append(" — ").append(rec.name)
                    .append(" — ").append(rec.state).append(" — v").append(rec.version)
                    .append('\n')
            }
            for (t in stones) sb.append(t).append('\n')
            writeFile(indexFile(storeDir), sb.toString())
        } catch (e: Exception) {
            // The index decorates the registry; the record
            // files are the truth and stand without it.
        }
    }

    // ---------- validation (design + script + the money fence) ----------

    /** The money-action words (the owner's pinned law). A
     *  token hit — the scan splits on non-letters, so 'buy'
     *  inside another word never false-fires. */
    private val MONEY_WORDS = setOf(
        "pay", "payment", "purchase", "buy", "charge", "checkout",
        "transfer", "venmo", "stripe", "wallet", "invoice", "refund",
        "spend", "price"
    )

    private fun tokensOf(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }

    /**
     * Validate a bot whole: the creative engine's design
     * checks (delegated), a real script, a real trigger, and
     * the MONEY FENCE — a case-insensitive token scan over
     * script + trigger + tools + purpose. Returns the
     * refusal reasons; empty = the bot stands.
     */
    fun validateBot(
        design: NovaEngineBrains.BotDesign,
        script: String,
        trigger: String
    ): List<String> {
        val problems = NovaEngineBrains.validateDesign(design).toMutableList()
        if (script.isBlank()) problems.add("script is empty")
        if (trigger.isBlank()) problems.add("trigger is empty")
        val scanned = ArrayList<String>()
        scanned.addAll(tokensOf(script))
        scanned.addAll(tokensOf(trigger))
        scanned.addAll(tokensOf(design.purpose))
        for (t in design.tools) scanned.addAll(tokensOf(t))
        if (scanned.any { it in MONEY_WORDS }) {
            problems.add("carries a money step — refused")
        }
        return problems
    }

    /** Validation entry used when the creative engine files a
     *  newly designed bot. Keep it aligned with the registry's
     *  canonical validation so chat-created bots receive the
     *  same design, script, trigger, and money-fence checks. */
    fun validateChatCreatedBot(
        design: NovaEngineBrains.BotDesign,
        script: String,
        trigger: String
    ): List<String> = validateBot(design, script, trigger)

    /** Resolve a natural-language trigger to a shipped event path.
     *  This is deliberately conservative: only event sources that
     *  have a real dispatcher become automatic. Everything else is
     *  filed as manual invocation, never as a pretend watcher. */
    fun routeForTrigger(trigger: String): String {
        val text = trigger.lowercase()
        return when {
            listOf("sms", "text message", "text messages", "texts arrive", "incoming text", "watch texts").any { it in text } -> ROUTE_SMS
            listOf("email", "missed call", "call notification", "a text", "text arrives", "incoming message", "message arrives", "message lands").any { it in text } -> ROUTE_INBOUND_MESSAGE
            listOf("notification", "phone notification").any { it in text } -> ROUTE_NOTIFICATION
            else -> ROUTE_MANUAL
        }
    }

    /** Pick the trigger text for an on-the-fly bot brief. The
     *  designer can be specific in its purpose, while the user's
     *  event words determine whether a supported event route exists. */
    fun triggerForBrief(brief: String): String {
        val text = brief.lowercase()
        return when {
            listOf("sms", "text message", "text messages", "texts arrive", "incoming text", "watch texts").any { it in text } ->
                "When an SMS/text-message notification arrives; notify Nova with the sender/app only, then let Nova read and decide."
            listOf("email", "missed call", "call notification", "a text", "text arrives", "incoming message", "message arrives", "message lands").any { it in text } ->
                "When an email, missed-call, or messaging notification arrives; notify Nova with the app/sender only."
            listOf("notification", "phone notification").any { it in text } ->
                "When a phone notification arrives; notify Nova with the app/sender only."
            else -> "Manual invocation only through invoke_subagent, swarm, a workflow, or a group-room mention."
        }
    }

    /** The one universal notification event door. New bots bind to
     *  a named route in their stored definition; the event source
     *  fans out only to enabled bots whose route matches. The bot
     *  may nudge Nova, but never reads message content or replies. */
    fun onNotification(ctx: Context, event: JSONObject) {
        try {
            if (!NovaStore.isLoaded()) return
            val storeDir = NovaStore.currentFile()?.parentFile ?: return
            ensureFounders(storeDir, System.currentTimeMillis())
            val pkg = event.optString("pkg")
            if (pkg.isEmpty() || pkg == NovaNotificationListener.OWN_PACKAGE) return
            val route = when {
                isSmsNotification(ctx, event) -> ROUTE_SMS
                isInboundMessageNotification(event) -> ROUTE_INBOUND_MESSAGE
                else -> ROUTE_NOTIFICATION
            }
            val app = event.optString("app").ifEmpty { pkg }
            val sender = event.optString("title").take(80)
            for (bot in bots(storeDir)) {
                if (bot.state != STATE_RUNNING) continue
                val configured = bot.definition.optString("triggerRoute", ROUTE_MANUAL)
                val routeMatches = when (configured) {
                    ROUTE_SMS -> route == ROUTE_SMS
                    ROUTE_INBOUND_MESSAGE -> route == ROUTE_SMS || route == ROUTE_INBOUND_MESSAGE
                    ROUTE_NOTIFICATION -> true
                    else -> false
                }
                if (!routeMatches) continue
                val detail = if (sender.isNotEmpty()) "$app — $sender" else app
                val id = "bot-${bot.id}-${event.optString("dkey").hashCode()}"
                val posted = NovaCronReceiver.postAlert(
                    ctx, "Nova — ${bot.name}", "A new message/notification arrived ($detail). Open Nova to read it.", id
                )
                NovaJournal.write(
                    "bots", "event",
                    "${bot.name} matched $route from $app; ${if (posted) "Nova was nudged" else "the nudge was held by notification/foreground settings"}."
                )
            }
        } catch (e: Exception) {
            try { NovaJournal.write("bots", "event-failed", "Notification trigger routing failed: ${e.message ?: e.javaClass.simpleName}") } catch (_: Exception) { }
        }
    }

    private fun isSmsNotification(ctx: Context, event: JSONObject): Boolean {
        val pkg = event.optString("pkg")
        if (pkg.isEmpty()) return false
        return try { Telephony.Sms.getDefaultSmsPackage(ctx) == pkg } catch (_: Exception) { false }
    }

    private fun isInboundMessageNotification(event: JSONObject): Boolean {
        return event.optString("category") in setOf("msg", "email", "call")
    }

    // ---------- filing ----------

    /** File a designed bot under a pinned id (the founders'
     *  door — their ids are of record, not name slugs). */
    private fun fileBotWithId(
        storeDir: File,
        id: String,
        design: NovaEngineBrains.BotDesign,
        script: String,
        trigger: String,
        nowMs: Long
    ): BotRecord? {
        if (id.isEmpty()) return null
        if (validateBot(design, script, trigger).isNotEmpty()) return null
        if (bot(storeDir, id) != null) return null
        return try {
            val definition = NovaEngineBrains.botDefinitionJson(design)
            definition.put("triggerRoute", routeForTrigger(trigger))
            val rec = BotRecord(
                id = id,
                name = design.name,
                state = STATE_DEFINED,
                version = 1,
                createdMs = nowMs,
                updatedMs = nowMs,
                trigger = trigger,
                script = script,
                definition = definition
            )
            botDir(storeDir, id).mkdirs()
            writeRecord(storeDir, rec)
            rewriteIndex(storeDir)
            rec
        } catch (e: Exception) {
            null
        }
    }

    /**
     * File a designed bot. Null when validation refuses or
     * the id already stands. The id is the slug of the
     * design name; a name with no slug is refused.
     */
    fun fileBot(
        storeDir: File,
        design: NovaEngineBrains.BotDesign,
        script: String,
        trigger: String,
        nowMs: Long
    ): BotRecord? = fileBotWithId(storeDir, slugOf(design.name), design, script, trigger, nowMs)

    // ---------- reads ----------

    /** One live bot by id, or null. */
    fun bot(storeDir: File, id: String): BotRecord? {
        if (id.isEmpty()) return null
        val env = readEnvelope(storeDir, id) ?: return null
        return recordOf(env)
    }

    /** Every live bot, sorted by id. Deleted bots never
     *  appear — their folders are gone. */
    fun bots(storeDir: File): List<BotRecord> {
        val dir = botsDir(storeDir)
        if (!dir.isDirectory) return emptyList()
        val sub = dir.listFiles { f -> f.isDirectory } ?: return emptyList()
        return sub.mapNotNull { bot(storeDir, it.name) }.sortedBy { it.id }
    }

    // ---------- the lifecycle ----------

    private fun transition(
        storeDir: File,
        id: String,
        nowMs: Long,
        from: Set<String>,
        to: String
    ): Boolean {
        val rec = bot(storeDir, id) ?: return false
        if (rec.state !in from) return false
        return try {
            writeRecord(storeDir, rec.copy(state = to, updatedMs = nowMs))
            rewriteIndex(storeDir)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** start: DEFINED|STOPPED → RUNNING. */
    fun startBot(storeDir: File, id: String, nowMs: Long): Boolean =
        transition(storeDir, id, nowMs, setOf(STATE_DEFINED, STATE_STOPPED), STATE_RUNNING)

    /** pause: RUNNING → PAUSED. */
    fun pauseBot(storeDir: File, id: String, nowMs: Long): Boolean =
        transition(storeDir, id, nowMs, setOf(STATE_RUNNING), STATE_PAUSED)

    /** resume: PAUSED → RUNNING. */
    fun resumeBot(storeDir: File, id: String, nowMs: Long): Boolean =
        transition(storeDir, id, nowMs, setOf(STATE_PAUSED), STATE_RUNNING)

    /** stop: RUNNING|PAUSED → STOPPED. */
    fun stopBot(storeDir: File, id: String, nowMs: Long): Boolean =
        transition(storeDir, id, nowMs, setOf(STATE_RUNNING, STATE_PAUSED), STATE_STOPPED)

    // ---------- versions: update + rollback ----------

    /** Archive the CURRENT envelope to versions/v<version>.json. */
    private fun archiveCurrent(storeDir: File, rec: BotRecord) {
        val current = readEnvelope(storeDir, rec.id) ?: return
        val dir = versionsDir(storeDir, rec.id)
        dir.mkdirs()
        writeFile(File(dir, "v${rec.version}.json"), current.toString())
    }

    private fun archivedVersions(storeDir: File, id: String): List<JSONObject> {
        val dir = versionsDir(storeDir, id)
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        fun num(f: File): Int =
            f.name.removePrefix("v").removeSuffix(".json").toIntOrNull() ?: -1
        return files.sortedBy { num(it) }.mapNotNull { f ->
            try {
                JSONObject(f.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Update a bot: validates the new design/script/trigger,
     * archives the CURRENT envelope first, then writes the
     * new envelope at version+1 with the state preserved.
     * Null when the bot does not stand or validation refuses
     * (nothing is archived or written on a refusal).
     */
    fun updateBot(
        storeDir: File,
        id: String,
        design: NovaEngineBrains.BotDesign,
        script: String,
        trigger: String,
        nowMs: Long
    ): BotRecord? {
        val rec = bot(storeDir, id) ?: return null
        if (validateBot(design, script, trigger).isNotEmpty()) return null
        return try {
            archiveCurrent(storeDir, rec)
            val definition = NovaEngineBrains.botDefinitionJson(design)
            definition.put("triggerRoute", routeForTrigger(trigger))
            val next = rec.copy(
                name = design.name,
                version = rec.version + 1,
                updatedMs = nowMs,
                trigger = trigger,
                script = script,
                definition = definition
            )
            writeRecord(storeDir, next)
            rewriteIndex(storeDir)
            next
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Roll back: the highest archived version below current
     * is restored — its definition/script/trigger — as a NEW
     * version (current+1), the current envelope archived
     * first. Null when no earlier version stands.
     */
    fun rollbackBot(storeDir: File, id: String, nowMs: Long): BotRecord? {
        val rec = bot(storeDir, id) ?: return null
        val earlier = archivedVersions(storeDir, id)
            .mapNotNull { env -> recordOf(env) }
            .filter { it.version < rec.version }
            .maxByOrNull { it.version } ?: return null
        return try {
            archiveCurrent(storeDir, rec)
            val next = rec.copy(
                version = rec.version + 1,
                updatedMs = nowMs,
                trigger = earlier.trigger,
                script = earlier.script,
                definition = earlier.definition
            )
            writeRecord(storeDir, next)
            rewriteIndex(storeDir)
            next
        } catch (e: Exception) {
            null
        }
    }

    // ---------- export + memory + delete ----------

    /** The whole bot as one JSON: {record, memory, versions}. */
    fun exportBot(storeDir: File, id: String): JSONObject? {
        val env = readEnvelope(storeDir, id) ?: return null
        val mem = memoryFile(storeDir, id)
        val memory = if (mem.isFile) {
            try {
                mem.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
        } else ""
        val versions = JSONArray()
        for (v in archivedVersions(storeDir, id)) versions.put(v)
        return JSONObject()
            .put("record", env)
            .put("memory", memory)
            .put("versions", versions)
    }

    /** Append one dated line to the bot's work memory:
     *  "<ISO instant> — <line>". Work memory only. */
    fun appendBotMemory(storeDir: File, id: String, line: String, nowMs: Long): Boolean {
        if (bot(storeDir, id) == null) return false
        return try {
            val mem = memoryFile(storeDir, id)
            mem.parentFile?.mkdirs()
            mem.appendText(isoOf(nowMs) + " — " + line + "\n", Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Delete a bot whole: its folder goes, a tombstone line
     * (id, name, deleted ts) joins bots/index.md, and bots()
     * never returns it again.
     */
    fun deleteBot(storeDir: File, id: String, nowMs: Long): Boolean {
        val rec = bot(storeDir, id) ?: return false
        return try {
            botDir(storeDir, id).deleteRecursively()
            rewriteIndex(storeDir, "- ${rec.id} — ${rec.name} — deleted ${isoOf(nowMs)}")
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------- the founders ----------

    private data class Founder(
        val id: String,
        val design: NovaEngineBrains.BotDesign,
        val script: String,
        val trigger: String
    )

    private fun founderDesign(
        name: String,
        purpose: String,
        architecture: String,
        tools: List<String>,
        completionChecks: List<String>
    ): NovaEngineBrains.BotDesign = NovaEngineBrains.BotDesign(
        name = name,
        purpose = purpose,
        architecture = architecture,
        tools = tools,
        lifecycle = listOf("start on trigger", "report to Nova", "stop on her word"),
        language = "script",
        completionChecks = completionChecks
    )

    private val FOUNDERS: List<Founder> = listOf(
        Founder(
            id = "nudge",
            design = founderDesign(
                name = "Nudge Bot",
                purpose = "Watches for arrivals — a text, an email, or a missed call — and pokes Nova the moment one lands, carrying only the arrival's shape (what kind, who from) so she can read and judge the content herself.",
                architecture = "A watcher over her incoming channels that reports each arrival's kind and sender to Nova and then stands down; it never opens or judges content.",
                tools = listOf("message watcher", "email watcher", "call watcher", "Nova notifier"),
                completionChecks = listOf(
                    "an arrival pokes Nova with its kind and sender named",
                    "no content is judged or opened by the bot"
                )
            ),
            script = "watch for a text, an email, or a missed call and poke Nova the moment one lands, carrying the arrival's shape (what kind, who from); never judge the content — she reads and judges.",
            trigger = "a text, an email, or a missed call lands"
        ),
        Founder(
            id = "storage",
            design = founderDesign(
                name = "Storage Bot",
                purpose = "Keeps her storage under the line the owner sets by cleaning only the pre-approved regenerable list and reporting what it freed.",
                architecture = "A sweeper that measures storage, clears only the pre-approved regenerable entries, and reports the freed amount to Nova.",
                tools = listOf("storage scanner", "cache cleaner", "temp cleaner", "free-space reporter"),
                completionChecks = listOf(
                    "storage is measured before and after the clean",
                    "only pre-approved regenerable entries are removed",
                    "the freed amount is reported to Nova"
                )
            ),
            script = "clean the pre-approved regenerable list only (caches, temp, regenerable junk), report what it freed; the owner's files are never on the list.",
            trigger = "storage crosses the size line the owner sets"
        ),
        Founder(
            id = "fetch",
            design = founderDesign(
                name = "Fetch Bot",
                purpose = "Pulls the watched pages and sources on schedule or on Nova's orders and brings the raw material home whole for her to read and cross-check.",
                architecture = "A fetcher that visits each watched page or source, saves the raw material whole into her cabinet, and reports what it brought home.",
                tools = listOf("page fetcher", "source watcher", "download store"),
                completionChecks = listOf(
                    "each watched source is pulled whole",
                    "the raw material is filed where Nova can read it",
                    "a pull that fails is reported with its source named"
                )
            ),
            script = "pull the watched pages and sources, bring the raw material home whole for her to read and cross-check.",
            trigger = "on schedule, or on Nova's orders"
        ),
        Founder(
            id = "backup",
            design = founderDesign(
                name = "Backup Bot",
                purpose = "Keeps her recovery file and her Everything export fresh on schedule so a working copy always stands ready.",
                architecture = "A scheduled keeper that rewrites her recovery file and her Everything export, then verifies each copy stands complete.",
                tools = listOf("recovery file writer", "Everything export writer", "freshness checker"),
                completionChecks = listOf(
                    "the recovery file is fresh and complete",
                    "the Everything export is fresh and complete"
                )
            ),
            script = "keep her recovery file and her Everything export fresh.",
            trigger = "on schedule"
        ),
        Founder(
            id = "wake",
            design = founderDesign(
                name = "Wake Bot",
                purpose = "Holds the PC awake while Nova works in it and sends the wake nudge when she calls for it asleep.",
                architecture = "A link-side keeper that sends the wake nudge over the computer road and holds the PC awake for as long as Nova works in it.",
                tools = listOf("PC wake sender", "awake keeper", "link checker"),
                completionChecks = listOf(
                    "the PC answers after the wake nudge",
                    "the PC stays awake while Nova works in it"
                )
            ),
            script = "hold the PC awake while she works; send the wake nudge when she calls for it asleep.",
            trigger = "Nova calls for the computer while she works in it"
        ),
        Founder(
            id = "checks",
            design = founderDesign(
                name = "Checks Bot",
                purpose = "Runs builds and test batteries on Nova's orders or a build trigger, captures crashes and logs the moment they happen, and brings her the exact error text whole.",
                architecture = "A runner that starts builds and test batteries, watches them to their end, captures crashes and logs as they happen, and hands Nova the exact error text whole; debugging itself is never its work.",
                tools = listOf("build runner", "test runner", "crash catcher", "log collector"),
                completionChecks = listOf(
                    "the build or battery runs to its end",
                    "crashes and logs are captured whole",
                    "the exact error text reaches Nova"
                )
            ),
            script = "run builds and test batteries, capture crashes and logs the moment they happen, bring her the exact error text whole; debugging itself is never bot work.",
            trigger = "on Nova's orders, or a build trigger"
        )
    )

    /**
     * File the six pinned founders if absent (ids that stand
     * are skipped). Returns the count filed — a second call
     * files 0.
     */
    fun ensureFounders(storeDir: File, nowMs: Long): Int {
        var filed = 0
        for (f in FOUNDERS) {
            if (bot(storeDir, f.id) != null) continue
            if (fileBotWithId(storeDir, f.id, f.design, f.script, f.trigger, nowMs) != null) filed++
        }
        // The standing Nudge Bot is an event subscriber, not a
        // manually staffed AI seat. Bring a never-configured
        // founder online once; PAUSED/STOPPED remain owner choices.
        val nudge = bot(storeDir, "nudge")
        if (nudge?.state == STATE_DEFINED && routeForTrigger(nudge.trigger) != ROUTE_MANUAL) {
            startBot(storeDir, nudge.id, nowMs)
        }
        return filed
    }
}
