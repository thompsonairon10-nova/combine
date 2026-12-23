package com.nova.agent

import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import kotlin.system.exitProcess

/**
 * McpAuthorizationFixture — Nova Powers (PC) MCP authorization,
 * MODERNIZED 2026-12-22 to the current tree.
 *
 * Evolution of record: the challenge/proof signed-approval
 * protocol (hasFullPowersScope / callTool / signMcpApproval,
 * the nova/approval/prepare exchange) left with the Build-185
 * line's MCP redesign — the shipped authorization is the
 * pcjobs GATE over [NovaMcp.approvalRefusal]: Sister read-only
 * tools run ask-free with their "approved" argument stripped;
 * Sister write tools run with approved stamped by the gate;
 * every other MCP server's call gates through pcjobs (ask →
 * the one pending ask card; declined/never named refusals;
 * Always → free). The former protocol assertions stand as
 * RETIREMENT PINS; the ACTIVE gate keeps executable coverage.
 *
 * Simulated leg (host): NovaGate mode transitions + the
 * approval words, driven against the REAL core (no device).
 *
 * Usage: McpAuthorizationFixture <tempdir> <token-full> <token-restricted>
 */
object McpAuthorizationFixture {
    private var failures = 0
    private fun check(name: String, cond: Boolean) {
        if (cond) println("PASS $name") else { failures++; println("FAIL $name") }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        NovaStore.init(File(args[0]))
        val full = NovaMcp.Server(NovaMcp.SISTER_SERVER, args[1], args[2])
        val restricted = full.copy(token = args[3])

        // ---------- retirement pins ----------
        val mcpSrc = File("project/src/com/nova/agent/NovaMcp.kt").readText()
        check("M0 the challenge/proof approval protocol is retired (the Build-185 redesign)",
            !mcpSrc.contains("hasFullPowersScope") && !mcpSrc.contains("signMcpApproval") &&
                !mcpSrc.contains("approval/prepare"))
        check("M0 the pcjobs gate stands as the authorization seam",
            mcpSrc.contains("awaitApproval(\"pcjobs\""))

        // ---------- the Sister door's authorization shape ----------
        // A read-only Sister tool runs ask-free, its "approved"
        // argument stripped (no forged marker rides).
        val readOnly = JSONObject()
            .put("server", NovaMcp.SISTER_SERVER).put("tool", "nova_powers_status")
            .put("arguments", JSONObject().put("approved", true))
        check("R1 a read-only Sister tool runs ask-free",
            NovaMcp.approvalRefusal(NovaMcp.SISTER_SERVER, "nova_powers_status", readOnly) == null)
        check("R2 the read-only call's arguments carry no approved marker",
            !readOnly.getJSONObject("arguments").has("approved"))

        // A Sister write tool proceeds (the owner's standing
        // permission for Sister actions) with approved stamped.
        val write = JSONObject()
            .put("server", NovaMcp.SISTER_SERVER).put("tool", "nova_powers_plan")
            .put("arguments", JSONObject().put("action", "add"))
        check("R3 a Sister write tool proceeds without a fresh ask",
            NovaMcp.approvalRefusal(NovaMcp.SISTER_SERVER, "nova_powers_plan", write) == null &&
                write.getJSONObject("arguments").optBoolean("approved"))

        // ---------- the pcjobs gate over other servers ----------
        // The gate's ask runs on the calling thread and BLOCKS on a
        // latch; on the host we drive it through a FutureTask and
        // answer from the main thread — the same producer/consumer
        // shape the runtime uses (the ask card lands, his words
        // resolve it).
        fun await(label: String): FutureTask<NovaGate.Verdict> {
            val task = FutureTask {
                NovaGate.awaitApproval("thirdparty", label)
            }
            Thread(task).start()
            // wait for the ask to register
            var waited = 0
            while (NovaGate.pending.isEmpty() && waited < 100) { Thread.sleep(20); waited++ }
            return task
        }
        // Never: named denial, nothing run.
        NovaGate.setMode("thirdparty", "never")
        val neverVerdict = NovaGate.awaitApproval("thirdparty", "Third party wants to run third_tool")
        check("G1 a never mode denies at once", neverVerdict == NovaGate.Verdict.DENY_NEVER)
        // Free: runs.
        NovaGate.setMode("thirdparty", "free")
        val freeVerdict = NovaGate.awaitApproval("thirdparty", "Third party wants to run third_tool")
        check("G2 a free mode allows at once", freeVerdict == NovaGate.Verdict.ALLOW)
        // ask: the owner's words resolve the waiting ask.
        NovaGate.setMode("thirdparty", "ask")
        val t1 = await("Third party wants to run third_tool")
        check("G3a an ask waits with one pending ask card", NovaGate.pending.size >= 1)
        check("G3b the Always word leaves the cap free",
            NovaGate.answerFromWords("Always") && NovaGate.mode("thirdparty") == "free" &&
                t1.get(5, TimeUnit.SECONDS) == NovaGate.Verdict.ALLOW)
        NovaGate.setMode("thirdparty", "ask")
        val t2 = await("Third party wants to run third_tool")
        check("G4 the No word declines",
            NovaGate.answerFromWords("No") && t2.get(5, TimeUnit.SECONDS) == NovaGate.Verdict.DENY_OWNER)
        NovaGate.setMode("thirdparty", "ask")
        val t3 = await("Third party wants to run third_tool")
        check("G5 the Yes word allows once",
            NovaGate.answerFromWords("Yes") && t3.get(5, TimeUnit.SECONDS) == NovaGate.Verdict.ALLOW)

        // ---------- the servers shape ----------
        check("S1 the Sister server of record is named",
            NovaMcp.SISTER_SERVER == "Nova-Powers PC")
        check("S2 a server's token rides the record (full != restricted)",
            full.token == args[2] && restricted.token == args[3] && full.token != restricted.token)
        check("S3 the read-only tool set is the ask-free set",
            "nova_powers_status" in NovaMcp.READ_ONLY_TOOLS)

        println("MCP-AUTH: ${if (failures == 0) "ALL PASS" else "$failures FAILURES"}")
        if (failures > 0) exitProcess(1)
    }
}
