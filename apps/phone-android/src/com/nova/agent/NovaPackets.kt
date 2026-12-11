package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

/**
 * NovaPackets — LD-4: snapshot packets for the irreversible
 * families (layered design §4: sends, connector writes,
 * purchases). The rule's one home is contracts/tool-contracts.md
 * ("Snapshot packets — sends, connector writes, purchases");
 * this file is its only implementation.
 *
 * A packet is NOT a snapshot and never wears its clothes: a
 * sent thing cannot be unsent, a removed bank cannot be
 * un-removed by her, and no payment executes in her code.
 * What a packet is: the record, filed BEFORE the act, of
 * exactly what is about to leave / change / be asked — so the
 * act can be answered for afterwards, and a recovery, where
 * one exists, is a named compensating action or the contract's
 * named inverse, never a "rollback".
 *
 * Three kinds, one store: `archive/packets/<packetId>.jsonl`,
 * append-only JSONL (the §11(d) canonical-path discipline —
 * the file name derives from the packet id only, never from
 * payload content). Line 1 is the mint line, written before
 * the transport can fire; later lines append the gate verdict
 * and the outcome. A line that does not parse, or a payload
 * whose recomputed SHA-256 no longer matches its mint line,
 * fails closed everywhere the packet is read.
 *
 *   - SEND packet: the exact outgoing payload, its
 *     recipients, its SHA-256, the gate verdict, and the
 *     draft/record id where one exists. Minted inside the
 *     send gate's wait; [transportAllowed] is the structural
 *     check the transport sites stand behind — no packet, no
 *     transport.
 *   - CONNECTOR-WRITE packet: the prior-state read, captured
 *     over the connector's own transport through its own read
 *     ops before the write lands, with the contract's inverse
 *     named where one exists and a compensating action where
 *     none does. No prior-state read, no write.
 *   - PURCHASE-INTENT record: merchant, amount, wallet
 *     surface, approval id and the provider's cancel/refund
 *     path, recorded before the owner is sent to the wallet
 *     surface (NovaAutoRun's RiskJudge purchase point). No
 *     tool of hers moves money; the record changes none of
 *     that.
 *
 * Audit joint: every guarded call opens ONE run through
 * LD-3's NovaAudit writer (carried byte-identical on this
 * base; at this lane's freeze rebase the frozen original
 * stands) and appends through `NovaAudit.append` only. The
 * packet id rides run payloads as `packet_id`; NO `snapshot`
 * event is minted and no `snapshot_id` is claimed — a packet
 * is not a state copy. No sandbox/egress claims either (LD-3's
 * settlement 5: her sends do not run in such a boundary).
 *
 * Fail-closed boundary (LD-3's, exactly): where no store is
 * loaded the app face is not running and nothing can be
 * written at all, so the guard passes unguarded; where a
 * store IS loaded and the packet cannot be filed, the act
 * does not proceed and the refusal names the missing packet.
 */
object NovaPackets {

    /** Prior-state body cap in the packet file (policy value;
     *  the hash always covers the FULL body). */
    const val PRIOR_STATE_CAP_CHARS: Int = 64 * 1024

    /** The cancel/refund path a purchase-intent record names,
     *  in product/wallet.md's standing words. */
    const val CANCEL_REFUND_PATH: String =
        "Nothing is charged by Nova — a payment only ever happens on the provider's own " +
            "surface, under the provider's own flow. Backing out of the provider's checkout " +
            "before confirming cancels it; once a purchase completes on the provider's " +
            "surface, any refund runs through that provider's own refund path."

    enum class Family { SEND, CONNECTOR_WRITE, PURCHASE }

    // ---------------- pure helpers ----------------

    fun sha256Hex(text: String): String = NovaSkills.sha256Hex(text)

    fun isoTs(ts: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ts))
    }

    private val counter = AtomicLong(0)

    fun newPacketId(nowMs: Long = System.currentTimeMillis()): String =
        "pkt-" + nowMs + "-" + counter.incrementAndGet()

    fun newApprovalId(nowMs: Long = System.currentTimeMillis()): String =
        "ask-pkt-" + nowMs + "-" + counter.incrementAndGet()

    /** The first money figure a text names ("$12.99",
     *  "12.99 USD", "25 dollars"), or null when it names none —
     *  the intent record then states the amount was not stated,
     *  never an invented figure. Pure. */
    fun amountIn(text: String): String? {
        val dollar = Regex("""\$\s?\d[\d,]*(\.\d{2})?""").find(text)
        if (dollar != null) return dollar.value.replace(" ", "")
        val suffixed = Regex("""\d[\d,]*(\.\d{2})?\s?(USD|dollars)""", RegexOption.IGNORE_CASE).find(text)
        if (suffixed != null) return suffixed.value
        return null
    }

    // ---------------- the classifier ----------------

    /**
     * LD-4's families, read from the tools' OWN censuses (never
     * a second list that can drift): GitHub's WRITE_OPS,
     * Spotify's Op.kind, Dropbox's Op.write, Zoom's
     * WRITE_OPERATIONS, Plaid scoped to item_remove exactly as
     * §4 names it, and the send actions of the mail / phone /
     * driven tools. Purchases are not a tool family (the
     * RiskJudge seam mints intents directly) and return null
     * here. Everything else — all reads, draft create/update/
     * delete, Plaid's link/refresh/webhook ops, the driving
     * connectors' publishing actions, LD-3's families — is
     * null: not an LD-4 family.
     */
    fun familyOf(tool: String, opOrAction: String): Family? = when (tool) {
        "email_send", "email_reply" -> Family.SEND
        "email_draft" -> if (opOrAction == "send") Family.SEND else null
        "sms" -> if (opOrAction == "send") Family.SEND else null
        "call_phone" -> if (opOrAction == "place") Family.SEND else null
        "messenger" -> if (opOrAction == "send") Family.SEND else null
        "instagram" -> if (opOrAction == "dm_send") Family.SEND else null
        "github" -> if (opOrAction in NovaToolGithub.WRITE_OPS) Family.CONNECTOR_WRITE else null
        "spotify" -> {
            val op = NovaToolSpotify.opNamed(opOrAction)
            if (op != null && op.kind == NovaToolSpotify.Kind.WRITE) Family.CONNECTOR_WRITE else null
        }
        "dropbox" -> {
            val op = NovaToolDropbox.Op.fromWire(opOrAction)
            if (op != null && op.write) Family.CONNECTOR_WRITE else null
        }
        "zoom" -> if (opOrAction in NovaToolZoom.WRITE_OPERATIONS) Family.CONNECTOR_WRITE else null
        "plaid" -> if (opOrAction == "item_remove") Family.CONNECTOR_WRITE else null
        else -> null
    }

    // ---------------- packet composition (pure) ----------------

    fun sendMintLine(
        packetId: String, runId: String, tool: String, channel: String,
        recipients: List<String>, payload: String, gateCap: String, draftId: String?
    ): JSONObject = JSONObject()
        .put("event", "packet_minted")
        .put("packet_id", packetId)
        .put("kind", "send")
        .put("tool", tool)
        .put("channel", channel)
        .put("minted_at", isoTs(System.currentTimeMillis()))
        .put("run_id", runId)
        .put("recipients", JSONArray(recipients))
        .put("payload", payload)
        .put("payload_sha256", sha256Hex(payload))
        .put("gate_cap", gateCap)
        .put("draft_id", draftId ?: JSONObject.NULL)

    fun connectorMintLine(
        packetId: String, runId: String, tool: String, op: String, target: String,
        priorBody: String, priorStatus: Int, inverse: String?, compensatingAction: String?
    ): JSONObject {
        val truncated = priorBody.length > PRIOR_STATE_CAP_CHARS
        val line = JSONObject()
            .put("event", "packet_minted")
            .put("packet_id", packetId)
            .put("kind", "connector_write")
            .put("tool", tool)
            .put("op", op)
            .put("minted_at", isoTs(System.currentTimeMillis()))
            .put("run_id", runId)
            .put("target", target)
            .put("prior_state", if (truncated) priorBody.substring(0, PRIOR_STATE_CAP_CHARS) else priorBody)
            .put("prior_state_sha256", sha256Hex(priorBody))
            .put("prior_state_status", priorStatus)
            .put("prior_truncated", truncated)
        // Exactly one of the two roads back is named, always.
        if (inverse != null) line.put("inverse", inverse)
        else line.put("compensating_action", compensatingAction ?: "")
        return line
    }

    fun purchaseMintLine(
        packetId: String, runId: String, approvalId: String,
        merchant: String, amount: String?, walletSurface: String
    ): JSONObject = JSONObject()
        .put("event", "packet_minted")
        .put("packet_id", packetId)
        .put("kind", "purchase_intent")
        .put("minted_at", isoTs(System.currentTimeMillis()))
        .put("run_id", runId)
        .put("merchant", merchant)
        .put("amount", amount ?: "not stated at this point")
        .put("amount_stated", amount != null)
        .put("wallet_surface", walletSurface)
        .put("approval_id", approvalId)
        .put("gate_cap", "purchases")
        .put("cancel_refund_path", CANCEL_REFUND_PATH)

    fun verdictLine(verdict: String): JSONObject = JSONObject()
        .put("event", "gate_verdict")
        .put("verdict", verdict)
        .put("ts", isoTs(System.currentTimeMillis()))

    fun outcomeLine(fired: Boolean, ok: Boolean, resultText: String?, compensatingAction: String?): JSONObject {
        val line = JSONObject()
            .put("event", "transport_outcome")
            .put("fired", fired)
            .put("ok", ok)
            .put("ts", isoTs(System.currentTimeMillis()))
        if (resultText != null) {
            line.put("result_first_line", resultText.lineSequence().firstOrNull { it.isNotBlank() } ?: "")
            line.put("result_sha256", sha256Hex(resultText))
        }
        if (compensatingAction != null) line.put("compensating_action", compensatingAction)
        return line
    }

    // ---------------- the fold (pure) ----------------

    /** A packet file folded from its lines. Any unparseable
     *  line folds to null — fail closed, never a partial read. */
    data class PacketView(
        val packetId: String,
        val kind: String,
        val runId: String,
        val mint: JSONObject,
        val verdict: String?,
        val settled: Boolean,
        val payloadIntact: Boolean?,
        val priorIntact: Boolean?
    )

    fun foldPacket(lines: List<String>): PacketView? {
        if (lines.isEmpty()) return null
        var mint: JSONObject? = null
        var verdict: String? = null
        var settled = false
        for (raw in lines) {
            if (raw.isBlank()) continue
            val o = try {
                JSONObject(raw)
            } catch (e: Exception) {
                return null
            }
            when (o.optString("event", "")) {
                "packet_minted" -> {
                    if (mint != null) return null // a second mint is a tamper shape
                    mint = o
                }
                "gate_verdict" -> verdict = o.optString("verdict", "")
                "transport_outcome" -> settled = true
            }
        }
        val m = mint ?: return null
        val kind = m.optString("kind", "")
        val payloadIntact = if (kind == "send") {
            val p = m.optString("payload", "")
            m.has("payload") && sha256Hex(p) == m.optString("payload_sha256", "")
        } else null
        val priorIntact = if (kind == "connector_write") {
            if (m.optBoolean("prior_truncated", false)) null // the full-body hash is evidence, not re-verifiable from the capped file
            else sha256Hex(m.optString("prior_state", "")) == m.optString("prior_state_sha256", "")
        } else null
        return PacketView(
            packetId = m.optString("packet_id", ""),
            kind = kind,
            runId = m.optString("run_id", ""),
            mint = m,
            verdict = verdict,
            settled = settled,
            payloadIntact = payloadIntact,
            priorIntact = priorIntact
        )
    }

    /** No packet, no transport: the mint stands, the payload
     *  re-verifies, an ALLOW verdict stands, and no outcome
     *  stands yet. Anything else — false. */
    fun transportAllowed(view: PacketView?): Boolean =
        view != null && view.kind == "send" && view.payloadIntact == true &&
            view.verdict == "ALLOW" && !view.settled

    /** A connector write may land only over a captured,
     *  untampered prior state that has not already settled. */
    fun writeAllowed(view: PacketView?): Boolean =
        view != null && view.kind == "connector_write" && view.priorIntact != false && !view.settled

    // ---------------- the store (dir-based) ----------------

    fun packetFile(storeDir: File, packetId: String): File =
        File(NovaArchive.packetsDir(storeDir), "$packetId.jsonl")

    private fun validPacketId(id: String): Boolean =
        id.isNotEmpty() && !id.contains('/') && !id.contains('\\') && !id.contains("..")

    /** Write the mint line. Refuses (false) when the id is
     *  malformed or a packet already stands under it — a mint
     *  never overwrites. */
    @Synchronized
    fun writeMint(storeDir: File, line: JSONObject): Boolean {
        val id = line.optString("packet_id", "")
        if (!validPacketId(id)) return false
        return try {
            val f = packetFile(storeDir, id)
            if (f.exists()) return false
            f.parentFile?.mkdirs()
            FileOutputStream(f, false).use { out ->
                out.write((line.toString() + "\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Append one complete line (verdict / outcome). A crash
     *  leaves a complete last line or a visibly corrupt one —
     *  and a corrupt line folds the packet to null (closed). */
    @Synchronized
    fun appendLine(storeDir: File, packetId: String, line: JSONObject): Boolean {
        if (!validPacketId(packetId)) return false
        return try {
            val f = packetFile(storeDir, packetId)
            if (!f.isFile) return false
            FileOutputStream(f, true).use { out ->
                out.write((line.toString() + "\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun readPacket(storeDir: File, packetId: String): PacketView? {
        if (!validPacketId(packetId)) return null
        val f = packetFile(storeDir, packetId)
        if (!f.isFile) return null
        val lines = try {
            f.readLines(Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        return foldPacket(lines)
    }

    // ---------------- the live seam ----------------

    /** The guard a guarded call carries: its packet, its audit
     *  run, and the facts the settle needs. */
    class Guard(
        val storeDir: File,
        val run: NovaAudit.Run,
        val packetId: String,
        val toolName: String,
        val targetKind: String,
        val targetName: String
    ) {
        /** Purchase intents only: the ask id the gate ask
         *  carries, minted with the record. */
        var approvalId: String = ""
    }

    sealed class Begin {
        /** No store loaded — the app face is not running;
         *  nothing can be written at all (LD-3's boundary). */
        object Unguarded : Begin()

        /** A store stands and the packet could not be filed —
         *  the act does not proceed. */
        object Failed : Begin()

        data class Ready(val guard: Guard) : Begin()
    }

    private val lastPacketId = ThreadLocal<String>()

    /** The tool-record header suffix for the calling thread's
     *  last settled packet: " pkt=<id>". Empty for unguarded
     *  calls — their headers stay byte-identical. Read and
     *  cleared by NovaToolRecord's capture, in NovaAudit
     *  .recordHeaderSuffix's idiom. */
    fun recordHeaderSuffix(): String {
        val id = lastPacketId.get() ?: return ""
        lastPacketId.remove()
        return " pkt=$id"
    }

    /** Fixture/test seam: clear any bound packet id. */
    fun clearRecordId() {
        lastPacketId.remove()
    }

    fun loadedStoreDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    private fun target(toolName: String): JSONObject =
        JSONObject().put("kind", "tool").put("name", toolName)

    private fun targetOf(guard: Guard): JSONObject =
        JSONObject().put("kind", guard.targetKind).put("name", guard.targetName)

    private fun auditStart(guard: Guard) {
        NovaAudit.append(
            guard.run, "run", "start", "ok",
            JSONObject()
                .put("event", "run.start")
                .put("target", targetOf(guard))
                .put("kind", guard.run.kind)
                .put("packet_id", guard.packetId)
        )
    }

    private fun auditEnd(guard: Guard, landed: Boolean, errorCode: String?, errorMessage: String?) {
        val end = JSONObject()
            .put("event", "run.end")
            .put("target", targetOf(guard))
            .put("packet_id", guard.packetId)
            .put("exit_code", if (landed) 0 else 1)
            .put("output_verified", landed)
        if (!landed) {
            end.put(
                "error", JSONObject()
                    .put("code", errorCode ?: "not-landed")
                    .put("message", errorMessage ?: "The guarded call did not land.")
            )
        }
        if (guard.run.gateIncomplete) end.put("gate_incomplete", true)
        NovaAudit.append(guard.run, "run", "end", if (landed) "ok" else "failed", end)
    }

    // ---- sends ----

    /**
     * Mint a send packet inside the gate's wait: opens the
     * audit run, files the mint line (payload, recipients,
     * hash, draft id), and records the mint event. The caller
     * then takes the gate verdict, records it with
     * [recordSendVerdict], checks [transportAllowed] on the
     * guard, fires the transport, and settles with
     * [settleSend] on EVERY exit road.
     */
    fun beginSend(
        storeDir: File?,
        toolName: String,
        channel: String,
        recipients: List<String>,
        payload: String,
        gateCap: String,
        draftId: String?
    ): Begin {
        val dir = storeDir ?: return Begin.Unguarded
        val packetId = newPacketId()
        val run = NovaAudit.beginRun(dir, "tool:$toolName")
        val guard = Guard(dir, run, packetId, toolName, "tool", toolName)
        val mint = sendMintLine(packetId, run.runId, toolName, channel, recipients, payload, gateCap, draftId)
        if (!writeMint(dir, mint)) return Begin.Failed
        auditStart(guard)
        NovaAudit.append(
            run, "run", "validate", "ok",
            JSONObject()
                .put("event", "send.packet-minted")
                .put("target", target(toolName))
                .put("packet_id", packetId)
                .put("payload_sha256", mint.optString("payload_sha256", ""))
                .put("recipients", JSONArray(recipients))
                .put("gate_cap", gateCap)
                .put("draft_id", draftId ?: JSONObject.NULL)
        )
        return Begin.Ready(guard)
    }

    /** Record the gate's answer in the packet, still before
     *  any transport. */
    fun recordSendVerdict(guard: Guard, verdict: NovaGate.Verdict) {
        appendLine(guard.storeDir, guard.packetId, verdictLine(verdict.name))
    }

    /** The structural check the transport sites stand behind:
     *  re-reads and re-folds the packet file fresh. */
    fun transportAllowed(guard: Guard): Boolean =
        transportAllowed(readPacket(guard.storeDir, guard.packetId))

    /**
     * Settle a send on every exit road: the outcome line joins
     * the packet, the audit run records the outcome and ends,
     * and the packet id binds to the thread for the tool
     * record's header. [fired] is true only when the transport
     * actually fired; [compensatingAction] names the family's
     * road back where one exists (a send has no rollback).
     */
    fun settleSend(
        guard: Guard,
        verdict: NovaGate.Verdict,
        fired: Boolean,
        ok: Boolean,
        resultText: String?,
        compensatingAction: String?
    ) {
        appendLine(
            guard.storeDir, guard.packetId,
            outcomeLine(fired, ok, resultText, compensatingAction)
        )
        if (fired) {
            NovaAudit.append(
                guard.run, "run", "execute", if (ok) "ok" else "failed",
                JSONObject()
                    .put("event", "send.transport")
                    .put("target", target(guard.toolName))
                    .put("packet_id", guard.packetId)
            )
        }
        val record = JSONObject()
            .put("event", "send.outcome")
            .put("target", target(guard.toolName))
            .put("packet_id", guard.packetId)
            .put("gate_verdict", verdict.name)
            .put("fired", fired)
            .put("ok", ok)
        if (compensatingAction != null) record.put("compensating_action", compensatingAction)
        NovaAudit.append(guard.run, "run", "record", if (ok) "ok" else "failed", record)
        auditEnd(
            guard, landed = fired && ok,
            errorCode = if (fired) "transport-failed" else "not-fired",
            errorMessage = if (fired) "The transport fired and did not complete cleanly."
            else "The send did not fire (gate verdict ${verdict.name} or the packet check)."
        )
        lastPacketId.set(guard.packetId)
    }

    // ---- connector writes ----

    /** A prior-state read, performed by the tool over its own
     *  transport through its own read ops: the raw response
     *  body and its HTTP status. A null PriorRead (passed as a
     *  null [prior] below) means the read could not be
     *  performed at all — the write then cannot land. */
    data class PriorRead(val body: String, val status: Int)

    /**
     * Capture a connector write's prior state into a packet:
     * files the mint line and records the capture event. The
     * caller performs the read FIRST and passes its result;
     * [prior] null refuses (Begin.Failed) — no prior-state
     * read, no write. Exactly one of [inverse] /
     * [compensatingAction] is named (the per-op tables in the
     * tools decide which).
     */
    fun beginConnectorWrite(
        storeDir: File?,
        toolName: String,
        op: String,
        targetDesc: String,
        prior: PriorRead?,
        inverse: String?,
        compensatingAction: String?
    ): Begin {
        val dir = storeDir ?: return Begin.Unguarded
        if (prior == null) return Begin.Failed
        val packetId = newPacketId()
        val run = NovaAudit.beginRun(dir, "tool:$toolName")
        val guard = Guard(dir, run, packetId, toolName, "tool", toolName)
        val mint = connectorMintLine(
            packetId, run.runId, toolName, op, targetDesc,
            prior.body, prior.status, inverse, compensatingAction
        )
        if (!writeMint(dir, mint)) return Begin.Failed
        auditStart(guard)
        val ev = JSONObject()
            .put("event", "connector.prior-state-captured")
            .put("target", target(toolName))
            .put("packet_id", packetId)
            .put("op", op)
            .put("prior_state_sha256", mint.optString("prior_state_sha256", ""))
            .put("prior_state_status", prior.status)
        if (inverse != null) ev.put("inverse", inverse)
        else ev.put("compensating_action", compensatingAction ?: "")
        NovaAudit.append(run, "run", "validate", "ok", ev)
        return Begin.Ready(guard)
    }

    fun writeAllowed(guard: Guard): Boolean =
        writeAllowed(readPacket(guard.storeDir, guard.packetId))

    /** Settle a connector write on every exit road, in
     *  [settleSend]'s shape. */
    fun settleConnectorWrite(guard: Guard, fired: Boolean, ok: Boolean, resultText: String?) {
        appendLine(
            guard.storeDir, guard.packetId,
            outcomeLine(fired, ok, resultText, null)
        )
        if (fired) {
            NovaAudit.append(
                guard.run, "run", "execute", if (ok) "ok" else "failed",
                JSONObject()
                    .put("event", "connector.write")
                    .put("target", target(guard.toolName))
                    .put("packet_id", guard.packetId)
            )
        }
        NovaAudit.append(
            guard.run, "run", "record", if (ok) "ok" else "failed",
            JSONObject()
                .put("event", "connector.outcome")
                .put("target", target(guard.toolName))
                .put("packet_id", guard.packetId)
                .put("fired", fired)
                .put("ok", ok)
        )
        auditEnd(
            guard, landed = fired && ok,
            errorCode = if (fired) "write-failed" else "not-fired",
            errorMessage = if (fired) "The write fired and did not complete cleanly."
            else "The write did not fire (the packet check)."
        )
        lastPacketId.set(guard.packetId)
    }

    // ---- purchases ----

    /**
     * Record a purchase intent BEFORE the owner is sent to the
     * wallet surface: files the intent (merchant, amount,
     * surface, the approval id the purchases ask will carry,
     * the cancel/refund path) and records it in the audit run.
     * The caller then takes the gate with
     * `awaitApproval("purchases", label, guard.approvalId)` and
     * closes with [recordPurchaseVerdict].
     */
    fun beginPurchaseIntent(
        storeDir: File?,
        merchant: String,
        amountText: String?,
        walletSurface: String
    ): Begin {
        val dir = storeDir ?: return Begin.Unguarded
        val packetId = newPacketId()
        val approvalId = newApprovalId()
        val run = NovaAudit.beginRun(dir, "purchase:$walletSurface")
        val guard = Guard(dir, run, packetId, "purchase", "record", walletSurface)
        guard.approvalId = approvalId
        val mint = purchaseMintLine(packetId, run.runId, approvalId, merchant, amountText, walletSurface)
        if (!writeMint(dir, mint)) return Begin.Failed
        auditStart(guard)
        NovaAudit.append(
            run, "run", "validate", "ok",
            JSONObject()
                .put("event", "purchase.intent-recorded")
                .put("target", JSONObject().put("kind", "record").put("name", walletSurface))
                .put("packet_id", packetId)
                .put("approval_id", approvalId)
                .put("merchant", merchant)
                .put("amount", mint.optString("amount", ""))
                .put("cancel_refund_path", CANCEL_REFUND_PATH)
        )
        return Begin.Ready(guard)
    }

    /** Close a purchase intent with the gate's verdict. The
     *  record ends here: what happens on the provider's own
     *  surface is the provider's record, not hers. */
    fun recordPurchaseVerdict(guard: Guard, verdict: NovaGate.Verdict) {
        appendLine(guard.storeDir, guard.packetId, verdictLine(verdict.name))
        NovaAudit.append(
            guard.run, "run", "record", if (verdict == NovaGate.Verdict.ALLOW) "ok" else "blocked",
            JSONObject()
                .put("event", "purchase.verdict")
                .put("target", JSONObject().put("kind", "record").put("name", guard.targetName))
                .put("packet_id", guard.packetId)
                .put("approval_id", guard.approvalId)
                .put("gate_verdict", verdict.name)
        )
        auditEnd(
            guard, landed = verdict == NovaGate.Verdict.ALLOW,
            errorCode = "gate-" + verdict.name.lowercase(),
            errorMessage = "The purchases gate answered ${verdict.name}; the action did not proceed."
        )
    }
}
