package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * NovaOpenCodeLink — vc220 (build 29): Nova's own link to
 * the OpenCode server on his computer, modelled on
 * NovaLink discipline (the charter at
 * ~/workspace/nova-opencode/CHARTER.md). A computer
 * counterpart, never merged with her own link:
 * NovaLink is her own terminal in the PC; OpenCode is
 * a CODING SESSION host — its sessions
 * work in his projects on the PC, and a paired Nova sits
 * beside one: she watches it, steers it, and carries its
 * approvals to him.
 *
 * THE PAIRING EXCHANGE (charter §2, from upstream's API
 * reference and its pairing implementation): on the PC,
 * `opencode pair` / `opencode pair --remote` mints a
 * one-time code (in memory only, single-use, five
 * minutes) and prints a link of exactly two things — an
 * origin and the code: http://<origin>/auth/connect/<code>.
 * No password, no key material rides in it. She redeems
 * the code at that origin (GET /auth/connect/<code>, a
 * JSON Accept) and receives a session token: stateless,
 * derived from the server's own password, good 30 days,
 * presented AS the password in HTTP Basic auth (username
 * always "opencode").
 *
 * THE TOKEN LIVES ONLY IN HER VAULT (slot "opencode-link",
 * NovaVault) — never in settings plaintext, never in a
 * journal line, never echoed by a refusal. The only
 * credential on this road is host-minted. THE SERVER
 * PASSWORD NEVER CROSSES AND IS NEVER ASKED: no field in
 * this file or its door can hold it. Her vault is NOT
 * synced to the server by this road; what crosses is
 * words — prompts (through the seat, while his steering
 * switch stands) and his approval answers.
 *
 * REVOCATION, NAMED (charter §2.5): upstream has no
 * per-device sign-out — the token is stateless. Unpairing
 * here forgets the token on this phone; the only road
 * that kills a leaked token everywhere is changing the
 * PC's server password, which signs every session out.
 * The door says this in plain words.
 *
 * CONNECTION HONESTY (NovaLink's grade): CONNECTED is
 * claimed only after paired + the token accepted + a live
 * read answers — GET /api/info reads as an OpenCode
 * server AND the session list accepts the token and
 * parses. A 401 is named for what it most likely is (the
 * PC signed every session out — pair again), never
 * retried in a loop. A pairing redeemed against an
 * unreachable origin is "paired, not reachable," said in
 * those words.
 *
 * TRANSPORT (charter §4): the link names ONE origin; its
 * road is classified and named — tailnet (.ts.net or a
 * 100.64/10 address; she rides the phone's Tailscale app,
 * she has no VPN of her own), LAN at home (a private
 * address), or the remote tunnel (an OpenTunnel origin,
 * or any public origin he minted with pair --url). A
 * localhost origin is REFUSED at intake, by name: a code
 * minted against the PC's own loopback pairs a browser on
 * that PC, not her — she cannot reach it from the phone.
 *
 * THE FENCED-OUT VERBS ARE ABSENT, NOT UNBUILT (charter
 * §6, LAW 18): this client has no shell verb, no command
 * verb, and no revert verb — those path shapes do not
 * exist in this file or its seat, and the fixture proves
 * the absence by grep. A prompt asks the session's agent;
 * a shell verb IS the command, and that order has not
 * been given.
 */
object NovaOpenCodeLink {

    const val VAULT_SLOT = "opencode-link"
    const val STATE_KEY = "opencodeLink.v1"

    /** The road a stored origin is, by its own address. */
    enum class Road(val label: String) {
        TAILNET("tailnet"), LAN("LAN"), TUNNEL("remote tunnel")
    }

    // ---------- the wire's paths (pinned; the fixture
    // holds these literals against the charter's table) --

    const val PATH_INFO = "/api/info"
    const val PATH_SESSIONS = "/api/session"

    fun redeemPath(code: String): String = "/auth/connect/$code"
    fun promptPath(sessionId: String): String = "/api/session/$sessionId/prompt"
    fun interruptPath(sessionId: String): String = "/api/session/$sessionId/interrupt"
    fun eventPath(sessionId: String): String = "/api/session/$sessionId/event"
    fun messagesPath(sessionId: String): String = "/api/session/$sessionId/message"
    fun legacyMessagesPath(sessionId: String): String = "/session/$sessionId/message"
    fun permListPath(sessionId: String): String = "/api/session/$sessionId/permission"
    fun permReplyPath(sessionId: String, requestId: String): String =
        "/api/session/$sessionId/permission/$requestId/reply"

    fun questionListPath(sessionId: String): String = "/api/session/$sessionId/question"
    fun questionReplyPath(sessionId: String, requestId: String): String =
        "/api/session/$sessionId/question/$requestId/reply"

    fun questionRejectPath(sessionId: String, requestId: String): String =
        "/api/session/$sessionId/question/$requestId/reject"

    // ---------- the pairing intake parser (pure) --------

    /** The outcome of reading one pairing input. On
     *  failure [ok] is false, [reason] says why in plain
     *  words, and every other field is empty — a refused
     *  input yields nothing, and the code is never echoed
     *  anywhere (not in the reason, not in a journal). */
    data class PairingParse(
        val ok: Boolean,
        val origin: String,
        val code: String,
        val road: Road?,
        val reason: String
    )

    private fun parseFail(reason: String): PairingParse =
        PairingParse(false, "", "", null, reason)

    /** Classify one origin's road from its host: a tailnet
     *  name (.ts.net) or a 100.64.0.0/10 address is the
     *  tailnet; a private address or a .local name is the
     *  home LAN; anything else public is the remote road
     *  (an OpenTunnel origin, or one he minted himself). */
    fun roadOf(origin: String): Road {
        val host = origin.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        if (host.endsWith(".ts.net")) return Road.TAILNET
        if (host.endsWith(".local")) return Road.LAN
        val octets = host.split('.').map { it.toIntOrNull() }
        if (octets.size == 4 && octets.all { it != null }) {
            val a = octets[0]!!; val b = octets[1]!!
            if (a == 100 && b in 64..127) return Road.TAILNET
            if (a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)) return Road.LAN
        }
        return Road.TUNNEL
    }

    private fun isLoopback(origin: String): Boolean {
        val host = origin.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
    }

    private fun originOk(origin: String): String? {
        if (!origin.startsWith("http://") && !origin.startsWith("https://")) {
            return "That link's address does not read as an http(s) origin — it is incomplete or damaged."
        }
        val host = origin.substringAfter("://").substringBefore('/').substringBefore(':')
        if (host.isEmpty()) {
            return "That link names no computer address — it is incomplete."
        }
        if (isLoopback(origin)) {
            return "That link points at the computer's own loopback (localhost) — a code minted there pairs a browser on that PC, not Nova; she cannot reach it from this phone. Run opencode pair where the computer listens on your tailnet or home network (or pair --remote), and paste that link."
        }
        return null
    }

    /**
     * Parse a pasted OpenCode pairing input by its
     * STRUCTURE (charter §2): the full link
     * (http://<origin>/auth/connect/<code>), or the bare
     * code — which redeems against [standingOrigin] (the
     * origin already on record, e.g. re-pairing after the
     * PC signed every session out) and refuses, named,
     * when no origin stands. Pure and Android-free. Only
     * the origin and the code are carried out; nothing
     * else in the link is read.
     */
    fun parsePairingInput(raw: String, standingOrigin: String): PairingParse {
        val input = raw.trim()
        if (input.isEmpty()) {
            return parseFail("That pairing input is empty — paste the link the computer shows first.")
        }
        val marker = "/auth/connect/"
        val idx = input.indexOf(marker)
        if (idx >= 0) {
            val origin = input.substring(0, idx).trim().trimEnd('/')
            val code = input.substring(idx + marker.length)
                .substringBefore('?').substringBefore('#').substringBefore('/').trim()
            if (code.length < 6) {
                return parseFail("That link's pairing code does not read as a code — it may be damaged or only partly pasted.")
            }
            originOk(origin)?.let { return parseFail(it) }
            return PairingParse(true, origin, code, roadOf(origin), "")
        }
        if (input.contains("://") || input.contains('/')) {
            return parseFail("That is not an OpenCode pairing link — it carries no /auth/connect/ code. Paste the link opencode pair prints on the computer.")
        }
        // The bare code: the last segment of the printed
        // link, typed or pasted alone.
        if (input.length < 6 || input.any { it.isWhitespace() }) {
            return parseFail("That does not read as a pairing code — paste the whole link opencode pair prints, or the code by itself.")
        }
        if (standingOrigin.isEmpty()) {
            return parseFail("A bare code names no computer — the first pairing needs the whole link, so Nova learns the computer's address. Paste the full link opencode pair prints.")
        }
        originOk(standingOrigin)?.let { return parseFail(it) }
        return PairingParse(true, standingOrigin, input, roadOf(standingOrigin), "")
    }

    // ---------- pairing state (over a settings-shaped root)

    fun stateRoot(settings: JSONObject): JSONObject {
        val root = settings.optJSONObject(STATE_KEY)
        if (root != null) return root
        val fresh = JSONObject()
            .put("paired", false)
            .put("origin", "")
            .put("pcName", "")
            .put("road", "")
            .put("sessionId", "")
            .put("sessionTitle", "")
            .put("seatOn", false)
            .put("steerOn", false)
            .put("verified", false)
            .put("lastCheckMs", 0L)
            .put("lastResult", "")
            .put("lastPollMs", 0L)
            .put("lastReadMs", 0L)
            .put("sessionActive", false)
            .put("lastStepLine", "")
            .put("lastSeenKeys", JSONArray())
            .put("pendingPerms", JSONArray())
            .put("pendingQuestions", JSONArray())
        settings.put(STATE_KEY, fresh)
        return fresh
    }

    fun isPaired(root: JSONObject): Boolean = root.optBoolean("paired", false)

    fun seatOn(root: JSONObject): Boolean = root.optBoolean("seatOn", false)

    fun steerOn(root: JSONObject): Boolean = root.optBoolean("steerOn", false)

    /** The seat is live only when BOTH stand: paired by
     *  his hand, and his seat switch on (NovaBus's rule). */
    fun seatLive(root: JSONObject): Boolean = isPaired(root) && seatOn(root)

    /** Steering is live only when the seat stands AND his
     *  second, separate steering switch is on — the two
     *  switches are never merged (charter §6). */
    fun steerLive(root: JSONObject): Boolean = seatLive(root) && steerOn(root)

    fun originOf(root: JSONObject): String = root.optString("origin", "")

    fun designatedId(root: JSONObject): String = root.optString("sessionId", "")

    /** Record a completed pairing: the computer's address
     *  and its road. Pairing does NOT open either road —
     *  both switches stay as they stand (off, on a fresh
     *  pair), any earlier verification is void (the new
     *  pairing must verify on its own), and the designated
     *  session is forgotten (the new token's first check
     *  names the most recently active one). The token is
     *  NOT recorded here — it lives in the vault only. */
    fun recordPairing(root: JSONObject, parsed: PairingParse) {
        root.put("paired", true)
        root.put("bakeSeeded", true)
        root.put("origin", parsed.origin)
        root.put("road", parsed.road?.label ?: "")
        root.put("verified", false)
        root.put("sessionId", "")
        root.put("sessionTitle", "")
        root.put("sessionActive", false)
        root.put("lastStepLine", "")
        root.put("lastSeenKeys", JSONArray())
        root.put("pendingPerms", JSONArray())
        root.put("pendingQuestions", JSONArray())
        root.put("lastResult", "")
    }

    /** Close the roads and forget the pairing whole: the
     *  origin, the designated session, the standing asks.
     *  (The vault token is removed by the shell — unpair
     *  forgets the road entire. Upstream cannot be told:
     *  there is no per-device sign-out; the door says so.) */
    fun unpair(root: JSONObject) {
        root.put("paired", false)
        root.put("origin", "")
        root.put("pcName", "")
        root.put("road", "")
        root.put("sessionId", "")
        root.put("sessionTitle", "")
        root.put("seatOn", false)
        root.put("steerOn", false)
        root.put("verified", false)
        root.put("sessionActive", false)
        root.put("lastStepLine", "")
        root.put("lastSeenKeys", JSONArray())
        root.put("pendingPerms", JSONArray())
        root.put("pendingQuestions", JSONArray())
        root.put("lastResult", "")
    }

    /** His seat switch. Turning it ON refuses, named,
     *  while unpaired — a switch cannot open a road that
     *  does not exist (NovaBus's rule, carried whole). */
    fun setSeat(root: JSONObject, on: Boolean): String? {
        if (on && !isPaired(root)) {
            return "OpenCode is not paired yet — pair Nova with the computer first, then switch the seat on."
        }
        root.put("seatOn", on)
        return null
    }

    /** His steering switch — the second switch, never
     *  merged with the seat. Same unpaired refusal. */
    fun setSteer(root: JSONObject, on: Boolean): String? {
        if (on && !isPaired(root)) {
            return "OpenCode is not paired yet — pair Nova with the computer first, then switch steering on."
        }
        root.put("steerOn", on)
        return null
    }

    fun setDesignated(root: JSONObject, sessionId: String, title: String) {
        root.put("sessionId", sessionId)
        root.put("sessionTitle", title)
        // A new designation starts a fresh read: nothing
        // from the old session may land as the new one's.
        root.put("lastSeenKeys", JSONArray())
        root.put("sessionActive", false)
        root.put("lastStepLine", "")
    }

    // ---------- journal lines (NovaBus mould, pure) -----

    fun pairJournalLine(origin: String): String =
        "OpenCode link: paired with the server at $origin — the session token is in the vault, shown nowhere; both switches stand as they were."

    fun unpairJournalLine(): String =
        "OpenCode link: unpaired — the origin, the designated session and the vault token are forgotten on this phone."

    fun switchJournalLine(which: String, on: Boolean): String =
        "OpenCode link: the $which switch is ${if (on) "ON" else "OFF"} (his hand)."

    fun crossingLine(kind: String, detail: String): String =
        "OpenCode crossing ($kind): $detail"

    fun failureLine(stage: String, why: String): String =
        "OpenCode link failed at $stage: $why"

    // ---------- the wire (pure builders + parsers) ------

    /** v2 reads may wrap their payload in a "data"
     *  envelope; the bare shape stands too. Returns the
     *  payload object, or the root when no envelope. */
    private fun unwrapObject(root: JSONObject): JSONObject =
        root.optJSONObject("data") ?: root

    private fun unwrapArray(body: String, key: String): JSONArray? {
        return try {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) return JSONArray(trimmed)
            val root = JSONObject(trimmed)
            val data = root.opt("data")
            if (data is JSONArray) return data
            val keyed = root.opt(key)
            if (keyed is JSONArray) return keyed
            if (data is JSONObject) {
                val inner = data.opt(key)
                if (inner is JSONArray) return inner
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** The redemption's answer: the session token, at the
     *  root or under the data envelope. Null when the body
     *  does not read as a redemption. The token is returned
     *  to the caller, whose only permitted act is storing
     *  it in the vault. */
    fun parseTokenReply(body: String): String? {
        return try {
            val root = JSONObject(body)
            val direct = root.optString("token", "").trim()
            if (direct.isNotEmpty()) return direct
            val inner = root.optJSONObject("data")?.optString("token", "")?.trim() ?: ""
            if (inner.isNotEmpty()) inner else null
        } catch (e: Exception) {
            null
        }
    }

    /** A refusal body's own words — quoted in the report,
     *  never the code or the token. */
    fun refusalText(body: String): String {
        return try {
            val root = JSONObject(body)
            val err = root.optString("error", "").trim()
                .ifEmpty { root.optString("message", "").trim() }
                .ifEmpty { root.optJSONObject("data")?.optString("message", "")?.trim() ?: "" }
            err
        } catch (e: Exception) {
            ""
        }
    }

    /** GET /api/info's answer, read tolerantly: the
     *  server's version when it names one. Null when the
     *  body does not read as a JSON object at all — an
     *  answer that is not the server's shape is not
     *  claimed as the server. */
    data class Info(val version: String)

    fun parseInfo(body: String): Info? {
        return try {
            val root = JSONObject(body)
            val o = unwrapObject(root)
            Info(o.optString("version", "").trim())
        } catch (e: Exception) {
            null
        }
    }

    data class Session(
        val id: String,
        val title: String,
        val directory: String,
        val parentId: String,
        val updatedMs: Long
    )

    /** GET /api/session's list: an array at the root, or
     *  under the data envelope. A session is its id; the
     *  title falls back to the id when the server names
     *  none. Null when the body does not read as a list. */
    fun parseSessions(body: String): List<Session>? {
        val arr = unwrapArray(body, "sessions") ?: return null
        val out = ArrayList<Session>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) continue
            val time = o.optJSONObject("time")
            val updated = time?.optLong("updated", 0L) ?: o.optLong("updated", 0L)
            out.add(
                Session(
                    id,
                    o.optString("title", "").trim().ifEmpty { id },
                    o.optString("directory", "").trim(),
                    o.optString("parentID", "").trim().ifEmpty { o.optString("parentId", "").trim() },
                    updated
                )
            )
        }
        return out
    }

    /** The seat's default session (charter fork F6): the
     *  most recently active top-level session — a child
     *  session (a subtask) renders inside its parent and
     *  is never the designation. */
    fun defaultSession(sessions: List<Session>): Session? =
        sessions.filter { it.parentId.isEmpty() }.maxByOrNull { it.updatedMs }
            ?: sessions.maxByOrNull { it.updatedMs }

    /** POST /api/session/{id}/prompt's body: his words as
     *  the prompt text — queued into the session's inbox,
     *  never blocking (charter §3). */
    fun promptBody(text: String): String =
        JSONObject().put("text", text).toString()

    // ----- session messages: the steps inside the steps -

    /** One part of a session message, read off the
     *  server's own record (charter §3): a text part's
     *  words, a tool part's name + state + input + output,
     *  a subtask's prompt, a step boundary. Nothing here
     *  is composed — the renderer (NovaOpenCodeSeat) shows
     *  what the server recorded. */
    data class Part(
        val kind: String,
        val callId: String,
        val toolName: String,
        val state: String,
        val title: String,
        val text: String,
        val inputText: String,
        val output: String,
        val error: String
    )

    data class SessionMessage(
        val id: String,
        val role: String,
        val createdMs: Long,
        val complete: Boolean,
        val cost: Double,
        val tokensIn: Long,
        val tokensOut: Long,
        val parts: List<Part>,
        val parentId: String = ""
    )

    private fun clipJson(v: Any?): String {
        if (v == null) return ""
        return when (v) {
            is String -> v
            else -> v.toString()
        }
    }

    private fun partOf(o: JSONObject): Part {
        val type = o.optString("type", "").trim()
        return when (type) {
            "text" -> Part(
                "text", "", "", "", "",
                o.optString("text", ""), "", "", ""
            )
            "tool" -> {
                val st = o.optJSONObject("state")
                val status = st?.optString("status", "")?.trim() ?: ""
                val title = (st?.optString("title", "") ?: "").trim()
                    .ifEmpty { o.optString("title", "").trim() }
                Part(
                    "tool",
                    o.optString("callID", "").trim().ifEmpty { o.optString("callId", "").trim() }
                        .ifEmpty { o.optString("id", "").trim() },
                    o.optString("tool", "").trim(),
                    status, title, "",
                    clipJson(st?.opt("input")),
                    (st?.optString("output", "") ?: "").trim(),
                    (st?.optString("error", "") ?: "").trim()
                )
            }
            "subtask" -> Part(
                "subtask", "", "", "", "",
                o.optString("description", "").trim()
                    .ifEmpty { o.optString("prompt", "").trim() },
                o.optString("agent", "").trim(), "", ""
            )
            "step-start" -> Part("step-start", "", "", "", "", "", "", "", "")
            "step-finish" -> Part("step-finish", "", "", "", "", "", "", "", "")
            "reasoning" -> Part(
                "reasoning", "", "", "", "",
                o.optString("text", ""), "", "", ""
            )
            else -> Part("other", "", "", "", "", "", "", "", "")
        }
    }

    /** The session's messages (GET .../message): an array
     *  of {info, parts}. A message reads complete when its
     *  info names a completion time or a step-finish part
     *  stands in it — the renderer lands a text part only
     *  once its message is complete, so a half-streamed
     *  sentence never lands as the session's word. Null
     *  when the body does not read as a message list. */
    fun parseMessages(body: String): List<SessionMessage>? {
        val arr = unwrapArray(body, "messages") ?: return null
        val out = ArrayList<SessionMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val info = o.optJSONObject("info") ?: o
            val id = info.optString("id", "").trim()
                .ifEmpty { o.optString("id", "").trim() }
            if (id.isEmpty()) continue
            val role = info.optString("role", "").trim()
                .ifEmpty { o.optString("role", "").trim() }
            val time = info.optJSONObject("time")
            val created = time?.optLong("created", 0L) ?: 0L
            val parts = ArrayList<Part>()
            val pArr = o.optJSONArray("parts")
            if (pArr != null) {
                for (j in 0 until pArr.length()) {
                    val p = pArr.optJSONObject(j) ?: continue
                    parts.add(partOf(p))
                }
            }
            // A user message is complete by nature (a
            // prompt does not stream); an assistant message
            // reads complete when its info names a
            // completion time or a step-finish part stands.
            val complete = role == "user" || (time?.has("completed") == true) ||
                parts.any { it.kind == "step-finish" }
            val tokens = info.optJSONObject("tokens")
            out.add(
                SessionMessage(
                    id, role, created, complete,
                    info.optDouble("cost", 0.0),
                    tokens?.optLong("input", 0L) ?: 0L,
                    tokens?.optLong("output", 0L) ?: 0L,
                    parts, info.optString("parentID", "").ifEmpty { info.optString("parentId", "") }
                )
            )
        }
        return out
    }

    /** The message read, over the v2 surface with the
     *  legacy session route as the named fallback on a
     *  404 only (the two surfaces are both upstream's;
     *  charter §3 lists the read in the session routes and
     *  the v2 projected surface beside it). Null when
     *  neither answers as a message list. */
    fun readMessages(
        transport: OpenCodeTransport, origin: String, token: String, sessionId: String
    ): List<SessionMessage>? {
        val primary = try {
            transport.request("GET", origin, messagesPath(sessionId), token, null)
        } catch (e: Exception) {
            return null
        }
        if (primary.code == 404) {
            val legacy = try {
                transport.request("GET", origin, legacyMessagesPath(sessionId), token, null)
            } catch (e: Exception) {
                return null
            }
            if (legacy.code !in 200..299) return null
            return parseMessages(legacy.body)
        }
        if (primary.code !in 200..299) return null
        return parseMessages(primary.body)
    }

    // ----- permissions + questions: his to answer --------

    /** The reply values the API takes for a permission
     *  (charter §3). "always" is the sharpest: it saves a
     *  standing permission on his PC. */
    val PERMISSION_REPLIES = listOf("once", "always", "reject")

    fun isPermissionReply(s: String): Boolean = s in PERMISSION_REPLIES

    fun permissionReplyBody(reply: String): String =
        JSONObject().put("reply", reply).toString()

    /** One standing permission ask, in the server's own
     *  fields: what it wants to do (the permission or
     *  action name) and what it wants to do it to (the
     *  patterns or resources). The words are the server's
     *  values, rendered plainly — never embellished. */
    data class PermAsk(
        val id: String,
        val sessionId: String,
        val permission: String,
        val patterns: List<String>
    )

    private fun stringList(o: JSONObject, key: String): List<String> {
        val arr = o.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun permAskOf(o: JSONObject): PermAsk? {
        val id = o.optString("id", "").trim()
        if (id.isEmpty()) return null
        val permission = o.optString("permission", "").trim()
            .ifEmpty { o.optString("action", "").trim() }
            .ifEmpty { "an action" }
        val patterns = stringList(o, "patterns").ifEmpty { stringList(o, "resources") }
        return PermAsk(
            id,
            o.optString("sessionID", "").trim().ifEmpty { o.optString("sessionId", "").trim() },
            permission, patterns
        )
    }

    fun parsePermAsks(body: String): List<PermAsk>? {
        val arr = unwrapArray(body, "requests") ?: return null
        val out = ArrayList<PermAsk>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            permAskOf(o)?.let { out.add(it) }
        }
        return out
    }

    /** The ask as it lands in the room: the server's
     *  values in a plain frame, and where he answers. */
    fun permAskLine(ask: PermAsk): String {
        val what = if (ask.patterns.isEmpty()) ask.permission
        else "${ask.permission} — ${ask.patterns.joinToString(", ")}"
        return "OpenCode is asking: may it $what? Your call — answer in Settings › Link › OpenCode (allow once, always allow, or reject)."
    }

    data class Question(val header: String, val question: String, val options: List<String>)

    data class QuestionAsk(
        val id: String,
        val sessionId: String,
        val questions: List<Question>
    )

    private fun questionAskOf(o: JSONObject): QuestionAsk? {
        val id = o.optString("id", "").trim()
        if (id.isEmpty()) return null
        val qArr = o.optJSONArray("questions") ?: return null
        val questions = ArrayList<Question>()
        for (i in 0 until qArr.length()) {
            val q = qArr.optJSONObject(i) ?: continue
            val opts = ArrayList<String>()
            val oArr = q.optJSONArray("options")
            if (oArr != null) {
                for (j in 0 until oArr.length()) {
                    val item = oArr.opt(j)
                    val label = when (item) {
                        is JSONObject -> item.optString("label", "").trim()
                        is String -> item.trim()
                        else -> ""
                    }
                    if (label.isNotEmpty()) opts.add(label)
                }
            }
            questions.add(
                Question(
                    q.optString("header", "").trim(),
                    q.optString("question", "").trim(),
                    opts
                )
            )
        }
        if (questions.isEmpty()) return null
        return QuestionAsk(
            id,
            o.optString("sessionID", "").trim().ifEmpty { o.optString("sessionId", "").trim() },
            questions
        )
    }

    fun parseQuestionAsks(body: String): List<QuestionAsk>? {
        val arr = unwrapArray(body, "requests") ?: return null
        val out = ArrayList<QuestionAsk>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            questionAskOf(o)?.let { out.add(it) }
        }
        return out
    }

    /** His answers to a question ask: one answer per
     *  question, each his words (or his picked option's
     *  label — the door passes exactly what he chose). */
    fun questionReplyBody(answers: List<String>): String {
        val outer = JSONArray()
        for (a in answers) {
            outer.put(JSONArray().put(a))
        }
        return JSONObject().put("answers", outer).toString()
    }

    /** The ask as it lands in the room: the agent's own
     *  question, its options when it offers any, and
     *  where he answers. */
    fun questionAskLine(ask: QuestionAsk): String {
        val first = ask.questions.firstOrNull()
        val q = first?.question ?: "a question"
        val opts = if (first != null && first.options.isNotEmpty())
            " (${first.options.joinToString(" · ")})" else ""
        val more = if (ask.questions.size > 1) " (+${ask.questions.size - 1} more)" else ""
        return "OpenCode asks: $q$opts$more — answer in Settings › Link › OpenCode."
    }

    // ----- the standing asks, in the state root ----------

    fun permsOf(root: JSONObject): List<PermAsk> {
        val arr = root.optJSONArray("pendingPerms") ?: return emptyList()
        val out = ArrayList<PermAsk>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            permAskOf(o)?.let { out.add(it) }
        }
        return out
    }

    fun putPerms(root: JSONObject, asks: List<PermAsk>) {
        val arr = JSONArray()
        for (a in asks) {
            val pats = JSONArray()
            for (p in a.patterns) pats.put(p)
            arr.put(
                JSONObject().put("id", a.id).put("sessionID", a.sessionId)
                    .put("permission", a.permission).put("patterns", pats)
            )
        }
        root.put("pendingPerms", arr)
    }

    fun questionsOf(root: JSONObject): List<QuestionAsk> {
        val arr = root.optJSONArray("pendingQuestions") ?: return emptyList()
        val out = ArrayList<QuestionAsk>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            questionAskOf(o)?.let { out.add(it) }
        }
        return out
    }

    fun putQuestions(root: JSONObject, asks: List<QuestionAsk>) {
        val arr = JSONArray()
        for (a in asks) {
            val qArr = JSONArray()
            for (q in a.questions) {
                val opts = JSONArray()
                for (op in q.options) opts.put(op)
                qArr.put(
                    JSONObject().put("header", q.header).put("question", q.question)
                        .put("options", opts)
                )
            }
            arr.put(
                JSONObject().put("id", a.id).put("sessionID", a.sessionId)
                    .put("questions", qArr)
            )
        }
        root.put("pendingQuestions", arr)
    }

    // ----- the event stream (pure line reader) -----------

    data class StreamEvent(val type: String, val sessionId: String)

    /** One line of the SSE stream, read purely: a data
     *  line (or a bare JSON line) carrying an event
     *  {type, properties}. Anything else — heartbeats,
     *  comments, blanks — reads as no event. The follow
     *  (NovaOpenCodeSeat) treats every event as a trigger
     *  to RE-READ the session, never as the record itself:
     *  the stream is volatile by contract (charter §3), so
     *  on reconnect and on every event the messages are
     *  re-read and only the server's records land. */
    fun parseEventLine(raw: String): StreamEvent? {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith(":")) return null
        val payload = when {
            line.startsWith("data:") -> line.substringAfter("data:").trim()
            line.startsWith("{") -> line
            else -> return null
        }
        if (payload.isEmpty() || payload == "[DONE]") return null
        return try {
            val root = JSONObject(payload)
            val type = root.optString("type", "").trim()
            if (type.isEmpty()) return null
            val props = root.optJSONObject("properties") ?: root.optJSONObject("data") ?: root
            val sid = props.optString("sessionID", "").trim()
                .ifEmpty { props.optString("sessionId", "").trim() }
            StreamEvent(type, sid)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- the transports --------------------------

    data class Reply(val code: Int, val body: String)

    /** One request to the server. The session token rides
     *  as the Basic-auth password (username "opencode");
     *  an empty token sends no auth header — that is the
     *  redemption's shape (the code is the credential).
     *  Throwing names the failure — the shell journals it
     *  and reports the crossing as failed, with the stage. */
    fun interface OpenCodeTransport {
        fun request(method: String, baseUrl: String, path: String, token: String, body: String?): Reply
    }

    fun basicAuth(token: String): String =
        "Basic " + Base64.getEncoder()
            .encodeToString("opencode:$token".toByteArray(Charsets.UTF_8))

    /** The production transport: HttpURLConnection, the
     *  token as the Basic password, a JSON Accept (an app
     *  redeeming a pairing code is answered with the token
     *  as JSON, not the browser's redirect), plain
     *  timeouts, the response body read whole. */
    class HttpOpenCodeTransport : OpenCodeTransport {
        override fun request(method: String, baseUrl: String, path: String, token: String, body: String?): Reply {
            val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Accept", "application/json")
                if (token.isNotEmpty()) conn.setRequestProperty("Authorization", basicAuth(token))
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                return Reply(code, text)
            } finally {
                conn.disconnect()
            }
        }
    }

    /** The event stream's seam: open the stream, deliver
     *  each raw line until it ends, and return why it
     *  ended, in plain words. */
    fun interface OpenCodeEventStream {
        fun stream(baseUrl: String, path: String, token: String, onLine: (String) -> Unit): String
    }

    /** The production stream: the same HTTP discipline,
     *  held open. A long quiet deadline (five minutes)
     *  bounds a silently dead stream — its ending is
     *  named, and the follow re-reads before it reports. */
    class HttpOpenCodeEventStream : OpenCodeEventStream {
        override fun stream(baseUrl: String, path: String, token: String, onLine: (String) -> Unit): String {
            val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 15_000
                conn.readTimeout = 300_000
                conn.setRequestProperty("Accept", "text/event-stream")
                if (token.isNotEmpty()) conn.setRequestProperty("Authorization", basicAuth(token))
                val code = conn.responseCode
                if (code !in 200..299) {
                    return "the server answered the event stream with HTTP $code"
                }
                val reader = conn.inputStream.bufferedReader(Charsets.UTF_8)
                while (true) {
                    val line = reader.readLine() ?: return "the server closed the stream"
                    onLine(line)
                }
            } catch (e: Exception) {
                return "the stream ended: ${e.message ?: "no answer"}"
            } finally {
                conn.disconnect()
            }
        }
    }

    // ---------- the token's vault door ------------------

    /** The session token's only home, behind a seam so
     *  the pairing flow can be exercised whole on the
     *  host: the production door is NovaVault's encrypted
     *  slot; a fixture's door is its own. Nothing else in
     *  this file touches the token's storage. */
    interface TokenVault {
        fun store(token: String): Boolean
        fun read(): String
        fun remove()
    }

    object VaultTokenVault : TokenVault {
        override fun store(token: String): Boolean = NovaVault.storeKey(VAULT_SLOT, token)
        override fun read(): String = try {
            NovaVault.plainKey(VAULT_SLOT)
        } catch (e: Exception) {
            ""
        }

        override fun remove() = NovaVault.removeKey(VAULT_SLOT)
    }

    // ---------- Android-side state ----------------------

    fun ocRoot(): JSONObject = stateRoot(NovaStore.settings())

    fun saveOc() {
        try {
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    fun journalOc(stage: String, line: String) {
        try {
            NovaJournal.write("opencode-link", stage, line)
        } catch (e: Exception) {
            // The journal must never take the product down.
        }
    }

    /** Bake-seed (owner 2026-12-14): a build carrying baked
     *  OpenCode slots (origin + session token, minted fresh
     *  at build time — pairing codes burn in five minutes
     *  and cannot be baked) stores them exactly like a
     *  redeemed pairing, only when the standing pairing
     *  differs. The token is reassembled in memory only
     *  and never logged. Seat/steering switches are the
     *  owner's own and stay untouched. */
    fun seedBakedOpenCode(ctx: Context) {
        try {
            val origin = NovaBakedKeys.keyFor("opencode-origin").trim()
            val token = NovaBakedKeys.keyFor("opencode-token").trim()
            if (origin.isEmpty() || token.length < 8 || token.any { it.isWhitespace() }) return
            if (originOk(origin) != null) return
            try {
                if (!NovaStore.isLoaded()) NovaStore.init(ctx)
            } catch (e: Exception) {
                // Fail closed below on the store doors.
            }
            val root = ocRoot()
            if (root.optBoolean("bakeSeeded", false)) return
            val stored = try { VaultTokenVault.read() } catch (e: Exception) { "" }
            if (isPaired(root) && originOf(root) == origin && stored == token) return
            if (!VaultTokenVault.store(token)) return
            recordPairing(root, PairingParse(true, origin, "", roadOf(origin), ""))
            saveOc()
        } catch (e: Exception) {
            // Fail closed: no seed, no pairing change.
        }
    }

    fun paired(): Boolean = try {
        NovaStore.isLoaded() && isPaired(ocRoot())
    } catch (e: Exception) {
        false
    }

    fun seatLive(): Boolean = try {
        NovaStore.isLoaded() && seatLive(ocRoot())
    } catch (e: Exception) {
        false
    }

    fun steerLive(): Boolean = try {
        NovaStore.isLoaded() && steerLive(ocRoot())
    } catch (e: Exception) {
        false
    }

    /** Whether the designated session stood EXECUTING at
     *  the seat's last read — the read his STOP fans out
     *  on (NovaChat.requestStop). False whenever the seat
     *  is not live: a stop reaches nothing that is not
     *  standing. */
    fun sessionActive(): Boolean = try {
        NovaStore.isLoaded() && seatLive(ocRoot()) && ocRoot().optBoolean("sessionActive", false)
    } catch (e: Exception) {
        false
    }

    /** The session token, from the vault only. "" when
     *  none stands — callers treat that as unpaired,
     *  whatever the state root claims (fail-closed,
     *  NovaLink's rule). */
    fun sessionToken(): String = VaultTokenVault.read()

    /** The ONE door-state derivation every surface reads:
     *  CONNECTED only while a pairing stands AND the last
     *  live check verified it (paired + token accepted +
     *  GET /api/info answered as the server); PAIRED when
     *  a pairing is stored; NOT_PAIRED otherwise. */
    fun doorState(): String {
        if (!paired()) return "NOT_PAIRED"
        return if (ocRoot().optBoolean("verified", false)) "CONNECTED" else "PAIRED"
    }

    fun isConnected(): Boolean = doorState() == "CONNECTED"

    /** The status line every surface shows, in plain
     *  words: the door state, the computer's address and
     *  its road, the designated session, the two switches,
     *  and when she last checked + what it found.
     *  "Connected" appears only in the CONNECTED state. */
    fun statusText(ctx: Context): String {
        if (!paired()) {
            return "Not paired — on the computer, run opencode pair (or opencode pair --remote) and paste the link it prints below. Pairing alone opens nothing: the group seat and steering each have their own switch."
        }
        val root = ocRoot()
        val origin = root.optString("origin", "")
        val road = root.optString("road", "")
        val lead = when (doorState()) {
            "CONNECTED" -> "Connected — the OpenCode server at $origin answered her token and read as itself, over $road."
            else -> "Paired with the OpenCode server at $origin — not connected right now."
        }
        val title = root.optString("sessionTitle", "")
        val sessionText = if (title.isNotEmpty()) "The seat fronts the session \"$title\"."
        else "No session is designated yet — the first check names the most recently active one."
        val seat = if (seatOn(root)) "The group seat is ON." else "The group seat is OFF."
        val steer = if (steerOn(root)) "Steering is ON." else "Steering is OFF."
        var lastMs = 0L
        var lastResult = ""
        try {
            lastMs = root.optLong("lastCheckMs", 0L)
            lastResult = root.optString("lastResult", "")
        } catch (e: Exception) {
        }
        val last = if (lastMs > 0L) {
            val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(lastMs))
            if (lastResult.isNotEmpty()) "Last checked $whenText — $lastResult" else "Last checked $whenText."
        } else {
            "She has not checked yet."
        }
        return "$lead $sessionText $seat $steer $last"
    }

    /** Record one check outcome on a root: lastCheckMs,
     *  lastResult, and the verified flag exactly as the
     *  check found it — a failure clears it. */
    private fun recordOutcome(root: JSONObject, nowMs: Long, ok: Boolean, result: String) {
        root.put("lastCheckMs", nowMs)
        root.put("lastResult", result)
        root.put("verified", ok)
    }

    /**
     * The live check's core, pure over (root, token,
     * transport): the server's /api/info answers AND
     * accepts the token, the answer reads as an OpenCode
     * server, AND the session list accepts the token and
     * parses. Only then is the root verified. The check
     * also keeps the designation honest: a standing pick
     * that still stands is kept; a gone or empty pick is
     * replaced by the most recently active session
     * (charter fork F6). A 401 is named for what it most
     * likely is — the PC signed every session out when
     * its password changed — never retried in a loop.
     */
    fun checkCore(root: JSONObject, token: String, transport: OpenCodeTransport, nowMs: Long): Pair<Boolean, String> {
        if (!isPaired(root)) return false to "not paired — there is nothing to check."
        if (token.isEmpty()) {
            val why = "the vault holds no session token — the pairing is incomplete; unpair and pair again."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        val origin = originOf(root)
        if (origin.isEmpty()) {
            val why = "the pairing names no computer address — unpair and pair again with the whole link."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        val info = try {
            transport.request("GET", origin, PATH_INFO, token, null)
        } catch (e: Exception) {
            val why = "the server at $origin could not be reached: ${e.message ?: "no answer"} — paired, not reachable."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        if (info.code == 401) {
            val why = "the PC refused her token (HTTP 401) — the PC may have signed every session out (its server password changed). Pair again with a fresh link."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        if (info.code !in 200..299) {
            val why = "the server at $origin answered its info door with HTTP ${info.code}."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        if (parseInfo(info.body) == null) {
            val why = "the server at $origin answered, but its answer did not read as an OpenCode server — not claimed as connected."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        val list = try {
            transport.request("GET", origin, PATH_SESSIONS, token, null)
        } catch (e: Exception) {
            val why = "the server at $origin answered its info door but the session list could not be read: ${e.message ?: "no answer"}."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        if (list.code !in 200..299) {
            val why = "the server at $origin refused the session list (HTTP ${list.code})."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        val sessions = parseSessions(list.body)
        if (sessions == null) {
            val why = "the server at $origin answered, but its session list did not read as OpenCode's own — not claimed as connected."
            recordOutcome(root, nowMs, false, why)
            return false to why
        }
        val standing = designatedId(root)
        if (standing.isEmpty() || sessions.none { it.id == standing }) {
            val d = defaultSession(sessions)
            if (d != null) setDesignated(root, d.id, d.title)
            else {
                root.put("sessionId", "")
                root.put("sessionTitle", "")
            }
        }
        val okText = "the OpenCode server at $origin answered as itself over ${root.optString("road", "")}."
        recordOutcome(root, nowMs, true, okText)
        return true to okText
    }

    /** The shell's check: the core over the live root and
     *  the vault's token, then save + journal. Worker
     *  thread only. */
    fun runCheck(transport: OpenCodeTransport): Pair<Boolean, String> {
        val root = ocRoot()
        val result = checkCore(root, sessionToken(), transport, System.currentTimeMillis())
        try {
            saveOc()
        } catch (e: Exception) {
            // A store failure never fakes the outcome the
            // caller reports — it reports what the check found.
        }
        journalOc(
            if (result.first) "check" else "check-failed",
            if (result.first) crossingLine("check", result.second) else failureLine("check", result.second)
        )
        return result
    }

    /** The session list for the door's designated-session
     *  pick: the server's sessions, or null when the road
     *  does not answer as itself. Worker thread only. */
    fun fetchSessions(transport: OpenCodeTransport): List<Session>? {
        val root = ocRoot()
        if (!isPaired(root)) return null
        val token = sessionToken()
        if (token.isEmpty()) return null
        val origin = originOf(root)
        if (origin.isEmpty()) return null
        return try {
            val reply = transport.request("GET", origin, PATH_SESSIONS, token, null)
            if (reply.code !in 200..299) null else parseSessions(reply.body)
        } catch (e: Exception) {
            null
        }
    }

    fun checkNow(ctx: Context, done: ((Boolean, String) -> Unit)? = null) {
        Thread {
            val result = try {
                runCheck(HttpOpenCodeTransport())
            } catch (e: Exception) {
                false to "the check itself failed: ${e.message ?: "unknown"}."
            }
            done?.invoke(result.first, result.second)
        }.start()
    }

    /**
     * Pairing's core, pure over (root, transport, vault):
     * parse the input, redeem the one-time code at the
     * origin it names (the code is burning its five
     * minutes; a code belongs to the one origin that
     * minted it, so no other candidate is tried), store
     * the session token through the vault door, and only
     * then record the pairing. Fail-closed throughout — a
     * token the vault refuses is not stored and nothing
     * is paired. The code and the token are never
     * journalled, never echoed in a reason. A spent or
     * expired code answers 401 and is named as exactly
     * that: codes work once and live five minutes.
     */
    fun pairCore(root: JSONObject, raw: String, transport: OpenCodeTransport, vault: TokenVault): Pair<Boolean, String> {
        val parsed = parsePairingInput(raw, originOf(root))
        if (!parsed.ok) return false to parsed.reason
        val reply = try {
            transport.request("GET", parsed.origin, redeemPath(parsed.code), "", null)
        } catch (e: Exception) {
            return false to "the computer at ${parsed.origin} could not be reached: ${e.message ?: "no answer"} — the code lives five minutes, so run opencode pair again and paste the fresh link if it has burned."
        }
        if (reply.code == 401) {
            return false to "the computer refused the pairing code (HTTP 401) — pairing codes work once and live five minutes. Run opencode pair on the computer and paste the fresh link."
        }
        if (reply.code !in 200..299) {
            val refusal = refusalText(reply.body)
            return false to "the computer refused the pairing (HTTP ${reply.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
        }
        val token = parseTokenReply(reply.body)
            ?: return false to "the computer answered the pairing, but its answer carried no session token — nothing was paired."
        if (!vault.store(token)) {
            return false to "The computer paired her, but the session token could not be encrypted into Nova's vault — nothing was paired or saved."
        }
        recordPairing(root, parsed)
        return true to "Paired with the OpenCode server at ${parsed.origin} — check the connection to prove it."
    }

    /**
     * Pair from a pasted link (the shell): the core over
     * the live root, the production transport and the real
     * vault, then save + journal. Worker thread only.
     */
    fun pairFromLink(ctx: Context, raw: String): Pair<Boolean, String> {
        val root = ocRoot()
        val result = pairCore(root, raw, HttpOpenCodeTransport(), VaultTokenVault)
        try {
            saveOc()
        } catch (e: Exception) {
            // The report below carries the core's own words.
        }
        if (result.first) {
            journalOc("pair", pairJournalLine(root.optString("origin", "")))
            NovaJournal.logAction("Paired with OpenCode (${root.optString("origin", "")}) — the token is in the vault, shown nowhere", "done")
        } else {
            journalOc("pair-failed", failureLine("pair", result.second))
        }
        return result
    }

    /** Unpairing's core: the root forgets the road entire
     *  and the token leaves through the vault door. */
    fun unpairCore(root: JSONObject, vault: TokenVault) {
        unpair(root)
        vault.remove()
    }

    /** Forget the pairing entire (the shell). */
    fun unpair() {
        try {
            unpairCore(ocRoot(), VaultTokenVault)
            saveOc()
        } catch (e: Exception) {
            // A store that cannot be written cannot be faked
            // as unpaired; the vault removal in the core has
            // still run where the root was reachable.
        }
        journalOc("unpair", unpairJournalLine())
        NovaJournal.logAction("Unpaired from OpenCode — the token is forgotten", "done")
    }
}
