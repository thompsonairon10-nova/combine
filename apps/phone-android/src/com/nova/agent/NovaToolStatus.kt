package com.nova.agent

/**
 * NovaToolStatus — structured execution-state reader for tool results.
 *
 * The PC's run_command / debug_run / verify results (reached here as JSON text
 * through Nova-Powers / MCP) carry a structured state:
 *
 *   { "ok": false, "status": "TIMEOUT" | "SUCCESS" | "FAILED" | "CANCELLED" |
 *     "RUNNING" | "UNKNOWN", "exitCode": <int|null>, "timedOut": <bool>,
 *     "cancelled": <bool>, "executionId": "exec-…", "summary": "…", … }
 *
 * The process outcome is the source of truth: an individual TAP "ok 9" line,
 * the word "failed:" inside stdout, or any other output text must NEVER decide
 * success or failure. NovaPhone reads the structured state first; only plain
 * (non-JSON) phone-tool results fall back to the wording-based checks.
 *
 * Pure Kotlin, no Android dependencies. Top-level fields are matched only when
 * unescaped (anchored to line start / after ',' or '{'), so text embedded in
 * the JSON "stdout"/"stderr" strings can never be mistaken for the envelope.
 */
object NovaToolStatus {

    enum class State { RUNNING, SUCCESS, FAILED, TIMEOUT, CANCELLED, UNKNOWN }

    data class Reading(val state: State, val exitCode: Int?, val executionId: String?)

    private const val STATES = "RUNNING|SUCCESS|FAILED|TIMEOUT|CANCELLED|UNKNOWN"

    private val STATUS_RE = Regex(
        "(?:^|[,{])\\s*\"status\"\\s*:\\s*\"($STATES)\"",
        RegexOption.MULTILINE
    )
    private val EXIT_RE = Regex(
        "(?:^|[,{])\\s*\"exitCode\"\\s*:\\s*(-?\\d+|null)",
        RegexOption.MULTILINE
    )
    private val ID_RE = Regex(
        "(?:^|[,{])\\s*\"executionId\"\\s*:\\s*\"([^\"]{1,80})\"",
        RegexOption.MULTILINE
    )

    /** Read the structured execution state carried by a JSON tool result, or
     *  null for ordinary text results (non-command tools), leaving their
     *  existing wording checks in charge. */
    fun read(resultText: String): Reading? {
        val t = resultText.trimStart()
        if (!t.startsWith("{")) return null
        val m = STATUS_RE.find(t) ?: return null
        val state = runCatching { State.valueOf(m.groupValues[1]) }.getOrDefault(State.UNKNOWN)
        val exit = EXIT_RE.find(t)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val id = ID_RE.find(t)?.groupValues?.getOrNull(1)
        return Reading(state, exit, id)
    }

    /** True when the structured state says the command is in flight or was
     *  cancelled — both are neutral: neither a success nor a genuine failure
     *  to be counted by the loop harness / retry controller. */
    fun isNeutral(resultText: String): Boolean =
        read(resultText)?.state?.let { it == State.RUNNING || it == State.CANCELLED } == true
}
