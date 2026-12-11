package com.nova.agent

import android.content.Context
import java.io.File

/**
 * NovaPromotionGate — the job-facing face of the Nova
 * Promotion Gate (gate design section 3). The tool itself
 * is the versioned package extracted into her Linux root
 * by the gate tool leg in NovaLinux (NovaLinuxCore's
 * GATE_TOOL_* seams + ensureGateToolInstalled); this face
 * builds its command lines and starts its runs as
 * NovaLinux jobs, so every checker run leaves the job
 * machinery's own witnesses (status, log, exit code) in
 * the case it served.
 *
 * The settlements this face carries:
 *
 *  - The checker verifies and reports; it never promotes.
 *    Nothing here writes a ledger entry of any kind.
 *  - A job that cannot start — above all because the tool
 *    state reads GATE_TOOL_UNAVAILABLE — is recorded as
 *    the case staying HOLD, in the journal, never as a
 *    quiet skip.
 *  - Version 1 starts jobs and reads back the report files
 *    the case already names; completion is observed by the
 *    case flow reading report.json's checker_result, not
 *    by a callback the tool invents.
 */
object NovaPromotionGate {

    /** The tool's own name as her commands call it. */
    const val COMMAND: String = "nova-promotion-gate"

    /** The unavailable state word of record, spelled the
     *  same in the tool state, the journal, and the case:
     *  the case stays HOLD. */
    const val UNAVAILABLE: String = "GATE_TOOL_UNAVAILABLE"

    private fun q(path: String): String = "'" + path.replace("'", "'\\''") + "'"

    /** `verify <audit-log> --profile <profile>` — the
     *  audit-log path as her records name it (relative to
     *  her home, where gate jobs run). */
    fun verifyCommand(auditLogRelPath: String, profile: String): String =
        "verify ${q(auditLogRelPath)} --profile ${q(profile)}"

    /** The bundled CLI contract is
     *  `report <case-input> --out <report.md> --json-out
     *  <report.json>`. The case input names its manifest
     *  inline or by a path relative to its own directory. */
    fun reportCommand(
        caseInputRelPath: String,
        reportMarkdownRelPath: String,
        reportJsonRelPath: String
    ): String =
        "report ${q(caseInputRelPath)} --out ${q(reportMarkdownRelPath)} --json-out ${q(reportJsonRelPath)}"

    /**
     * Start a gate job for one case action. Returns the
     * NovaLinux execution id, or -1 when the job could not
     * start — the refusal is journalled by NovaLinux and
     * the case stays HOLD (the caller surfaces
     * [NovaLinux.gateToolState]).
     */
    fun submitCaseJob(ctx: Context, argsLine: String, jobId: String): Int {
        val id = NovaLinux.submitGateJob(ctx, argsLine, jobId)
        if (id < 0) {
            NovaJournal.write(
                "linux", "gate-job-not-started",
                "A promotion gate job for $jobId did not start: ${NovaLinux.gateToolState(ctx)}. The case stays HOLD."
            )
        }
        return id
    }

    /** The report a completed report-job leaves in a case
     *  directory: report.json, parsed, or null when absent
     *  or unreadable — an unreadable report is no report,
     *  and no report is a gate failure (HOLD). */
    fun readCaseReport(caseDir: File): org.json.JSONObject? {
        val f = File(caseDir, "report.json")
        if (!f.isFile) return null
        return try {
            org.json.JSONObject(f.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }
}
