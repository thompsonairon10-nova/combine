package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * NovaOpenCodeSeat — vc220 (build 29): the OpenCode
 * seat's working engine in her group room (NovaGroupChat),
 * over the link NovaOpenCodeLink keeps.
 *
 * THE SHAPE (charter §5, fork F2 + F6): the seat fronts
 * ONE designated session on his PC (the most recently
 * active by default; he can switch it in the door). The
 * session's traffic lands in the room as opencode lines —
 * its text in its own words, its steps rendered from the
 * server's own parts (ToolPart name/state/input/output,
 * StepFinish cost/tokens, SubtaskPart) — steps inside
 * steps from server facts only, nothing invented.
 *
 * THE SEAT NEVER AUTHORS LOCALLY: this file composes no
 * opencode text of its own. What lands as an opencode
 * line is rendered from the session's records, carried
 * through NovaGroupChat.appendOpenCodeArrival — the one
 * door. A read that fails is journalled with its reason;
 * nothing is dressed up as session traffic.
 *
 * WATCH, LIVE (charter §3): the follow holds the
 * session's event stream (SSE) while the room is open.
 * The stream is volatile by contract — events are
 * TRIGGERS, never the record: on every event for the
 * designated session, and once more when the stream
 * ends, the seat RE-READS the session's messages and
 * lands what the records newly say. If the stream cannot
 * hold, the re-reads ride the room's refresh instead —
 * the seam is named in the journal, never faked as live.
 *
 * STEERING (his order, the full pairing): a room line he
 * ADDRESSES to the seat — it opens with the seat's name,
 * "opencode" — crosses into the designated session as a
 * prompt, while his steering switch stands on. An
 * unaddressed line never steers. The prompt is his words,
 * verbatim, queued by the API (it returns once queued).
 *
 * APPROVALS + QUESTIONS ARE HIS TO ANSWER: a permission
 * or a question the session raises surfaces in the room
 * and stands pending in the door. It is answered ONLY by
 * [answerPermissionCore] / [answerQuestionCore], which
 * take HIS answer — a reply value he tapped, words he
 * typed — supplied by the door. There is no code path in
 * the seat's watch, follow, render, or steer machinery
 * that answers an ask; the fixture proves it by grep.
 * ("always" is the sharpest reply: it saves a standing
 * permission on his PC; the door names it as such.)
 *
 * STOP SUPREMACY: a steering crossing checks the turn's
 * stop flag before it sends — a stopped turn's prompt
 * never crosses. And his STOP, while the designated
 * session stands executing, fires the API's interrupt
 * verb at it ([interruptCore]; NovaChat.requestStop fans
 * out to it, and the door carries the same verb as a
 * button).
 */
object NovaOpenCodeSeat {

    // ---------- the renderer (pure) ---------------------

    /** One line the seat may land, with the key that
     *  proves it has not landed before. Keys ride the
     *  server's own ids (message id, tool call id), so a
     *  re-read never lands the same step twice. */
    data class RenderedLine(val key: String, val text: String, val atMs: Long)

    private fun clip(s: String, max: Int): String {
        val t = s.trim()
        return if (t.length <= max) t else t.substring(0, max).trimEnd() + "…"
    }

    /** The steps inside the steps, rendered from the
     *  server's records: from a session's messages, the
     *  lines that have not landed yet (their keys not in
     *  [seen]). A tool step lands when it SETTLES
     *  (completed or error) — a running step is not a
     *  room line; it shows in the door via
     *  [runningStepLine]. A text part lands only once its
     *  message reads complete, so a half-streamed sentence
     *  never lands as the session's word. A message's
     *  finish line (its cost + tokens, from its own info)
     *  lands with it. Pure. */
    fun renderNew(
        messages: List<NovaOpenCodeLink.SessionMessage>,
        seen: Set<String>
    ): List<RenderedLine> {
        val out = ArrayList<RenderedLine>()
        for (m in messages) {
            val at = if (m.createdMs > 0) m.createdMs else 0L
            // The room's notes are one per (timestamp,
            // speaker) — a message's lines share its
            // created time, so each line also carries its
            // ordinal inside the message: distinct notes,
            // in the message's own order, at its own time.
            var ordinal = 0
            for ((idx, p) in m.parts.withIndex()) {
                when (p.kind) {
                    "text" -> {
                        if (!m.complete || p.text.isBlank()) continue
                        val mine = ordinal++
                        val key = "${m.id}:text:$idx"
                        if (key in seen) continue
                        out.add(RenderedLine(key, p.text.trim(), if (at > 0) at + mine else at))
                    }
                    "tool" -> {
                        if (p.state != "completed" && p.state != "error") continue
                        val mine = ordinal++
                        val callKey = p.callId.ifEmpty { "${m.id}:$idx" }
                        val key = "$callKey:${p.state}"
                        if (key in seen) continue
                        val name = p.title.ifEmpty { p.toolName }.ifEmpty { "a tool" }
                        val text = if (p.state == "error") {
                            val why = p.error.ifEmpty { p.output }
                            "✗ $name — ${clip(why, 300)}"
                        } else {
                            val outText = p.output
                            if (outText.isEmpty()) "✓ $name"
                            else "✓ $name — ${clip(outText, 300)}"
                        }
                        out.add(RenderedLine(key, text, if (at > 0) at + mine else at))
                    }
                    "subtask" -> {
                        val mine = ordinal++
                        val key = "${m.id}:subtask:$idx"
                        if (key in seen) continue
                        val agent = if (p.inputText.isNotEmpty()) " (${p.inputText})" else ""
                        out.add(RenderedLine(key, "↳ Subtask$agent: ${clip(p.text, 300)}", if (at > 0) at + mine else at))
                    }
                }
            }
            if (m.complete && m.role == "assistant" && (m.cost > 0.0 || m.tokensIn > 0 || m.tokensOut > 0)) {
                val mine = ordinal++
                val key = "${m.id}:finish"
                if (key !in seen) {
                    val costText = if (m.cost > 0.0) " · \$${String.format(java.util.Locale.US, "%.4f", m.cost)}" else ""
                    out.add(
                        RenderedLine(
                            key,
                            "Step finished — ${m.tokensIn} tokens in, ${m.tokensOut} out$costText",
                            if (at > 0) at + mine else at
                        )
                    )
                }
            }
        }
        return out
    }

    /** The step running right now, for the door's live
     *  line: the last running tool part in the session's
     *  records, or "" when none stands. Pure. */
    fun runningStepLine(messages: List<NovaOpenCodeLink.SessionMessage>): String {
        var line = ""
        for (m in messages) {
            for (p in m.parts) {
                if (p.kind == "tool" && p.state == "running") {
                    val name = p.title.ifEmpty { p.toolName }.ifEmpty { "a tool" }
                    line = "$name — running"
                }
            }
        }
        return line
    }

    /** Whether the session stands executing at this read:
     *  a tool part running in its records. Pure. */
    fun sessionActive(messages: List<NovaOpenCodeLink.SessionMessage>): Boolean =
        messages.any { m -> m.parts.any { it.kind == "tool" && it.state == "running" } }

    // ---------- the seen ring ---------------------------

    fun seenKeysOf(root: JSONObject): Set<String> {
        val arr = root.optJSONArray("lastSeenKeys") ?: return emptySet()
        val out = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val k = arr.optString(i, "")
            if (k.isNotEmpty()) out.add(k)
        }
        return out
    }

    /** The seen ring: the last [cap] landed-line keys, so
     *  a step lands once across every re-read. */
    fun rememberSeen(root: JSONObject, keys: List<String>, cap: Int = 300) {
        val merged = ArrayList<String>()
        merged.addAll(seenKeysOf(root))
        for (k in keys) if (k.isNotEmpty() && k !in merged) merged.add(k)
        val trimmed = if (merged.size > cap) merged.subList(merged.size - cap, merged.size) else merged
        val arr = org.json.JSONArray()
        for (k in trimmed) arr.put(k)
        root.put("lastSeenKeys", arr)
    }

    // ---------- the address rule (pure) -----------------

    /**
     * Is this room line addressed to the seat, and what
     * is its prompt? A line is addressed when it opens
     * with the seat's name — "opencode", optionally
     * @-prefixed, followed by ':', ',' or whitespace. The
     * prompt is the rest of the line, verbatim. Returns
     * null when the line is not addressed to the seat, and
     * "" when it is addressed but carries no words (the
     * caller names that; nothing is sent). Pure.
     */
    fun addressedPrompt(line: String): String? {
        var t = line.trim()
        if (t.startsWith("@")) t = t.substring(1).trimStart()
        val name = "opencode"
        if (!t.lowercase().startsWith(name)) return null
        val rest = t.substring(name.length)
        if (rest.isNotEmpty() && rest[0] != ':' && rest[0] != ',' && !rest[0].isWhitespace()) return null
        var prompt = rest.trimStart()
        if (prompt.startsWith(":") || prompt.startsWith(",")) prompt = prompt.substring(1)
        return prompt.trim()
    }

    // ---------- the shell's shared door -----------------

    private fun storeDir(ctx: Context): File? = try {
        NovaStore.storeFile(ctx).parentFile ?: File(ctx.filesDir, NovaStore.STORE_DIR)
    } catch (e: Exception) {
        null
    }

    /** The crossing's door, checked before any word
     *  leaves: (origin, sessionId) or null. The seat must
     *  be live, the vault must hold the token, a session
     *  must be designated. */
    private fun crossingDoor(root: JSONObject, token: String): Pair<String, String>? {
        if (!NovaOpenCodeLink.seatLive(root)) return null
        if (token.isEmpty()) return null
        val sessionId = NovaOpenCodeLink.designatedId(root)
        if (sessionId.isEmpty()) return null
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) return null
        return origin to sessionId
    }

    private fun doorRefusal(root: JSONObject, token: String): String = when {
        !NovaOpenCodeLink.isPaired(root) -> "OpenCode is not paired — nothing crossed."
        !NovaOpenCodeLink.seatOn(root) -> "the OpenCode seat switch is off — nothing crossed."
        token.isEmpty() -> "the vault holds no session token — nothing crossed."
        NovaOpenCodeLink.designatedId(root).isEmpty() -> "no session is designated yet — run a check in Settings › Link so the most recently active session is named; nothing crossed."
        else -> "the pairing names no computer address — nothing crossed."
    }

    // ---------- the watch: one re-read ------------------

    /**
     * The watch's heart, pure over (root, token,
     * transport): one re-read of the designated session —
     * its messages land their new lines in the room
     * through the one arrival door; its standing
     * permission and question asks stand pending in the
     * root, and a FRESH ask also lands in the room in the
     * server's own fields. The root's sessionActive +
     * lastStepLine are updated from the same read (the
     * door's live line and his STOP's fan-out read them).
     * Returns the number of lines landed. The caller saves
     * the root. Worker thread only.
     */
    fun pollCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport,
        dir: File, force: Boolean, nowMs: Long
    ): Int {
        if (!NovaOpenCodeLink.seatLive(root)) return 0
        if (!force && nowMs - root.optLong("lastPollMs", 0L) < 4_000L) return 0
        root.put("lastPollMs", nowMs)
        val door = crossingDoor(root, token)
        if (door == null) {
            NovaOpenCodeLink.journalOc(
                "crossing-refused",
                NovaOpenCodeLink.crossingLine("watch", doorRefusal(root, token))
            )
            return 0
        }
        val (origin, sessionId) = door
        val messages = NovaOpenCodeLink.readMessages(transport, origin, token, sessionId)
        if (messages == null) {
            NovaOpenCodeLink.journalOc(
                "crossing-failed",
                NovaOpenCodeLink.failureLine("watch", "the session's messages could not be read — the read failed or did not parse as the server's own.")
            )
            return 0
        }
        root.put("lastReadMs", nowMs)
        root.put("sessionActive", sessionActive(messages))
        root.put("lastStepLine", runningStepLine(messages))
        val seen = seenKeysOf(root)
        if (!NovaGroupChat.isMuted(NovaGroupChat.SPEAKER_OPENCODE)) {
            NovaChat.acceptGroupOpenCode(sessionId, messages)
        }
        val fresh = renderNew(messages, seen)
        var landed = 0
        val landedKeys = ArrayList<String>()
        for (line in fresh) {
            landedKeys.add(line.key)
            val ts = if (line.atMs > 0) line.atMs else nowMs
            if (NovaGroupChat.appendOpenCodeArrival(dir, line.text, ts)) landed++
        }
        if (landedKeys.isNotEmpty()) rememberSeen(root, landedKeys)
        // Standing asks: permissions, then questions. A
        // read that fails leaves the standing asks as they
        // are — never cleared on a failure.
        try {
            val reply = transport.request(
                "GET", origin, NovaOpenCodeLink.permListPath(sessionId), token, null
            )
            if (reply.code in 200..299) {
                val asks = NovaOpenCodeLink.parsePermAsks(reply.body)
                if (asks != null) {
                    val standing = NovaOpenCodeLink.permsOf(root)
                    val freshAsks = asks.filter { a -> standing.none { it.id == a.id } }
                    NovaOpenCodeLink.putPerms(root, asks)
                    for (a in freshAsks) {
                        if (NovaGroupChat.appendOpenCodeArrival(
                                dir, NovaOpenCodeLink.permAskLine(a), nowMs + landed
                            )
                        ) landed++
                    }
                    if (freshAsks.isNotEmpty()) {
                        NovaOpenCodeLink.journalOc(
                            "approval",
                            NovaOpenCodeLink.crossingLine("watch", "${freshAsks.size} permission ask(s) from the session now stand pending for Harlem.")
                        )
                    }
                }
            }
        } catch (e: Exception) {
            NovaOpenCodeLink.journalOc(
                "crossing-failed",
                NovaOpenCodeLink.failureLine("watch", "the permission read failed: ${e.message ?: "no answer"}.")
            )
        }
        try {
            val reply = transport.request(
                "GET", origin, NovaOpenCodeLink.questionListPath(sessionId), token, null
            )
            if (reply.code in 200..299) {
                val asks = NovaOpenCodeLink.parseQuestionAsks(reply.body)
                if (asks != null) {
                    val standing = NovaOpenCodeLink.questionsOf(root)
                    val freshAsks = asks.filter { a -> standing.none { it.id == a.id } }
                    NovaOpenCodeLink.putQuestions(root, asks)
                    for (a in freshAsks) {
                        if (NovaGroupChat.appendOpenCodeArrival(
                                dir, NovaOpenCodeLink.questionAskLine(a), nowMs + landed
                            )
                        ) landed++
                    }
                    if (freshAsks.isNotEmpty()) {
                        NovaOpenCodeLink.journalOc(
                            "approval",
                            NovaOpenCodeLink.crossingLine("watch", "${freshAsks.size} question(s) from the session now stand pending for Harlem.")
                        )
                    }
                }
            }
        } catch (e: Exception) {
            NovaOpenCodeLink.journalOc(
                "crossing-failed",
                NovaOpenCodeLink.failureLine("watch", "the question read failed: ${e.message ?: "no answer"}.")
            )
        }
        if (landed > 0) {
            NovaOpenCodeLink.journalOc(
                "crossing",
                NovaOpenCodeLink.crossingLine("watch", "$landed line(s) from the session landed in the room.")
            )
        }
        return landed
    }

    /** One re-read (the shell): the core over the live
     *  root, the vault's token and the caller's store dir,
     *  then save. Worker thread only. */
    fun pollNow(ctx: Context, force: Boolean = false): Int {
        val dir = storeDir(ctx) ?: return 0
        val root = NovaOpenCodeLink.ocRoot()
        val landed = pollCore(
            root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
            dir, force, System.currentTimeMillis()
        )
        try {
            NovaOpenCodeLink.saveOc()
        } catch (e: Exception) {
        }
        return landed
    }

    // ---------- the follow: the live stream -------------

    @Volatile
    private var followingSessionId: String = ""

    /**
     * The follow's core, pure over (root, token, stream,
     * transport): hold the designated session's event
     * stream; every event for the session (and every
     * permission.asked, whatever its session) triggers a
     * re-read — throttled inside the burst, immediate for
     * an ask — and when the stream ends, one final re-read
     * runs before the end is reported (the charter's
     * reconnect discipline: re-read, never trust the
     * stream). Returns why the follow ended, in plain
     * words. The caller saves the root. Worker thread
     * only; one follow at a time (the shell guards it).
     */
    fun followCore(
        root: JSONObject, token: String,
        stream: NovaOpenCodeLink.OpenCodeEventStream,
        transport: NovaOpenCodeLink.OpenCodeTransport,
        dir: File, nowMs: Long
    ): String {
        val door = crossingDoor(root, token)
            ?: return doorRefusal(root, token)
        val (origin, sessionId) = door
        pollCore(root, token, transport, dir, force = true, nowMs = nowMs)
        var lastReadMs = nowMs
        val reason = stream.stream(origin, NovaOpenCodeLink.eventPath(sessionId), token) { raw ->
            val event = NovaOpenCodeLink.parseEventLine(raw) ?: return@stream
            if (event.sessionId.isNotEmpty() && event.sessionId != sessionId &&
                event.type != "permission.asked"
            ) {
                return@stream
            }
            val now = System.currentTimeMillis()
            if (event.type == "permission.asked" || now - lastReadMs >= 2_000L) {
                lastReadMs = now
                try {
                    pollCore(root, token, transport, dir, force = true, nowMs = now)
                } catch (e: Exception) {
                    // A failed re-read inside the stream is
                    // journalled by the core; the stream
                    // itself stands.
                }
            }
        }
        // The stream ended: re-read once more, so whatever
        // it missed in dying still lands from the records.
        try {
            pollCore(root, token, transport, dir, force = true, nowMs = System.currentTimeMillis())
        } catch (e: Exception) {
        }
        val named = "the live stream ended ($reason) — she re-read the session; the room's refresh reopens the stream."
        NovaOpenCodeLink.journalOc("stream", NovaOpenCodeLink.crossingLine("watch", named))
        return named
    }

    /** Follow the designated session (the shell): one
     *  follow at a time, over the live root and the
     *  production stream + transport. Kicked from the
     *  room's surface while the seat stands live; when the
     *  follow ends, the next refresh kicks it again — and
     *  while no stream holds, the refresh's own kick is
     *  the bounded re-read (the seam, named in the
     *  journal by the follow itself). */
    fun followAsync(ctx: Context) {
        val appCtx = ctx.applicationContext
        Thread {
            try {
                val root = NovaOpenCodeLink.ocRoot()
                val sessionId = NovaOpenCodeLink.designatedId(root)
                if (sessionId.isNotEmpty() && followingSessionId != sessionId) {
                    followingSessionId = sessionId
                    try {
                        val dir = storeDir(appCtx)
                        if (dir != null) {
                            followCore(
                                root, NovaOpenCodeLink.sessionToken(),
                                NovaOpenCodeLink.HttpOpenCodeEventStream(),
                                NovaOpenCodeLink.HttpOpenCodeTransport(),
                                dir, System.currentTimeMillis()
                            )
                            try {
                                NovaOpenCodeLink.saveOc()
                            } catch (e: Exception) {
                            }
                        }
                    } finally {
                        if (followingSessionId == sessionId) followingSessionId = ""
                    }
                }
            } catch (e: Exception) {
            }
        }.start()
    }

    // ---------- steering --------------------------------

    /**
     * The steering crossing's core, pure over (root,
     * token, transport): his addressed words cross into
     * the designated session as a prompt, verbatim.
     * [stopped] is the caller's stop flag, checked before
     * the send: a stopped turn's prompt never crosses.
     * Returns (crossed, report) — a failure is named,
     * never dressed as session traffic. The caller saves
     * the root.
     */
    fun steerCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport,
        text: String, stopped: () -> Boolean
    ): Pair<Boolean, String> {
        if (!NovaOpenCodeLink.steerLive(root)) {
            val why = when {
                !NovaOpenCodeLink.isPaired(root) -> "OpenCode is not paired — the prompt stayed in the room."
                !NovaOpenCodeLink.seatOn(root) -> "the OpenCode seat switch is off — the prompt stayed in the room."
                else -> "the steering switch is off — the prompt stayed in the room."
            }
            NovaOpenCodeLink.journalOc("crossing-refused", NovaOpenCodeLink.crossingLine("steer", why))
            return false to why
        }
        if (stopped()) {
            val why = "the turn was stopped before the prompt crossed — STOP stands over this road."
            NovaOpenCodeLink.journalOc("crossing-refused", NovaOpenCodeLink.crossingLine("steer", why))
            return false to why
        }
        val door = crossingDoor(root, token)
        if (door == null) {
            val why = doorRefusal(root, token)
            NovaOpenCodeLink.journalOc("crossing-refused", NovaOpenCodeLink.crossingLine("steer", why))
            return false to why
        }
        val (origin, sessionId) = door
        val reply = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.promptPath(sessionId), token,
                NovaOpenCodeLink.promptBody(text)
            )
        } catch (e: Exception) {
            val why = "the prompt's crossing failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("steer", why))
            return false to why
        }
        if (reply.code !in 200..299) {
            val refusal = NovaOpenCodeLink.refusalText(reply.body)
            val why = "the server refused the prompt (HTTP ${reply.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("steer", why))
            return false to why
        }
        val title = root.optString("sessionTitle", "").ifEmpty { sessionId }
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("steer", "Harlem's words crossed into the session \"$title\" as a prompt.")
        )
        return true to "crossed into \"$title\" as a prompt."
    }

    /** One addressed room line crosses (the shell): the
     *  core over the live root and the vault's token, then
     *  the watch runs once behind it so the session's
     *  answer begins landing without waiting. Worker
     *  thread only. */
    fun steerFromRoom(ctx: Context, text: String, stopped: () -> Boolean): Pair<Boolean, String> {
        val root = NovaOpenCodeLink.ocRoot()
        val result = steerCore(
            root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
            text, stopped
        )
        try {
            NovaOpenCodeLink.saveOc()
        } catch (e: Exception) {
        }
        if (result.first) followAsync(ctx)
        return result
    }

    // ---------- STOP's verb -----------------------------

    /**
     * STOP's road on this link: fire the API's interrupt
     * verb at the designated session, so a live execution
     * halts on his word. Journalled either way; a failure
     * is named, never hidden. Pure over (root, token,
     * transport); the caller saves nothing (the root is
     * untouched — the interrupt changes the PC's session,
     * not her state).
     */
    fun interruptCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport
    ): Pair<Boolean, String> {
        if (!NovaOpenCodeLink.isPaired(root)) return false to "OpenCode is not paired — nothing to interrupt."
        val sessionId = NovaOpenCodeLink.designatedId(root)
        if (sessionId.isEmpty()) return false to "No session is designated — nothing to interrupt."
        if (token.isEmpty()) return false to "The vault holds no session token — the interrupt could not cross."
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) return false to "The pairing names no computer address — the interrupt could not cross."
        val reply = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.interruptPath(sessionId), token, "{}"
            )
        } catch (e: Exception) {
            val why = "the interrupt's crossing failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("interrupt", why))
            return false to why
        }
        if (reply.code !in 200..299) {
            val why = "the server refused the interrupt (HTTP ${reply.code})."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("interrupt", why))
            return false to why
        }
        root.put("sessionActive", false)
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("interrupt", "Harlem's STOP fired the interrupt at the session \"${root.optString("sessionTitle", sessionId)}\".")
        )
        return true to "The interrupt crossed — the session is halted."
    }

    /** STOP's road on this link (the shell). Worker
     *  thread only. */
    fun interrupt(): Pair<Boolean, String> {
        val root = NovaOpenCodeLink.ocRoot()
        val result = interruptCore(root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport())
        if (result.first) {
            try {
                NovaOpenCodeLink.saveOc()
            } catch (e: Exception) {
            }
        }
        return result
    }

    /** Fire the interrupt from a UI surface or his STOP:
     *  a fresh worker thread; the outcome is journalled by
     *  the core either way. */
    fun interruptAsync() {
        Thread {
            try {
                interrupt()
            } catch (e: Exception) {
            }
        }.start()
    }

    // ---------- his answers -----------------------------

    /**
     * Answer one standing permission ask — with HIS
     * reply, and only his: [reply] is the exact value he
     * tapped in the door ("once", "always", or "reject").
     * Any other value refuses, named; an ask that no
     * longer stands refuses, named. On the server's
     * acceptance the pending record clears and the
     * crossing is journalled. The seat's watch/follow/
     * steer machinery never calls this — the door is its
     * only caller, and the fixture pins that by grep.
     * Worker thread only.
     */
    fun answerPermissionCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport,
        requestId: String, reply: String
    ): Pair<Boolean, String> {
        if (!NovaOpenCodeLink.isPermissionReply(reply)) {
            return false to "That is not one of the three answers (allow once, always allow, reject) — nothing was sent."
        }
        val standing = NovaOpenCodeLink.permsOf(root)
        val target = standing.firstOrNull { it.id == requestId }
            ?: return false to "That permission ask no longer stands pending — it may already be answered."
        if (!NovaOpenCodeLink.isPaired(root)) {
            return false to "OpenCode is not paired — the answer could not cross."
        }
        if (token.isEmpty()) {
            return false to "The vault holds no session token — the answer could not cross."
        }
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) {
            return false to "The pairing names no computer address — the answer could not cross."
        }
        val sessionId = target.sessionId.ifEmpty { NovaOpenCodeLink.designatedId(root) }
        val wire = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.permReplyPath(sessionId, requestId), token,
                NovaOpenCodeLink.permissionReplyBody(reply)
            )
        } catch (e: Exception) {
            val why = "the answer's crossing failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        if (wire.code !in 200..299) {
            val refusal = NovaOpenCodeLink.refusalText(wire.body)
            val why = "the server refused the answer (HTTP ${wire.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        NovaOpenCodeLink.putPerms(root, standing.filter { it.id != requestId })
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("answer", "Harlem answered an OpenCode permission ask: \"$reply\" — his choice crossed verbatim.")
        )
        return true to "Your answer crossed to the session."
    }

    /** Answer one standing permission ask (the shell). */
    fun answerPermission(ctx: Context, requestId: String, reply: String): Pair<Boolean, String> {
        val root = NovaOpenCodeLink.ocRoot()
        val result = answerPermissionCore(
            root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
            requestId, reply
        )
        try {
            NovaOpenCodeLink.saveOc()
        } catch (e: Exception) {
        }
        if (result.first) NovaJournal.logAction("Answered an OpenCode permission ask (${reply})", "done")
        return result
    }

    /**
     * Answer one standing question ask — with HIS words:
     * [answers] holds one answer per question in the ask,
     * each exactly what he typed (or the option label he
     * picked). A blank answer refuses, named; a count
     * that does not match the ask refuses, named. On the
     * server's acceptance the pending record clears.
     * Worker thread only.
     */
    fun answerQuestionCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport,
        requestId: String, answers: List<String>
    ): Pair<Boolean, String> {
        val standing = NovaOpenCodeLink.questionsOf(root)
        val target = standing.firstOrNull { it.id == requestId }
            ?: return false to "That question no longer stands pending — it may already be answered."
        if (answers.size != target.questions.size || answers.any { it.isBlank() }) {
            return false to "A question is answered in your words — an answer is empty, so nothing was sent."
        }
        if (!NovaOpenCodeLink.isPaired(root)) {
            return false to "OpenCode is not paired — the answer could not cross."
        }
        if (token.isEmpty()) {
            return false to "The vault holds no session token — the answer could not cross."
        }
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) {
            return false to "The pairing names no computer address — the answer could not cross."
        }
        val sessionId = target.sessionId.ifEmpty { NovaOpenCodeLink.designatedId(root) }
        val wire = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.questionReplyPath(sessionId, requestId), token,
                NovaOpenCodeLink.questionReplyBody(answers)
            )
        } catch (e: Exception) {
            val why = "the answer's crossing failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        if (wire.code !in 200..299) {
            val refusal = NovaOpenCodeLink.refusalText(wire.body)
            val why = "the server refused the answer (HTTP ${wire.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        NovaOpenCodeLink.putQuestions(root, standing.filter { it.id != requestId })
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("answer", "Harlem answered an OpenCode question in his own words; they crossed verbatim.")
        )
        return true to "Your answer crossed to the session."
    }

    /** Answer one standing question ask (the shell). */
    fun answerQuestion(ctx: Context, requestId: String, answers: List<String>): Pair<Boolean, String> {
        val root = NovaOpenCodeLink.ocRoot()
        val result = answerQuestionCore(
            root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
            requestId, answers
        )
        try {
            NovaOpenCodeLink.saveOc()
        } catch (e: Exception) {
        }
        if (result.first) NovaJournal.logAction("Answered an OpenCode question in his words", "done")
        return result
    }

    /**
     * Refuse one standing question ask — also HIS act,
     * from the door's button: the agent is told the
     * question is rejected, in the API's own verb. On
     * acceptance the pending record clears. Worker thread
     * only.
     */
    fun rejectQuestionCore(
        root: JSONObject, token: String, transport: NovaOpenCodeLink.OpenCodeTransport,
        requestId: String
    ): Pair<Boolean, String> {
        val standing = NovaOpenCodeLink.questionsOf(root)
        val target = standing.firstOrNull { it.id == requestId }
            ?: return false to "That question no longer stands pending — it may already be answered."
        if (!NovaOpenCodeLink.isPaired(root)) {
            return false to "OpenCode is not paired — the refusal could not cross."
        }
        if (token.isEmpty()) {
            return false to "The vault holds no session token — the refusal could not cross."
        }
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) {
            return false to "The pairing names no computer address — the refusal could not cross."
        }
        val sessionId = target.sessionId.ifEmpty { NovaOpenCodeLink.designatedId(root) }
        val wire = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.questionRejectPath(sessionId, requestId), token, "{}"
            )
        } catch (e: Exception) {
            val why = "the refusal's crossing failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        if (wire.code !in 200..299) {
            val why = "the server refused the rejection (HTTP ${wire.code})."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("answer", why))
            return false to why
        }
        NovaOpenCodeLink.putQuestions(root, standing.filter { it.id != requestId })
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("answer", "Harlem refused an OpenCode question — the refusal crossed.")
        )
        return true to "The refusal crossed to the session."
    }

    /** Refuse one standing question ask (the shell). */
    fun rejectQuestion(ctx: Context, requestId: String): Pair<Boolean, String> {
        val root = NovaOpenCodeLink.ocRoot()
        val result = rejectQuestionCore(
            root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
            requestId
        )
        try {
            NovaOpenCodeLink.saveOc()
        } catch (e: Exception) {
        }
        return result
    }
}
