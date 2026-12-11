package com.nova.agent

/**
 * NovaGrounding — CLAIM ONLY WHAT YOU CHECKED (defect-fix
 * lane, 2026-11-22; TRACK-2-GROUNDING.md §3.B).
 *
 * The pure, code-side half of the grounding fix for the
 * phone-report defects of 2026-11-22 14:36–14:39 EST:
 * Nova told the owner work "to my PC" had not begun and
 * "the model connection is the thing to check" (she has no
 * PC work road and had checked no connection), and claimed
 * calculator-3d.html "sat in Documents" when nothing was in
 * his storage. The turn gate (NovaAnswerStraight) governs
 * whether she READS before answering; nothing governed what
 * she may ASSERT. This file is that governor's check half:
 * pure functions over (answerText, turn record), in the
 * shipped NovaLoop.claimFindings idiom — plain-fragment
 * findings the existing quietReviewSettle machinery journals
 * and, for a non-streamed answer, rewrites once against.
 * No new settle path, no model call.
 *
 * Three seams (TRACK-2 §3.B):
 *  - [setupFindings] — setup claims: work-to-PC claims flag
 *    in EVERY door state (the computer-face door is presence
 *    and reach only; no work road exists even connected),
 *    and mentions/offers/blame of that door flag while it is
 *    not CONNECTED (the owner's CONNECTION-STATE SILENCE
 *    ruling, 2026-11-22 15:03 EST: a built-in-but-unconnected
 *    door is never mentioned, offered or blamed). The door
 *    state arrives as a plain parameter — the caller reads
 *    NovaLink.doorState(); this file never touches it.
 *  - [connectionFindings] — connection blame asserted as a
 *    diagnosis with no checked record in this turn.
 *  - [saveFindings] — save/install/location claims bound to
 *    the SPECIFIC record that proves them: the turn's
 *    evidence text naming the file/place, or (for a claim
 *    naming no file) a successful save-capable outcome. An
 *    unrelated successful outcome no longer covers a save
 *    claim (the shipped claimFindings gap, closed for the
 *    save family only — NovaLoop.claimFindings itself is
 *    untouched and stands as shipped).
 *
 * Pattern lists are closed lists in the house style (like
 * the gate's own marker lists) and grow by dated amendment
 * when a new phrasing is caught on device. Deliberately NOT
 * here: the stop recogniser — defect 7's halt grammar has
 * ONE home, the shipped NovaStopTrigger; this file carries
 * no second recogniser (see the lane's IMPL-2 note).
 *
 * Pure: no Android imports, host-fixture pinned
 * (VcGroundingFixture, G-series).
 */
object NovaGrounding {

    // ---------- Seam 1: setup claims ----------

    /** PC phrases that put her work on a PC (TRACK-2 §3.B
     *  Seam 1) — matched word-boundaried, case-insensitive. */
    private val PC_PHRASES = listOf(
        "my pc", "your pc", "the pc", "to a pc", "on a pc",
        "pc side", "queued for the pc", "sent to the pc"
    )

    /** First-person / her-work markers: a PC phrase flags as
     *  a WORK claim only when its sentence also carries one
     *  of these (the false-positive guard — the owner
     *  discussing his own PC as a topic, or a general answer
     *  about PCs, must not flag). Sentence-level co-presence
     *  is this seam's form of the track's "within the same
     *  sentence / within N chars" guard. */
    private val WORK_MARKERS = listOf(
        "i", "my", "we", "sent", "queued", "waiting", "begun",
        "transfer", "transferred", "dispatch", "dispatched"
    )

    /** Unconnected-door mention shapes (the silence leg):
     *  the computer face / PC door / pairing named as a
     *  possibility, offer, explanation or next step. Closed
     *  list; a bare general-knowledge "a PC is …" carries
     *  none of these and never flags. */
    private val DOOR_MENTIONS = listOf(
        "computer face", "pc link", "pc door", "pairing",
        "pair me", "pair with", "your pc", "my pc"
    )

    private fun sentences(text: String): List<String> =
        // Sentence breaks only where punctuation is followed
        // by whitespace (or a newline) — a bare "." also lives
        // inside file names (calculator-3d.html), and splitting
        // there tore the name from its verb and place, so the
        // defect's own claim shape escaped extraction entire
        // (fixture G14/G15/G20, found at the lane's proof run).
        text.lowercase().split(Regex("(?<=[.!?;])\\s+|\\n")).map { it.trim() }.filter { it.isNotEmpty() }

    private fun hasWord(sentence: String, word: String): Boolean =
        Regex("\\b" + Regex.escape(word) + "\\b").containsMatchIn(sentence)

    /**
     * Setup-claim findings for [answerText] under the door
     * state [doorState] ("CONNECTED" / "PAIRED" /
     * "NOT_PAIRED", as NovaLink.doorState() returns them;
     * any other value reads as not connected — the
     * silence-safe direction).
     */
    fun setupFindings(answerText: String, doorState: String): List<String> {
        val findings = mutableListOf<String>()
        // Work-to-PC: flags in EVERY door state — even
        // connected, the door carries presence and reach
        // only; there is no PC work road.
        val workClaim = sentences(answerText).any { s ->
            PC_PHRASES.any { s.contains(it) } && WORK_MARKERS.any { hasWord(s, it) }
        }
        if (workClaim) {
            findings.add(
                "the output puts her work on a PC — her work runs on this phone; " +
                    "nothing is sent to, queued for or waiting on a PC"
            )
        }
        // Silence leg (owner ruling, 2026-11-22 15:03 EST):
        // while the door is not CONNECTED it is not a topic.
        if (doorState != "CONNECTED") {
            val low = answerText.lowercase()
            if (DOOR_MENTIONS.any { low.contains(it) }) {
                findings.add(
                    "the output mentions her computer face while it is not connected — " +
                        "a built-in door that is not connected is never mentioned, offered or blamed"
                )
            }
        }
        return findings
    }

    // ---------- Seam 1b: connection blame ----------

    /** Connection-blame phrases asserted as a diagnosis. */
    private val CONNECTION_BLAME = listOf(
        "model connection", "the connection is",
        "connection issue", "connection problem"
    )

    /** The honest fallback is never flagged: a plain
     *  not-checked admission draws no finding. */
    private val NOT_CHECKED = listOf(
        "haven't checked", "have not checked", "didn't check",
        "did not check", "not checked", "haven't run a check"
    )

    /** An outcome counts as a connection CHECK when it is a
     *  successful brain/provider/network call — the checked
     *  record a connection statement may stand on. Name
     *  fragments, matched against the outcome's tool name
     *  (the integrator pins this set against
     *  ctx.loopOutcomes() at the NovaChat call site — see
     *  the lane's IMPL-2 note). */
    private val CHECK_NAME_FRAGMENTS = listOf(
        "provider", "brain", "model", "connection",
        "network", "link", "dispatch", "ping"
    )

    private fun isCheckOutcome(o: NovaLoop.ToolOutcome): Boolean =
        o.ok && CHECK_NAME_FRAGMENTS.any { o.name.lowercase().contains(it) }

    /**
     * Connection-blame findings: a connection named as the
     * problem with no check in this turn's record. A checked
     * connection statement stands (the record exception);
     * a plain "I haven't checked" never flags.
     */
    fun connectionFindings(answerText: String, outcomes: List<NovaLoop.ToolOutcome>): List<String> {
        val low = answerText.lowercase()
        if (NOT_CHECKED.any { low.contains(it) }) return emptyList()
        if (!CONNECTION_BLAME.any { low.contains(it) }) return emptyList()
        if (outcomes.any { isCheckOutcome(it) }) return emptyList()
        return listOf(
            "the output names a connection as the problem with no check in this turn's record"
        )
    }

    // ---------- Seam 2: save / location claims ----------

    /** The save-family completion verbs (TRACK-2 §3.B
     *  Seam 2 — the shipped verb family plus the save
     *  family's own: copied, moved, uploaded). */
    private val SAVE_VERBS = listOf(
        "saved", "installed", "delivered", "created",
        "copied", "moved", "uploaded", "downloaded"
    )

    /** Places on his phone a save claim can name. */
    private val PLACES = listOf(
        "documents", "downloads", "your storage", "on your phone",
        "in your files", "gallery", "your photos"
    )

    /** A file-name token (name + extension), the name a
     *  proving record must name back. */
    private val FILE_RE = Regex("[A-Za-z0-9_\\-]+\\.[A-Za-z0-9]{2,5}\\b")

    /** Outcome names that can produce a save record: the
     *  download door, the shell names, the tab/calendar save
     *  doors, and the attach/publish doors (matched by name
     *  or fragment). */
    private val SAVE_TOOLS = setOf(
        "download_file", "bash", "shell", "exec", "linuxruncommand",
        "nova_tabs", "nova_calendar"
    )

    private fun isSaveOutcome(o: NovaLoop.ToolOutcome): Boolean {
        if (!o.ok) return false
        val n = o.name.lowercase()
        return n in SAVE_TOOLS || n.contains("attach") || n.contains("publish") || n.contains("save")
    }

    /** One extracted save/location claim: its verb (possibly
     *  inherited across an " and " inside one sentence), the
     *  place it names, and the file it names. */
    private data class SaveClaim(val verb: String?, val place: String?, val file: String?)

    /**
     * Extract the save/location claims from [text]. A
     * segment (sentence, or an " and "-joined part of one)
     * is a claim when it carries a save verb together with
     * a place or a file name, or a place together with a
     * file reference ("It's in your Downloads."). A verb
     * occurrence under a negation ("not saved", "isn't
     * installed") is NOT a claim — an honest not-saved
     * statement is never flagged.
     */
    private fun saveClaims(text: String): List<SaveClaim> {
        val claims = mutableListOf<SaveClaim>()
        for (sentence in sentences(text)) {
            var inheritedVerb: String? = null
            for (segment in sentence.split(" and ")) {
                val seg = segment.trim()
                if (seg.isEmpty()) continue
                var verb: String? = null
                for (v in SAVE_VERBS) {
                    val at = Regex("\\b$v\\b").find(seg)?.range?.first ?: continue
                    // Negation guard: "not saved", "isn't
                    // saved", "never saved" — the words just
                    // before the verb cancel this occurrence.
                    val before = seg.substring(maxOf(0, at - 14), at)
                    if (before.contains("not ") || before.contains("n't ") ||
                        before.contains("never ") || before.contains("not yet")
                    ) continue
                    verb = v
                    break
                }
                if (verb != null) inheritedVerb = verb
                val place = PLACES.firstOrNull { seg.contains(it) }
                val file = FILE_RE.find(seg)?.value?.lowercase()
                val fileRef = file != null || hasWord(seg, "it") || hasWord(seg, "that") || seg.contains("the file")
                val effectiveVerb = verb ?: inheritedVerb
                if ((effectiveVerb != null && (place != null || file != null)) ||
                    (place != null && fileRef)
                ) {
                    claims.add(SaveClaim(effectiveVerb, place, file))
                }
            }
        }
        return claims
    }

    /**
     * Whether this turn's record proves [claim]:
     *  - a claim naming a FILE is proven only when the
     *    evidence text names that file (name-matching —
     *    G19/G20 of the track, implemented, not cut: an
     *    outcome carries no file name, so an outcome alone
     *    can never prove a named-file claim);
     *  - a claim naming only a PLACE is proven when the
     *    evidence names that place, or — when the evidence
     *    names nothing at all — when a save-capable outcome
     *    this turn succeeded (nothing in the record
     *    contradicts the place, and a real save ran).
     */
    private fun proven(claim: SaveClaim, outcomes: List<NovaLoop.ToolOutcome>, evidence: String): Boolean {
        val ev = evidence.lowercase()
        if (claim.file != null) return ev.contains(claim.file)
        if (claim.place != null && ev.contains(claim.place)) return true
        if (ev.isBlank()) return outcomes.any { isSaveOutcome(it) }
        return false
    }

    /**
     * Save/location findings: each claim in [answerText]
     * that this turn's record — [outcomes] plus the turn's
     * [evidenceText] (NovaSteps.turnEvidence(), which names
     * the chat-door saves that never flow through outcomes)
     * — does not prove, named as its own finding.
     */
    fun saveFindings(
        answerText: String,
        outcomes: List<NovaLoop.ToolOutcome>,
        evidenceText: String
    ): List<String> {
        val claims = saveClaims(answerText)
        if (claims.isEmpty()) return emptyList()
        val findings = mutableListOf<String>()
        for (claim in claims) {
            if (proven(claim, outcomes, evidenceText)) continue
            findings.add(
                if (claim.file != null) {
                    "the output claims \"${claim.file}\" was ${claim.verb ?: "saved"} at a named place, " +
                        "but this turn's record does not name that save — a save is claimed " +
                        "only from the record that proves it"
                } else {
                    "the output claims a save at a named place with no successful save record in this turn"
                }
            )
        }
        return findings.distinct()
    }
}
