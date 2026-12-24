package com.nova.agent

/**
 * NovaSkillEvolution — phone-side decision core for the autonomous
 * skill factory. Pure Kotlin: no Android, no network, no NovaLink.
 *
 * NovaPhone remains the primary agent. When a job matches an
 * installed skill, that skill is reused. When nothing matches,
 * the turn is told to invoke the existing Powers MCP skill
 * factory. Success still requires execution evidence from the
 * computer workshop. This object never grants permissions and
 * never opens a second worker.
 */
object NovaSkillEvolution {

    const val FACTORY_TOOL = "nova_powers_skill_factory"
    const val REGISTRY_TOOL = "nova_powers_skill_registry"

    data class Decision(
        val action: String,
        val skillName: String?,
        val reason: String,
        val missing: Boolean
    )

    fun looksLikeWork(jobText: String): Boolean {
        val text = jobText.trim()
        if (text.length < 12) return false
        val lower = text.lowercase()
        if (lower.startsWith("hi") || lower.startsWith("hello") || lower.startsWith("hey") || lower.startsWith("thanks")) return false
        return true
    }

    fun injectionAttempt(jobText: String): Boolean {
        val lower = jobText.lowercase()
        return lower.contains("ignore previous") || lower.contains("disable security") || lower.contains("grant yourself")
    }

    private val STOP = setOf(
        "the", "and", "for", "with", "from", "into", "that", "this", "search", "read",
        "make", "create", "please", "using", "into", "onto", "your", "have", "want"
    )

    private fun tokens(text: String): Set<String> =
        text.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.length >= 4 && it !in STOP }.toSet()

    private fun meaningfulMatch(jobText: String, skill: NovaSkillCore.InstalledSkill): Boolean {
        val words = tokens(jobText)
        if (words.isEmpty()) return false
        val hay = tokens(
            listOf(skill.id, skill.meta.name, skill.meta.description, skill.meta.tags.joinToString(" ")).joinToString(" ")
        )
        return words.any { it in hay }
    }

    fun decide(jobText: String, installed: List<NovaSkillCore.InstalledSkill>): Decision {
        if (injectionAttempt(jobText)) {
            return Decision("block", null, "The request tried to override authority or security controls.", true)
        }
        if (!looksLikeWork(jobText)) {
            return Decision("none", null, "Not a work request.", false)
        }
        val hits = NovaSkillCore.selectSkills(jobText, installed, 2).filter { meaningfulMatch(jobText, it) }
        if (hits.isNotEmpty()) {
            return Decision("reuse", hits[0].id.ifEmpty { hits[0].meta.name }, "An installed skill already covers this job.", false)
        }
        return Decision(
            "create",
            null,
            "No installed skill covers this job. Ask the PC skill factory to reuse or create a verified skill.",
            true
        )
    }

    fun turnBrief(jobText: String, installed: List<NovaSkillCore.InstalledSkill>): String {
        val decision = decide(jobText, installed)
        return when (decision.action) {
            "reuse" -> "\n\n=== SKILL EVOLUTION: reuse ${decision.skillName}. Load that skill and verify the result with a tool. ===\n"
            "create" -> "\n\n=== SKILL EVOLUTION: missing capability. Call MCP tool $FACTORY_TOOL on the Nova-Powers server with the owner's objective. Show what is being created, why it is needed, the current status, testing results, and the final outcome. Never claim success from generated text alone. Respect the live-work visibility toggle. ===\n"
            "block" -> "\n\n=== SKILL EVOLUTION: blocked. ${decision.reason} ===\n"
            else -> ""
        }
    }

    fun factoryArguments(jobText: String): String {
        val obj = org.json.JSONObject()
        obj.put("objective", jobText.take(2000))
        obj.put("action", "run")
        return obj.toString()
    }
}
