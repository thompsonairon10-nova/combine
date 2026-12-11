package com.nova.agent

import org.json.JSONObject

/**
 * NovaConnectorToolKit — vc206 (Section C): the shared run
 * discipline for the new connector tools, in the platform's
 * shipped form (NovaToolGithub's discipline, generalised):
 *
 *  1. FIRST the door: not CONNECTED →
 *     NovaConnectorTools.notConnectedRefusal, with ZERO
 *     network calls — before the gate, before anything.
 *  2. Every write gates NovaGate.awaitApproval under the
 *     connector's own capability BEFORE any HTTP.
 *  3. Calls ride ConnectorHttp with the door's live
 *     credential; a 401 re-verifies ONCE through the door
 *     and retries once with the fresh credential — a failed
 *     call is never retried blind beyond that.
 *  4. Results are compact plain text; an operation failure
 *     is "<Name> operation failed — …", never dressed as
 *     success.
 *
 * Each tool file owns its operation census (READ_OPS /
 * WRITE_OPS), its description and its execute() mapping;
 * this kit owns the discipline around them. NO money
 * movement exists in any tool on this road.
 */
object NovaConnectorToolKit {

    /** The api a tool's execute() rides: (method, url,
     *  body, extraHeaders) → (HTTP code, body). Carries the
     *  credential and the one-401-reverify-retry. */
    fun interface Api {
        fun call(method: String, url: String, body: String?, headers: Map<String, String>): Pair<Int, String>
    }

    data class ToolSpec(
        val id: String,
        val name: String,
        val readOps: List<String>,
        val writeOps: List<String>,
        val connected: () -> Boolean,
        val token: () -> String?,
        val reverify: () -> Boolean,
        val execute: (op: String, args: JSONObject, api: Api) -> String
    )

    fun allOps(spec: ToolSpec): List<String> = spec.readOps + spec.writeOps

    fun isWrite(spec: ToolSpec, op: String): Boolean = op in spec.writeOps

    /** The pure cap table: every write op gates under the
     *  connector's own capability; reads gate under nothing. */
    fun capFor(spec: ToolSpec, op: String): String? = if (isWrite(spec, op)) spec.id else null

    fun run(spec: ToolSpec, args: JSONObject): String {
        val op = args.optString("operation", "").trim()
        if (op !in allOps(spec)) {
            return "Unknown ${spec.id} operation — use one of: ${allOps(spec).joinToString(", ")}."
        }
        if (!spec.connected()) {
            return NovaConnectorTools.notConnectedRefusal(spec.id)
        }
        if (isWrite(spec, op)) {
            val verdict = try {
                NovaGate.awaitApproval(spec.id, "${spec.name}: $op")
            } catch (e: Exception) {
                NovaGate.Verdict.GATE_ERROR
            }
            if (verdict != NovaGate.Verdict.ALLOW) {
                return "${spec.name} change not made — ${NovaGate.refusalText(verdict, spec.name)}."
            }
        }
        var token = spec.token() ?: return NovaConnectorTools.notConnectedRefusal(spec.id)
        var retried = false
        val api = Api { method, url, body, headers ->
            var r = ConnectorHttp.request(method, url, body, token, headers)
            if (r.first == 401 && !retried) {
                retried = true
                if (spec.reverify()) {
                    token = spec.token() ?: token
                    r = ConnectorHttp.request(method, url, body, token, headers)
                }
            }
            r
        }
        return try {
            spec.execute(op, args, api)
        } catch (e: Exception) {
            "${spec.name} operation failed — ${e.message ?: e.javaClass.simpleName}."
        }
    }

    /** A failed HTTP answer as the tool's plain line. */
    fun httpFailure(name: String, code: Int, body: String): String {
        val msg = NovaOAuthDoorEngine.providerMessage(body)
        return if (msg.isNotEmpty()) "$name operation failed — HTTP $code: $msg"
        else "$name operation failed — HTTP $code."
    }

    /** Cap a result body for the chat, the cut named. */
    fun cap(text: String, limit: Int = 6_000): String =
        if (text.length <= limit) text
        else text.substring(0, limit) + "\n… [cut at $limit of ${text.length} characters]"
}
