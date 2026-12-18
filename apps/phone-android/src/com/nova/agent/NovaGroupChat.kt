package com.nova.agent

import org.json.JSONObject
import java.io.File

/**
 * NovaGroupChat — vc206 (Section E): the group chat's
 * logic. The thread rides the SAME vault-note machinery
 * as the Sister thread (NovaBus.writeVaultNote /
 * scanVault, NovaMemoryVault.parseNote), in its OWN
 * folder ("group") with its own speaker set — not an
 * invented message bus.
 *
 * Participants: Harlem ("you"), Nova ("nova"), the PC
 * seat ("pc"), her agents (defined shapes from
 * NovaSubAgents, by slug).
 * EVERY speaker renders with an icon label — a coloured
 * initial avatar + the name in a fixed per-participant
 * colour (colorFor) — on THIS surface only; the main chat
 * and the Sister panel keep their standing forms
 * untouched.
 *
 * THE PC SEAT IS HONEST: it is connected exactly while
 * NovaBus.roadOpen(stateRoot) — a PC paired and the bus
 * switch on. Until then it renders present-but-not-
 * connected and posts NOTHING: no code path in this file
 * or its callers authors a "pc" line locally. A pc line
 * can only arrive as a vault note written by the PC side
 * and carried across the bus — which is all the tree's
 * bus road carries today: Markdown notes crossing
 * between the phone vault and a paired PC (NovaBus
 * scanVault/writeVaultNote/runSync). The PC seat does
 * not remote-control anything and runs no jobs; it is a
 * voice in this thread when a paired PC writes one.
 *
 * THE OPENCODE SEAT (vc220, build 29) IS HONEST THE SAME
 * WAY AGAIN: append() refuses an "opencode" line exactly
 * as it refuses "pc". An opencode line lands
 * ONLY through appendOpenCodeArrival, whose caller
 * (NovaOpenCodeSeat's watch) passes lines RENDERED FROM
 * the designated session's own server records — its text
 * verbatim, its steps from its ToolParts — carried across
 * NovaOpenCodeLink. The seat is narrow by nature: it
 * fronts ONE coding session on the PC, not a team. It is
 * live exactly while NovaOpenCodeLink.seatLive — a
 * pairing by his hand and his seat switch on. The two
 * counterparts (pc, opencode) are never merged: separate
 * speakers, separate doors, separate vault slots.
 *
 * Fan-out (NovaChat.postGroupMessage): his line appends,
 * then one swarm run launches through the standing
 * sub-agent road — Nova's seat is a defined shape
 * carrying her own standing text (see NovaChat), each
 * live agent shape is its own seat — and as the run
 * settles, each worker's answer appends here as that
 * speaker's line (absorbRun). Agent lines can answer his
 * line and each other's: every seat's task carries the
 * thread's latest lines.
 */
object NovaGroupChat {

    const val FOLDER = "group"
    const val SPEAKER_YOU = "you"
    const val SPEAKER_NOVA = "nova"
    const val SPEAKER_PC = "pc"
    const val SPEAKER_CODEX = "codex"

    /** vc220 (build 29): the OpenCode seat — one member
     *  of the room, fronting the designated coding
     *  session on the PC (NovaOpenCodeLink). */
    const val SPEAKER_OPENCODE = "opencode"

    /** The group seat shape's name — Nova's own seat in
     *  the swarm, defined from her standing text on first
     *  group use (NovaChat.ensureGroupNovaSeat). */
    const val NOVA_SEAT_NAME = "Nova (group seat)"

    data class Msg(val speaker: String, val ts: Long, val text: String, val noteId: String)

    /** Bumped whenever a line lands in the group thread
     *  from this side (his posts, absorbed answers) — the
     *  sheet's chrome tick reads this counter only to
     *  decide whether an open sheet needs a rebuild (the
     *  the vault-thread version idiom). */
    @Volatile
    var threadVersion: Long = 0L
        private set
    @Volatile var mainChatMirrorId: String? = null
        private set
    @Volatile private var mainChatMirrorUntilMs: Long = 0L

    fun mirrorOpenCodeToMainChat(chatId: String) {
        mainChatMirrorId = chatId.takeIf { it.isNotBlank() }
        mainChatMirrorUntilMs = System.currentTimeMillis() + 10 * 60 * 1000L
    }

    data class Participant(val id: String, val name: String, val color: Int)

    /** BUILD 33 §GROUP-BUBBLE — the pop seam: a line
     *  pops the room open exactly when its speaker is a
     *  MEMBER arriving — anyone but him and Nova (the PC
     *  seat, OpenCode, her agents, bots, parallels). His
     *  own lines and Nova's own lines never pop; they
     *  accrue unread for the badge instead. Pure. */
    fun memberArrivalPops(speaker: String): Boolean =
        speaker.isNotEmpty() && speaker != SPEAKER_YOU && speaker != SPEAKER_NOVA

    /** BUILD 33 §GROUP-BUBBLE — the pop watch's newest
     *  arrival: the single newest message across the room
     *  floor, the OpenCode direct thread, and every DM
     *  thread in [dmByMember] (keyed by member).
     *  [dmMember] names the DM thread it came from — the
     *  OpenCode direct thread counts as OpenCode's DM —
     *  or null for the room floor. Null when no thread
     *  holds a line. Ties keep the first-considered
     *  thread (floor, then OpenCode-direct, then DMs by
     *  member id), so the answer is deterministic. Pure. */
    data class Arrival(val speaker: String, val ts: Long, val dmMember: String?)

    fun newestArrival(
        room: List<Msg>,
        ocDirect: List<Msg>,
        dmByMember: Map<String, List<Msg>>
    ): Arrival? {
        var best: Arrival? = null
        fun consider(speaker: String, ts: Long, dmMember: String?) {
            val b = best
            if (b == null || ts > b.ts) best = Arrival(speaker, ts, dmMember)
        }
        for (m in room) consider(m.speaker, m.ts, null)
        for (m in ocDirect) consider(m.speaker, m.ts, SPEAKER_OPENCODE)
        for (member in dmByMember.keys.sorted()) {
            for (m in dmByMember[member].orEmpty()) consider(m.speaker, m.ts, member)
        }
        return best
    }

    /** BUILD 33 §GROUP-BUBBLE — the bubble's tab-row
     *  roster: the DM-able members — the §GROUP-DM
     *  roster's own set (Nova, her agents/parallels, enabled
     *  read-only bots, OpenCode while a pairing stands). "You" takes no
     *  DM, and the PC stands in the room but takes none
     *  here — its lines arrive over the bus and no DM
     *  road is authored for it — so both are out, exactly
     *  as the shipped DM roster chips them. Pure over
     *  the roster. */
    fun dmMembers(
        shapes: List<NovaSubAgents.Shape>,
        opencodePaired: Boolean,
        botNames: Map<String, String> = emptyMap()
    ): List<Participant> =
        participants(shapes, opencodePaired, botNames)
            .filter { it.id != SPEAKER_YOU && it.id != SPEAKER_PC }

    /** Fixed per-participant colours (RGB ints): the same
     *  speaker wears the same colour on every line, in
     *  every session. Agents hash into the palette by
     *  slug — stable because the slug is stable. */
    private val AGENT_PALETTE: List<Int> = listOf(
        0x8E6CC8, 0x4C9F70, 0xC86A4C, 0x4C7EC8, 0xC84C8A,
        0x7A9A3D, 0xB03A5B, 0x3D8A8A, 0x9A7B2D, 0x5B6ABF
    )

    fun colorFor(speaker: String): Int {
        val id = speaker.trim().lowercase()
        return when {
            id == SPEAKER_YOU -> 0x9AA5B1
            id == SPEAKER_NOVA -> 0x4C8DFF
            id == SPEAKER_PC || id == "powers" -> 0x3FA7A0
            id == SPEAKER_OPENCODE || id == "open-code" -> 0x7A67C7
            id == "antigravity" || id == "agent-antigravity" -> 0xD58A35
            id == "hermes" || id == "agent-hermes" -> 0xD05B78
            id == SPEAKER_CODEX || id == "agent-codex" -> 0x4384B8
            else -> {
            var h = 0
            for (c in speaker) h = (h * 31 + c.code) and 0x7fffffff
            AGENT_PALETTE[h % AGENT_PALETTE.size]
            }
        }
    }

    /** A host bot's speaker id in the room: "bot-" + the
     *  bot id in slug form. (Build 127 / vc219, leg 3 —
     *  carried at the build-28 combine.) */
    fun botSpeaker(botId: String): String = "bot-" + speakerSlug(botId)

    fun nameFor(speaker: String, shapes: List<NovaSubAgents.Shape>): String =
        nameFor(speaker, shapes, emptyMap())

    // COMBINE JOIN (build 28): bot-name resolution needs
    // the botNames map the old signature lacks; the old
    // 2-arg nameFor delegates with emptyMap() and keeps
    // its exact old behaviour.
    fun nameFor(speaker: String, shapes: List<NovaSubAgents.Shape>, botNames: Map<String, String>): String = when (speaker) {
        SPEAKER_YOU -> "You"
        SPEAKER_NOVA -> "Nova"
        SPEAKER_PC -> "Powers"
        SPEAKER_OPENCODE -> "OpenCode"
        SPEAKER_CODEX -> "Codex"
        else -> if (speaker.startsWith("bot-")) {
            val botId = speaker.removePrefix("bot-")
            botNames[botId]
                ?: botNames.entries.firstOrNull { speakerSlug(it.key) == botId }?.value
                ?: speaker
        } else {
            shapes.firstOrNull { it.slug == speaker || it.slug.endsWith(speaker) }?.name ?: speaker
        }
    }

    /** The roster as it stands: him, Nova, the PC seat,
     *  every defined agent shape — and, while its seat
     *  switch stands on for a paired server, the OpenCode
     *  seat ([opencodeSeat] is the caller's live read of
     *  NovaOpenCodeLink.seatLive, so an unpaired or
     *  switched-off server takes no seat at the table). */
    fun participants(shapes: List<NovaSubAgents.Shape>, opencodeSeat: Boolean = false): List<Participant> {
        val out = mutableListOf(
            Participant(SPEAKER_YOU, "You", colorFor(SPEAKER_YOU)),
            Participant(SPEAKER_NOVA, "Nova", colorFor(SPEAKER_NOVA)),
            Participant(SPEAKER_PC, "PC", colorFor(SPEAKER_PC))
        )
        if (opencodeSeat) {
            out.add(Participant(SPEAKER_OPENCODE, "OpenCode", colorFor(SPEAKER_OPENCODE)))
        }
        for (s in shapes) {
            if (s.name == NOVA_SEAT_NAME) continue
            out.add(Participant(s.slug, s.name, colorFor(s.slug)))
        }
        return out
    }

    // COMBINE JOIN (build 28; build 127 / vc219, leg 3):
    // the registry-side roster with one seat per host bot.
    // The participants above keeps its own live-seat
    // discipline (the caller's seatLive read); this
    // overload is the roster the room's bot seats render
    // from.
    fun participants(shapes: List<NovaSubAgents.Shape>, botNames: Map<String, String>): List<Participant> {
        val out = mutableListOf(
            Participant(SPEAKER_YOU, "You", colorFor(SPEAKER_YOU)),
            Participant(SPEAKER_NOVA, "Nova", colorFor(SPEAKER_NOVA)),
            Participant(SPEAKER_PC, "PC", colorFor(SPEAKER_PC))
        )
        for ((botId, botName) in botNames) {
            val speaker = botSpeaker(botId)
            out.add(Participant(speaker, botName, colorFor(speaker)))
        }
        for (s in shapes) {
            if (s.name == NOVA_SEAT_NAME) continue
            out.add(Participant(s.slug, s.name, colorFor(s.slug)))
        }
        return out
    }

    /** Full live room roster with enabled bots and the current
     *  OpenCode seat. Bots appear only when their runtime is
     *  enabled; their work still uses the bounded read-only
     *  worker road. */
    fun participants(
        shapes: List<NovaSubAgents.Shape>,
        opencodeSeat: Boolean,
        botNames: Map<String, String>
    ): List<Participant> {
        val out = participants(shapes, opencodeSeat).toMutableList()
        val insertAt = if (opencodeSeat) 4 else 3
        val bots = botNames.map { (id, name) ->
            val speaker = botSpeaker(id)
            Participant(speaker, name, colorFor(speaker))
        }
        out.addAll(insertAt.coerceAtMost(out.size), bots)
        return out
    }

    /** The PC seat's truth: the bus road open (paired +
     *  switch on) — NovaBus.roadOpen, read directly. */
    fun pcConnected(settings: JSONObject): Boolean =
        NovaBus.roadOpen(NovaBus.stateRoot(settings))

    fun pcStateLine(settings: JSONObject): String =
        if (pcConnected(settings)) "PC — connected over the bus"
        else "PC — not connected (no PC paired, or the bus switch is off) — it posts nothing until then"

    // ---------- the thread (vault notes, group/ folder) ----------

    private val NAME_RE = Regex("""^m-(\d+)-([a-z0-9-]+)\.md$""")

    /** A speaker id as it rides a note filename: lowercase
     *  slug form; anything else is folded to '-'. */
    fun speakerSlug(speaker: String): String =
        speaker.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').ifEmpty { "agent" }

    fun noteFor(speaker: String, ts: Long, text: String): NovaBus.BusNote {
        val slug = speakerSlug(speaker)
        val id = "group-m-$ts-$slug"
        val rel = "$FOLDER/m-$ts-$slug.md"
        val stamp = java.time.Instant.ofEpochMilli(ts).toString()
        val body = "---\nid: $id\nupdated: $stamp\n---\n" + text.trim() + "\n"
        return NovaBus.BusNote(id, rel, body)
    }

    /** BUILD 31 §ROOM-MUTE (owner, 2026-12-02 21:17 EST):
     *  the room's own quiet record — the speakers whose
     *  lines do not land on the room floor while muted.
     *  The record lives in settings under "groupRoom.v1"
     *  (the room's own record, per member, persistent
     *  across chats). Pure over the settings object. */
    fun mutedSpeakers(settings: JSONObject): Set<String> {
        val out = HashSet<String>()
        val arr = settings.optJSONObject("groupRoom.v1")?.optJSONArray("muted") ?: return out
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "").trim()
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    /** The mute gate's seam: the app installs the live
     *  read (settings-backed); the default is no member
     *  muted, so a reader without the app installed (the
     *  fixture host) lands lines exactly as shipped. The
     *  gate applies at the FLOOR's landing doors only —
     *  a muted member's work continues, and its DM thread
     *  (NovaGroupDm / NovaOpenCodeDirect) is another
     *  folder, never gated here. */
    @Volatile
    var muteProvider: () -> Set<String> = { emptySet() }

    fun isMuted(speaker: String): Boolean =
        speaker != SPEAKER_YOU && speaker in muteProvider()

    /** A bus arrival's floor gate (§ROOM-MUTE): a note
     *  bound for the group floor from a muted speaker is
     *  HELD at the sync's write door — it does not land,
     *  and the sync's own bookkeeping carries it as not
     *  landed, so it is offered again on the next crossing
     *  (unmuting lets it land then). Pure over the note's
     *  vault path. */
    fun floorArrivalMuted(relPath: String, muted: Set<String>): Boolean {
        if (!relPath.startsWith("$FOLDER/")) return false
        val fileName = relPath.substringAfterLast('/')
        val m = NAME_RE.matchEntire(fileName) ?: return false
        return m.groupValues[2] in muted
    }

    /** Append one line to the group thread. The PC seat is
     *  refused here by construction: a "pc" line may only
     *  ARRIVE over the bus, never be authored on the phone.
     *  The OpenCode seat is refused the same way (vc220):
     *  an "opencode" line may only ARRIVE over its link,
     *  through [appendOpenCodeArrival], rendered from the
     *  session's own server records. §ROOM-MUTE: a muted
     *  member's line does not land on the floor (its work
     *  continues; its DM thread is another folder). */
    fun append(storeDir: File, speaker: String, text: String, ts: Long): Boolean {
        if (speaker == SPEAKER_PC) return false
        if (speaker == SPEAKER_OPENCODE) return false
        if (isMuted(speaker)) return false
        if (text.isBlank()) return false
        val ok = NovaBus.writeVaultNote(storeDir, noteFor(speaker, ts, text))
        if (ok) threadVersion++
        return ok
    }

    /** An OpenCode line ARRIVES (vc220, build 29): a line
     *  rendered by NovaOpenCodeSeat's watch FROM the
     *  designated session's own server records — its text
     *  verbatim, its steps from its ToolParts — carried
     *  across NovaOpenCodeLink and written here. The one
     *  door an "opencode" note ever comes through; nothing
     *  is composed, softened, or summarised on the way in
     *  beyond the renderer's plain step frames, which are
     *  built from the record's own fields. */
    fun appendOpenCodeArrival(storeDir: File, text: String, ts: Long): Boolean {
        if (isMuted(SPEAKER_OPENCODE)) return false
        if (text.isBlank()) return false
        val ok = NovaBus.writeVaultNote(storeDir, noteFor(SPEAKER_OPENCODE, ts, text))
        if (ok) {
            threadVersion++
            val chatId = mainChatMirrorId
            if (!chatId.isNullOrBlank() && System.currentTimeMillis() <= mainChatMirrorUntilMs) {
                NovaChat.appendGroupChatAnswer(chatId, SPEAKER_OPENCODE, text)
            }
        }
        return ok
    }

    /** The OpenCode seat's truth (vc220): the seat live
     *  (paired + his seat switch on) and the link's last
     *  check standing — the same honesty grade as the
     *  PC seat's line: it posts nothing until then. */
    fun opencodeConnected(settings: JSONObject): Boolean {
        val root = NovaOpenCodeLink.stateRoot(settings)
        return NovaOpenCodeLink.seatLive(root) && root.optBoolean("verified", false)
    }

    fun opencodeStateLine(settings: JSONObject): String {
        val root = NovaOpenCodeLink.stateRoot(settings)
        return when {
            !NovaOpenCodeLink.isPaired(root) ->
                "OpenCode — not in the room (no OpenCode server paired — pair it in Settings › Link)"
            !NovaOpenCodeLink.seatOn(root) ->
                "OpenCode — paired, but its seat switch is off — it hears nothing and posts nothing until you switch the seat on"
            root.optBoolean("verified", false) -> {
                val title = root.optString("sessionTitle", "").ifEmpty { "its most recent session" }
                "OpenCode — in the room, connected over ${root.optString("road", "")} (the seat fronts $title)"
            }
            else ->
                "OpenCode — its seat is on, but the link is not proven right now — its crossings are attempted and their failures named, never faked"
        }
    }

    // COMBINE JOIN (build 28; build 127 / vc219, leg 3):
    // parallels' stand-down. Parallels ride the agent
    // seats by slug (NovaSubAgents shapes, spawned on the
    // fly, stood down at job end) — the room side needs
    // no second machinery, and this function is the
    // room's half of the stand-down: Nova authors this
    // line herself through the normal append as
    // SPEAKER_NOVA — her reporting her crew; no new
    // write path.
    fun standDownText(parallelName: String): String =
        "$parallelName stood down — its job is done."

    fun threadFromNotes(notes: List<NovaBus.BusNote>): List<Msg> {
        val out = ArrayList<Msg>()
        for (n in notes) {
            if (!n.relPath.startsWith("$FOLDER/")) continue
            val fileName = n.relPath.substringAfterLast('/')
            val m = NAME_RE.matchEntire(fileName) ?: continue
            val ts = m.groupValues[1].toLongOrNull() ?: continue
            val speaker = m.groupValues[2]
            val body = NovaMemoryVault.parseNote(n.text)?.body ?: n.text
            out.add(Msg(speaker, ts, body.trim(), n.id))
        }
        return out.sortedWith(compareBy({ it.ts }, { it.noteId }))
    }

    fun thread(storeDir: File): List<Msg> =
        threadFromNotes(NovaBus.scanVault(storeDir).notes)

    /** The fan-out task a seat receives: the ask, with the
     *  thread's latest lines so seats can answer him AND
     *  each other. Pure. */
    fun fanOutTask(text: String, recent: List<Msg>, shapes: List<NovaSubAgents.Shape>): String {
        val sb = StringBuilder()
        sb.append("You are a seat in Harlem's group chat. Answer briefly, in your own voice, as a participant — not as a report. ")
        if (recent.isNotEmpty()) {
            sb.append("The latest lines:\n")
            for (m in recent.takeLast(6)) {
                sb.append(nameFor(m.speaker, shapes)).append(": ").append(m.text.take(300)).append("\n")
            }
        }
        sb.append("Harlem just said: ").append(text.take(1200))
        return sb.toString()
    }

    /** Give each room worker a distinct, bounded contribution
     *  while preserving the shared request and conversation
     *  context. */
    fun specialistTask(sharedTask: String, name: String, division: String): String =
        sharedTask + "\n\nYour separate group-room assignment: respond as $name, using your $division specialty. " +
            "Give your own useful contribution to the request; do not pretend to know what the other seats will say."

    /** BUILD 31 §GROUP-DM + §ROOM-MENTIONS (owner,
     *  2026-12-02 21:11 EST: "And we all can talk to each
     *  other at the same time as well"; 21:17 EST: a line
     *  beginning/naming @<member> is addressed to that
     *  member alone): per-member ADDRESSING in the room.
     *  Pure. Two forms designate, tried in this order:
     *  (1) §ROOM-MENTIONS — an "@<member>" naming ANYWHERE
     *  in the line (@Nova, @OpenCode, @<agent name or
     *  slug>, @<bot name or id>); (2) the name-prefix form
     *  — the line OPENS with a member's name. The names
     *  tried, longest first so a longer name wins its own
     *  line: the agent shapes' names + slugs (their slugs
     *  answer), the bots' names + ids (their bot speakers
     *  answer — a read-only script-language bot so addressed
     *  is designated and runs through the roster worker road;
     *  code-language bots have no worker road), "OpenCode" (the seat's speaker, only while
     *  the seat stands in the room), "Nova" (her own
     *  speaker). A name must be followed by a boundary
     *  (space, comma, colon, dash) or end the line — a
     *  line merely mentioning a member mid-sentence
     *  without the @ designates nobody under form (1)'s
     *  terms only when no form matches, and an
     *  unaddressed line returns null (heard by all — the
     *  standing fan-out serves it, Nova routing). */
    fun addresseeOf(
        text: String,
        shapes: List<NovaSubAgents.Shape>,
        opencodeSeat: Boolean,
        botNames: Map<String, String> = emptyMap()
    ): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val candidates = ArrayList<Pair<String, String>>()
        for (s in shapes) {
            if (s.name == NOVA_SEAT_NAME) continue
            candidates.add(s.name to s.slug)
            candidates.add(s.slug to s.slug)
        }
        for ((id, name) in botNames) {
            candidates.add(name to botSpeaker(id))
            candidates.add(id to botSpeaker(id))
        }
        if (opencodeSeat) candidates.add("OpenCode" to SPEAKER_OPENCODE)
        candidates.add("Nova" to SPEAKER_NOVA)
        candidates.sortByDescending { it.first.length }
        fun boundaryAfter(hay: String, end: Int): Boolean {
            if (hay.length == end) return true
            val next = hay[end]
            return next == ' ' || next == ',' || next == ':' || next == '-' || next == '—' || next == '\n'
        }
        // Form (1): the @naming, anywhere in the line.
        var at = t.indexOf('@')
        while (at >= 0) {
            val rest = t.substring(at + 1)
            for ((name, speaker) in candidates) {
                if (name.isEmpty()) continue
                if (rest.length < name.length) continue
                if (!rest.regionMatches(0, name, 0, name.length, ignoreCase = true)) continue
                if (boundaryAfter(rest, name.length)) return speaker
            }
            at = t.indexOf('@', at + 1)
        }
        // Form (2): the name prefix.
        for ((name, speaker) in candidates) {
            if (name.isEmpty()) continue
            if (t.length < name.length) continue
            if (!t.regionMatches(0, name, 0, name.length, ignoreCase = true)) continue
            if (boundaryAfter(t, name.length)) return speaker
        }
        return null
    }

    /** Main chat group mode accepts explicit @mentions only. */
    fun mainChatMentions(text: String, opencodeSeat: Boolean): List<String> {
        val allowed = linkedMapOf(
            "antigravity" to "antigravity",
            "hermes" to "hermes",
            "codex" to SPEAKER_CODEX,
            "opencode" to SPEAKER_OPENCODE,
            "powers" to SPEAKER_PC
        )
        val found = LinkedHashSet<String>()
        for (m in Regex("@([A-Za-z][A-Za-z0-9_-]*)").findAll(text)) {
            val speaker = allowed[m.groupValues[1].lowercase()] ?: continue
            if (speaker == SPEAKER_OPENCODE && !opencodeSeat) continue
            found.add(speaker)
        }
        return found.toList()
    }
}
