package com.nova.agent

import org.json.JSONObject

/**
 * NovaOpenCodeProvider — vc222 (build 31)
 * §OPENCODE-PROVIDER (owner order, 2026-12-02 20:37 EST:
 * "I want opencode as another provider to use"): the
 * paired OpenCode server stands in her seat pick list as
 * a PROVIDER, beside the model chain — a chat picked to
 * it has its turns served by the PC's OpenCode session
 * instead of the chain.
 *
 * PRESENCE (never a fake pick): the entry stands in the
 * composer's seat dropdown only while (a) a pairing
 * stands in the opencode-link vault slot's state AND
 * (b) a live GET /api/info against the paired origin
 * answers AS an OpenCode server at list-build time
 * ([probeLiveCore] / [probeLiveAsync]). Unpaired or
 * unreachable → the entry does not stand at all; there
 * is no greyed row and no placeholder.
 *
 * ROUTING: a provider turn crosses through the ONE
 * standing transport — NovaOpenCodeLink's paths, body
 * builders and transport, the seat's session machinery
 * (the designated session, [NovaOpenCodeSeat.renderNew]
 * for the work's steps-inside-steps rendering, the
 * seat's interrupt core for STOP). No second transport
 * is built here. The door's group-seat and steering
 * switches keep their own meanings and do NOT govern
 * this road: the provider is governed by pairing +
 * liveness only (the order's own words).
 *
 * HONESTY (§SHOW-USAGE): a provider turn is served by
 * OpenCode or it fails named — there is NO fallback to
 * the model chain, silent or otherwise. This file holds
 * no reference to the chain machinery at all (the
 * fixture pins the absence): a mid-chat death (PC off,
 * tunnel down, session gone, the server refusing) ends
 * the turn with the stage named in the chat. The
 * serving record for these turns reads [SERVING_NAME]
 * from the real record — [servedLine], journalled by
 * the turn's shell, and the turn's steps carry it as
 * their via.
 *
 * THE PICK: per-chat, stored on the chat's own record
 * (the [CHAT_FIELD] field — [providerOf] / [applyPick]
 * are the pure doors; NovaChat's store doors write
 * through them), surviving exactly as the chat survives.
 * Picking a model again clears it (the chain serves
 * again); the standing chain itself is never edited,
 * re-ordered, or read by this road.
 */
object NovaOpenCodeProvider {

    /** The pick's stored value + the chat field it rides. */
    const val PROVIDER_ID = "opencode"
    const val CHAT_FIELD = "provider"

    /** The serving name of record for a provider turn (§SHOW-USAGE). */
    const val SERVING_NAME = "OpenCode"

    /** The follow's shape: a poll every [POLL_MS], a
     *  settle after [QUIET_MS] with no new line, no
     *  running tool and no pending ask, and a hard wall
     *  at [TURN_WALL_MS] — a session that never settles
     *  ends the turn named, never hanging her chat. */
    const val POLL_MS = 1_500L
    const val QUIET_MS = 3_000L
    const val TURN_WALL_MS = 600_000L

    // ---------- presence --------------------------------

    /** The pure half of presence: a pairing stands and
     *  names a computer. Liveness is the probe's half —
     *  the two together are the entry's whole standing. */
    fun providerPaired(root: JSONObject): Boolean =
        NovaOpenCodeLink.isPaired(root) && NovaOpenCodeLink.originOf(root).isNotEmpty()

    /** The liveness half, pure over (root, token,
     *  transport): GET /api/info against the paired
     *  origin answers 2xx AND reads as an OpenCode
     *  server. Any failure — unreachable, refused,
     *  unreadable — is absence, never an error surface:
     *  the entry simply does not stand. */
    fun probeLiveCore(
        root: JSONObject, token: String,
        transport: NovaOpenCodeLink.OpenCodeTransport
    ): Boolean {
        if (!providerPaired(root)) return false
        val reply = try {
            transport.request("GET", NovaOpenCodeLink.originOf(root), NovaOpenCodeLink.PATH_INFO, token, null)
        } catch (e: Exception) {
            return false
        }
        return reply.code in 200..299 && NovaOpenCodeLink.parseInfo(reply.body) != null
    }

    /** The probe's shell: a fresh worker thread over the
     *  live root, the vault's token and the HTTP
     *  transport. The callback lands on the probe thread;
     *  the caller posts to its own. Fires exactly once,
     *  false on any failure. */
    fun probeLiveAsync(onResult: (Boolean) -> Unit) {
        Thread {
            val live = try {
                probeLiveCore(
                    NovaOpenCodeLink.ocRoot(),
                    NovaOpenCodeLink.sessionToken(),
                    NovaOpenCodeLink.HttpOpenCodeTransport()
                )
            } catch (e: Exception) {
                false
            }
            try {
                onResult(live)
            } catch (e: Exception) {
            }
        }.start()
    }

    // ---------- the per-chat pick (pure over the chat
    // record; NovaChat's store doors write through) ----

    /** Whether [chat]'s record carries the provider pick. */
    fun providerOf(chat: JSONObject): Boolean =
        chat.optString(CHAT_FIELD, "") == PROVIDER_ID

    /** Null-safe [providerOf] for turn routing. */
    fun isProviderChat(chat: JSONObject?): Boolean = chat != null && providerOf(chat)

    /** Write the pick on the record (on) or clear it
     *  whole (off — the field leaves, it never stands
     *  empty). The caller persists the store. */
    fun applyPick(chat: JSONObject, on: Boolean) {
        if (on) chat.put(CHAT_FIELD, PROVIDER_ID) else chat.remove(CHAT_FIELD)
    }

    // ---------- the serving record ----------------------

    /** The journal line of record for a served provider
     *  turn (§SHOW-USAGE: the serving name is OpenCode,
     *  from the turn's real record — this line, the
     *  steps' via, and nothing inferred). */
    fun servedLine(sessionTitle: String): String =
        "Answered by: $SERVING_NAME · session \"$sessionTitle\" · provider turn (vc222 §OPENCODE-PROVIDER)."

    // ---------- the turn --------------------------------

    /** A provider turn's outcome. Exactly one of
     *  [answer] (served), [failure] (named, unserved) or
     *  [stopped] stands; [stepLines] carries the work's
     *  rendered lines either way — the steps that DID
     *  run are the turn's record even when it fails. */
    data class Outcome(
        val answer: String,
        val failure: String?,
        val stopped: Boolean,
        val stepLines: List<NovaOpenCodeSeat.RenderedLine>
    )

    private fun failed(why: String, lines: List<NovaOpenCodeSeat.RenderedLine>): Outcome =
        Outcome("", why, false, lines)

    /** Pending permission + question asks for the
     *  session (his to answer — they stand in the group
     *  room and at the door). An auxiliary read: a failed
     *  or unparseable answer reads as none pending this
     *  poll, never as the turn's death — the messages
     *  read is the only follow read whose failure names
     *  the provider dead. */
    private fun pendingAsks(
        root: JSONObject, token: String,
        transport: NovaOpenCodeLink.OpenCodeTransport, sessionId: String
    ): Boolean {
        val origin = NovaOpenCodeLink.originOf(root)
        val perms = try {
            val r = transport.request("GET", origin, NovaOpenCodeLink.permListPath(sessionId), token, null)
            if (r.code in 200..299) NovaOpenCodeLink.parsePermAsks(r.body) else null
        } catch (e: Exception) {
            null
        }
        if (!perms.isNullOrEmpty()) return true
        val questions = try {
            val r = transport.request("GET", origin, NovaOpenCodeLink.questionListPath(sessionId), token, null)
            if (r.code in 200..299) NovaOpenCodeLink.parseQuestionAsks(r.body) else null
        } catch (e: Exception) {
            null
        }
        return !questions.isNullOrEmpty()
    }

    /** The final answer standing in [messages] after the
     *  baseline: the LAST complete assistant message the
     *  baseline does not hold, its text parts joined as
     *  the session wrote them. Null while none stands. */
    private fun answerIn(
        messages: List<NovaOpenCodeLink.SessionMessage>,
        baselineIds: Set<String>
    ): String? {
        var answer: String? = null
        for (m in messages) {
            if (m.id in baselineIds) continue
            if (m.role != "assistant" || !m.complete) continue
            val text = m.parts.filter { it.kind == "text" }.joinToString("\n") { it.text }.trim()
            if (text.isNotEmpty()) answer = text
        }
        return answer
    }

    /**
     * One provider turn, pure over (root, token,
     * transport) with the clock, the sleep and the stop
     * flag injected — the fixture drives it whole. The
     * user's [text] crosses as a prompt to the
     * designated session through the link's own paths;
     * the follow re-reads the session and renders its
     * work through the seat's renderer ([onStep] fires
     * per rendered line, in the session's own order);
     * the settle is the session's final complete
     * assistant message standing quiet — no running
     * tool, no pending ask, no new line for [QUIET_MS].
     * STOP fires the seat's interrupt and settles the
     * turn stopped. Every failure names its stage; no
     * failure consults the model chain — this core has
     * no door to it. Worker thread only (the follow
     * sleeps between reads). The caller saves the root.
     */
    fun turnCore(
        root: JSONObject, token: String,
        transport: NovaOpenCodeLink.OpenCodeTransport,
        text: String,
        stopped: () -> Boolean,
        nowMs: () -> Long,
        sleep: (Long) -> Unit,
        onStep: (NovaOpenCodeSeat.RenderedLine) -> Unit
    ): Outcome {
        val lines = ArrayList<NovaOpenCodeSeat.RenderedLine>()
        if (!NovaOpenCodeLink.isPaired(root)) {
            return failed(
                "OpenCode is not paired — this chat is picked to the OpenCode provider, and no pairing stands, so the turn was sent nowhere. Nothing fell back to the model chain.",
                lines
            )
        }
        if (token.isEmpty()) {
            return failed(
                "The vault holds no OpenCode session token — the turn was sent nowhere. Nothing fell back to the model chain.",
                lines
            )
        }
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) {
            return failed(
                "The OpenCode pairing names no computer address — the turn was sent nowhere. Nothing fell back to the model chain.",
                lines
            )
        }
        val sessionId = NovaOpenCodeLink.designatedId(root)
        if (sessionId.isEmpty()) {
            return failed(
                "No OpenCode session is designated yet — a check at the OpenCode door (Settings › Connection) names the most recently active one. The turn was sent nowhere; nothing fell back to the model chain.",
                lines
            )
        }
        val title = root.optString("sessionTitle", "").ifEmpty { sessionId }

        // The baseline: what the session already held, so
        // only THIS turn's work renders and answers.
        val baseline = NovaOpenCodeLink.readMessages(transport, origin, token, sessionId)
            ?: return failed(
                "The OpenCode server did not answer her read of the session \"$title\" before the prompt could cross — the provider named itself unreachable at the first read. The turn was sent nowhere; nothing fell back to the model chain.",
                lines
            )
        val baselineIds = baseline.map { it.id }.toSet()
        val seen = HashSet<String>()
        for (l in NovaOpenCodeSeat.renderNew(baseline, emptySet())) seen.add(l.key)

        if (stopped()) return Outcome("", null, true, lines)

        // The crossing: his words as a prompt, through
        // the link's own path + body (the seat's steering
        // crossing is the same wire; the provider's gate
        // is pairing + liveness only, per the order).
        val reply = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.promptPath(sessionId), token,
                NovaOpenCodeLink.promptBody(text)
            )
        } catch (e: Exception) {
            val why = "the prompt's crossing to the OpenCode server failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("provider", why))
            return failed(
                "OpenCode did not take the turn — $why Nothing fell back to the model chain.",
                lines
            )
        }
        if (reply.code !in 200..299) {
            val refusal = NovaOpenCodeLink.refusalText(reply.body)
            val why = "the server refused the prompt (HTTP ${reply.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("provider", why))
            return failed(
                "OpenCode did not take the turn — $why Nothing fell back to the model chain.",
                lines
            )
        }
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("provider", "Harlem's words crossed into the session \"$title\" as a provider-turn prompt.")
        )

        // The follow: re-read, render, watch for the settle.
        val deadline = nowMs() + TURN_WALL_MS
        var lastChangeMs = nowMs()
        var answer: String? = null
        var asksPending = false
        while (true) {
            if (stopped()) {
                NovaOpenCodeSeat.interruptCore(root, token, transport)
                return Outcome("", null, true, lines)
            }
            sleep(POLL_MS)
            val messages = NovaOpenCodeLink.readMessages(transport, origin, token, sessionId)
                ?: return failed(
                    "The OpenCode server stopped answering mid-turn — its session \"$title\" went silent at a follow read (the PC may be off, or the tunnel down). The turn ends here, named; nothing fell back to the model chain.",
                    lines
                )
            val fresh = NovaOpenCodeSeat.renderNew(messages, seen)
            if (fresh.isNotEmpty()) {
                for (l in fresh) {
                    seen.add(l.key)
                    lines.add(l)
                    try {
                        onStep(l)
                    } catch (e: Exception) {
                    }
                }
                lastChangeMs = nowMs()
            }
            val nowAnswer = answerIn(messages, baselineIds)
            if (nowAnswer != null && nowAnswer != answer) {
                answer = nowAnswer
                lastChangeMs = nowMs()
            }
            asksPending = pendingAsks(root, token, transport, sessionId)
            val settled = answer != null &&
                !NovaOpenCodeSeat.sessionActive(messages) &&
                !asksPending &&
                nowMs() - lastChangeMs >= QUIET_MS
            if (settled) {
                NovaOpenCodeLink.journalOc("crossing", servedLine(title))
                return Outcome(answer!!, null, false, lines)
            }
            if (nowMs() >= deadline) {
                return failed(
                    if (asksPending) {
                        "The OpenCode session \"$title\" is waiting on a permission or a question only you can answer — it stands in the group room — and the turn's time ran out waiting. Nothing fell back to the model chain."
                    } else {
                        "The OpenCode session \"$title\" did not settle within ten minutes — the turn ends here, named. Nothing fell back to the model chain."
                    },
                    lines
                )
            }
        }
    }
}
