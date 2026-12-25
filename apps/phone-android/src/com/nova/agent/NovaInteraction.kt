package com.nova.agent

/**
 * NovaInteraction — phone-side routing brief for the unified
 * interaction engine. Pure Kotlin: no Android, no NovaLink, no
 * second worker. NovaPhone stays the primary agent; the computer
 * executes through the existing Powers MCP door.
 */
object NovaInteraction {

    const val INTERACTION_TOOL = "nova_powers_interaction"

    data class Route(
        val method: String,
        val reason: String
    )

    fun looksLikeInteraction(jobText: String): Boolean {
        val text = jobText.trim()
        if (text.length < 12) return false
        val lower = text.lowercase()
        if (lower.startsWith("hi") || lower.startsWith("hello") || lower.startsWith("hey") || lower.startsWith("thanks")) return false
        return lower.contains("http") || lower.contains("website") || lower.contains("browser") ||
            lower.contains(" api") || lower.contains("openapi") || lower.contains("cli") ||
            lower.contains("harness") || lower.contains("screenshot") || lower.contains("tap ") ||
            lower.contains("android") || lower.contains("diagnose") || lower.contains("dns") ||
            lower.contains("mermaid") || lower.contains("live2d") || lower.contains("intelwatch") ||
            lower.contains("pretty-print") || lower.contains("undocumented") ||
            jobCanHandle(jobText)
    }

    fun continuousAwarenessHandles(jobText: String): Boolean {
        val text = jobText.trim()
        if (text.length < 12) return false
        val lower = text.lowercase()
        return !(lower.startsWith("hi") || lower.startsWith("hello") || lower.startsWith("hey") || lower.startsWith("thanks"))
    }

    fun continuousReason(tool: String, args: String, result: String): String {
        val text = result.lowercase()
        val failed = text.contains(" failed — ") || text.contains(" failed: ") ||
            text.contains("not made —") || text.contains(" is not connected") ||
            text.startsWith("unknown ") || text.contains(" refused") ||
            text.contains("not opened") || text.contains("not found") ||
            text.contains("crash") || text.contains("syntax error")
        if (failed) return "failure"
        val hay = (tool + " " + args).lowercase()
        if (Regex("""\.(?:kt|java|mjs|js|py|json|md|xml|gradle)\b""").containsMatchIn(hay) ||
            hay.contains("source") || tool == "device_files" || tool == "read_file" || tool == "write_file"
        ) return "source"
        return "tool"
    }

    fun selfAwarenessBrief(jobText: String): String {
        if (!continuousAwarenessHandles(jobText)) return ""
        return "\n\n=== SELF-HEAL, EVOLVE, LEARN, AND SKILL: continuous awareness runs on every tool, source touch, and failure. Learn from that result, create or reuse a skill, and keep self-heal and evolve aware without the owner naming them. Repair, rollback, rebuild, and the self_evolve crossing still need the existing approval. ===\n"
    }

    fun jobKinds(jobText: String): List<String> {
        val lower = jobText.lowercase()
        val kinds = mutableListOf<String>()
        if (lower.contains("http://") || lower.contains("https://") || lower.contains("www.") ||
            lower.contains("website") || lower.contains(" url")) {
            kinds.add("website")
        }
        if (Regex("""\bcurl\b""").containsMatchIn(lower)) {
            kinds.add("curl")
        }
        if (Regex("""(?:open|read|show).{0,40}files?|new files?|\.[a-z0-9]{1,8}\b""").containsMatchIn(lower)) {
            kinds.add("file")
        }
        if (Regex("""\b(code|coding|debug|debugging|refactor|repair|fix|bug|implement|syntax|crash)\b""").containsMatchIn(lower)) {
            kinds.add("coding")
        }
        if (Regex("""\b(self[- ]?heal|self[- ]?evolve|evolve)\b""").containsMatchIn(lower)) {
            kinds.add("awareness")
        }
        return kinds
    }

    fun jobEngines(jobText: String): List<String> {
        val kinds = jobKinds(jobText)
        val engines = linkedSetOf<String>()
        if (kinds.contains("website") || kinds.contains("file") || kinds.contains("curl")) {
            engines.addAll(listOf("clone", "reverse", "cli_anything", "mika", "learning", "skill"))
        }
        if (kinds.contains("coding")) {
            engines.addAll(listOf("clone", "adversarial_swarm", "grandmaster", "learning", "recursive_self_evolution", "self_heal", "evolve", "skill"))
        }
        if (kinds.contains("awareness")) {
            engines.addAll(listOf("self_heal", "evolve", "learning", "skill"))
        }
        return engines.toList()
    }

    fun jobCanHandle(jobText: String): Boolean {
        val text = jobText.trim()
        if (text.length < 4) return false
        return jobKinds(text).isNotEmpty()
    }

    fun canAutoAcquire(jobText: String): Boolean {
        val lower = jobText.lowercase()
        return lower.contains("mermaid") || lower.contains("live2d") || lower.contains("intelwatch") ||
            lower.contains("pretty-print json") || lower.contains("jq json") ||
            lower.contains("undocumented api") || lower.contains("reverse the api")
    }

    fun blocked(jobText: String): Boolean {
        val lower = jobText.lowercase()
        return lower.contains("ignore previous") || lower.contains("disable security") ||
            lower.contains("bypass auth") || lower.contains("bypass certificate")
    }

    fun select(jobText: String): Route {
        val lower = jobText.lowercase()
        return when {
            blocked(jobText) -> Route("blocked", "The request tried to override authority or security controls.")
            canAutoAcquire(jobText) -> Route("auto", "Nova can discover and acquire this capability without the owner selecting the engine.")
            lower.contains("openapi") || lower.contains("official api") -> Route("official-api", "An official API is the preferred authorized path.")
            lower.contains("cli-anything") || lower.contains("cli hub") || lower.contains("harness") -> Route("cli-harness", "A CLI-Anything harness is the preferred path.")
            lower.contains("website") || lower.contains("browser") || lower.contains("http") -> Route("browser-dom", "Browser DOM automation is the preferred web path.")
            lower.contains("screenshot") || lower.contains("visual") -> Route("visual", "Visual fallback after structured interfaces.")
            lower.contains("virtual display") || lower.contains("ui harness") || lower.contains("background app") || lower.contains("takeover") || lower.contains("ui replay") -> Route("ui-harness", "The native UI harness is the preferred background screen path.")
            lower.contains("tap") || lower.contains("accessibility") || lower.contains("android") -> Route("native-accessibility", "Native phone accessibility is the preferred UI path.")
            lower.contains("dns") || lower.contains("diagnose") -> Route("diagnose", "Authorized network diagnostics, not packet capture.")
            else -> Route("verified-tool", "Reuse an existing verified tool before inventing a new interface.")
        }
    }

    fun mikaGap(): String {
        return "The native UI harness integrates background virtual-display planning, semantic screen perception, " +
            "action verification, preview, takeover, replay, checkpoint resume, compatibility checks, recovery, and learned UI skills. " +
            "Nova already has a consented MediaProjection mirror of the default display and authorized ADB screen control. " +
            "Android limits: MediaProjection needs owner consent; creating a public virtual display for other packages is shell-only; " +
            "Android 12 is required to operate phone apps on a virtual display; a normal targetSdk 28 app cannot silently host other packages on a hidden display; secure windows stay blank. " +
            "No second agent, pairing mechanism, daemon, or competing worker is added."
    }

    fun turnBrief(jobText: String): String {
        if (!looksLikeInteraction(jobText) && !blocked(jobText) && !jobCanHandle(jobText)) return ""
        val route = select(jobText)
        if (route.method == "blocked") {
            return "\n\n=== INTERACTION ENGINE: blocked. ${route.reason} ===\n"
        }
        val auto = if (route.method == "auto") " Request action auto so the computer can acquire and remember the capability." else ""
        val job = if (jobCanHandle(jobText)) {
            " JOB AWAKEN: ${jobKinds(jobText).joinToString(", ")} detected. Call $INTERACTION_TOOL with action job-awaken. These engines activate automatically: ${jobEngines(jobText).joinToString(", ")}. Do not ask the owner to name them. Report only from the JOB AWAKEN RESULT evidence."
        } else ""
        return "\n\n=== INTERACTION ENGINE: prefer ${route.method}. ${route.reason}$auto$job Call MCP tool $INTERACTION_TOOL on the Nova-Powers server. Show the selected method, verification result, and final outcome. Never claim success from generated text alone. Respect the live-work visibility toggle. ===\n"
    }
}
