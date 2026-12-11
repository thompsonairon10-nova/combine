package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaOpenCodeDirect — BUILD 31 §GROUP-DM (owner,
 * 2026-12-02 21:11 EST: "You can have direct message to
 * anyone inside group"): the OpenCode member's DIRECT
 * (1:1) thread INSIDE the group room — tapping the
 * OpenCode member in the room opens this thread with the
 * paired OpenCode (its designated session), and he talks
 * to it one-to-one without leaving the room. (The form's
 * road here: ordered as a standalone direct conversation
 * 20:57 EST, moved into the share menu 21:07 EST, then
 * settled by his 21:11 EST word — direct messages live
 * inside the group, nowhere else. No menu door, no
 * separate conversation-list entry: the room is the one
 * home. NovaGroupDm carries the same form for the
 * room's other members.)
 *
 * THE THREAD rides the same vault-note machinery as the
 * group thread (NovaBus.writeVaultNote / scanVault,
 * NovaMemoryVault.parseNote), in its OWN folder
 * ("opencode-direct") with two speakers: "you" and
 * "opencode" (NovaGroupChat's speaker ids + colours +
 * names render it — this surface's form is the room's
 * form, narrowed to two). Nova's own lines (speaker
 * "nova") carry the road's reports: a failure is HERS to
 * name, never dressed as his counterpart's words.
 *
 * THE HONESTY is the provider leg's (§OPENCODE-PROVIDER),
 * in effect verbatim:
 *  - PRESENCE: the OpenCode member stands in the room's
 *    DM roster while a pairing stands, and the DM view's
 *    state line names the link's standing from
 *    NovaOpenCodeProvider's probe (paired + a live GET
 *    /api/info answering — the provider leg's ONE
 *    presence rule, never a second one); a turn attempted
 *    over a dead link fails named in the thread.
 *  - ARRIVALS: an "opencode" line lands ONLY through
 *    [appendArrival], and only with text rendered by
 *    NovaOpenCodeSeat.renderNew from the designated
 *    session's own server records (its steps inside the
 *    steps, its text verbatim) — nothing is composed
 *    locally in his counterpart's name. [append] refuses
 *    the "opencode" speaker by construction, exactly as
 *    the room's append refuses it.
 *  - ASKS: a standing permission / question ask lands in
 *    the thread in the server's own fields
 *    (NovaOpenCodeLink.permAskLine / questionAskLine,
 *    once per ask) and HOLDS the turn until it clears;
 *    the answer surface is the standing one the ask line
 *    itself names (Settings › Link › OpenCode).
 *  - DEATH: a failed read names the stage in a Nova line
 *    in the thread; the turn ends there. Nothing is
 *    faked, nothing falls back anywhere.
 *  - CROSSINGS: pairing-gated only — the group seat /
 *    steering switches keep their meanings and do NOT
 *    govern the direct line (the provider pick's rule).
 *    No second transport: NovaOpenCodeLink's paths,
 *    bodies and HTTP transport, the seat's renderer and
 *    interrupt — all reused.
 *
 * A direct turn is [turnCore]: pure over (root, token,
 * transport, dir) with the clock, the sleep and the stop
 * flag injected — the fixture drives it whole. His line
 * lands (speaker "you") BEFORE the crossing is attempted:
 * his words stand in his thread whatever the road does,
 * and the road's answer — or its named failure — lands
 * after them.
 */
object NovaOpenCodeDirect {

    const val FOLDER = "opencode-direct"

    private val NAME_RE = Regex("""^m-(\d+)-([a-z0-9-]+)\.md$""")

    /** Bumped whenever a line lands in the direct thread
     *  — the group panel's chrome tick reads this counter
     *  only to decide whether an open direct view needs a
     *  rebuild (the NovaGroupChat.threadVersion idiom). */
    @Volatile
    var threadVersion: Long = 0L
        private set

    // ---------- the thread (vault notes) ----------------

    private fun noteFor(speaker: String, ts: Long, text: String): NovaBus.BusNote {
        val slug = NovaGroupChat.speakerSlug(speaker)
        val id = "ocdirect-m-$ts-$slug"
        val rel = "$FOLDER/m-$ts-$slug.md"
        val stamp = java.time.Instant.ofEpochMilli(ts).toString()
        val body = "---\nid: $id\nupdated: $stamp\n---\n" + text.trim() + "\n"
        return NovaBus.BusNote(id, rel, body)
    }

    /** Append one of HIS lines, or one of NOVA's road
     *  reports, to the direct thread. The "opencode"
     *  speaker is refused here by construction: his
     *  counterpart's lines may only ARRIVE, through
     *  [appendArrival]. */
    fun append(storeDir: File, speaker: String, text: String, ts: Long): Boolean {
        if (speaker == NovaGroupChat.SPEAKER_OPENCODE) return false
        if (text.isBlank()) return false
        val ok = NovaBus.writeVaultNote(storeDir, noteFor(speaker, ts, text))
        if (ok) threadVersion++
        return ok
    }

    /** An OpenCode line ARRIVES: text rendered from the
     *  designated session's own server records, carried
     *  across NovaOpenCodeLink. The one door an
     *  "opencode" note ever comes through in this
     *  thread. */
    fun appendArrival(storeDir: File, text: String, ts: Long): Boolean {
        if (text.isBlank()) return false
        val ok = NovaBus.writeVaultNote(storeDir, noteFor(NovaGroupChat.SPEAKER_OPENCODE, ts, text))
        if (ok) threadVersion++
        return ok
    }

    fun threadFromNotes(notes: List<NovaBus.BusNote>): List<NovaGroupChat.Msg> {
        val out = ArrayList<NovaGroupChat.Msg>()
        for (n in notes) {
            if (!n.relPath.startsWith("$FOLDER/")) continue
            val fileName = n.relPath.substringAfterLast('/')
            val m = NAME_RE.matchEntire(fileName) ?: continue
            val ts = m.groupValues[1].toLongOrNull() ?: continue
            val speaker = m.groupValues[2]
            val body = NovaMemoryVault.parseNote(n.text)?.body ?: n.text
            out.add(NovaGroupChat.Msg(speaker, ts, body.trim(), n.id))
        }
        return out.sortedWith(compareBy({ it.ts }, { it.noteId }))
    }

    fun thread(storeDir: File): List<NovaGroupChat.Msg> =
        threadFromNotes(NovaBus.scanVault(storeDir).notes)

    // ---------- presence (the provider leg's rule) ------

    /** The direct conversation's standing, named for the
     *  surface: [live] is the probe's answer, or null
     *  while no probe has answered yet. */
    fun stateLine(root: JSONObject, live: Boolean?): String = when {
        !NovaOpenCodeLink.isPaired(root) ->
            "OpenCode — not paired. Pair it in Settings › Connection and the direct line stands here."
        live == null ->
            "OpenCode — checking the link…"
        live -> {
            val title = root.optString("sessionTitle", "").ifEmpty { "its designated session" }
            "OpenCode — direct line open (you are talking to $title on the PC)."
        }
        else ->
            "OpenCode — paired, but the link does not answer right now (the PC may be off, or the tunnel down). A message will fail named — never faked."
    }

    // ---------- the turn --------------------------------

    /** A direct turn's outcome: [failure] names why the
     *  turn did not serve (the shell lands it as a Nova
     *  line); [stopped] marks his STOP; [landed] counts
     *  the counterpart lines that arrived. */
    data class Outcome(
        val failure: String?,
        val stopped: Boolean,
        val landed: Int
    )

    /** The standing asks, as objects (the direct core
     *  renders their lines; the provider core's Boolean
     *  form is its own). An auxiliary read: a failed or
     *  unparseable answer reads as none pending this
     *  poll, never as the turn's death. */
    private fun pendingAskLists(
        root: JSONObject, token: String,
        transport: NovaOpenCodeLink.OpenCodeTransport, sessionId: String
    ): Pair<List<NovaOpenCodeLink.PermAsk>, List<NovaOpenCodeLink.QuestionAsk>> {
        val origin = NovaOpenCodeLink.originOf(root)
        val perms = try {
            val r = transport.request("GET", origin, NovaOpenCodeLink.permListPath(sessionId), token, null)
            if (r.code in 200..299) NovaOpenCodeLink.parsePermAsks(r.body) else null
        } catch (e: Exception) {
            null
        } ?: emptyList()
        val questions = try {
            val r = transport.request("GET", origin, NovaOpenCodeLink.questionListPath(sessionId), token, null)
            if (r.code in 200..299) NovaOpenCodeLink.parseQuestionAsks(r.body) else null
        } catch (e: Exception) {
            null
        } ?: emptyList()
        return perms to questions
    }

    private fun landedAskIds(root: JSONObject): MutableSet<String> {
        val out = HashSet<String>()
        val arr = root.optJSONArray("directLandedAskIds") ?: return out
        for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotEmpty() }?.let { out.add(it) }
        return out
    }

    private fun rememberAskIds(root: JSONObject, ids: Set<String>) {
        val arr = JSONArray()
        for (id in ids.toList().takeLast(60)) arr.put(id)
        root.put("directLandedAskIds", arr)
    }

    /**
     * One direct turn, pure over (root, token, transport,
     * dir) with the clock, the sleep and the stop flag
     * injected. [text] (already landed as his line by the
     * caller) crosses as a prompt to the designated
     * session; the follow re-reads the session and lands
     * its work in the direct thread through the arrival
     * door as it renders; standing asks land their lines
     * once and hold the settle; the settle is the
     * session's final answer standing quiet — no running
     * tool, no pending ask, no new line for
     * [NovaOpenCodeProvider.QUIET_MS]. STOP fires the
     * seat's interrupt. Every failure names its stage.
     * Worker thread only. The caller saves the root.
     */
    fun turnCore(
        root: JSONObject, token: String,
        transport: NovaOpenCodeLink.OpenCodeTransport,
        dir: File, text: String,
        stopped: () -> Boolean,
        nowMs: () -> Long,
        sleep: (Long) -> Unit
    ): Outcome {
        if (!NovaOpenCodeLink.isPaired(root)) {
            return Outcome("OpenCode is not paired — your line did not cross. Pair it in Settings › Connection.", false, 0)
        }
        if (token.isEmpty()) {
            return Outcome("The vault holds no OpenCode session token — your line did not cross.", false, 0)
        }
        val origin = NovaOpenCodeLink.originOf(root)
        if (origin.isEmpty()) {
            return Outcome("The OpenCode pairing names no computer address — your line did not cross.", false, 0)
        }
        val sessionId = NovaOpenCodeLink.designatedId(root)
        if (sessionId.isEmpty()) {
            return Outcome("No OpenCode session is designated yet — a check at the OpenCode door (Settings › Connection) names the most recently active one. Your line did not cross.", false, 0)
        }
        val title = root.optString("sessionTitle", "").ifEmpty { sessionId }

        val baseline = NovaOpenCodeLink.readMessages(transport, origin, token, sessionId)
            ?: return Outcome("The OpenCode server did not answer the read of its session \"$title\" — the link names itself unreachable (the PC may be off, or the tunnel down). Your line did not cross.", false, 0)
        val baselineIds = baseline.map { it.id }.toSet()
        val seen = HashSet<String>()
        for (l in NovaOpenCodeSeat.renderNew(baseline, emptySet())) seen.add(l.key)

        if (stopped()) return Outcome(null, true, 0)

        val reply = try {
            transport.request(
                "POST", origin, NovaOpenCodeLink.promptPath(sessionId), token,
                NovaOpenCodeLink.promptBody(text)
            )
        } catch (e: Exception) {
            val why = "the prompt's crossing to the OpenCode server failed: ${e.message ?: "no answer"}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("direct", why))
            return Outcome("OpenCode did not take your line — $why", false, 0)
        }
        if (reply.code !in 200..299) {
            val refusal = NovaOpenCodeLink.refusalText(reply.body)
            val why = "the server refused the prompt (HTTP ${reply.code})${if (refusal.isNotEmpty()) ": $refusal" else ""}."
            NovaOpenCodeLink.journalOc("crossing-failed", NovaOpenCodeLink.failureLine("direct", why))
            return Outcome("OpenCode did not take your line — $why", false, 0)
        }
        NovaOpenCodeLink.journalOc(
            "crossing",
            NovaOpenCodeLink.crossingLine("direct", "Harlem's words crossed into the session \"$title\" as a direct-message prompt.")
        )

        val deadline = nowMs() + NovaOpenCodeProvider.TURN_WALL_MS
        var lastChangeMs = nowMs()
        var landed = 0
        var answerStanding = false
        val askIds = landedAskIds(root)
        var asksDirty = false
        while (true) {
            if (stopped()) {
                NovaOpenCodeSeat.interruptCore(root, token, transport)
                if (asksDirty) rememberAskIds(root, askIds)
                return Outcome(null, true, landed)
            }
            sleep(NovaOpenCodeProvider.POLL_MS)
            val messages = NovaOpenCodeLink.readMessages(transport, origin, token, sessionId)
                ?: return Outcome("The OpenCode server stopped answering mid-conversation — its session \"$title\" went silent at a follow read (the PC may be off, or the tunnel down). The conversation stands as it lies; nothing was faked.", false, landed)
            var changed = false
            val fresh = NovaOpenCodeSeat.renderNew(messages, seen)
            for (l in fresh) {
                seen.add(l.key)
                val ts = if (l.atMs > 0) l.atMs else nowMs()
                if (appendArrival(dir, l.text, ts)) landed++
                changed = true
            }
            // The answer standing: a complete POST-
            // BASELINE assistant text stands — the same
            // settle fact the provider core reads (its
            // answerIn excludes the baseline the same way;
            // the session's history never settles a turn).
            var standing = false
            for (m in messages) {
                if (m.id in baselineIds) continue
                if (m.role == "assistant" && m.complete &&
                    m.parts.any { it.kind == "text" && it.text.isNotBlank() }
                ) standing = true
            }
            if (standing != answerStanding) { answerStanding = standing; changed = true }

            val (perms, questions) = pendingAskLists(root, token, transport, sessionId)
            var bump = 0
            for (a in perms) {
                if (askIds.add(a.id)) {
                    if (appendArrival(dir, NovaOpenCodeLink.permAskLine(a), nowMs() + (bump++))) landed++
                    asksDirty = true
                    changed = true
                }
            }
            for (a in questions) {
                if (askIds.add(a.id)) {
                    if (appendArrival(dir, NovaOpenCodeLink.questionAskLine(a), nowMs() + (bump++))) landed++
                    asksDirty = true
                    changed = true
                }
            }
            val asksPending = perms.isNotEmpty() || questions.isNotEmpty()

            if (changed) lastChangeMs = nowMs()
            val settled = answerStanding && !NovaOpenCodeSeat.sessionActive(messages) &&
                !asksPending && nowMs() - lastChangeMs >= NovaOpenCodeProvider.QUIET_MS
            if (settled) {
                if (asksDirty) rememberAskIds(root, askIds)
                return Outcome(null, false, landed)
            }
            if (nowMs() >= deadline) {
                if (asksDirty) rememberAskIds(root, askIds)
                return Outcome(
                    if (asksPending) "OpenCode is still waiting on your answer to its ask above — the conversation stands open at the OpenCode door (Settings › Connection)."
                    else "OpenCode did not settle within the turn's wall — the conversation stands as it lies above; nothing was faked.",
                    false, landed
                )
            }
        }
    }

    // ---------- the shell -------------------------------

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    private var stopRequested: Boolean = false

    /** His STOP on a running direct turn (the panel
     *  composer's Stop state). */
    fun requestStop() {
        stopRequested = true
    }

    private fun storeDir(ctx: Context): File? = try {
        NovaStore.storeFile(ctx).parentFile ?: File(ctx.filesDir, NovaStore.STORE_DIR)
    } catch (e: Exception) {
        null
    }

    /** Send one of his lines down the direct line (the
     *  shell): his line lands first, the turn follows on
     *  a worker thread, and the road's named failure — or
     *  his STOP — lands after as Nova's line. One direct
     *  turn at a time; a send while one runs is refused
     *  in words, never queued silently. */
    fun sendFromPanel(ctx: Context, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val dir = storeDir(ctx) ?: return
        if (running) {
            append(dir, NovaGroupChat.SPEAKER_NOVA, "A direct turn is already running — that line was not sent. Stop it or let it settle first.", System.currentTimeMillis())
            return
        }
        running = true
        stopRequested = false
        append(dir, NovaGroupChat.SPEAKER_YOU, t, System.currentTimeMillis())
        val appCtx = ctx.applicationContext
        Thread {
            try {
                val root = NovaOpenCodeLink.ocRoot()
                val outcome = turnCore(
                    root, NovaOpenCodeLink.sessionToken(), NovaOpenCodeLink.HttpOpenCodeTransport(),
                    dir, t,
                    stopped = { stopRequested },
                    nowMs = { System.currentTimeMillis() },
                    sleep = { ms -> try { Thread.sleep(ms) } catch (e: InterruptedException) { } }
                )
                when {
                    outcome.stopped ->
                        append(dir, NovaGroupChat.SPEAKER_NOVA, "Stopped — the interrupt crossed to OpenCode; the conversation stands as it lies.", System.currentTimeMillis())
                    outcome.failure != null ->
                        append(dir, NovaGroupChat.SPEAKER_NOVA, outcome.failure, System.currentTimeMillis())
                }
                try {
                    NovaOpenCodeLink.saveOc()
                } catch (e: Exception) {
                }
            } catch (e: Exception) {
                append(dir, NovaGroupChat.SPEAKER_NOVA, "The direct turn broke: ${e.message ?: "unknown"}. Nothing was faked.", System.currentTimeMillis())
            } finally {
                running = false
                threadVersion++
            }
        }.start()
    }
}
