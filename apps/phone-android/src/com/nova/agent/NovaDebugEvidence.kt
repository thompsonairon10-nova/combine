package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Evidence gathering for Nova's debugger. Reads only a named
 * terminal job, caller-supplied log text, and explicitly named
 * text files beneath the carried source library or a current
 * source-workshop copy. Paths are
 * canonicalized, input is bounded, and likely credentials are
 * redacted before evidence reaches a model or diagnosis record.
 */
object NovaDebugEvidence {
    private const val MAX_TASK_CHARS = 4_000
    private const val MAX_CALLER_LOG_CHARS = 8_000
    private const val MAX_JOB_LOG_CHARS = 10_000
    private const val MAX_SOURCE_BYTES = 256 * 1024L
    private const val MAX_SOURCE_CHARS = 8_000
    private const val MAX_SOURCE_FILES = 4
    private const val MAX_EVIDENCE_CHARS = 28_000
    private val TEXT_EXTENSIONS = setOf("kt", "java", "xml", "json", "md", "txt", "sh", "py")
    private val JOB_ID = Regex("^[A-Za-z0-9._-]{1,120}$")

    data class Collected(
        val problem: String,
        val evidence: String,
        val prompt: String,
        val terminalExitCode: Int? = null,
        val terminalState: String = ""
    )

    /** Resolve a relative source-library path without allowing
     *  absolute paths, traversal, backslashes or symlink escapes. */
    fun resolveSourceFile(sourceRoot: File, relativePath: String): File? {
        val rel = relativePath.trim()
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains('\\') ||
            rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        val ext = rel.substringAfterLast('.', "").lowercase()
        if (ext !in TEXT_EXTENSIONS) return null
        return try {
            val root = sourceRoot.canonicalFile
            val file = File(root, rel).canonicalFile
            if (!file.toPath().startsWith(root.toPath()) || !file.isFile || file.length() > MAX_SOURCE_BYTES) null
            else file
        } catch (e: Exception) {
            null
        }
    }

    /** Read from the editable workshop only when its marker proves
     *  that it was unpacked from this build's carried source. */
    fun currentWorkshopDir(ctx: Context?): File? {
        if (ctx == null) return null
        return try {
            val work = NovaSourceWork.workDir(ctx).canonicalFile
            val marker = File(work, NovaSourceWorkCore.MARKER_NAME)
            val markerText = if (marker.isFile && marker.length() <= 4_096L)
                marker.readText(Charsets.UTF_8) else null
            if (work.isDirectory && NovaSourceWorkCore.markerCurrent(
                    markerText, NovaSourcePin.VERSION_CODE, NovaLinuxCore.SOURCE_SHA256
                )) work else null
        } catch (e: Exception) { null }
    }

    /** Collect observed, read-only evidence for one diagnosis.
     *  Missing or unsafe evidence is named; it is never guessed. */
    fun collect(ctx: Context?, task: String, args: JSONObject): Collected {
        val safeTask = redact(task.take(MAX_TASK_CHARS))
        val evidence = StringBuilder()
        var exitCode: Int? = null
        var terminalState = ""

        val jobId = args.optString("job_id", "").trim()
        if (jobId.isNotEmpty()) {
            if (!JOB_ID.matches(jobId)) {
                evidence.append("Linux job evidence: rejected unsafe job_id; no job files were read.\n")
            } else if (ctx == null) {
                evidence.append("Linux job evidence: no app context was available; no job files were read.\n")
            } else {
                try {
                    val outcome = NovaLinux.pollTerm(ctx, jobId)
                    terminalState = outcome.state.name.lowercase()
                    exitCode = outcome.exitCode
                    evidence.append("Observed Linux terminal job ").append(jobId)
                        .append(": state=").append(terminalState)
                        .append(", exit_code=").append(exitCode?.toString() ?: "not recorded")
                        .append("; status detail: ").append(redact(outcome.detail).take(1_000)).append(".\n")
                    val tail = try { NovaLinux.readTermLogTail(ctx, jobId, 120) } catch (e: Exception) { "" }
                    if (tail.isBlank()) {
                        evidence.append("No terminal log tail was available for that job.\n")
                    } else {
                        evidence.append("Observed terminal log tail (up to 120 lines):\n")
                            .append(redact(tail).take(MAX_JOB_LOG_CHARS)).append('\n')
                    }
                } catch (e: Exception) {
                    evidence.append("Linux job evidence could not be read: ")
                        .append(redact(e.message ?: e.javaClass.simpleName).take(500)).append(".\n")
                }
            }
        }

        val suppliedLog = args.optString("log_text", "").trim()
        if (suppliedLog.isNotEmpty()) {
            evidence.append("Caller-supplied log excerpt (not independently verified):\n")
                .append(redact(suppliedLog.take(MAX_CALLER_LOG_CHARS))).append('\n')
        }

        val paths = args.optJSONArray("source_paths")
        if (paths != null) {
            val root = try { ctx?.let { NovaLinux.sourceDir(it) } } catch (e: Exception) { null }
            val count = minOf(paths.length(), MAX_SOURCE_FILES)
            if (count == 0) evidence.append("No source paths were named.\n")
            for (i in 0 until count) {
                val rel = paths.optString(i, "").trim()
                val file = if (root == null) null else resolveSourceFile(root, rel)
                if (file == null) {
                    evidence.append("Source excerpt ").append(if (rel.isBlank()) "#${i + 1}" else rel)
                        .append(": unavailable or refused (path must name a bounded text file inside Nova's carried source library).\n")
                    continue
                }
                try {
                    val text = file.readText(Charsets.UTF_8)
                    evidence.append("Read-only source excerpt: ").append(rel).append('\n')
                        .append(redact(text).take(MAX_SOURCE_CHARS)).append('\n')
                } catch (e: Exception) {
                    evidence.append("Source excerpt ").append(rel).append(": read failed; ")
                        .append(redact(e.message ?: e.javaClass.simpleName).take(300)).append(".\n")
                }
            }
            if (paths.length() > MAX_SOURCE_FILES) {
                evidence.append("Only the first ").append(MAX_SOURCE_FILES)
                    .append(" source paths were read; the remainder were not opened.\n")
            }
        }

        val workPaths = args.optJSONArray("work_paths")
        if (workPaths != null) {
            val root = currentWorkshopDir(ctx)
            val count = minOf(workPaths.length(), MAX_SOURCE_FILES)
            if (root == null) {
                evidence.append("Source workshop excerpts unavailable: no current-build, marker-verified workshop copy stands; no work files were read.\n")
            } else if (count == 0) {
                evidence.append("No source workshop paths were named.\n")
            }
            for (i in 0 until count) {
                val rel = workPaths.optString(i, "").trim()
                val file = if (root == null) null else resolveSourceFile(root, rel)
                if (file == null) {
                    evidence.append("Source workshop excerpt ").append(if (rel.isBlank()) "#${i + 1}" else rel)
                        .append(": unavailable or refused (path must name a bounded text file inside the current source workshop).\n")
                    continue
                }
                try {
                    evidence.append("Read-only edited source workshop excerpt: ").append(rel).append('\n')
                        .append(redact(file.readText(Charsets.UTF_8)).take(MAX_SOURCE_CHARS)).append('\n')
                } catch (e: Exception) {
                    evidence.append("Source workshop excerpt ").append(rel).append(": read failed; ")
                        .append(redact(e.message ?: e.javaClass.simpleName).take(300)).append(".\n")
                }
            }
            if (workPaths.length() > MAX_SOURCE_FILES) {
                evidence.append("Only the first ").append(MAX_SOURCE_FILES)
                    .append(" source workshop paths were read; the remainder were not opened.\n")
            }
        }

        val evidenceText = redact(evidence.toString().take(MAX_EVIDENCE_CHARS))
        val prompt = buildString {
            append("Diagnose this reported problem using only the observed evidence below. Separate directly observed facts from hypotheses. ")
            append("For each hypothesis, cite the exact supplied file/path or log detail that supports it, explain how it could be disproved, and propose the smallest useful check. ")
            append("Do not invent source lines, tool output, device state, or test results. Name important missing evidence. Do not claim any fix, edit, build, test, or repair ran unless the evidence proves it.\n")
            append("Reported problem:\n").append(safeTask.ifBlank { "No additional problem text was supplied." })
            if (evidenceText.isNotBlank()) append("\n\nCollected evidence:\n").append(evidenceText)
        }
        return Collected(safeTask, evidenceText, prompt, exitCode, terminalState)
    }

    private fun redact(text: String): String = try { NovaSecrets.scan(text).redacted } catch (e: Exception) { text }
}
