package com.nova.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * NovaPhoneTools — vc86 (W3): the first-class phone tools for the
 * surfaces Nova's brain previously could not reach AS TOOLS.
 *
 * Before vc86 these capabilities existed only as exact-phrasing
 * chat doors (NovaChatDoors.phoneCommand) or bridge methods no
 * tool offered: reading texts, the device calendar, the captured
 * notification record, the connectivity toggles' state, the
 * installed-app list, and files/photos on the phone. This file
 * gives each surface the shipped tool shape — schema builders
 * (toolOa<Name> / toolG<Name>, mirroring
 * NovaChatDoors.toolOaBatch/toolGBatch and toolOaGoogle/
 * toolGGoogle) plus a run<Name>Tool executor (mirroring
 * NovaChatDoors.runGoogleTool) — so the coordinator can wire
 * them into NovaBrains' provider arrays and NovaChat's
 * executeTool dispatch exactly like google_workspace.
 *
 * Discipline, inherited from the siblings:
 *  - every executor narrates a NovaSteps step and settles it
 *    from the honest outcome;
 *  - results are honest strings: a named failure (a missing
 *    permission NAMES the permission), never a fake success;
 *  - speaking as the owner (SMS send, call place, notification
 *    reply) goes through NovaGate cap "callsTexts" / "messages"
 *    first, exactly as the chat doors gate them;
 *  - no new NovaBridge methods: everything rides the bridge's
 *    EXISTING methods via NovaBridgeHost.bridge, the listener's
 *    existing statics, or direct ContentResolver / PackageManager
 *    / MediaStore reads mirroring NovaBridge's own patterns.
 *
 * The pure helpers (SMS thread grouping, address matching,
 * calendar window math, notification filtering, toggle-kind
 * normalisation, scoped-path check, list formatting) carry no
 * Android state and are host-provable — see
 * tests/fixtures/Vc86PhoneToolsFixture.kt.
 */
object NovaPhoneTools {

    // ---------- shared plumbing ----------

    /** One leg's outcome: [ok] settles the step, [text] is the
     *  tool result handed back to the brain verbatim. */
    private data class LegResult(
        val ok: Boolean, val text: String,
        /** vc216 §STEPS-INFORMATION: the family payload the
         *  leg composed for its step (device_files legs); the
         *  runner's generic fill covers every other leg. */
        val payload: NovaStepPayload.Payload? = null
    )

    private fun bridge(): NovaBridge? = try {
        NovaBridgeHost.bridge
    } catch (t: Throwable) {
        null
    }

    private fun ctxOrNull(): Context? = try {
        NovaChat.appCtx
    } catch (t: Throwable) {
        null
    }

    private fun hasPerm(ctx: Context, perm: String): Boolean = try {
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    /**
     * Ask Android for [perm] through the shipped per-feature
     * request path (the live activity's requestPermissions —
     * the same door NovaConnectors' Grant rows and NovaBridge's
     * ask() use). Best-effort: with no live activity nothing is
     * dispatched and the caller's result text names the Settings
     * route instead. Never claims a prompt appeared.
     */
    private fun requestPerm(perm: String) {
        try {
            NovaMainActivity.current?.requestPermissions(arrayOf(perm), 7791)
        } catch (t: Throwable) {
            // The result text names the Settings route regardless.
        }
    }

    /**
     * The missing-grant result for [perm], or null when it is
     * granted. Triggering the runtime request is a side effect
     * of the check, per the vc86 charter: a tool that lacks a
     * grant asks for it AND names it plainly in the same result.
     */
    private fun missingPerm(ctx: Context, perm: String, friendly: String): String? {
        if (hasPerm(ctx, perm)) return null
        // vc206 (B1): the helper-grant branch (vc114 R7) that
        // once stood here is REMOVED with the helper whole —
        // the runtime ask below is the road.
        requestPerm(perm)
        return "Not done: the $friendly permission ($perm) is not granted to Nova. " +
            "I asked Android for it — grant it in the prompt, or in Settings › Apps › Nova › Permissions, then ask again."
    }

    /** Gate [cap] for speaking/acting as the owner; null = allowed. */
    private fun gateRefusal(cap: String, capLabel: String, label: String): String? {
        val v = try {
            NovaGate.awaitApproval(cap, label)
        } catch (t: Throwable) {
            return "Not done: the approvals gate could not be read on this phone, so nothing was sent."
        }
        return if (v == NovaGate.Verdict.ALLOW) null
        else "Not done — ${NovaGate.refusalText(v, capLabel)}."
    }

    private fun noBridge(tool: String): LegResult {
        // BUILD 95: the bridge-not-ready wall records its
        // hit on its own blocker through the program seam.
        NovaBlockerLog.programHit(
            "hands-bridge-down", "phone tools · $tool", "the phone bridge is not ready",
            "run the $tool tool", "the tool did not run"
        )
        return LegResult(false, "Not done: the phone bridge is not ready, so the $tool tool cannot run right now.")
    }

    private fun noCtx(tool: String): LegResult =
        LegResult(false, "Not done: Nova's Android context is not available (the app face is not running), so the $tool tool cannot run right now.")

    /** Run one tool call: emit + settle its step, never throw. */
    private fun runTool(icon: String, title: String, detail: String, tell: String, doing: String = "", leg: () -> LegResult): String {
        val step = try {
            NovaSteps.emit("tool", icon, title, detail, tell = tell, doing = doing)
        } catch (t: Throwable) {
            null
        }
        // vc238 §DEEP-PARTS (build 146): every call site of
        // this seam passes the call's own named object as
        // [detail] (the address, target, query, title,
        // path, name or kind the tool itself defines) —
        // stamp it as the step's target, so the record
        // names what the call acted on.
        if (detail.isNotEmpty()) {
            try { step?.target = detail } catch (t: Throwable) { }
        }
        val r = try {
            leg()
        } catch (t: Throwable) {
            LegResult(false, "Not done: the tool failed on this phone (${t.message ?: t.javaClass.simpleName}). Nothing was claimed done.")
        }
        try {
            if (r.ok) {
                step?.done()
                // vc216 §STEPS-INFORMATION: the success settle
                // fills the step — the leg's family payload
                // where it composed one, else the generic
                // findings line (one seam; the whole phone
                // surface inherits).
                if (step != null) {
                    if (r.payload != null) NovaStepPayload.fillStep(step, r.payload)
                    else NovaStepPayload.fillFound(step, NovaStepPayload.foundOf(r.text))
                }
            } else {
                step?.fail(r.text.take(140))
            }
        } catch (t: Throwable) {
            // A broken step sink never breaks the tool result.
        }
        return r.text
    }

    /** Resolve a name-or-number through the bridge's existing
     *  resolver. Returns the number, or null with [err] set to
     *  the honest failure text (the door's own wording). */
    private fun resolveNumber(b: NovaBridge, target: String, err: (String) -> Unit): String? {
        val resolved = b.resolveNumber(target)
        return when {
            resolved.startsWith("AMBIGUOUS") -> {
                err("More than one contact matches “$target”: ${resolved.removePrefix("AMBIGUOUS").trim()} — name the full contact and I will use that one.")
                null
            }
            resolved.startsWith("BLOCKED") || resolved.startsWith("ERROR") || resolved.startsWith("NOTFOUND") -> {
                err("I could not resolve “$target” to a number: $resolved")
                null
            }
            else -> resolved.substringAfter(":").trim().ifEmpty { resolved.trim() }
        }
    }

    private fun fmtTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    // ---------- schema-builder helpers (the batch pattern) ----------

    private fun oaEnum(vararg values: String): JSONObject = NovaToolSchema.oaEnum(*values)

    private fun gEnum(vararg values: String): JSONObject = NovaToolSchema.gEnum(*values)

    private fun oaTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required.toList())

    private fun gTool(name: String, desc: String, props: JSONObject, required: Array<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required.toList())

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()
    private fun boolOa(desc: String): JSONObject = NovaToolSchema.boolOa(desc)
    private fun boolG(): JSONObject = NovaToolSchema.boolG()

    // ==================================================================
    // sms — read_threads / read_thread / send
    // ==================================================================

    const val SMS_DESC =
        "Text messages (SMS) on THIS phone. Actions: \"read_threads\" (latest conversations), \"read_thread\" (messages with one address — contact name or number — oldest first), \"send\" (address + text; a name is resolved to its number from the owner's contacts, and the Calls & texts approval gate is checked first — asks unless that setting is Free, refuses when Never). Reading needs READ_SMS; if not granted the tool says so by name — relay that, never invent messages."

    fun toolOaSms(): JSONObject = oaTool(
        "sms", SMS_DESC,
        JSONObject()
            .put("action", oaEnum("read_threads", "read_thread", "send"))
            .put("address", strOa("Contact name or phone number — for read_thread and send."))
            .put("text", strOa("The message body — for send."))
            .put("limit", intOa("How many threads/messages to return at most (default 20).")),
        arrayOf("action")
    )

    fun toolGSms(): JSONObject = gTool(
        "sms", SMS_DESC,
        JSONObject()
            .put("action", gEnum("read_threads", "read_thread", "send"))
            .put("address", strG())
            .put("text", strG())
            .put("limit", intG()),
        arrayOf("action")
    )

    /** One SMS row, as the pure helpers consume it. */
    data class SmsMessage(
        val threadId: Long,
        val address: String,
        val body: String,
        val dateMs: Long,
        val read: Boolean,
        /** Telephony.Sms type: 1 = inbox (received), 2 = sent. */
        val type: Int
    )

    data class SmsThread(
        val threadId: Long,
        val address: String,
        val snippet: String,
        val lastDateMs: Long,
        val unread: Int,
        val count: Int
    )

    /**
     * Group messages into conversation threads (pure): grouped
     * by thread id (address when no id), newest message per
     * thread supplies address/snippet/date, unread counts the
     * thread's unread RECEIVED messages. Threads come back
     * newest first, capped at [maxThreads].
     */
    fun groupSmsThreads(messages: List<SmsMessage>, maxThreads: Int): List<SmsThread> {
        val cap = maxThreads.coerceIn(1, 100)
        val groups = LinkedHashMap<String, MutableList<SmsMessage>>()
        for (m in messages) {
            val key = if (m.threadId > 0) "t${m.threadId}" else "a${m.address}"
            groups.getOrPut(key) { mutableListOf() }.add(m)
        }
        val threads = groups.values.map { msgs ->
            val sorted = msgs.sortedByDescending { it.dateMs }
            val newest = sorted.first()
            SmsThread(
                threadId = newest.threadId,
                address = newest.address,
                snippet = newest.body.replace('\n', ' ').take(120),
                lastDateMs = newest.dateMs,
                unread = msgs.count { !it.read && it.type == 1 },
                count = msgs.size
            )
        }
        return threads.sortedByDescending { it.lastDateMs }.take(cap)
    }

    /** Address match for read_thread (pure): digit-normalised —
     *  equal numbers match, and a shorter number (≥7 digits)
     *  matches as the tail of a longer one (country-code forms). */
    fun sameSmsAddress(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }
        val db = b.filter { it.isDigit() }
        if (da.isEmpty() || db.isEmpty()) return a.equals(b, ignoreCase = true)
        if (da == db) return true
        val long = if (da.length >= db.length) da else db
        val short = if (da.length >= db.length) db else da
        return short.length >= 7 && long.endsWith(short)
    }

    fun formatSmsThreads(threads: List<SmsThread>): String {
        if (threads.isEmpty()) return "No text conversations found on this phone."
        val sb = StringBuilder("${threads.size} conversation(s), newest first:")
        threads.forEachIndexed { i, t ->
            sb.append("\n${i + 1}. ${t.address.ifEmpty { "(no address)" }} — ${fmtTime(t.lastDateMs)}")
            if (t.unread > 0) sb.append(" · ${t.unread} unread")
            sb.append(" · ${t.count} message(s)")
            if (t.snippet.isNotEmpty()) sb.append("\n    ${t.snippet}")
        }
        return sb.toString()
    }

    fun formatSmsThread(address: String, messages: List<SmsMessage>): String {
        if (messages.isEmpty()) return "No messages with $address on this phone."
        val sb = StringBuilder("Messages with $address (${messages.size}), oldest first:")
        for (m in messages) {
            sb.append("\n[${fmtTime(m.dateMs)}] ${if (m.type == 2) "You" else address}: ${m.body}")
        }
        return sb.toString()
    }

    /** Read up to [maxRows] SMS rows, newest first, via the
     *  content://sms provider (the device leg under the pure
     *  helpers). Caller has already checked READ_SMS. */
    private fun querySms(ctx: Context, maxRows: Int): List<SmsMessage> {
        val proj = arrayOf(
            Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
            Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.TYPE
        )
        val out = mutableListOf<SmsMessage>()
        ctx.contentResolver.query(Uri.parse("content://sms"), proj, null, null, "date DESC")?.use { c ->
            val iT = c.getColumnIndex(Telephony.Sms.THREAD_ID)
            val iA = c.getColumnIndex(Telephony.Sms.ADDRESS)
            val iB = c.getColumnIndex(Telephony.Sms.BODY)
            val iD = c.getColumnIndex(Telephony.Sms.DATE)
            val iR = c.getColumnIndex(Telephony.Sms.READ)
            val iY = c.getColumnIndex(Telephony.Sms.TYPE)
            while (c.moveToNext() && out.size < maxRows) {
                out.add(
                    SmsMessage(
                        threadId = if (iT >= 0) c.getLong(iT) else 0L,
                        address = if (iA >= 0) c.getString(iA) ?: "" else "",
                        body = if (iB >= 0) c.getString(iB) ?: "" else "",
                        dateMs = if (iD >= 0) c.getLong(iD) else 0L,
                        read = if (iR >= 0) c.getInt(iR) != 0 else true,
                        type = if (iY >= 0) c.getInt(iY) else 1
                    )
                )
            }
        }
        return out
    }

    fun runSmsTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("mail", "Texts: $action", args.optString("address", ""), tell = when (action) {
            "read_threads" -> "I'm pulling up your recent text threads now, so you can see who you've been talking with."
            "read_thread" -> "I'm opening your texts with ${args.optString("address", "")} now, so I can read the conversation through."
            "send" -> "I'm sending that text to ${args.optString("address", "")} for you now."
            else -> "I'm working on your texts for you now."
        }, doing = "Handling your texts") {
            when (action) {
                "read_threads" -> smsReadThreads(args)
                "read_thread" -> smsReadThread(args)
                "send" -> smsSend(args)
                else -> LegResult(false, "Unknown sms action \"$action\" — use read_threads, read_thread or send.")
            }
        }
    }

    private fun smsReadThreads(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("sms")
        missingPerm(ctx, Manifest.permission.READ_SMS, "Messages (SMS) read")?.let { return LegResult(false, it) }
        val limit = if (args.has("limit")) args.optInt("limit", 20) else 20
        val rows = try {
            querySms(ctx, 400)
        } catch (e: Exception) {
            return LegResult(false, "Reading texts failed on this phone: ${e.message ?: e.javaClass.simpleName}")
        }
        return LegResult(true, formatSmsThreads(groupSmsThreads(rows, limit)))
    }

    private fun smsReadThread(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("sms")
        val address = args.optString("address", "").trim()
        if (address.isEmpty()) return LegResult(false, "read_thread needs an address — a contact name or a phone number.")
        missingPerm(ctx, Manifest.permission.READ_SMS, "Messages (SMS) read")?.let { return LegResult(false, it) }
        // A contact name resolves to its number first (the
        // bridge's resolver); a raw number passes straight through.
        var wanted = address
        bridge()?.let { b ->
            val r = b.resolveNumber(address)
            if (r.startsWith("NUMBER:")) wanted = r.substringAfter(":").trim()
        }
        val rows = try {
            querySms(ctx, 600)
        } catch (e: Exception) {
            return LegResult(false, "Reading texts failed on this phone: ${e.message ?: e.javaClass.simpleName}")
        }
        val limit = if (args.has("limit")) args.optInt("limit", 50).coerceIn(1, 100) else 50
        val mine = rows.filter { sameSmsAddress(it.address, wanted) }.sortedBy { it.dateMs }.takeLast(limit)
        return LegResult(true, formatSmsThread(wanted, mine))
    }

    /** LD-4: a sent text's road back, named in its packet. */
    private const val SMS_COMPENSATING: String =
        "send a correction text — a sent text cannot be recalled"

    /** LD-4: a placed call's road back, named in its packet. */
    private const val CALL_COMPENSATING: String =
        "end the call — a placed call cannot be un-placed; ending it is the road back"

    private fun smsSend(args: JSONObject): LegResult {
        val b = bridge() ?: return noBridge("sms")
        val target = args.optString("address", "").trim()
        val text = args.optString("text", "").trim()
        if (target.isEmpty()) return LegResult(false, "send needs an address — a contact name or a phone number.")
        if (text.isEmpty()) return LegResult(false, "send needs the message text.")
        // LD-4: the pre-send packet, minted inside the gate's
        // wait — no packet, no transport. The gate call below
        // is gateRefusal's own call, taken for its verdict so
        // the packet can carry it; every shipped string stands.
        val payload = JSONObject().put("address", target).put("text", text).toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "sms", "sms",
            listOf(target), payload, "callsTexts", null
        )
        if (begin is NovaPackets.Begin.Failed) {
            return LegResult(false, "Not done: the pre-send packet could not be filed, so the text was not sent.")
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        val verdict = try {
            NovaGate.awaitApproval("callsTexts", "Text $target: “$text” (asked by the model tool)")
        } catch (t: Throwable) {
            if (guard != null) NovaPackets.settleSend(guard, NovaGate.Verdict.GATE_ERROR, fired = false, ok = false, resultText = null, compensatingAction = SMS_COMPENSATING)
            return LegResult(false, "Not done: the approvals gate could not be read on this phone, so nothing was sent.")
        }
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SMS_COMPENSATING)
            return LegResult(false, "Not done — ${NovaGate.refusalText(verdict, "Calls & texts")}.")
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SMS_COMPENSATING)
            return LegResult(false, "Not done: the pre-send packet could not be verified, so the text was not sent.")
        }
        var errText = ""
        val number = resolveNumber(b, target) { errText = it }
        if (number == null) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SMS_COMPENSATING)
            return LegResult(false, errText)
        }
        val r = b.sendSms(number, text)
        return if (r.startsWith("OK")) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "number=$number", compensatingAction = SMS_COMPENSATING)
            LegResult(true, "Text sent to $target ($number): “$text”")
        } else {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SMS_COMPENSATING)
            LegResult(false, "The text did not send: $r")
        }
    }

    // ==================================================================
    // call_phone — place / answer / end
    // ==================================================================

    const val CALL_DESC =
        "Phone calls from THIS phone. Actions: \"place\" (a contact name or number — names resolve from the owner's contacts; the Calls & texts approval gate is checked first: asks unless that setting is Free, refuses when Never), \"answer\" (the ringing call), \"end\" (the active call). Answer/end report the bridge's verified result — if no call is ringing or active, the tool says so."

    fun toolOaCallPhone(): JSONObject = oaTool(
        "call_phone", CALL_DESC,
        JSONObject()
            .put("action", oaEnum("place", "answer", "end"))
            .put("target", strOa("Contact name or phone number — for place.")),
        arrayOf("action")
    )

    fun toolGCallPhone(): JSONObject = gTool(
        "call_phone", CALL_DESC,
        JSONObject()
            .put("action", gEnum("place", "answer", "end"))
            .put("target", strG()),
        arrayOf("action")
    )

    fun runCallPhoneTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("call", "Call: $action", args.optString("target", ""), tell = when (action) {
            "place" -> "I'm calling ${args.optString("target", "")} for you now."
            "answer" -> "I'm answering the call for you now."
            "end" -> "I'm ending the call for you now."
            else -> "I'm handling that call for you now."
        }, doing = "Handling your call") {
            val b = bridge() ?: return@runTool noBridge("call_phone")
            when (action) {
                "place" -> {
                    val target = args.optString("target", "").trim()
                    if (target.isEmpty()) {
                        LegResult(false, "place needs a target — a contact name or a phone number.")
                    } else {
                        // LD-4: the call's pre-send packet,
                        // minted inside the gate's wait — the
                        // gate call is gateRefusal's own, taken
                        // for its verdict; shipped strings stand.
                        val payload = JSONObject().put("target", target).put("action", "place").toString()
                        val begin = NovaPackets.beginSend(
                            NovaPackets.loadedStoreDir(), "call_phone", "call",
                            listOf(target), payload, "callsTexts", null
                        )
                        if (begin is NovaPackets.Begin.Failed) {
                            LegResult(false, "Not done: the pre-send packet could not be filed, so the call was not placed.")
                        } else {
                            val guard = (begin as? NovaPackets.Begin.Ready)?.guard
                            val verdict = try {
                                NovaGate.awaitApproval("callsTexts", "Call $target (asked by the model tool)")
                            } catch (t: Throwable) {
                                if (guard != null) NovaPackets.settleSend(guard, NovaGate.Verdict.GATE_ERROR, fired = false, ok = false, resultText = null, compensatingAction = CALL_COMPENSATING)
                                return@runTool LegResult(false, "Not done: the approvals gate could not be read on this phone, so nothing was sent.")
                            }
                            if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
                            if (verdict != NovaGate.Verdict.ALLOW) {
                                if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = CALL_COMPENSATING)
                                LegResult(false, "Not done — ${NovaGate.refusalText(verdict, "Calls & texts")}.")
                            } else if (guard != null && !NovaPackets.transportAllowed(guard)) {
                                NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = CALL_COMPENSATING)
                                LegResult(false, "Not done: the pre-send packet could not be verified, so the call was not placed.")
                            } else {
                                var errText = ""
                                val number = resolveNumber(b, target) { errText = it }
                                if (number == null) {
                                    if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = CALL_COMPENSATING)
                                    LegResult(false, errText)
                                } else {
                                    val r = b.call(number)
                                    if (r.startsWith("OK")) {
                                        if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "number=$number", compensatingAction = CALL_COMPENSATING)
                                        LegResult(true, "Calling $target ($number).")
                                    } else {
                                        if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = CALL_COMPENSATING)
                                        LegResult(false, "The call did not start: $r")
                                    }
                                }
                            }
                        }
                    }
                }
                "answer" -> {
                    val r = b.answerCall()
                    if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, "Answer: $r")
                }
                "end" -> {
                    val r = b.endCall()
                    if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, "End call: $r")
                }
                else -> LegResult(false, "Unknown call_phone action \"$action\" — use place, answer or end.")
            }
        }
    }

    // ==================================================================
    // contacts — search / list
    // ==================================================================

    const val CONTACTS_DESC =
        "The owner's device address book. Actions: \"search\" (contacts matching a name — real names and numbers from ContactsContract, never invented), \"list\" (alphabetical). Needs READ_CONTACTS; if it is not granted the result names it."

    fun toolOaContacts(): JSONObject = oaTool(
        "contacts", CONTACTS_DESC,
        JSONObject()
            .put("action", oaEnum("search", "list"))
            .put("query", strOa("Name to search for — for search."))
            .put("limit", intOa("How many contacts to list at most (default 30, max 100).")),
        arrayOf("action")
    )

    fun toolGContacts(): JSONObject = gTool(
        "contacts", CONTACTS_DESC,
        JSONObject()
            .put("action", gEnum("search", "list"))
            .put("query", strG())
            .put("limit", intG()),
        arrayOf("action")
    )

    fun runContactsTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("search", "Contacts: $action", args.optString("query", ""), tell = when (action) {
            "search" -> "I'm searching your contacts for ${args.optString("query", "")} now."
            "list" -> "I'm pulling up your contacts now, so you can see them."
            else -> "I'm working through your contacts for you now."
        }, doing = "Looking through your contacts") {
            val b = bridge() ?: return@runTool noBridge("contacts")
            when (action) {
                "search" -> {
                    val q = args.optString("query", "").trim()
                    if (q.isEmpty()) LegResult(false, "search needs a query — whose number should I find?")
                    else {
                        val r = b.findContact(q)
                        if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                    }
                }
                "list" -> {
                    val limit = if (args.has("limit")) args.optInt("limit", 30) else 30
                    val r = b.listContacts(limit)
                    if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                }
                else -> LegResult(false, "Unknown contacts action \"$action\" — use search or list.")
            }
        }
    }

    // ==================================================================
    // device_calendar — list_events / add_event / delete_event,
    // wrapping NovaBridge's device-calendar CRUD (census G6);
    // NOT the Google-sign-in calendar google_workspace reads
    // ==================================================================

    const val DEVICE_CALENDAR_DESC =
        "The DEVICE calendar on this phone — the phone's own CalendarContract calendars, through Nova's bridge calendar methods. This is NOT google_workspace's \"calendar_events\" — the GOOGLE calendar through the owner's sign-in: a different calendar sharing a name. Actions: \"list_events\" (start_ms/end_ms epoch window; no window = next 7 days), \"add_event\" (title + start_ms required; end_ms defaults to one hour after start; location/description optional), \"delete_event\" (by event_id from a list_events result). Returns real event ids. Needs READ_CALENDAR / WRITE_CALENDAR — a missing grant is named in the result."

    fun toolOaDeviceCalendar(): JSONObject = oaTool(
        "device_calendar", DEVICE_CALENDAR_DESC,
        JSONObject()
            .put("action", oaEnum("list_events", "add_event", "delete_event"))
            .put("title", strOa("Event title — for add_event."))
            .put("start_ms", intOa("Window start / event start, epoch milliseconds."))
            .put("end_ms", intOa("Window end / event end, epoch milliseconds."))
            .put("window_days", intOa("Window length in days when start_ms/end_ms are not both given (default 7)."))
            .put("location", strOa("Event location — for add_event."))
            .put("description", strOa("Event description — for add_event."))
            .put("event_id", strOa("The event id to delete — for delete_event, from a list_events result.")),
        arrayOf("action")
    )

    fun toolGDeviceCalendar(): JSONObject = gTool(
        "device_calendar", DEVICE_CALENDAR_DESC,
        JSONObject()
            .put("action", gEnum("list_events", "add_event", "delete_event"))
            .put("title", strG())
            .put("start_ms", intG())
            .put("end_ms", intG())
            .put("window_days", intG())
            .put("location", strG())
            .put("description", strG())
            .put("event_id", strG()),
        arrayOf("action")
    )

    /**
     * The list window (pure): an explicit start wins, else now;
     * an explicit end after the start wins, else start +
     * [windowDays] days (clamped 1..90).
     */
    fun calendarWindowMs(startMs: Long, endMs: Long, nowMs: Long, windowDays: Int): Pair<Long, Long> {
        val days = windowDays.coerceIn(1, 90)
        val start = if (startMs > 0) startMs else nowMs
        val end = if (endMs > start) endMs else start + days * 86_400_000L
        return start to end
    }

    fun runDeviceCalendarTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("calendar", "Device calendar: $action", args.optString("title", ""), tell = when (action) {
            "list_events" -> "I'm reading the phone's calendar for you now, so I can tell you what's on it."
            "add_event" -> "I'm adding ${args.optString("title", "")} to the phone's calendar now."
            "delete_event" -> "I'm removing that event from the phone's calendar now."
            else -> "I'm working on the phone's calendar for you now."
        }, doing = "Checking your calendar") {
            // vc86 W3 refinement (census G6): NO fresh CalendarContract
            // code — NovaBridge already carries complete device-calendar
            // CRUD returning honest OK/BLOCKED strings that self-gate on
            // READ_CALENDAR / WRITE_CALENDAR (and self-ask via its ask()
            // path). These legs wrap those methods.
            val b = bridge() ?: return@runTool noBridge("device_calendar")
            when (action) {
                "list_events" -> calendarList(b, args)
                "add_event" -> calendarAdd(b, args)
                "delete_event" -> {
                    val id = args.optString("event_id", "").trim()
                        .ifEmpty { if (args.has("id")) args.optLong("id", 0).toString() else "" }
                    if (id.isEmpty() || id == "0") {
                        LegResult(false, "delete_event needs an event_id — from a list_events result.")
                    } else {
                        val r = b.deleteCalendarEvent(id)
                        if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                    }
                }
                else -> LegResult(false, "Unknown device_calendar action \"$action\" — use list_events, add_event or delete_event.")
            }
        }
    }

    private fun calendarList(b: NovaBridge, args: JSONObject): LegResult {
        val days = if (args.has("window_days")) args.optInt("window_days", 7) else 7
        val (from, to) = calendarWindowMs(
            args.optLong("start_ms", 0), args.optLong("end_ms", 0),
            System.currentTimeMillis(), days
        )
        val r = b.calendarEvents(from.toDouble(), to.toDouble())
        if (!r.startsWith("OK")) return LegResult(false, r)
        val body = r.removePrefix("OK:").trim()
        if (body.startsWith("No events")) {
            return LegResult(true, "No events on the device calendar between ${fmtTime(from)} and ${fmtTime(to)}.")
        }
        // The bridge's lines are "id | title | yyyy-MM-dd HH:mm | loc";
        // re-render them numbered, keeping its own header line.
        val rawLines = body.lines().filter { it.isNotBlank() }
        val header = rawLines.firstOrNull() ?: ""
        val events = rawLines.drop(1).map { line ->
            val parts = line.split(" | ")
            if (parts.size >= 3) {
                val loc = parts.getOrNull(3)?.takeIf { it.isNotEmpty() }?.let { " @ $it" } ?: ""
                "${parts[1]} — ${parts[2]}$loc (id ${parts[0]})"
            } else {
                line
            }
        }
        return LegResult(
            true,
            (if (header.isNotEmpty()) "$header\n" else "") +
                events.mapIndexed { i, l -> "${i + 1}. $l" }.joinToString("\n")
        )
    }

    private fun calendarAdd(b: NovaBridge, args: JSONObject): LegResult {
        val title = args.optString("title", "").trim()
        if (title.isEmpty()) return LegResult(false, "add_event needs a title.")
        val start = args.optLong("start_ms", 0)
        if (start <= 0) return LegResult(false, "add_event needs start_ms — the event start as epoch milliseconds.")
        val endArg = args.optLong("end_ms", 0)
        val end = if (endArg > start) endArg else start + 3_600_000L
        val r = b.addCalendarEventDirect(
            title, start.toDouble(), end.toDouble(),
            args.optString("location", ""), args.optString("description", "")
        )
        return if (r.startsWith("OK")) {
            val newId = r.removePrefix("OK:").trim()
            LegResult(true, "Added “$title” to the device calendar for ${fmtTime(start)} – ${fmtTime(end)} (event id $newId).")
        } else {
            LegResult(false, r)
        }
    }

    // ==================================================================
    // notifications — recent / search / reply / dismiss over the
    // listener's captured record (INBOX_KEY) + its live statics
    // ==================================================================

    const val NOTIFICATIONS_DESC =
        "Notifications on THIS phone, from Nova's captured notification record (every app, captured by her notification listener). Actions: \"recent\" (latest standing, newest first), \"search\" (by app name or text — needs query), \"reply\" (inline-reply: index from a recent/search list, or key, plus text; only where the notification carries a reply action, and the Sending messages gate asks per his standing choice — under Free it sends without asking, under Never it does not send), \"dismiss\" (one, by index or key). Reply/dismiss act on the LIVE shade — one that has since gone fails honestly. If notification access is not granted, the record is empty and the tool says so."

    fun toolOaNotifications(): JSONObject = oaTool(
        "notifications", NOTIFICATIONS_DESC,
        JSONObject()
            .put("action", oaEnum("recent", "search", "reply", "dismiss"))
            .put("query", strOa("App name or text to search for — for search."))
            .put("index", intOa("1-based index into the newest-first standing list (as recent/search show it) — for reply/dismiss."))
            .put("key", strOa("The notification's shade key, if known — for reply/dismiss (takes precedence over index)."))
            .put("text", strOa("The reply text — for reply."))
            .put("limit", intOa("How many to return at most (default 20).")),
        arrayOf("action")
    )

    fun toolGNotifications(): JSONObject = gTool(
        "notifications", NOTIFICATIONS_DESC,
        JSONObject()
            .put("action", gEnum("recent", "search", "reply", "dismiss"))
            .put("query", strG())
            .put("index", intG())
            .put("key", strG())
            .put("text", strG())
            .put("limit", intG()),
        arrayOf("action")
    )

    /** One captured notification record, as the pure helpers
     *  consume it (the INBOX_KEY store shape: app/pkg/title/
     *  text/when/key/canReply/canDismiss/gone). */
    data class NotifEntry(
        val app: String,
        val pkg: String,
        val title: String,
        val text: String,
        val whenMs: Long,
        val key: String,
        val canReply: Boolean,
        val canDismiss: Boolean,
        val gone: Boolean
    ) {
        fun who(): String = app.ifEmpty { pkg }.ifEmpty { "one of your apps" }
    }

    fun notifEntryFromJson(o: JSONObject): NotifEntry {
        val whenTs = o.optLong("when", 0)
        return NotifEntry(
            app = o.optString("app", ""),
            pkg = o.optString("pkg", ""),
            title = o.optString("title", ""),
            text = o.optString("text", ""),
            whenMs = if (whenTs > 0) whenTs else o.optLong("capturedAt", 0),
            key = o.optString("key", ""),
            canReply = o.optBoolean("canReply", false),
            canDismiss = o.optBoolean("canDismiss", false),
            gone = o.optBoolean("gone", false)
        )
    }

    /** Standing (not-gone) entries, newest first (pure) — the
     *  one ordering recent/search/reply/dismiss all share, so an
     *  index means the same thing in every action. */
    fun standingNotifications(entries: List<NotifEntry>): List<NotifEntry> =
        entries.filter { !it.gone }.sortedByDescending { it.whenMs }

    /** Search filter (pure): blank query = everything standing;
     *  otherwise a case-insensitive match over app, package,
     *  title and text. */
    fun filterNotifications(entries: List<NotifEntry>, query: String): List<NotifEntry> {
        val standing = standingNotifications(entries)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return standing
        return standing.filter {
            it.app.lowercase().contains(q) || it.pkg.lowercase().contains(q) ||
                it.title.lowercase().contains(q) || it.text.lowercase().contains(q)
        }
    }

    fun formatNotifications(entries: List<NotifEntry>, limit: Int): String {
        if (entries.isEmpty()) return "No standing notifications in the captured record."
        val cap = limit.coerceIn(1, 100)
        val shown = entries.take(cap)
        val sb = StringBuilder("${entries.size} standing notification(s), newest first:")
        shown.forEachIndexed { i, e ->
            sb.append("\n${i + 1}. ${e.who()} — ${e.title.ifEmpty { "(no title)" }}")
            if (e.text.isNotEmpty()) sb.append(": ${e.text}")
            if (e.whenMs > 0) sb.append(" (${fmtTime(e.whenMs)})")
            if (e.canReply) sb.append(" [can reply]")
        }
        if (entries.size > shown.size) sb.append("\n… and ${entries.size - shown.size} more.")
        return sb.toString()
    }

    /** The captured record, read from the loaded store. Empty
     *  when the store is not loaded or nothing was captured. */
    private fun inboxEntries(): List<NotifEntry> = try {
        val arr = NovaStore.root().optJSONArray(NovaNotificationListener.INBOX_KEY) ?: return emptyList()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { notifEntryFromJson(it) }
    } catch (t: Throwable) {
        emptyList()
    }

    private fun emptyInboxResult(): LegResult {
        val ctx = ctxOrNull()
        val granted = if (ctx != null) {
            try { NovaNotificationListener.accessGrantedNow(ctx) } catch (t: Throwable) { false }
        } else false
        return LegResult(
            true,
            if (granted) {
                "No notifications in the captured record right now — notification access is on, and nothing standing was captured."
            } else {
                "No notifications to show: the captured record is empty and notification access is NOT granted — Nova cannot receive other apps' notifications until it is allowed in Android Settings › Notifications › Notification access. Nothing was invented to fill the gap."
            }
        )
    }

    /** Resolve a reply/dismiss target: an explicit shade key
     *  wins; else the 1-based index into the standing list. */
    private fun notifTarget(args: JSONObject, entries: List<NotifEntry>): Pair<NotifEntry?, String?> {
        val key = args.optString("key", "").trim()
        if (key.isNotEmpty()) {
            val hit = standingNotifications(entries).firstOrNull { it.key == key }
            return if (hit != null) hit to null
            else null to "No standing notification carries that key — it may already be gone. Run recent first and use its index."
        }
        val idx = if (args.has("index")) args.optInt("index", 0) else 0
        if (idx <= 0) return null to "Give the notification's index (from a recent/search list) or its key."
        val standing = standingNotifications(entries)
        val hit = standing.getOrNull(idx - 1)
        return if (hit != null) hit to null
        else null to "There is no notification #$idx standing right now (${standing.size} standing) — run recent first."
    }

    fun runNotificationsTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("mail", "Notifications: $action", args.optString("query", ""), tell = when (action) {
            "recent" -> "I'm pulling up your recent notifications now, so I can walk you through them."
            "search" -> "I'm searching your notifications for ${args.optString("query", "")} now."
            "reply" -> "I'm sending that notification reply for you now."
            "dismiss" -> "I'm dismissing that notification for you now, so it is off your shade."
            else -> "I'm working through your notifications for you now."
        }, doing = "Checking your notifications") {
            when (action) {
                "recent" -> {
                    val entries = inboxEntries()
                    if (standingNotifications(entries).isEmpty()) emptyInboxResult()
                    else {
                        val limit = if (args.has("limit")) args.optInt("limit", 20) else 20
                        LegResult(true, formatNotifications(standingNotifications(entries), limit))
                    }
                }
                "search" -> {
                    val q = args.optString("query", "").trim()
                    if (q.isEmpty()) {
                        LegResult(false, "search needs a query — an app name or words from the notification.")
                    } else {
                        val hits = filterNotifications(inboxEntries(), q)
                        if (hits.isEmpty()) LegResult(true, "No standing notifications match “$q”.")
                        else {
                            val limit = if (args.has("limit")) args.optInt("limit", 20) else 20
                            LegResult(true, formatNotifications(hits, limit))
                        }
                    }
                }
                "reply" -> notifReply(args)
                "dismiss" -> notifDismiss(args)
                else -> LegResult(false, "Unknown notifications action \"$action\" — use recent, search, reply or dismiss.")
            }
        }
    }

    private fun notifReply(args: JSONObject): LegResult {
        val text = args.optString("text", "").trim()
        if (text.isEmpty()) return LegResult(false, "reply needs the reply text.")
        val entries = inboxEntries()
        if (entries.isEmpty()) return emptyInboxResult()
        val (target, err) = notifTarget(args, entries)
        if (target == null) return LegResult(false, err ?: "No notification targeted.")
        if (target.key.isEmpty()) return LegResult(false, "That captured record carries no shade key, so it cannot be replied to from here.")
        if (!target.canReply) return LegResult(false, "That notification (${target.who()} — ${target.title}) has no reply action, so I cannot reply to it from here.")
        gateRefusal("messages", "Sending messages & email", "Reply to a notification from ${target.who()}: “$text” (asked by the model tool)")?.let {
            return LegResult(false, it)
        }
        val r = try {
            NovaNotificationListener.reply(target.key, text)
        } catch (t: Throwable) {
            "BLOCKED: Sending that reply failed: ${t.message}"
        }
        return if (r.startsWith("OK")) LegResult(true, "Reply sent to ${target.who()}: “$text”")
        else LegResult(false, "The reply did not send: $r")
    }

    private fun notifDismiss(args: JSONObject): LegResult {
        val entries = inboxEntries()
        if (entries.isEmpty()) return emptyInboxResult()
        val (target, err) = notifTarget(args, entries)
        if (target == null) return LegResult(false, err ?: "No notification targeted.")
        if (target.key.isEmpty()) return LegResult(false, "That captured record carries no shade key, so it cannot be dismissed from here.")
        if (!target.canDismiss) return LegResult(false, "That notification (${target.who()} — ${target.title}) is ongoing / not clearable, so Android will not dismiss it.")
        val r = try {
            NovaNotificationListener.dismiss(target.key)
        } catch (t: Throwable) {
            "BLOCKED: Dismissing that notification failed: ${t.message}"
        }
        return if (r.startsWith("OK")) LegResult(true, "Dismissed the notification from ${target.who()} (${target.title}).")
        else LegResult(false, "Dismiss did not go through: $r")
    }

    // ==================================================================
    // phone_settings — state / set over the 7 PhoneControlSpec
    // kinds + dnd (the 8th control, census G8)
    // ==================================================================

    const val PHONE_SETTINGS_DESC =
        "Phone settings on THIS phone. Actions: \"state\" (phoneState() JSON, verbatim), \"set\" (needs kind + on. Kinds: wifi, bluetooth, airplane, data, hotspot, nfc, location, dnd — Do Not Disturb, the 8th control. Direct when her privileged helper is armed, else by her hands; dnd goes through the system interruption filter. Two kinds — airplane and location — ride her rooted settings-write permission when held: flipped there, read back; unheld, the result offers the one-time grant walkthrough, never another road. Bluetooth's quiet road is the Bluetooth adapter itself — flipped and read back, gated on the Bluetooth permission; missing, her in-app ask is the result, no flip attempted. Every set is verified by re-read — the state as READ BACK from phoneState(), never as assumed. Sets go through the Phone automation approval gate. Runs QUIET by default, or LIVE — driving the screen so he can watch — when his 'Show her work live' switch is on or his ask says 'show me'/'live'. Hands off: relay the result's line and offer exactly; never instructions for him to flip it by hand."

    /** The 7 toggle kinds, in PhoneControlSpec table order. */
    val TOGGLE_KINDS: List<String> = listOf("wifi", "bluetooth", "airplane", "data", "hotspot", "nfc", "location")

    /** All settable kinds: the 7 PhoneControlSpec kinds + dnd. */
    val SETTING_KINDS: List<String> = TOGGLE_KINDS + "dnd"

    fun toolOaPhoneSettings(): JSONObject = oaTool(
        "phone_settings", PHONE_SETTINGS_DESC,
        JSONObject()
            .put("action", oaEnum("state", "set"))
            .put("kind", oaEnum("wifi", "bluetooth", "airplane", "data", "hotspot", "nfc", "location", "dnd"))
            .put("on", boolOa("True to turn the kind on, false for off — for set.")),
        arrayOf("action")
    )

    fun toolGPhoneSettings(): JSONObject = gTool(
        "phone_settings", PHONE_SETTINGS_DESC,
        JSONObject()
            .put("action", gEnum("state", "set"))
            .put("kind", gEnum("wifi", "bluetooth", "airplane", "data", "hotspot", "nfc", "location", "dnd"))
            .put("on", boolG()),
        arrayOf("action")
    )

    /** Normalise a spoken toggle kind (pure): synonyms and
     *  separator variants fold onto the PhoneControlSpec keys
     *  (plus "dnd", the 8th control outside that table). */
    fun normalizeToggleKind(raw: String): String? =
        when (raw.trim().lowercase().replace('_', ' ').replace('-', ' ')) {
            "wifi", "wi fi" -> "wifi"
            "bluetooth" -> "bluetooth"
            "airplane", "airplane mode", "flight mode" -> "airplane"
            "data", "mobile data", "cellular data" -> "data"
            "hotspot", "mobile hotspot", "portable hotspot" -> "hotspot"
            "nfc" -> "nfc"
            "location" -> "location"
            "dnd", "do not disturb" -> "dnd"
            else -> null
        }

    /** The bridge phoneState() JSON key a kind reads back under. */
    fun phoneStateKeyFor(kind: String): String = if (kind == "data") "mobileData" else kind

    /** Display name for a settable kind (pure): the spec table's
     *  name, with dnd named outside it. */
    fun settingDisplayName(kind: String): String =
        PhoneControlSpec.displayNameFor(kind) ?: if (kind == "dnd") "Do Not Disturb" else kind

    fun runPhoneSettingsTool(args: JSONObject, words: String? = null): String {
        val action = args.optString("action", "")
        return runTool("wrench", "Phone settings: $action", args.optString("kind", ""), tell = when (action) {
            "state" -> "I'm reading your phone's settings now, so I can tell you exactly how things stand."
            "set" -> "I'm changing that ${args.optString("kind", "")} setting on your phone for you now."
            else -> "I'm working on your phone's settings for you now."
        }, doing = "Changing your phone settings") {
            val b = bridge() ?: return@runTool noBridge("phone_settings")
            when (action) {
                "state" -> {
                    // Census G8: phoneState() exists with zero
                    // callers today — this leg is its first, and
                    // returns its JSON verbatim.
                    val raw = b.phoneState()
                    if (raw.isBlank()) LegResult(false, "Reading phone state failed: the bridge returned an empty state.")
                    else LegResult(true, raw)
                }
                "set" -> phoneSettingsSet(b, args, words)
                else -> LegResult(false, "Unknown phone_settings action \"$action\" — use state or set.")
            }
        }
    }

    private fun phoneSettingsSet(b: NovaBridge, args: JSONObject, words: String? = null): LegResult {
        val kind = normalizeToggleKind(args.optString("kind", ""))
            ?: return LegResult(false, "set needs a kind — one of: ${SETTING_KINDS.joinToString(", ")}.")
        val on: Boolean = when {
            args.has("on") -> args.optBoolean("on", false)
            args.optString("state", "").equals("on", ignoreCase = true) -> true
            args.optString("state", "").equals("off", ignoreCase = true) -> false
            else -> return LegResult(false, "set needs \"on\": true or false for $kind.")
        }
        val display = settingDisplayName(kind)
        gateRefusal("automation", "Phone automation", "Turn $display ${if (on) "on" else "off"} (asked by the model tool)")?.let {
            return LegResult(false, it)
        }
        // THE MANNER, resolved before any road (direct-doors
        // supplement, 2026-11-23 — the owner's consolidated
        // word the same morning: BOTH roads ship for the whole
        // switch class, picked by the Permissions QUIET/LIVE
        // toggle, and the chosen road is the one that answers):
        // the direct roads below — the rooted permission's
        // settings flips and Bluetooth's adapter road — serve
        // the QUIET manner only. Under LIVE the set travels
        // the shipped screen roads (with the direct route
        // suppressed, as below) and a loud failure reports —
        // it never swaps to a direct road behind his back.
        val manner = NovaPhoneHands.resolveManner(NovaPhoneHands.savedLive(), words)
        if (manner == NovaPhoneHands.Manner.QUIET) {
            // THE ROOTED PERMISSION (direct-doors lane,
            // 2026-11-23; scope narrowed by the owner's word
            // the same morning — 07:09 EST: the one piece,
            // nothing else with it): for the kinds the settings
            // layer carries (airplane, location), her
            // WRITE_SECURE_SETTINGS grant is the road. Held:
            // she flips directly through the settings layer
            // and the flip is read back. Not held: the ask ends
            // in the grant walkthrough offer — never another
            // road for those kinds (a substitute road is how
            // the permission would never land) and never
            // silence. This block stands BEFORE the manner card
            // on purpose: the manner park below must never hold
            // a settings-carried ask hostage (the Bluetooth
            // silence, the lane's DESIGN.md §1 — the diagnosis
            // as it bears on this piece). Kinds the settings
            // layer does not carry pass through below.
            when (NovaSecureSettingsCore.pieceFor(kind, NovaSecureSettings.held())) {
                NovaSecureSettingsCore.Piece.FLIP -> {
                    val line = NovaSecureSettings.flip(kind, on)
                    if (line != null) return LegResult(true, line)
                    // The write did not read back: fall through
                    // to the shipped roads, claiming nothing
                    // (the attempt stands in the journal, in
                    // the glue).
                }
                NovaSecureSettingsCore.Piece.WALKTHROUGH ->
                    return LegResult(false, NovaSecureSettingsCore.walkthroughOffer(kind, on))
                NovaSecureSettingsCore.Piece.NOT_THE_PIECE -> Unit
            }
            // BLUETOOTH'S ADAPTER ROAD (the supplement,
            // 2026-11-23 — the owner's correction: the adapter
            // road is target-gated open to her, and it is
            // Bluetooth's direct road in Nova herself; see
            // NovaBluetoothAdapter): adapter-direct FIRST for
            // a Bluetooth set, standing before the manner park
            // like the piece's flips, so a Bluetooth ask can
            // never die in the park either. Grant missing: her
            // in-app ask is the outcome and no flip is
            // attempted. A refused or unverified attempt falls
            // through to the shipped roads with its evidence
            // in the journal, claiming nothing.
            if (kind == "bluetooth") {
                val bt = NovaBluetoothAdapter.flip(on)
                when (bt.kind) {
                    NovaBluetoothAdapter.FlipKind.LANDED ->
                        return LegResult(true, bt.line ?: "")
                    NovaBluetoothAdapter.FlipKind.GRANT_MISSING ->
                        return LegResult(false, bt.line ?: "")
                    NovaBluetoothAdapter.FlipKind.NOT_LANDED -> Unit
                }
            }
        }
        // MANNER CARD (owner rider 2026-11-22 05:36 EST,
        // landed at the phone-hands freeze; predicate corrected
        // at the sharpening freeze, 2026-11-22, defect (c)):
        // when the manner has never been chosen, his words in
        // this ask don't already answer it, and this set will
        // travel a screen road, the card in the chat asks first
        // and his tap writes the one setting; the manner below
        // then reads the setting as it now stands. The 49 form
        // predicated the ask on the kind alone — a direct-
        // carried kind never asked — but on the owner's phone
        // Bluetooth's direct helper was down, the set travelled
        // the screen road, and no card was ever asked. The ask
        // now follows the road actually travelled
        // (NovaPhoneHands.mannerAskNeeded). vc206: the helper
        // direct road is removed whole, so every set that
        // reaches this park travels a screen road (the rooted
        // flips and Bluetooth's adapter road stand BEFORE the
        // park and return early when they land) — the ask is
        // predicated on that truth. dnd has no screen road at
        // all and never asks.
        if (NovaPhoneHands.mannerAskNeeded(
                kind,
                false,
                NovaPhoneHands.mannerChosen(),
                NovaPhoneHands.wordsFlipManner(words)
            )
        ) {
            // THE BOUNDED WAIT (the supplement, defect (b)):
            // the wait now ends — answered, or past its bound.
            // Unanswered past the bound, the set SETTLES with
            // the named outcome and changes nothing: the turn
            // never hangs on an unseen card again (the
            // Bluetooth silence's proximate cause, DESIGN.md
            // §1 layer 2).
            val answered = NovaPhoneHands.ensureMannerChosen()
            if (!answered && !NovaPhoneHands.mannerChosen()) {
                return LegResult(false, NovaPhoneHands.MANNER_UNANSWERED_LINE)
            }
        }
        // PHONE HANDS (2026-11-21, the LIVE rider): the run's
        // manner — the tapping routes perform the change; under
        // LIVE they perform it on screen, where the owner can
        // watch. (vc206: the bridge's direct leg and its
        // suppress flag are removed with the helper whole.)
        val live = NovaPhoneHands.resolveManner(NovaPhoneHands.savedLive(), words) == NovaPhoneHands.Manner.LIVE
        val r = try {
            when (kind) {
                "wifi" -> b.toggleWifi(on)
                "bluetooth" -> b.toggleBluetooth(on)
                "airplane" -> b.toggleAirplaneMode(on)
                "data" -> b.toggleMobileData(on)
                "hotspot" -> b.toggleHotspot(on)
                "nfc" -> b.toggleNfc(on)
                "dnd" -> b.setDnd(on)
                else -> b.toggleLocation(on)
            }
        } finally {
        }
        // Read the state back and name it as read — never as assumed.
        val readBack = try {
            JSONObject(b.phoneState()).optString(phoneStateKeyFor(kind), "unknown")
        } catch (e: Exception) {
            "unknown"
        }
        // The same-road honesty (the LIVE rider): kinds with no
        // direct road (location) or no screen road (dnd) say so
        // in one line, in either manner.
        val note = NovaPhoneHands.sameRoadNote(kind)?.let { " $it" } ?: ""
        val livePart = if (live && NovaPhoneHands.sameRoadNote(kind) == null) " Done live, on screen, where you could watch." else ""
        // vc206 (B1): the helper-down naming stood here — the
        // helper is removed whole, so no fall-through from a
        // direct road exists to name; the outcome is the road
        // that actually travelled, named by its own lines.
        return if (r.startsWith("OK")) {
            LegResult(true, "$r Read back: $display is $readBack.$livePart$note")
        } else {
            LegResult(false, "$display ${if (on) "on" else "off"} did not go through: $r Read back: $display is $readBack.$note")
        }
    }

    // ==================================================================
    // apps — list / open
    // ==================================================================

    const val APPS_DESC =
        "Apps on THIS phone. Actions: \"list\" (launcher-visible apps: label + package name — the set shown under the manifest's MAIN/LAUNCHER queries declaration; QUERY_ALL_PACKAGES is deliberately not requested, so non-launcher packages are not listed), \"open\", \"info\" (its system info page), \"uninstall\" / \"force_stop\" / \"clear_cache\" — every action but list needs a name. Management runs the Installs approval gate first, and Android's own confirmation still applies: uninstall removes nothing until the owner taps Android's prompt; force-stop and clear-cache are tapped by her hands on the system info pages, where the owner can watch."

    fun toolOaApps(): JSONObject = oaTool(
        "apps", APPS_DESC,
        JSONObject()
            .put("action", oaEnum("list", "open", "info", "uninstall", "force_stop", "clear_cache"))
            .put("name", strOa("App name or package — for open/info/uninstall/force_stop/clear_cache."))
            .put("limit", intOa("How many apps to list at most (default 60, max 200).")),
        arrayOf("action")
    )

    fun toolGApps(): JSONObject = gTool(
        "apps", APPS_DESC,
        JSONObject()
            .put("action", gEnum("list", "open", "info", "uninstall", "force_stop", "clear_cache"))
            .put("name", strG())
            .put("limit", intG()),
        arrayOf("action")
    )

    /** Format (label, package) pairs as the numbered list (pure):
     *  sorted by label, duplicates by package already removed by
     *  the caller. The scope note rides every non-empty list —
     *  the launcher-visible limit is named, never hidden. */
    fun formatAppList(apps: List<Pair<String, String>>, limit: Int): String {
        if (apps.isEmpty()) return "No launcher-visible apps were found on this phone."
        val sorted = apps.sortedBy { it.first.lowercase() }
        val cap = limit.coerceIn(1, 200)
        val shown = sorted.take(cap)
        val sb = StringBuilder("${sorted.size} installed app(s) with a launcher icon:")
        shown.forEachIndexed { i, (label, pkg) ->
            sb.append("\n${i + 1}. $label ($pkg)")
        }
        if (sorted.size > shown.size) sb.append("\n… and ${sorted.size - shown.size} more.")
        sb.append("\nScope: launcher-visible apps only — Android hides non-launcher packages from Nova (QUERY_ALL_PACKAGES is not requested).")
        return sb.toString()
    }

    fun runAppsTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("apps", "Apps: $action", args.optString("name", ""), tell = when (action) {
            "list" -> "I'm pulling up the apps on your phone now, so you can see what's installed."
            "open" -> "I'm opening ${args.optString("name", "")} for you now."
            "info" -> "I'm pulling up the details on ${args.optString("name", "")} for you now."
            "uninstall" -> "I'm uninstalling ${args.optString("name", "")} from your phone for you now."
            "force_stop" -> "I'm force-stopping ${args.optString("name", "")} on your phone for you now."
            "clear_cache" -> "I'm clearing the cache for ${args.optString("name", "")} on your phone for you now."
            else -> "I'm working on that app for you now."
        }, doing = "Handling your apps") {
            when (action) {
                "list" -> appsList(args)
                "open", "info", "uninstall", "force_stop", "clear_cache" -> {
                    val b = bridge() ?: return@runTool noBridge("apps")
                    val name = args.optString("name", "").trim()
                    if (name.isEmpty()) {
                        LegResult(false, "$action needs a name — the app's name or package.")
                    } else {
                        when (action) {
                            "open" -> {
                                val r = b.openApp(name)
                                if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                            }
                            "info" -> {
                                val r = b.appInfo(name)
                                if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                            }
                            else -> {
                                // Census G9: the bridge's management
                                // methods are destructive — they run
                                // ONLY behind the Installs gate (the
                                // cap exists in the matrix and was
                                // dead until this tool).
                                val verb = when (action) {
                                    "uninstall" -> "Uninstall"
                                    "force_stop" -> "Force-stop"
                                    else -> "Clear the cache of"
                                }
                                gateRefusal("installs", "Installs", "$verb $name (asked by the model tool)")?.let { gr ->
                                    return@runTool LegResult(false, gr)
                                }
                                val r = when (action) {
                                    "uninstall" -> b.uninstallApp(name)
                                    "force_stop" -> b.forceStopApp(name)
                                    else -> b.clearCacheApp(name)
                                }
                                if (r.startsWith("OK")) LegResult(true, r) else LegResult(false, r)
                            }
                        }
                    }
                }
                else -> LegResult(false, "Unknown apps action \"$action\" — use list, open, info, uninstall, force_stop or clear_cache.")
            }
        }
    }

    private fun appsList(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("apps")
        return try {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0) ?: emptyList()
            val byPkg = LinkedHashMap<String, String>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (byPkg.containsKey(pkg)) continue
                val label = try {
                    ri.loadLabel(pm)?.toString() ?: pkg
                } catch (e: Exception) {
                    pkg
                }
                byPkg[pkg] = label
            }
            val limit = if (args.has("limit")) args.optInt("limit", 60) else 60
            LegResult(true, formatAppList(byPkg.entries.map { it.value to it.key }, limit))
        } catch (e: Exception) {
            LegResult(false, "Listing apps failed on this phone: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ==================================================================
    // device_files — photos / files / read_text within honest
    // scoped-storage reach
    // ==================================================================

    const val DEVICE_FILES_DESC =
        "Files and photos on THIS phone, within Android's scoped storage: her app storage plus the shared roots (device root, Downloads, Pictures, DCIM, Documents). Actions: \"photos\" (recent photos in the media store — name, date, size; needs the media-images permission on modern Android), \"files\" (list a directory — path optional, defaults to the shared root; a path outside the readable roots is refused, naming the limit), \"read_text\" (needs path; a text file read in a 16 KB window starting at the offset given — never dumped whole; non-text refused), \"search\" (find by name or words — needs query; she looks in her MEMORY first, then her in-app logs and snapshots, then the index of logs/snapshots she exported to phone storage, and only then walks phone storage — use this instead of listing directory after directory to hunt for something). Other apps' private storage is unreachable — results say so where that bites. The search action is this build's memory_search / chat_history / storage_read surface in one tool, and the turn gate binds it: use ONLY when the user references their own projects/records, asks about your configuration, or requests an exact stored quote. Do not use for general questions."

    /** read_text bound: bytes of a file handed back at most. */
    const val MAX_TEXT_BYTES: Int = 16_384

    fun toolOaDeviceFiles(): JSONObject = oaTool(
        "device_files", DEVICE_FILES_DESC,
        JSONObject()
            .put("action", oaEnum("photos", "files", "read_text", "search"))
            .put("path", strOa("Directory to list (files) or file to read (read_text), as a full path under a readable root."))
            .put("query", strOa("Name or words to look for — for search."))
            .put("limit", intOa("How many entries/photos to return at most (default 30)."))
            .put("offset", intOa("read_text only: the byte offset to start reading from — each read returns a 16 KB window, so pass the previous window's end offset to keep reading a long file. Omit to read from the start.")),
        arrayOf("action")
    )

    fun toolGDeviceFiles(): JSONObject = gTool(
        "device_files", DEVICE_FILES_DESC,
        JSONObject()
            .put("action", gEnum("photos", "files", "read_text", "search"))
            .put("path", strG())
            .put("query", strG())
            .put("limit", intG())
            .put("offset", intG()),
        arrayOf("action")
    )

    /**
     * Scoped-storage reach check (pure): true when [path]'s
     * canonical form is one of [roots] or inside one. A path
     * that canonicalises outside every root (including via
     * "..") is outside Nova's honest reach.
     */
    fun pathWithinRoots(path: String, roots: List<String>): Boolean {
        val p = try {
            File(path).canonicalPath
        } catch (e: Exception) {
            return false
        }
        for (r in roots) {
            val rc = try {
                File(r).canonicalPath
            } catch (e: Exception) {
                continue
            }
            if (p == rc || p.startsWith(rc + File.separator)) return true
        }
        return false
    }

    /** Format a directory listing (pure): (name, isDir, sizeBytes). */
    fun formatDirListing(dirPath: String, entries: List<Triple<String, Boolean, Long>>, truncated: Boolean): String {
        if (entries.isEmpty()) return "$dirPath is empty (or nothing in it is readable by Nova)."
        val sb = StringBuilder("$dirPath (${entries.size} entr${if (entries.size == 1) "y" else "ies"}):")
        for ((name, isDir, size) in entries) {
            sb.append("\n• $name${if (isDir) "/" else " (${size / 1024} KB)"}")
        }
        if (truncated) sb.append("\n… (listing capped — there are more entries here.)")
        return sb.toString()
    }

    /** The directories Nova can honestly read on this device:
     *  the shared storage roots + her own app storage. */
    private fun readableRoots(ctx: Context): List<File> {
        val roots = mutableListOf<File>()
        try {
            Environment.getExternalStorageDirectory()?.let { roots.add(it) }
        } catch (e: Exception) {
        }
        for (dir in listOf(
            Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_PICTURES,
            Environment.DIRECTORY_DCIM, Environment.DIRECTORY_DOCUMENTS
        )) {
            try {
                Environment.getExternalStoragePublicDirectory(dir)?.let { roots.add(it) }
            } catch (e: Exception) {
            }
        }
        try {
            ctx.getExternalFilesDir(null)?.let { roots.add(it) }
        } catch (e: Exception) {
        }
        try {
            roots.add(ctx.filesDir)
        } catch (e: Exception) {
        }
        return roots.distinctBy { it.absolutePath }
    }

    fun runDeviceFilesTool(args: JSONObject): String {
        val action = args.optString("action", "")
        return runTool("folder", "Files: $action", args.optString("path", ""), tell = when (action) {
            "photos" -> "I'm pulling up your recent photos now, so you can see them."
            "files" -> "I'm looking through ${args.optString("path", "").ifEmpty { "your files" }} on your phone now."
            "read_text" -> "I'm reading ${args.optString("path", "")} on your phone now, so I can work with what is in it."
            "search" -> "I'm looking for ${args.optString("query", "").ifEmpty { "that" }} now — my memory first, then my logs and snapshots, and your phone storage last."
            else -> "I'm working through your files for you now."
        }, doing = "Looking through your files") {
            when (action) {
                "photos" -> filesPhotos(args)
                "files" -> filesList(args)
                "read_text" -> filesReadText(args)
                "search" -> filesSearch(args)
                else -> LegResult(false, "Unknown device_files action \"$action\" — use photos, files, read_text or search.")
            }
        }
    }

    private fun filesPhotos(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("device_files")
        // linuxaccess (2026-11-22, RC-1): the pick is the
        // DEVICE's regime, never the app's target — her target is
        // pinned at 28 by the Linux foundation, so the old
        // target-gated pick always chose READ_EXTERNAL_STORAGE,
        // which modern Android (13+) cannot grant at all, and this
        // leg was permanently blocked while claiming it had asked.
        // Partial access (the owner's selected photos) proceeds
        // and is named in the result instead of reading as a wall.
        val perm = NovaReachCore.mediaPermFor(Build.VERSION.SDK_INT)
        val partial = perm == Manifest.permission.READ_MEDIA_IMAGES &&
            !hasPerm(ctx, perm) &&
            hasPerm(ctx, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        if (!partial) {
            missingPerm(ctx, perm, "Photos / media read")?.let { return LegResult(false, it) }
        }
        val limit = (if (args.has("limit")) args.optInt("limit", 30) else 30).coerceIn(1, 100)
        return try {
            val proj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.SIZE
            )
            val lines = mutableListOf<String>()
            var firstPic: NovaSteps.Pic? = null
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC"
            )?.use { c ->
                val iId = c.getColumnIndex(MediaStore.Images.Media._ID)
                val iN = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val iD = c.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val iS = c.getColumnIndex(MediaStore.Images.Media.SIZE)
                while (c.moveToNext() && lines.size < limit) {
                    val name = (if (iN >= 0) c.getString(iN) else null) ?: "(unnamed)"
                    val addedSec = if (iD >= 0) c.getLong(iD) else 0L
                    val size = if (iS >= 0) c.getLong(iS) else 0L
                    // vc216 §STEPS-INFORMATION: the first
                    // photo's own MediaStore picture rides the
                    // step's pics (his device, her read).
                    if (firstPic == null && iId >= 0) {
                        val pid = c.getLong(iId)
                        if (pid > 0) {
                            val uri = android.content.ContentUris.withAppendedId(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, pid
                            ).toString()
                            firstPic = NovaSteps.Pic(uri, uri, name)
                        }
                    }
                    lines.add("$name — ${if (addedSec > 0) fmtTime(addedSec * 1000) else "date unknown"} — ${size / 1024} KB")
                }
            }
            val partialNote = if (partial) "(Partial access: you selected some photos for Nova — she sees those; the rest stay invisible until you widen it.) " else ""
            if (lines.isEmpty()) {
                LegResult(true, partialNote + "No photos were found in the media store that Nova can read. (Scoped storage: Nova sees the photos Android's media store shows her — images inside other apps' private storage are not reachable.)")
            } else {
                val text = partialNote + "${lines.size} most recent photo(s):\n" + lines.mapIndexed { i, l -> "${i + 1}. $l" }.joinToString("\n")
                LegResult(
                    true, text,
                    payload = NovaStepPayload.photosPayload(text).copy(
                        pics = listOfNotNull(firstPic)
                    )
                )
            }
        } catch (e: Exception) {
            LegResult(false, "Reading photos failed on this phone: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun filesList(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("device_files")
        val roots = readableRoots(ctx)
        val rootPaths = roots.map { it.absolutePath }
        val pathArg = args.optString("path", "").trim()
        val dir = if (pathArg.isEmpty()) {
            roots.firstOrNull() ?: return LegResult(false, "Not done: no readable storage root was found on this phone.")
        } else {
            if (!pathWithinRoots(pathArg, rootPaths)) {
                return LegResult(false, "Not listed: $pathArg is outside the storage Nova can read (scoped storage — her own app storage plus the shared roots: ${rootPaths.joinToString(", ")}). Other apps' private storage is sealed by Android.")
            }
            File(pathArg)
        }
        // linuxaccess (2026-11-22, RC-2/RC-3): a shared-storage
        // path with the broad grant missing is named UP FRONT —
        // the ask fires from inside the app and the report says
        // what is missing — instead of a walled listing coming
        // back empty and reading as an empty folder.
        try {
            NovaReach.sharedWall(ctx, dir.absolutePath)?.let { return LegResult(false, it) }
        } catch (t: Throwable) {
            // The wall check is a courtesy seat: its own failure
            // never blocks the listing it guards.
        }
        if (!dir.isDirectory) return LegResult(false, "Not listed: ${dir.absolutePath} is not a directory Nova can read (it may not exist, or Android may be hiding it under scoped storage).")
        val limit = (if (args.has("limit")) args.optInt("limit", 100) else 100).coerceIn(1, 200)
        val all = (dir.listFiles()?.toList() ?: emptyList())
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        val shown = all.take(limit)
        val entries = shown.map { Triple(it.name, it.isDirectory, if (it.isFile) it.length() else 0L) }
        val listing = formatDirListing(dir.absolutePath, entries, all.size > shown.size)
        return LegResult(true, listing, payload = NovaStepPayload.listPayload(listing))
    }

    /** Cap on entries the storage stage of a search may visit
     *  across all readable roots before giving up — the walk is
     *  the last resort, and it stays bounded. */
    const val MAX_SEARCH_VISITS: Int = 5_000

    /**
     * device_files "search" (vc97 Item 4 — memory first): the
     * principal phone-file lookup, wired through NovaRetrieval
     * so the order is provable in code — MEMORY (her memories +
     * action history) → ARCHIVE (journal summaries, then the
     * snapshot index) → EXPORT_INDEX (exports.json) → STORAGE
     * (the bounded walk below), which runs ONLY when no earlier
     * stage answered. Before vc97 the only way to find a thing
     * was listing directory after directory; that rummage is
     * now the last stage of one staged lookup.
     */
    private fun filesSearch(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("device_files")
        val query = args.optString("query", "").trim()
            .ifEmpty { args.optString("path", "").trim() }
        if (query.isEmpty()) {
            return LegResult(false, "search needs a query — a name or words to look for.")
        }
        val roots = readableRoots(ctx)
        val storeDir = try {
            NovaStore.currentFile()?.parentFile
        } catch (e: Exception) {
            null
        }
        val stages = NovaRetrieval.liveStages(storeDir) { q -> storageNameSearch(q, roots) }
        val hit = NovaRetrieval.resolve(query, stages)
        return if (hit == null) {
            LegResult(
                true,
                "No match for “$query”. I checked in order: my memory, my in-app logs and " +
                    "snapshots, the index of what I have exported, and finally the phone " +
                    "storage I can read — none of them hold it."
            )
        } else {
            // vc108 G5: stop-at-first-hit stays the answering
            // rule, but the masking is named — a probe-only pass
            // over the LATER stages appends one line naming where
            // else the query would have matched (stage names +
            // titles only, no second detail).
            val note = NovaRetrieval.alsoFoundNote(
                NovaRetrieval.alsoFound(query, stages, hit.stage)
            )
            val hitText = NovaRetrieval.describe(hit) + (if (note.isNotEmpty()) "\n$note" else "")
            LegResult(
                true, hitText,
                payload = NovaStepPayload.searchPayload(hitText, hit.ref)
            )
        }
    }

    /**
     * The STORAGE stage of a search: a bounded name walk over
     * the readable roots (the SkillShelf walkTopDown pattern),
     * first file or directory whose NAME contains the query
     * (case-insensitive) wins. This is the existing storage
     * reach, demoted to last — it is only ever invoked by
     * NovaRetrieval.resolve as the STORAGE stage.
     */
    private fun storageNameSearch(query: String, roots: List<File>): NovaRetrieval.Hit? {
        val needle = query.lowercase()
        var visits = 0
        for (root in roots) {
            if (!root.isDirectory) continue
            try {
                for (f in root.walkTopDown().maxDepth(8)) {
                    if (++visits > MAX_SEARCH_VISITS) return null
                    if (f.name.lowercase().contains(needle)) {
                        return NovaRetrieval.Hit(
                            NovaRetrieval.Stage.STORAGE,
                            f.name,
                            "${f.absolutePath} (${if (f.isDirectory) "folder" else "${f.length() / 1024} KB"})",
                            f.absolutePath
                        )
                    }
                }
            } catch (e: Exception) {
                // An unreadable root is skipped, never fatal.
            }
        }
        return null
    }

    private fun filesReadText(args: JSONObject): LegResult {
        val ctx = ctxOrNull() ?: return noCtx("device_files")
        val pathArg = args.optString("path", "").trim()
        if (pathArg.isEmpty()) return LegResult(false, "read_text needs a path — the full path of a text file under a readable root.")
        val roots = readableRoots(ctx)
        if (!pathWithinRoots(pathArg, roots.map { it.absolutePath })) {
            return LegResult(false, "Not read: $pathArg is outside the storage Nova can read (scoped storage — her own app storage plus the shared roots). Other apps' private storage is sealed by Android.")
        }
        val f = File(pathArg)
        if (!f.isFile) return LegResult(false, "Not read: ${f.absolutePath} is not a file Nova can read (it may not exist, or Android may be hiding it under scoped storage).")
        // vc108 G4: an optional byte offset reads a long file in
        // 16 KB windows instead of the first window being a hard
        // ceiling. Offset absent (or 0) = today's behaviour,
        // byte-identical.
        val offset = (if (args.has("offset")) args.optInt("offset", 0) else 0).coerceAtLeast(0)
        if (offset > 0 && offset.toLong() >= f.length()) {
            return LegResult(false, "Not read: offset $offset is at or past the end of ${f.name} (${f.length()} bytes) — there is nothing there to read.")
        }
        return try {
            val bytes = f.inputStream().use { inp ->
                var toSkip = offset.toLong()
                while (toSkip > 0) {
                    val skipped = inp.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                val buf = ByteArray(MAX_TEXT_BYTES + 1)
                var off = 0
                while (off < buf.size) {
                    val n = inp.read(buf, off, buf.size - off)
                    if (n < 0) break
                    off += n
                }
                buf.copyOf(off)
            }
            val truncated = offset.toLong() + bytes.size < f.length() || bytes.size > MAX_TEXT_BYTES
            val body = if (truncated) bytes.copyOf(MAX_TEXT_BYTES) else bytes
            if (body.any { it == 0.toByte() }) {
                return LegResult(false, "Not read: ${f.name} does not look like a text file (it contains NUL bytes), so I will not dump it as text.")
            }
            val text = String(body, Charsets.UTF_8)
            val windowNote = when {
                offset > 0 && truncated ->
                    ", bytes $offset–${offset + body.size - 1} shown — more follows; read again with offset ${offset + body.size} to continue"
                offset > 0 -> ", bytes $offset–${offset + body.size - 1} shown"
                truncated -> ", first $MAX_TEXT_BYTES bytes shown"
                else -> ""
            }
            val readText = "— ${f.absolutePath} (${f.length()} bytes$windowNote) —\n$text"
            LegResult(true, readText, payload = NovaStepPayload.readPayload(readText, f.name))
        } catch (e: Exception) {
            LegResult(false, "Reading that file failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
