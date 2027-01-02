package com.nova.agent

/**
 * Pure repair planning for Nova's self-heal. It selects the smallest
 * safe automatic repair for a detected failure. It never selects a
 * repair for integrity/signing risks and never bypasses failed checks.
 */
object NovaRepairPlanner {
    enum class Action {
        NONE,
        RESTORE_STORE_FROM_VERIFIED_BACKUP,
        RESTORE_SETTINGS_FROM_VERIFIED_BACKUP,
        REBASELINE_MANIFEST,
        REEXTRACT_SOURCE,
        REPORT_ONLY
    }

    data class Signal(
        val id: String,
        val detail: String = "",
        val repairable: Boolean = false,
        val integrityRisk: Boolean = false
    )

    data class Plan(
        val action: Action,
        val reason: String,
        val requiresApproval: Boolean,
        val smallestChange: String = ""
    )

    fun select(signals: List<Signal>, autoRepairMode: String): Plan {
        if (signals.isEmpty()) return Plan(Action.NONE, "No failure detected.", false)
        if (signals.any { it.integrityRisk }) {
            return Plan(Action.REPORT_ONLY, "Integrity/signing risk detected; refusing automatic repair and reporting only.", false)
        }
        val byId = signals.associateBy { it.id }
        val action = when {
            byId.containsKey("store-unreadable") || byId.containsKey("store-corrupt") -> Action.RESTORE_STORE_FROM_VERIFIED_BACKUP
            byId.containsKey("settings-lost") || byId.containsKey("settings-null") -> Action.RESTORE_SETTINGS_FROM_VERIFIED_BACKUP
            byId.containsKey("manifest-drift-healthy") -> Action.REBASELINE_MANIFEST
            // Source issues require verified bundle/index context; do not guess/fabricate.
            byId.containsKey("source-missing") || byId.containsKey("source-stale") || byId.containsKey("source-index-mismatch") -> Action.REPORT_ONLY
            else -> Action.REPORT_ONLY
        }
        if (action == Action.REPORT_ONLY) {
            return Plan(Action.REPORT_ONLY, "Failure detected but no safe automatic smallest repair is available; reporting only.", false)
        }
        return when (autoRepairMode) {
            "never" -> Plan(Action.REPORT_ONLY, "Auto-repair is set to Never; reporting only.", false)
            "free" -> Plan(action, "Standing Auto-Repair approval allows the smallest safe repair.", false, action.name.lowercase())
            else -> Plan(action, "Smallest safe repair selected; Auto-Repair approval is required before applying.", true, action.name.lowercase())
        }
    }

    fun modeFromApproval(capMode: String?): String = when (capMode) {
        "free" -> "free"
        "never" -> "never"
        else -> "ask"
    }
}
