package com.nova.agent

import java.io.File

/**
 * NovaGroupDm — BUILD 31 §GROUP-DM (owner, 2026-12-02
 * 21:11 EST: "You can have direct message to anyone
 * inside group" + "And we all can talk to each other at
 * the same time as well"): DIRECT (1:1) threads INSIDE
 * the group room, for the room's own members — Nova, her
 * agents/parallels (the defined shapes, by slug), and
 * enabled read-only bots (their bot speaker ids).
 * Tapping a member in the room opens its DM thread; the
 * thread belongs to the room it was opened from and
 * lives nowhere else (no share-menu door, no separate
 * conversation list — the room is the one home for every
 * member, his word of the same minute).
 *
 * THE THREADS ride the same vault-note machinery as the
 * group thread (NovaBus.writeVaultNote / scanVault,
 * NovaMemoryVault.parseNote), one folder per member
 * ("group-dm-<slug>"), two speakers: "you" and the
 * member. A member's line lands ONLY from its own real
 * run — a 1:1 parts run over the standing sub-agent road
 * (NovaChat.postGroupDmMessage), whose settled part is
 * absorbed here as the member's line. Nothing is
 * authored for a member locally: [append] refuses the
 * PC and OpenCode speakers by construction (the PC's
 * lines arrive over the bus or not at all; OpenCode's DM
 * is its own core, NovaOpenCodeDirect, over its link).
 *
 * SIMULTANEITY (his word): no single-speaker lock —
 * [runningMembers] is a per-member set, so a DM turn
 * with one member, a DM turn with another, and the room
 * floor's own fan-out all proceed at the same time, each
 * on its own worker; a member's second turn while its
 * first runs is refused in words, never queued silently.
 *
 * The OpenCode member's DM is NOT here: it is
 * NovaOpenCodeDirect (the seat's session machinery),
 * opened from the same room by the same tap. Enabled bots
 * use the same bounded read-only worker road as group
 * mentions; they never execute their stored code.
 */
object NovaGroupDm {

    fun folderFor(member: String): String =
        "group-dm-" + NovaGroupChat.speakerSlug(member)

    /** Bumped whenever a line lands in any DM thread —
     *  the sheet's chrome tick reads this counter only to
     *  decide whether an open DM view needs a rebuild
     *  (the NovaGroupChat.threadVersion idiom). */
    @Volatile
    var threadVersion: Long = 0L
        private set

    private val running = HashSet<String>()

    /** Per-member running standing: a DM turn with THIS
     *  member is in flight. Other members — and the room
     *  floor — are never blocked by it. */
    fun isRunning(member: String): Boolean = synchronized(running) { member in running }

    fun markRunning(member: String) {
        synchronized(running) { running.add(member) }
    }

    fun unmarkRunning(member: String) {
        synchronized(running) { running.remove(member) }
    }

    /** The members whose DM this core carries: Nova, agent
     *  shapes, and enabled read-only bots. OpenCode rides its
     *  own core; the PC and "you" are never DM members here. */
    fun isDmMember(
        member: String,
        shapes: List<NovaSubAgents.Shape>,
        botNames: Map<String, String> = emptyMap()
    ): Boolean {
        if (member == NovaGroupChat.SPEAKER_NOVA) return true
        if (member == NovaGroupChat.SPEAKER_YOU) return false
        if (member == NovaGroupChat.SPEAKER_PC) return false
        if (member == NovaGroupChat.SPEAKER_OPENCODE) return false
        if (botNames.keys.any { NovaGroupChat.botSpeaker(it) == member }) return true
        return shapes.any { it.slug == member && it.name != NovaGroupChat.NOVA_SEAT_NAME }
    }

    // ---------- the thread (vault notes) ----------------

    private val NAME_RE = Regex("""^m-(\d+)-([a-z0-9-]+)\.md$""")

    private fun noteFor(member: String, speaker: String, ts: Long, text: String): NovaBus.BusNote {
        val folder = folderFor(member)
        val slug = NovaGroupChat.speakerSlug(speaker)
        val id = "groupdm-m-$ts-$slug"
        val rel = "$folder/m-$ts-$slug.md"
        val stamp = java.time.Instant.ofEpochMilli(ts).toString()
        val body = "---\nid: $id\nupdated: $stamp\n---\n" + text.trim() + "\n"
        return NovaBus.BusNote(id, rel, body)
    }

    /** Append one line to [member]'s DM thread: one of
     *  HIS lines, or the member's own settled answer (the
     *  absorb's door). The PC and OpenCode speakers are
     *  refused here by construction — their lines arrive
     *  by their own roads, never through this append. */
    fun append(storeDir: File, member: String, speaker: String, text: String, ts: Long): Boolean {
        if (speaker == NovaGroupChat.SPEAKER_PC) return false
        if (speaker == NovaGroupChat.SPEAKER_OPENCODE) return false
        if (text.isBlank()) return false
        val ok = NovaBus.writeVaultNote(storeDir, noteFor(member, speaker, ts, text))
        if (ok) threadVersion++
        return ok
    }

    fun threadFromNotes(notes: List<NovaBus.BusNote>, member: String): List<NovaGroupChat.Msg> {
        val folder = folderFor(member)
        val out = ArrayList<NovaGroupChat.Msg>()
        for (n in notes) {
            if (!n.relPath.startsWith("$folder/")) continue
            val fileName = n.relPath.substringAfterLast('/')
            val m = NAME_RE.matchEntire(fileName) ?: continue
            val ts = m.groupValues[1].toLongOrNull() ?: continue
            val speaker = m.groupValues[2]
            val body = NovaMemoryVault.parseNote(n.text)?.body ?: n.text
            out.add(NovaGroupChat.Msg(speaker, ts, body.trim(), n.id))
        }
        return out.sortedWith(compareBy({ it.ts }, { it.noteId }))
    }

    fun thread(storeDir: File, member: String): List<NovaGroupChat.Msg> =
        threadFromNotes(NovaBus.scanVault(storeDir).notes, member)

    /** The DM task a member's seat receives: the ask, with
     *  the DM thread's latest lines — the room's fan-out
     *  task form, narrowed to this one thread (the member
     *  answers in the DM as itself, from its own run). */
    fun dmTask(text: String, recent: List<NovaGroupChat.Msg>, shapes: List<NovaSubAgents.Shape>): String =
        NovaGroupChat.fanOutTask(text, recent, shapes)
}
