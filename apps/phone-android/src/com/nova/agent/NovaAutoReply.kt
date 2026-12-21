package com.nova.agent

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaAutoReply — AUTONOMOUS REPLY (owner order, voice call
 * 2026-11-23 07:11 EST; additions 07:12 EST; build 58 slot).
 *
 * When a notification arrives from an app / person HE has named,
 * Nova replies ON HER OWN: reads it, writes the reply herself
 * (mirroring his learned writing pattern — NovaAutoReplyCore's
 * style profile), sends it, asks him NOTHING first. There is
 * deliberately NO NovaGate call in this file: the rules he set
 * ahead of time ARE the authorization (his order). Contrast
 * NovaSmartReply (shipped): suggestions he picks from, gated.
 *
 * RULES (one store object, settings key [RULES_KEY]; two doors —
 * the Settings → Permissions "Autonomous reply" section and the
 * chat door — read/write this same object; the engine reads it
 * fresh on every notification, so a change from either door is
 * effective immediately):
 *  - masterOn, default OFF — off, this piece does NOTHING.
 *  - apps / people allowlists — nobody else, ever. A list he has
 *    populated must admit the notification; both empty = no
 *    rules named = nothing is in rules.
 *  - neverLines — topics/people/kinds that always wait for his
 *    word; a match is HELD, never answered, even when the
 *    notification is otherwise in rules.
 *  - speakSent — a sent reply may be spoken in HER voice
 *    (ElevenLabs, served from her Linux, via the one speak
 *    door). A copy of HIS voice is NOT
 *    part of this piece: not built, not scaffolded.
 *  - styleNotes — his explicit writing-pattern corrections;
 *    they WIN over the learned sample pattern (see core).
 *
 * JOURNAL: every decision except MASTER_OFF is journaled —
 * sent replies VERBATIM (who, which app, what came in, what
 * she sent, when) as VAULT INDEX LINES (NovaAutoReplyVault:
 * one vault note per entry, its L0 the index line, the full
 * verbatim record filed behind it, listed in the vault's
 * index.md like all her memory — owner orders 2026-11-23
 * 07:14 EST). The vault note IS the journal record; the
 * Settings tab reads the same notes. The journal is not
 * optional and cannot be turned off; no flag for it exists.
 * The replying can (master switch / chat "stop auto reply").
 *
 * SENDING ROADS: the notification's own reply action
 * (NovaNotificationListener.reply) first; otherwise her hands
 * (open the app, drive the send). Neither road → the rule for
 * that app is UNWORKABLE, named in Settings and journaled —
 * never a silent no-op.
 */

// ---------- pure core (host-fixture provable) ----------

object NovaAutoReplyCore {

    data class Rules(
        val masterOn: Boolean = false,
        val apps: List<String> = emptyList(),
        val people: List<String> = emptyList(),
        val neverLines: List<String> = emptyList(),
        val speakSent: Boolean = false,
        val styleNotes: List<String> = emptyList()
    )

    data class Notif(
        val pkg: String,
        val app: String,
        val sender: String,
        val text: String,
        val canReply: Boolean,
        val launchable: Boolean
    )

    enum class Decision { MASTER_OFF, HELD_NEVER, OUT_OF_RULES, UNWORKABLE, REPLY_VIA_ACTION, REPLY_VIA_HANDS }

    fun normalize(s: String): String = s.trim().lowercase().replace(Regex("\\s+"), " ")

    fun personMatches(sender: String, people: List<String>): Boolean {
        val s = normalize(sender)
        if (s.isEmpty()) return false
        return people.any { p ->
            val n = normalize(p)
            n.isNotEmpty() && (s == n || s.contains(n) || n.contains(s))
        }
    }

    /** Allowlist, strict: every populated list must admit it;
     *  both empty admits nothing. */
    fun inAllowlist(rules: Rules, n: Notif): Boolean {
        if (rules.apps.isEmpty() && rules.people.isEmpty()) return false
        if (rules.apps.isNotEmpty() && n.pkg !in rules.apps) return false
        if (rules.people.isNotEmpty() && !personMatches(n.sender, rules.people)) return false
        return true
    }

    /** The never line that matched, or null. Matches against
     *  sender, app, package, and the incoming text. */
    fun neverMatch(rules: Rules, n: Notif): String? {
        val fields = listOf(n.sender, n.app, n.pkg, n.text).map { normalize(it) }
        for (line in rules.neverLines) {
            val l = normalize(line)
            if (l.isEmpty()) continue
            if (fields.any { it.contains(l) }) return line
        }
        return null
    }

    /** The decision, in the safety order of the design:
     *  master → never → allowlist → workability → road. */
    fun decide(rules: Rules, n: Notif): Decision {
        if (!rules.masterOn) return Decision.MASTER_OFF
        if (neverMatch(rules, n) != null) return Decision.HELD_NEVER
        if (!inAllowlist(rules, n)) return Decision.OUT_OF_RULES
        if (n.canReply) return Decision.REPLY_VIA_ACTION
        if (n.launchable) return Decision.REPLY_VIA_HANDS
        return Decision.UNWORKABLE
    }

    enum class Workability { WORKABLE_ACTION, WORKABLE_HANDS, UNWORKABLE, UNKNOWN }

    /** What Settings shows for one named app. [seenCanReply] is
     *  null until one of its notifications has been captured. */
    fun workability(seenCanReply: Boolean?, launchable: Boolean): Workability = when {
        seenCanReply == true -> Workability.WORKABLE_ACTION
        launchable -> Workability.WORKABLE_HANDS
        seenCanReply == false -> Workability.UNWORKABLE
        else -> Workability.UNKNOWN
    }

    fun workabilityLine(w: Workability, appLabel: String): String = when (w) {
        Workability.WORKABLE_ACTION -> "$appLabel — workable: it gives her a reply action, and she answers through it."
        Workability.WORKABLE_HANDS -> "$appLabel — workable through her hands: no reply action, so she opens the app and sends there."
        Workability.UNWORKABLE -> "$appLabel — UNWORKABLE: this app gives her no reply action and cannot be opened for her hands; a rule for it will never send."
        Workability.UNKNOWN -> "$appLabel — not proven yet: no notification from it has been captured, and it cannot be opened for her hands."
    }

    // ---------- journal entries: vault index lines (pure) ----------

    /** One journal entry. It lands in the vault as ONE note of
     *  kind "autoreply": its L0 is the INDEX LINE (who, what,
     *  when — scan-then-open, the vault's saved-as-an-index
     *  shape) and its body files the FULL VERBATIM record
     *  behind that line. There is no separate log file and no
     *  second record: the Settings tab reads these same notes. */
    data class JournalEntry(
        val id: String,
        val stage: String,
        val who: String,
        val app: String,
        val pkg: String,
        val incoming: String,
        val sent: String,
        val whenMs: Long
    )

    /** The index line: short, one line, who · app · what · when. */
    fun indexLine(e: JournalEntry): String {
        val what = when (e.stage) {
            "sent" -> "replied: ${e.sent}"
            "held-never" -> "held for his word"
            "seen-not-answered" -> "seen, not answered"
            "unworkable" -> "unworkable — no sending road"
            else -> e.stage
        }
        val raw = "${e.who} · ${e.app} · $what · ${e.whenMs}"
        return raw.replace("\n", " ").take(NovaCabinet.L0_CAP)
    }

    /** The filed body behind the index line — every field
     *  verbatim, nothing clipped. Sections, so multi-line
     *  incoming/sent texts round-trip exactly. */
    fun entryBody(e: JournalEntry): String {
        val sb = StringBuilder()
        sb.append("Who: ").append(e.who).append('\n')
        sb.append("App: ").append(e.app).append(" (").append(e.pkg).append(")\n")
        sb.append("When: ").append(e.whenMs).append('\n')
        sb.append("Outcome: ").append(e.stage).append('\n')
        sb.append("## In\n").append(e.incoming).append('\n')
        sb.append("## Sent\n").append(e.sent).append('\n')
        return sb.toString()
    }

    /** Parse a filed body back into an entry (the tab's reader
     *  and the fixture both go through this). Null on a body
     *  that is not an entry's shape. */
    fun entryFromBody(id: String, body: String): JournalEntry? {
        fun field(name: String): String? {
            for (line in body.lines()) {
                if (line.startsWith("$name: ")) return line.substring(name.length + 2)
            }
            return null
        }
        val who = field("Who") ?: return null
        val appField = field("App") ?: return null
        val whenMs = field("When")?.toLongOrNull() ?: return null
        val stage = field("Outcome") ?: return null
        val inIdx = body.indexOf("## In\n")
        val sentIdx = body.indexOf("## Sent\n")
        if (inIdx < 0 || sentIdx < inIdx) return null
        val incoming = body.substring(inIdx + 6, sentIdx).removeSuffix("\n")
        val sent = body.substring(sentIdx + 8).removeSuffix("\n")
        val app = appField.substringBeforeLast(" (")
        val pkg = appField.substringAfterLast(" (", "").removeSuffix(")")
        return JournalEntry(id, stage, who, app, pkg, incoming, sent, whenMs)
    }

    /** Journal completeness, pure: the entries recorded with
     *  stage "sent" carry exactly [sentTexts] verbatim, in
     *  order — none missing, none clipped, none extra. */
    fun journalCovers(entries: List<JournalEntry>, sentTexts: List<String>): Boolean =
        entries.filter { it.stage == "sent" }.map { it.sent } == sentTexts

    /** The tab's journal view over vault entries: the index
     *  lines, newest first — exactly what the tab lists, each
     *  opening the entry behind it. */
    fun tabJournalLines(entries: List<JournalEntry>): List<String> =
        entries.sortedByDescending { it.whenMs }.map { indexLine(it) }

    /** Her normal vault lookup over journal entries: find by
     *  sender or app (normalized substring), like any memory. */
    fun lookup(entries: List<JournalEntry>, query: String): List<JournalEntry> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        return entries.filter {
            normalize(it.who).contains(q) || normalize(it.app).contains(q) || normalize(it.pkg).contains(q)
        }
    }

    // ---------- writing-pattern profile (pure) ----------

    /** The DERIVED writing profile — markers computed from his
     *  message corpus, not the raw samples quoted: typical
     *  length, register markers, greeting and sign-off habits.
     *  His explicit corrections override derived markers where
     *  they speak (the length cap below; all corrections ride
     *  first in the draft prompt regardless). */
    data class WritingProfile(
        val sampleCount: Int,
        val avgWords: Double,
        val lengthBucket: String,
        val lengthCapWords: Int?,
        val lowercaseStartPct: Int,
        val exclamationPct: Int,
        val noPeriodPct: Int,
        val usesContractions: Boolean,
        val greeting: String,
        val signOff: String
    )

    private fun wordsOf(s: String): List<String> =
        s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun lengthCapFromNotes(notes: List<String>): Int? {
        for (n in notes) {
            val m = Regex("""(?i)under\s+(\d+)\s+words""").find(n) ?: continue
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    fun deriveProfile(samples: List<String>, styleNotes: List<String> = emptyList()): WritingProfile {
        val clean = samples.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) {
            return WritingProfile(0, 0.0, "unknown", lengthCapFromNotes(styleNotes), 0, 0, 0, false, "", "")
        }
        val counts = clean.map { wordsOf(it).size }
        val avg = counts.average()
        var lowerStarts = 0
        var excl = 0
        var noPeriod = 0
        var contractions = false
        val greetings = mutableMapOf<String, Int>()
        val signOffs = mutableMapOf<String, Int>()
        for (s in clean) {
            val first = s.firstOrNull()
            if (first != null && first.isLowerCase()) lowerStarts++
            if (s.contains('!')) excl++
            if (!s.trimEnd().endsWith('.')) noPeriod++
            if (Regex("""(?i)\b\w+'(t|s|re|ll|ve|d|m)\b""").containsMatchIn(s)) contractions = true
            val ws = wordsOf(s)
            if (ws.isNotEmpty()) {
                val g = ws.first().lowercase().trim(',', '.', '!')
                greetings[g] = (greetings[g] ?: 0) + 1
                if (ws.size >= 2) {
                    val so = ws.takeLast(2).joinToString(" ").lowercase().trim('.', '!')
                    signOffs[so] = (signOffs[so] ?: 0) + 1
                }
            }
        }
        val n = clean.size
        fun pct(x: Int): Int = (x * 100 + n / 2) / n
        val greeting = greetings.maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key ?: ""
        val signOff = signOffs.maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key ?: ""
        val bucket = when {
            avg <= 6.0 -> "short"
            avg <= 16.0 -> "medium"
            else -> "long"
        }
        return WritingProfile(n, avg, bucket, lengthCapFromNotes(styleNotes), pct(lowerStarts), pct(excl), pct(noPeriod), contractions, greeting, signOff)
    }

    /** The profile as lines for the vault note + draft prompt.
     *  ORDER IS LAW: owner-authored lines (his corrections,
     *  then what he told her about himself) FIRST — they outrank
     *  every inferred line and are never overwritten by a
     *  rebuild; inferred markers after, labelled inferred. */
    fun profileLines(profile: WritingProfile, styleNotes: List<String>, aboutFacts: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (note in styleNotes.map { it.trim() }.filter { it.isNotEmpty() }) out.add("OWNER: $note")
        for (fact in aboutFacts.map { it.trim() }.filter { it.isNotEmpty() }) out.add("OWNER-ABOUT: $fact")
        if (profile.sampleCount == 0) {
            out.add("INFERRED: no message samples yet — no pattern inferred.")
            return out
        }
        out.add("INFERRED: typical length ${profile.lengthBucket} (about ${profile.avgWords.toInt()} words a message, from ${profile.sampleCount} messages)")
        profile.lengthCapWords?.let { out.add("OWNER-CAP: keep replies under $it words") }
        if (profile.lowercaseStartPct >= 50) out.add("INFERRED: usually starts lowercase (${profile.lowercaseStartPct}%)")
        if (profile.noPeriodPct >= 50) out.add("INFERRED: usually no full stop at the end (${profile.noPeriodPct}%)")
        if (profile.exclamationPct >= 34) out.add("INFERRED: uses exclamation marks often (${profile.exclamationPct}%)")
        if (profile.usesContractions) out.add("INFERRED: uses contractions")
        if (profile.greeting.isNotEmpty()) out.add("INFERRED: often opens with \"${profile.greeting}\"")
        if (profile.signOff.isNotEmpty()) out.add("INFERRED: often signs off \"${profile.signOff}\"")
        return out
    }

    /** Does a drafted reply follow the profile? The fixture's
     *  deterministic leg: length inside the bucket (or under
     *  his cap, which wins), sign-off present when the profile
     *  has a standing one, lowercase start when that is his
     *  dominant habit. */
    fun followsProfile(text: String, profile: WritingProfile): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val wc = wordsOf(t).size
        profile.lengthCapWords?.let { if (wc >= it) return false }
        if (profile.sampleCount > 0 && profile.lengthCapWords == null) {
            val ok = when (profile.lengthBucket) {
                "short" -> wc <= 10
                "medium" -> wc in 4..24
                "long" -> wc >= 12
                else -> true
            }
            if (!ok) return false
        }
        if (profile.signOff.isNotEmpty()) {
            if (!normalize(t).trimEnd('.', '!').endsWith(profile.signOff)) return false
        }
        if (profile.lowercaseStartPct >= 80) {
            val f = t.firstOrNull() ?: return false
            if (!f.isLowerCase()) return false
        }
        return true
    }

    /** The drafting style block: owner lines first (they win),
     *  then the derived profile markers, then a few raw samples
     *  as texture, then the honest fallback when there is
     *  nothing at all. */
    fun styleBlock(styleNotes: List<String>, samples: List<String>, aboutFacts: List<String> = emptyList()): String {
        val profile = deriveProfile(samples, styleNotes)
        val lines = profileLines(profile, styleNotes, aboutFacts)
        val hasOwner = lines.any { it.startsWith("OWNER") }
        val hasInferred = profile.sampleCount > 0
        if (!hasOwner && !hasInferred) return NovaSmartReply.FALLBACK_STYLE_LINE
        val sb = StringBuilder()
        sb.append("His writing pattern — owner lines first; they win over anything inferred:")
        for (l in lines) sb.append("\n- ").append(l)
        if (samples.isNotEmpty()) {
            sb.append("\nRecent messages of his, for texture:")
            for (s in samples.takeLast(4)) sb.append("\n- \"").append(s).append("\"")
        }
        return sb.toString()
    }

    fun draftPrompt(n: Notif, styleNotes: List<String>, samples: List<String>, aboutFacts: List<String> = emptyList()): String {
        val sb = StringBuilder()
        sb.append("Incoming message")
        if (n.app.isNotEmpty()) sb.append(" in ").append(n.app)
        if (n.sender.isNotEmpty()) sb.append(" from ").append(n.sender)
        sb.append(": \"").append(n.text).append("\"")
        sb.append("\n\n").append(styleBlock(styleNotes, samples, aboutFacts))
        sb.append("\n\nWrite the one reply he would send, following that pattern — wording habits, length, tone, sign-off. Reply with only the reply text, nothing else.")
        return sb.toString()
    }

    /** Apply one chat command to a rules value (pure) — the
     *  ONE application both doors' parity is pinned against:
     *  the chat door loads, applies, saves; Settings writes the
     *  same shape; the engine re-reads at decision/send time. */
    fun applyCommand(rules: Rules, cmd: ChatCommand): Rules = when (cmd) {
        is ChatCommand.Stop -> rules.copy(masterOn = false)
        is ChatCommand.Start -> rules.copy(masterOn = true)
        is ChatCommand.Status -> rules
        is ChatCommand.AddPerson -> rules.copy(people = (rules.people + cmd.name.trim()).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { normalize(it) })
        is ChatCommand.RemovePerson -> rules.copy(people = rules.people.filter { normalize(it) != normalize(cmd.name) })
        is ChatCommand.AddNever -> rules.copy(neverLines = (rules.neverLines + cmd.line.trim()).filter { it.isNotEmpty() }.distinct())
        is ChatCommand.AddStyleNote -> rules.copy(styleNotes = (rules.styleNotes + cmd.note.trim()).filter { it.isNotEmpty() }.distinct())
        is ChatCommand.None -> rules
    }

    /** The send-time recheck (pure): the decision the CURRENT
     *  rules give for this notification. The glue re-runs this
     *  inside the send lock, after drafting, immediately before
     *  sending — a stop or rule change that landed first wins,
     *  and any decision other than the original reply road
     *  aborts the send. */
    fun sendRecheck(currentRules: Rules, n: Notif): Decision = decide(currentRules, n)

    const val DRAFT_SYSTEM: String =
        "You are Nova, replying on your owner's behalf under his autonomous-reply rules. Write exactly the reply text he would send — short, natural, in his writing pattern as given. No preamble, no quotes around it, no explanation."

    // ---------- chat-side control (pure) ----------

    sealed class ChatCommand {
        object Stop : ChatCommand()
        object Start : ChatCommand()
        object Status : ChatCommand()
        data class AddPerson(val name: String) : ChatCommand()
        data class RemovePerson(val name: String) : ChatCommand()
        data class AddNever(val line: String) : ChatCommand()
        data class AddStyleNote(val note: String) : ChatCommand()
        object None : ChatCommand()
    }

    /** Narrow grammar, whole-message shapes only (the chat-door
     *  idiom): anything else is None and falls through. */
    fun parseChatCommand(raw: String): ChatCommand {
        val t = raw.trim()
        val low = t.lowercase().trimEnd('.', '!', '?').trim()
        when (low) {
            "stop auto reply", "stop autoreply", "stop auto-reply",
            "turn off auto reply", "turn off autoreply", "turn off auto-reply",
            "stop replying for me", "stop autonomous reply" -> return ChatCommand.Stop
            "start auto reply", "start autoreply", "turn on auto reply", "turn on autoreply",
            "turn on auto-reply", "start autonomous reply" -> return ChatCommand.Start
            "auto reply status", "autoreply status", "auto-reply status",
            "is auto reply on", "is autoreply on" -> return ChatCommand.Status
        }
        fun after(prefix: String): String? =
            if (low.startsWith(prefix)) t.substring(prefix.length).trim().ifEmpty { null } else null
        after("auto reply: never ")?.let { return ChatCommand.AddNever(it) }
        after("autoreply: never ")?.let { return ChatCommand.AddNever(it) }
        after("auto reply never ")?.let { return ChatCommand.AddNever(it) }
        after("auto reply: allow ")?.let { return ChatCommand.AddPerson(it) }
        after("autoreply: allow ")?.let { return ChatCommand.AddPerson(it) }
        after("auto reply allow ")?.let { return ChatCommand.AddPerson(it) }
        after("auto reply: remove ")?.let { return ChatCommand.RemovePerson(it) }
        after("auto reply remove ")?.let { return ChatCommand.RemovePerson(it) }
        after("my writing style: ")?.let { return ChatCommand.AddStyleNote(it) }
        after("my reply style: ")?.let { return ChatCommand.AddStyleNote(it) }
        return ChatCommand.None
    }

    fun statusLine(rules: Rules): String {
        if (!rules.masterOn) return "Autonomous reply is OFF — I never reply on my own. Turn it on in Settings → Permissions, or say “start auto reply”."
        val apps = if (rules.apps.isEmpty()) "no apps named" else "${rules.apps.size} app(s) named"
        val people = if (rules.people.isEmpty()) "no people named" else "people: ${rules.people.joinToString(", ")}"
        val never = if (rules.neverLines.isEmpty()) "no never-without-you lines" else "never lines: ${rules.neverLines.joinToString("; ")}"
        return "Autonomous reply is ON — $apps; $people; $never. Everything I send is journaled verbatim."
    }

    // ---------- rules <-> JSON (pure) ----------

    fun rulesToJson(r: Rules): JSONObject {
        val o = JSONObject()
        o.put("masterOn", r.masterOn)
        o.put("apps", JSONArray(r.apps))
        o.put("people", JSONArray(r.people))
        o.put("neverLines", JSONArray(r.neverLines))
        o.put("speakSent", r.speakSent)
        o.put("styleNotes", JSONArray(r.styleNotes))
        return o
    }

    fun rulesFromJson(o: JSONObject?): Rules {
        if (o == null) return Rules()
        fun strs(k: String): List<String> {
            val a = o.optJSONArray(k) ?: return emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until a.length()) {
                val s = a.optString(i, "").trim()
                if (s.isNotEmpty() && s !in out) out.add(s)
            }
            return out
        }
        return Rules(
            masterOn = o.optBoolean("masterOn", false),
            apps = strs("apps"),
            people = strs("people"),
            neverLines = strs("neverLines"),
            speakSent = o.optBoolean("speakSent", false),
            styleNotes = strs("styleNotes")
        )
    }
}

// ---------- the vault journal (dir-based, fixture-drivable) ----------

/**
 * NovaAutoReplyVault — the journal, IN her memory vault, in the
 * vault's own shape (owner order + confirmation, 2026-11-23
 * 07:14 EST: the journal is linked to the vault, and each entry
 * "becomes the index" — not a text file, not its own log).
 *
 * Each entry is ONE vault note of kind [KIND] under
 * vault/autoreply/ (NovaMemoryVault's kindDir idiom), rendered
 * with NovaMemoryVault.renderNote: frontmatter carries the id,
 * kind, created stamp and the L0 INDEX LINE (stamped with its
 * lsrc body hash, the vault's label law), and the body files
 * the full verbatim record behind that line. After a write,
 * NovaMemoryVault.rebuildIndex puts the line into the vault's
 * index.md alongside every other kind, so her normal index
 * scan finds a reply the way she finds any memory.
 *
 * THE VAULT IS THE RECORD OF TRUTH. There is no second journal:
 * the Settings → Permissions tab reads these notes fresh on
 * every render (readEntries), so his Obsidian edit or deletion
 * of a note governs the tab's view on the next read — a deleted
 * note is gone from the tab with no in-app delete action, and
 * no orphan copy exists anywhere to resurface.
 * Dir-based on storeDir like NovaMemoryVault itself, so the
 * host fixture drives every seam without a Context.
 */
object NovaAutoReplyVault {

    const val KIND: String = "autoreply"

    fun entryId(whenMs: Long, who: String, sent: String): String =
        "ar-" + whenMs + "-" + Integer.toHexString((who + "|" + sent).hashCode())

    /** Write one entry note + refresh the vault index. Returns
     *  the note file, or null on failure (the caller reports a
     *  journal failure plainly — a sent reply whose journal
     *  write failed is never claimed journaled). */
    fun writeEntry(storeDir: File, e: NovaAutoReplyCore.JournalEntry): File? {
        return try {
            val vaultDir = NovaMemoryVault.rootDir(storeDir)
            val dir = File(vaultDir, KIND)
            dir.mkdirs()
            val body = NovaAutoReplyCore.entryBody(e)
            val props = listOf(
                "id" to NovaMemoryVault.yamlQuote(e.id),
                "kind" to KIND,
                "created" to e.whenMs.toString(),
                "l0" to NovaMemoryVault.yamlQuote(NovaAutoReplyCore.indexLine(e)),
                "lsrc" to NovaSkills.sha256Hex(body),
                "source" to NovaMemoryVault.yamlQuote("autonomous-reply")
            )
            val name = NovaMemoryVault.slugOf(e.who + " " + e.app) + "-" + e.id.takeLast(8) + ".md"
            val f = File(dir, name)
            f.writeText(NovaMemoryVault.renderNote(props, body), Charsets.UTF_8)
            NovaMemoryVault.rebuildIndex(storeDir, JSONObject())
            f
        } catch (ex: Exception) {
            null
        }
    }

    /** Every journal entry on disk, read FRESH (the tab's
     *  reader and her lookup both go through this): scanKind
     *  parses the notes; each body parses back to its entry.
     *  A note he deleted in the vault is simply not here. */
    fun readEntries(storeDir: File): List<NovaAutoReplyCore.JournalEntry> {
        val out = mutableListOf<NovaAutoReplyCore.JournalEntry>()
        for (note in NovaMemoryVault.scanKind(storeDir, KIND)) {
            val e = NovaAutoReplyCore.entryFromBody(note.id, note.body) ?: continue
            out.add(e)
        }
        return out.sortedBy { it.whenMs }
    }

    /** The index lines for these entries, as they stand in the
     *  vault index — read from index.md itself, so the tab and
     *  the fixture judge the SAME lines her index scan serves. */
    fun indexLines(storeDir: File): List<String> = try {
        val f = File(NovaMemoryVault.rootDir(storeDir), "index.md")
        if (!f.isFile) emptyList()
        else f.readText(Charsets.UTF_8).lines().filter { it.contains("/$KIND/") || it.contains("[[$KIND/") }
    } catch (ex: Exception) {
        emptyList()
    }
}

// ---------- Android glue ----------

object NovaAutoReply {

    const val RULES_KEY: String = "autoReplyRules"
    const val STYLE_FILE: String = "autoreply-writing-pattern.md"

    /** The send lock: the send-time recheck + the send itself
     *  run inside it, so a stop/change saved from chat or
     *  Settings either lands before the recheck (and wins) or
     *  after the send (and governs the next notification) —
     *  never in between. */
    private val sendLock = Object()

    fun loadRules(): NovaAutoReplyCore.Rules = try {
        NovaAutoReplyCore.rulesFromJson(NovaStore.settings().optJSONObject(RULES_KEY))
    } catch (e: Exception) {
        NovaAutoReplyCore.Rules()
    }

    fun saveRules(r: NovaAutoReplyCore.Rules) {
        try {
            NovaStore.settings().put(RULES_KEY, NovaAutoReplyCore.rulesToJson(r))
            NovaStore.saveNow()
        } catch (e: Exception) {
            // A failed save shows on the next live read; never faked.
        }
    }

    // ---------- vault-side records ----------

    private fun storeDir(): File? = try {
        NovaStore.currentFile()?.parentFile
    } catch (e: Exception) {
        null
    }

    private fun vaultRoot(ctx: Context): File? = try {
        val sd = storeDir() ?: return null
        NovaMemoryVault.rootDir(sd).also { it.mkdirs() }
    } catch (e: Exception) {
        null
    }

    /** His corrections as they stand IN the vault profile note
     *  (his Obsidian edits there win over the store mirror):
     *  the "- OWNER: …" lines under the profile's owner
     *  section. Empty when the note does not exist yet. */
    fun vaultCorrections(ctx: Context): List<String> = try {
        val root = vaultRoot(ctx) ?: return emptyList()
        val f = File(root, STYLE_FILE)
        if (!f.isFile) emptyList()
        else f.readText(Charsets.UTF_8).lines()
            .map { it.trim() }
            .filter { it.startsWith("- OWNER: ") }
            .map { it.removePrefix("- OWNER: ").trim() }
            .filter { it.isNotEmpty() }
    } catch (e: Exception) {
        emptyList()
    }

    /** What he told her about himself, for the profile: his
     *  conversational-style record (NovaVoice's memories[]
     *  seam — what he stated about how he writes) as ONE
     *  owner-about line. Nothing is scraped; absent until set. */
    fun aboutFacts(): List<String> = try {
        val mems = NovaStore.store().optJSONArray("memories")
        val style = NovaVoice.styleText(mems)
        if (style.isEmpty()) emptyList() else listOf(style)
    } catch (e: Exception) {
        emptyList()
    }

    /** The learned writing-pattern profile, as a vault note in
     *  the vault root (a standing document of hers, like the
     *  profile it is): owner lines first (corrections from the
     *  vault note itself are preserved and re-served — a
     *  rebuild NEVER overwrites owner lines with inference),
     *  then the derived markers. Readable/correctable by him. */
    fun writeStyleProfile(ctx: Context, rules: NovaAutoReplyCore.Rules, samples: List<String>) {
        try {
            val root = vaultRoot(ctx) ?: return
            val ownerNotes = (vaultCorrections(ctx) + rules.styleNotes).distinct()
            val about = aboutFacts()
            val profile = NovaAutoReplyCore.deriveProfile(samples, ownerNotes)
            val lines = NovaAutoReplyCore.profileLines(profile, ownerNotes, about)
            val sb = StringBuilder()
            sb.append("# His writing pattern — for autonomous replies\n\n")
            sb.append("Owner lines (OWNER / OWNER-ABOUT) are his, verbatim, and win over every inferred line. Correct them here, in Settings → Permissions, or in chat (\"my writing style: …\") — a rebuild never overwrites them.\n\n")
            for (l in lines) sb.append("- ").append(l).append("\n")
            sb.append("\n## Recent messages of his (texture, most recent last)\n\n")
            if (samples.isEmpty()) sb.append("(no samples yet)\n") else for (s in samples) sb.append("- \"").append(s).append("\"\n")
            File(root, STYLE_FILE).writeText(sb.toString())
        } catch (e: Exception) {
            // The rules store still carries his corrections;
            // drafting reads those when the note is unavailable.
        }
    }

    // ---------- the engine ----------

    /** Entry from NovaNotificationListener.capturePosted, on
     *  outcome "added" only. Spawns its own thread: drafting and
     *  a hands drive never park the listener thread. */
    fun onCaptured(ctx: Context, rec: JSONObject, notifKey: String) {
        val rules = loadRules()
        if (!rules.masterOn) return // MASTER_OFF: this piece does nothing.
        val n = NovaAutoReplyCore.Notif(
            pkg = rec.optString("pkg", ""),
            app = rec.optString("app", ""),
            sender = rec.optString("title", ""),
            text = rec.optString("text", ""),
            canReply = rec.optBoolean("canReply", false),
            launchable = isLaunchable(ctx, rec.optString("pkg", ""))
        )
        val decision = NovaAutoReplyCore.decide(rules, n)
        if (decision == NovaAutoReplyCore.Decision.MASTER_OFF) return
        val th = Thread {
            runDecision(ctx, rules, n, decision, notifKey)
        }
        th.isDaemon = true
        th.name = "nova-autoreply"
        th.start()
    }

    private fun isLaunchable(ctx: Context, pkg: String): Boolean = try {
        pkg.isNotEmpty() && ctx.packageManager.getLaunchIntentForPackage(pkg) != null
    } catch (e: Exception) {
        false
    }

    /** THE journal write: one vault note (index line + the
     *  verbatim record behind it) via NovaAutoReplyVault — the
     *  only journal record there is. Returns false when the
     *  vault write failed, so the caller reports it plainly
     *  instead of claiming a journal that does not exist. */
    private fun journal(ctx: Context, stage: String, n: NovaAutoReplyCore.Notif, incoming: String, sent: String): Boolean {
        val sd = storeDir() ?: return false
        val whenMs = System.currentTimeMillis()
        val e = NovaAutoReplyCore.JournalEntry(
            id = NovaAutoReplyVault.entryId(whenMs, n.sender, sent),
            stage = stage, who = n.sender, app = n.app, pkg = n.pkg,
            incoming = incoming, sent = sent, whenMs = whenMs
        )
        return NovaAutoReplyVault.writeEntry(sd, e) != null
    }

    private fun journalFailedNote(ctx: Context) {
        try {
            NovaChat.surfaceNote("Autonomous reply: the vault journal write FAILED — that entry is not in the journal. The vault is the journal's only home, so I won't pretend it was recorded.")
        } catch (e: Exception) {
        }
    }

    private fun runDecision(
        ctx: Context, rules: NovaAutoReplyCore.Rules,
        n: NovaAutoReplyCore.Notif, decision: NovaAutoReplyCore.Decision, notifKey: String
    ) {
        val incoming = if (n.text.isNotEmpty()) n.text else n.sender
        when (decision) {
            NovaAutoReplyCore.Decision.MASTER_OFF -> return
            NovaAutoReplyCore.Decision.HELD_NEVER -> {
                val line = NovaAutoReplyCore.neverMatch(rules, n) ?: ""
                if (!journal(ctx, "held-never", n, incoming, "")) journalFailedNote(ctx)
                try {
                    NovaChat.surfaceNote("Autonomous reply held one for your word — it matched your never line “$line” (${n.app}). It's in the journal.")
                } catch (e: Exception) {
                }
                return
            }
            NovaAutoReplyCore.Decision.OUT_OF_RULES -> {
                if (!journal(ctx, "seen-not-answered", n, incoming, "")) journalFailedNote(ctx)
                return
            }
            NovaAutoReplyCore.Decision.UNWORKABLE -> {
                if (!journal(ctx, "unworkable", n, incoming, "")) journalFailedNote(ctx)
                // BUILD 95: the unworkable road records its
                // hit on auto-reply's own blocker.
                NovaBlockerLog.programHit(
                    "auto-reply-failed", "auto-reply · ${n.app}", "no reply action and no hands road",
                    "reply on her own", "the reply did not send"
                )
                try {
                    NovaChat.surfaceNote("Autonomous reply: ${n.app} is named in your rules but gives me no way to send — no reply action, and I can't open it for my hands. It's journaled as unworkable.")
                } catch (e: Exception) {
                }
                return
            }
            else -> {
                // REPLY_VIA_ACTION / REPLY_VIA_HANDS fall through.
            }
        }
        val draft = draft(ctx, rules, n)
        if (draft.isNullOrBlank()) {
            if (!journal(ctx, "send-failed-no-draft", n, incoming, "")) journalFailedNote(ctx)
            // BUILD 95: a reply that died at the drafting
            // brain records its hit on auto-reply's blocker.
            NovaBlockerLog.programHit(
                "auto-reply-failed", "auto-reply · ${n.app}", "the drafting brain returned no reply",
                "reply on her own", "the reply did not send"
            )
            return
        }
        // SEND-TIME RECHECK, inside the send lock: the rules are
        // re-read and re-decided immediately before the send.
        // A stop or rule change from chat or Settings that
        // landed during drafting wins — the pending send aborts
        // and the abort itself is journaled under the NEW
        // decision's stage, never sent under stale rules.
        val sent: String
        synchronized(sendLock) {
            val now = loadRules()
            val recheck = NovaAutoReplyCore.sendRecheck(now, n)
            if (recheck != decision) {
                val stage = when (recheck) {
                    NovaAutoReplyCore.Decision.MASTER_OFF -> "not-sent-stopped"
                    NovaAutoReplyCore.Decision.HELD_NEVER -> "held-never"
                    NovaAutoReplyCore.Decision.OUT_OF_RULES -> "seen-not-answered"
                    NovaAutoReplyCore.Decision.UNWORKABLE -> "unworkable"
                    else -> "not-sent-road-changed"
                }
                if (!journal(ctx, stage, n, incoming, "")) journalFailedNote(ctx)
                return
            }
            sent = when (decision) {
                NovaAutoReplyCore.Decision.REPLY_VIA_ACTION -> {
                    val r = try {
                        NovaNotificationListener.reply(notifKey, draft)
                    } catch (e: Exception) {
                        "BLOCKED: ${e.message}"
                    }
                    if (r.startsWith("OK")) draft else {
                        if (!journal(ctx, "send-failed", n, incoming, draft)) journalFailedNote(ctx)
                        // BUILD 95: the reply-action failure
                        // records its hit on auto-reply's blocker.
                        NovaBlockerLog.programHit(
                            "auto-reply-failed", "auto-reply · ${n.app}", r,
                            "reply on her own", "the reply did not send"
                        )
                        return
                    }
                }
                NovaAutoReplyCore.Decision.REPLY_VIA_HANDS -> {
                    if (sendViaHands(n, draft)) draft else {
                        if (!journal(ctx, "send-failed", n, incoming, draft)) journalFailedNote(ctx)
                        // BUILD 95: the hands-road failure
                        // records its hit on auto-reply's blocker.
                        NovaBlockerLog.programHit(
                            "auto-reply-failed", "auto-reply · ${n.app}", "the hands road did not send",
                            "reply on her own", "the reply did not send"
                        )
                        return
                    }
                }
                else -> return
            }
        }
        if (!journal(ctx, "sent", n, incoming, sent)) journalFailedNote(ctx)
        NovaActivityLedger.record("autonomous-reply", JSONObject().put("app", n.app)
            .put("sender", n.sender).put("incoming", n.text).put("reply", sent).put("status", "sent"))
        // A confirmed send may reveal a capability gap or repeat
        // use case. Reflect privately into Nova's tabs; never copy
        // the sender, incoming text, or sent reply into that record.
        try { NovaGrowthNotes.considerAutoReply(ctx, n.app, incoming, sent) } catch (_: Exception) { }
        try {
            NovaChat.surfaceNote("I replied on my own in ${n.app} to ${n.sender}: “$sent” — journaled verbatim.")
        } catch (e: Exception) {
        }
        if (rules.speakSent) {
            try {
                // Build 93: the spoken sent-message rides the ONE speak door — ElevenLabs served from her Linux; a failure is journalled by that road and never substitutes another voice.
                if (NovaVoiceStack.speak(ctx, sent) == null) {
                    try { NovaJournal.write("voice", "speak-autoreply-failed", "The spoken sent-message could not be spoken: ${NovaElevenLabs.lastError ?: "her ElevenLabs voice could not serve"}. No other voice serves in its place.") } catch (e: Exception) { }
                }
            } catch (e: Exception) {
                // Her voice is an addition, never the send's judge.
            }
        }
    }

    /** One background brain call (role "autoreply"); any failure
     *  yields null and NO send is fabricated. */
    private fun draft(ctx: Context, rules: NovaAutoReplyCore.Rules, n: NovaAutoReplyCore.Notif): String? = try {
        val samples = NovaSmartReply.currentSamples()
        writeStyleProfile(ctx, rules, samples)
        val corrections = (vaultCorrections(ctx) + rules.styleNotes).distinct()
        val prompt = NovaAutoReplyCore.draftPrompt(n, corrections, samples, aboutFacts())
        NovaActivityLedger.record("incoming-message", JSONObject().put("app", n.app)
            .put("sender", n.sender).put("text", n.text))
        val activity = NovaActivityLedger.recent(40).toString()
        val enriched = prompt + "\n\nRecent activity known inside Nova (context only; do not disclose unrelated private details in the reply):\n" + activity
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", enriched))
        val reply = NovaBrains.sendSyncForRole(ctx, "autoreply", NovaAutoReplyCore.DRAFT_SYSTEM, msgs, withTools = false)
        if (reply.error != null) null else reply.text?.trim()?.ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    /** The hands road: open the app, then the shipped phone_hands
     *  drive sends the drafted text verbatim. Judged by the
     *  drive's own result line — never assumed sent. */
    private fun sendViaHands(n: NovaAutoReplyCore.Notif, draft: String): Boolean {
        val opened = try {
            NovaBridgeHost.bridge?.openApp(n.app.ifEmpty { n.pkg })
        } catch (e: Exception) {
            "BLOCKED: ${e.message}"
        }
        if (opened == null || !opened.startsWith("OK")) return false
        val goal = "In ${n.app}, open the conversation with ${n.sender} and send exactly this message, word for word: $draft"
        val args = JSONObject().put("action", "drive").put("goal", goal)
        val result = try {
            NovaPhoneHands.runPhoneHandsTool(args, null)
        } catch (e: Exception) {
            "BLOCKED: ${e.message}"
        }
        return result != null && !result.startsWith("BLOCKED") && !result.contains("did not send", ignoreCase = true)
    }

    // ---------- chat-side control (one store, two doors) ----------

    /** The chat door's executor: applies one parsed command to
     *  the SAME rules object Settings edits, saves now, and
     *  returns the plain outcome line for the thread. */
    fun applyChatCommand(ctx: Context?, cmd: NovaAutoReplyCore.ChatCommand): String {
        val rules = loadRules()
        // ONE application for both doors: the pure applyCommand
        // over the loaded rules, saved to the one store Settings
        // edits — parity by construction, fixture-pinned.
        val next = NovaAutoReplyCore.applyCommand(rules, cmd)
        if (cmd !is NovaAutoReplyCore.ChatCommand.Status && cmd !is NovaAutoReplyCore.ChatCommand.None) {
            saveRules(next)
        }
        return when (cmd) {
            is NovaAutoReplyCore.ChatCommand.Stop ->
                "Autonomous reply is OFF — I won't reply on my own from now on. It takes effect immediately, including on anything I was about to send. The journal stands as it is."
            is NovaAutoReplyCore.ChatCommand.Start ->
                if (next.apps.isEmpty() && next.people.isEmpty()) {
                    "Autonomous reply is ON, but no apps or people are named yet — nothing can be in rules until you name them in Settings → Permissions or say “auto reply allow <name>”."
                } else {
                    "Autonomous reply is ON — under your rules: ${NovaAutoReplyCore.statusLine(next)}"
                }
            is NovaAutoReplyCore.ChatCommand.Status -> NovaAutoReplyCore.statusLine(rules)
            is NovaAutoReplyCore.ChatCommand.AddPerson ->
                "Added ${cmd.name} to your autonomous-reply people — effective on the next notification. ${NovaAutoReplyCore.statusLine(next)}"
            is NovaAutoReplyCore.ChatCommand.RemovePerson ->
                "Removed ${cmd.name} from your autonomous-reply people — effective immediately."
            is NovaAutoReplyCore.ChatCommand.AddNever ->
                "Added to your never-without-you list: “${cmd.line}” — anything matching it waits for your word, always, effective immediately."
            is NovaAutoReplyCore.ChatCommand.AddStyleNote -> {
                if (ctx != null) writeStyleProfile(ctx, next, NovaSmartReply.currentSamples())
                "Noted — your correction wins in my autonomous replies: “${cmd.note}”. It's in your vault's writing-pattern note."
            }
            is NovaAutoReplyCore.ChatCommand.None -> ""
        }
    }

    /** Installed-app rows for the Settings picker: (label, pkg). */
    fun installedApps(ctx: Context): List<Pair<String, String>> = try {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = try {
                ri.loadLabel(pm)?.toString() ?: pkg
            } catch (e: Exception) {
                pkg
            }
            label to pkg
        }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    } catch (e: Exception) {
        emptyList()
    }

    /** Whether any captured notification from [pkg] carried a
     *  reply action (null = none captured yet) — the Settings
     *  workability read. */
    fun seenCanReply(pkg: String): Boolean? {
        return try {
            val inbox = NovaStore.store().optJSONArray(NovaNotificationListener.INBOX_KEY) ?: return null
            var seen = false
            for (i in 0 until inbox.length()) {
                val e = inbox.optJSONObject(i) ?: continue
                if (e.optString("pkg", "") == pkg) {
                    if (e.optBoolean("canReply", false)) return true
                    seen = true
                }
            }
            if (seen) false else null
        } catch (e: Exception) {
            null
        }
    }

    fun isLaunchablePublic(ctx: Context, pkg: String): Boolean = isLaunchable(ctx, pkg)
}
