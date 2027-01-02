package com.nova.agent

/** Choose evidence for this request only. Never cache observations across turns. */
internal object NovaTurnGrounding {
    private val past = Regex("""\b(remember when|what did (we|i|you)|last time|earlier (today|chat|conversation)|previous (chat|conversation|task)|yesterday|chat history|reopen|pick up where|bring back)\b""")
    private val design = Regex("""\b(how (are (you|u)|is nova(phone)?) (built|wired|implemented)|how (do (you|u)|does nova(phone)?) (work|remember|think|compact|handle|build|rebuild|choose|decide)|how (you|u) (are )?(built|work|wired)|your (architecture|implementation|source code|internals|machinery)|what (powers you|are (you|u) built (on|with))|how .{0,32}(implemented|wired|built internally))\b""")
    private val current = Regex("""\b(now|currently|right now|still|live status|status|connected|paired|installed|running|on (my|your|the) screen|what (can|do) (you|u) see|check again|what build|what version|show work live|show her work live)\b""")
    private val ownScreen = Regex("""(please )?(what('s| is) on (your|nova's|novaphone's) screen|look at your screen|read your screen|what (do|can) (you|u) see on your screen)( (right )?now)?[?!.]*""")
    private val follow = Regex("""(go|continue|resume|finish|do it|try again|keep going|what happened|go ahead)[?!.]*""")
    data class Request(val historical: Boolean, val architecture: Boolean, val live: Boolean,
                       val look: Boolean, val resume: Boolean) {
        val needsEvidence get() = live || architecture || look
    }
    fun classify(text: String): Request {
        val q = text.trim().lowercase().replace('’', '\'').replace(Regex("""\s+"""), " ")
        val history = past.containsMatchIn(q)
        val look = ownScreen.matches(q)
        val live = look || current.containsMatchIn(q) && (!history || Regex("""\b(now|currently|today|still)\b""").containsMatchIn(q))
        return Request(history, design.containsMatchIn(q), live, look, follow.matches(q))
    }

    // Report only verified symbol locations from the packaged source, never file contents.
    fun implementation(open: () -> java.io.InputStream): String {
        val symbols = mapOf(
            "NovaChat.kt" to listOf("runTurnBody", "executeTool", "windowHistory", "performCompact"),
            "NovaContext.kt" to listOf("assemblePrompt", "standingMemoriesText"),
            "NovaBrains.kt" to listOf("assignForRole", "sendSyncForRole"),
            "NovaLinux.kt" to listOf("sourceDir", "execCommand"),
            "NovaLink.kt" to listOf("doorState", "sendPcJob")
        )
        val found = mutableListOf<String>()
        java.util.zip.ZipInputStream(open()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = entry.name.removePrefix("source/com/nova/agent/")
                if (entry.name == file) continue
                val names = symbols[file] ?: continue
                val lines = zip.bufferedReader().lineSequence()
                lines.forEachIndexed { index, line ->
                    val declaration = line.trimStart()
                    if (declaration.startsWith("//") || declaration.startsWith("*")) return@forEachIndexed
                    for (name in names) if (declaration.contains("fun $name("))
                        found.add("$file:${index + 1} $name")
                }
            }
        }
        return found.take(16).joinToString(", ").ifEmpty { "no matching declarations verified" }
    }

    fun instructions(request: Request): String = buildString {
        append("\n\nAnswer the latest request in your own words. Treat past reports, summaries and tool observations as historical. Leave resolved topics closed unless the owner reopens them or a new verified change directly affects this request. Never recite a list of your faults.")
        if (request.needsEvidence) {
            append(" For current claims use only matching observations from this turn. Recheck after changes. For another app, device, task or file use its authorized read-only check. If unavailable say exactly what remains unknown. A paired link alone does not prove connectivity.")
        }
        if (request.architecture) {
            append(" Explain the implementation from the running build and its source. Tool availability represents permissions for this turn only. Do not infer that a subsystem exists, is missing or is operational from a tool list. For details beyond the evidence inspect the relevant source or qualify the answer.")
        }
    }
}
