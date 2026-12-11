package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * NovaSteps — the work feed model, in the owner's locked
 * structure (2026-11-15 tweaks 1–7): the thread is a sequence of
 * EPISODES. A THINKING episode opens in place when she starts
 * thinking (no fixed spot); when she produces a tool, the
 * episode folds. vc92 (owner device report 2026-11-19, from
 * v15.5.2 screenshots: SEVEN Thinking tabs in one turn): there
 * is exactly ONE thinking episode per turn — later loop
 * iterations REOPEN and APPEND to the turn's one episode
 * instead of minting a new tab each round (see beginThinking).
 * Under the fold law (owner,
 * 2026-11-18 07:48 EST; build order 2026-11-18 07:53 EST —
 * vc75 WORK DISPLAY build, superseding the tweaks 10+12
 * transient law) a folded thinking episode IS persisted on its
 * settled message with its full text and open=false — a folded
 * thinking box, tappable to re-read. Text-less thinking
 * episodes are not persisted (nothing to re-read).
 * Steps carry the icon + name of the tool actually
 * used, the actual thing it touched (a file's direct full path,
 * the command/query, the websites, the documents read, live
 * terminal output), a spinner ring while running, and settle
 * quietly — no checkmarks, no connector line. Nothing runs
 * hidden: steps are emitted when work STARTS, never after.
 */
object NovaSteps {

    sealed class Episode {
        abstract fun toJson(): JSONObject
    }

    /** One thinking episode: her own words while deciding. */
    class Thinking(
        val id: String,
        var text: String = "",
        @Volatile var open: Boolean = true,
        val ts: Long = System.currentTimeMillis(),
        /**
         * vc111 (E3): the turn that owns this episode — its
         * NovaTurnContext turnId, or "idle" for work outside a
         * turn. Stamped at creation from the current-owner
         * ThreadLocal (see withOwner / currentOwnerKey) by
         * beginThinking; live-model only, never persisted (a
         * settled message's record is already per-turn).
         */
        var ownerKey: String = "idle"
    ) : Episode() {
        override fun toJson(): JSONObject = JSONObject()
            .put("kind", "thinking").put("id", id)
            .put("text", text).put("open", open).put("ts", ts)
    }

    /**
     * vc88 CHANGE 23(ii): the ONE title seam — a step title
     * that is blank or the literal string "null" (a brain leg
     * naming no tool produced exactly that on his screen)
     * becomes "Working". [Step] normalizes through here at
     * construction, so EVERY entry point (emit, emitTool,
     * emitRemote and any direct construction) is covered by
     * this one seam; NovaStepsView.stepDisplayTitle applies the
     * same word at render for persisted records an older
     * build already wrote. Pure, so the fixture shares it.
     */
    fun cleanStepTitle(raw: String?): String {
        val t = raw ?: return "Working"
        val trimmed = t.trim()
        return if (trimmed.isEmpty() || trimmed == "null") "Working" else t
    }

    /**
     * vc92 Lane B2 (audit E-1 kin): the same guard discipline
     * for a step's free-text fields — tell, detail, target.
     * [cleanStepTitle] maps a blank/"null" title to "Working";
     * these fields have no fallback word, so a blank or the
     * literal "null" (a JSON null coerced by optString at an
     * ingestion boundary, or a brain leg naming none) becomes
     * "" — it can never persist or render as the word "null".
     * [Step] normalizes through here at construction AND on
     * every later assignment (done/fail settles, emitRemote
     * updates), and NovaStepsView applies the same seam at
     * render for records an older build already persisted.
     * Pure, so the fixture shares it. (Thinking text is NOT
     * guarded here — Lane A's copy carries that guard; the
     * coordinator merges.)
     */
    fun cleanStepText(raw: String?): String {
        val t = raw ?: return ""
        return if (t.trim() == "null") "" else t
    }

    // ------------------------------------------------------------
    // BUILD 67: steps speak her doing-words only
    // ------------------------------------------------------------

    /**
     * BUILD 67 (owner report 2026-11-24 00:04 EST: "why its
     * always showing the agent name in the steps all the
     * time"): a step's rendered text comes from her
     * DOING-WORDS — what she is doing ("Posting your clip",
     * "Reading the page") — and the identity of the agent or
     * tool dispatched NEVER renders: not in the step line,
     * not in the thinking summary, not on a card. The
     * identity shapes are mechanical: a tool id is a
     * snake_case token (two or more underscore-joined words —
     * `nova_linux`, `web_search`, `generate_image`); a seat
     * or agent identity is a seat name wearing its role word
     * ("the Hands agent", "Voice seat"). [containsIdentity]
     * is the one read; the scrubs below are the one write,
     * applied at the construction seam (Step init, through
     * [cleanStepTitle]) and the render seams
     * (NovaStepsView.stepDisplayTitle / thinkingBulletLine).
     */
    private val TOOL_ID_TOKEN = Regex("""[a-z][a-z0-9]*(?:_[a-z0-9]+)+""")
    private val SEAT_NAME_TOKEN = Regex(
        """\b(?:the\s+)?(?:main|hands|voice|image|video|audio)\s+(?:agent|seat)\b""",
        RegexOption.IGNORE_CASE
    )

    /** True when [text] carries an agent/tool identity token. */
    fun containsIdentity(text: String): Boolean =
        TOOL_ID_TOKEN.containsMatchIn(text) || SEAT_NAME_TOKEN.containsMatchIn(text)

    /**
     * The title scrub: a title carrying an identity token is
     * not a doing-word title — it reads as the neutral
     * "Working" here, and the header seam ([headerPhraseFor])
     * speaks the step kind's doing-word over it. A clean
     * title passes untouched.
     */
    fun scrubStepTitle(raw: String?): String {
        val t = cleanStepTitle(raw)
        return if (containsIdentity(t)) "Working" else t
    }

    /**
     * The in-text scrub (thinking summary bullets, tells):
     * identity tokens are removed in her own plain words —
     * a seat/agent phrase is dropped ("ask the Hands agent
     * to run it" reads "ask to run it"), a tool id becomes
     * "that step" — and the spacing is re-collapsed. A clean
     * text passes untouched.
     */
    fun scrubIdentityInText(text: String): String {
        if (!containsIdentity(text)) return text
        var out = SEAT_NAME_TOKEN.replace(text, "")
        out = TOOL_ID_TOKEN.replace(out, "that step")
        return out.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * The doing-word for a step kind — the header's last
     * resort (BUILD 67: the tool-NAME fallback it replaces
     * is gone; [headerPhraseFor] never speaks a tool's name
     * again). Keyed on the same type/icon families
     * NovaStepsView.toolNameFor maps, in gerund form: what
     * she is DOING, never what was dispatched.
     */
    fun doingWordFor(type: String, icon: String): String {
        val t = type.lowercase()
        val i = icon.lowercase()
        fun has(vararg keys: String): Boolean = keys.any { it == t || it == i }
        return when {
            has("reminder") -> "Setting your reminder"
            has("terminal", "shell", "keyboard", "typeText") -> "Working in my Linux"
            has("fetch", "webfetch", "web_fetch") -> "Reading the page"
            has("search", "web") -> "Searching the web"
            has("download") -> "Bringing your file in"
            has("upload") -> "Sending your file up"
            has("edit", "write", "code") -> "Writing it"
            has("memory", "save") -> "Saving that away"
            has("package", "build") -> "Building it"
            has("folder", "book", "file", "read") -> "Reading it"
            has("photo", "image") -> "Looking at the picture"
            has("mail") -> "Working on your mail"
            has("call") -> "Making the call"
            has("phone") -> "Working on your phone"
            has("tap", "clickText") -> "Tapping for you"
            has("swipe") -> "Swiping for you"
            has("eye", "readScreen") -> "Reading your screen"
            has("apps", "openApp") -> "Opening the app"
            has("calendar") -> "Checking your calendar"
            has("location", "pin") -> "Finding the place"
            has("video") -> "Working on your video"
            has("monitor", "screen") -> "Watching your screen"
            has("voicenote") -> "Leaving your voice note"
            has("flash", "flashlight") -> "Turning on the flashlight"
            has("link") -> "Opening the link"
            has("shield", "gate", "lock") -> "Checking at the gate"
            has("pc") -> "Working with your computer"
            has("clock", "wait") -> "Waiting"
            has("option") -> "Asking you"
            else -> "Working on it"
        }
    }

    /** vc216 §STEPS-INFORMATION: one picture a step's own
     *  source returned (DESIGN §1.1): [image] is an https URL
     *  or a local attachment reference; [link] the page the
     *  picture belongs to (tap target); [label] its title. */
    data class Pic(val image: String, val link: String = "", val label: String = "")

    class Step(
        val id: String,
        val type: String,
        val icon: String,
        title: String,
        detail: String = "",
        @Volatile var state: String = "running", // running | done | fail | stopped (vc111: "stopped" is the stopped-turn settle — see settleInFlightAsStopped)
        val ts: Long = System.currentTimeMillis(),
        /** The actual file this step touched (full path), when it touched one. */
        target: String = "",
        /** Where the work ran: "phone" or "pc" (PC files show their PC path). */
        var origin: String = "phone",
        /**
         * vc91 (owner LAW 2026-11-18 22:23 EST — the steps +
         * thinking form, exact way): her one plain sentence in
         * her own voice telling him what she is doing with this
         * step, rendered under the title in the dropdown. Wired
         * at the emit sites, which know what she is doing;
         * persisted with the step so settled messages keep it.
         */
        tell: String = "",
        /**
         * vc105 (owner amendment 2026-11-19 19:00-19:10 EST):
         * the step's SHORT gerund phrase naming exactly what
         * this step does ("Writing the app screen", "Searching
         * GitHub") — the steps dropdown header's text source
         * ([headerPhraseFor]). Mirror of [tell]: wired at the
         * emit sites, persisted only when non-empty.
         */
        doing: String = "",
        /** vc216 §STEPS-INFORMATION: the step's findings line
         *  — one line of substance from its result (DESIGN
         *  §1.1). Persisted only when non-empty. */
        found: String = "",
        /** vc218 §SHOW-USAGE (owner, 2026-12-02 07:57 EST:
         *  "It needs to show all the things I'm using"): the
         *  named machinery that did this step's deed, from the
         *  machinery's own records — the tool runner stamps it
         *  from the call's real tool record ([subsystemForTool]),
         *  the engine wiring stamps its steps from the ledger
         *  job + the router's dispatch record. Empty = no named
         *  subsystem stands behind the step, and the display
         *  shows nothing — a name is never inferred for show.
         *  Persisted only when non-empty. */
        var via: String = "",
        /** vc216 §STEPS-INFORMATION: pictures the step's own
         *  source returned (DESIGN §1.1). Persisted only when
         *  non-empty. */
        val pics: MutableList<Pic> = mutableListOf(),
        /** Line counts for a file-change step (the summary pill's inputs). */
        var adds: Int? = null,
        var dels: Int? = null,
        /** Websites a search step actually touched (site + page), shown under the query. */
        val sites: MutableList<String> = mutableListOf(),
        /** The named site a search step searched (e.g. "github") — the step wears its logo. */
        var site: String = "",
        /** Documents a reading step actually read, named under the step. */
        val docs: MutableList<String> = mutableListOf(),
        /** Live terminal output lines (incl. dependency install states). */
        val termLines: MutableList<String> = mutableListOf(),
        /**
         * Diff lines for a file-change step (owner, 2026-11-18:
         * diffs show inside the step that made the change). Each
         * entry is prefixed "+ ", "- ", or "  " (context).
         */
        val diffLines: MutableList<String> = mutableListOf(),
        /**
         * vc108 (Mechanism 3): the tool call this step belongs
         * to — the id the loop held for the call (see the
         * current-call holder on NovaSteps), joining this step's
         * snapshot on the turn's nova message to the call's
         * NovaToolRecord record. Empty for steps no tool call
         * produced; persisted only when non-empty.
         */
        var toolCallId: String = "",
        /**
         * LD-3: the snapshot-in-call id of the guarded call
         * this step belongs to — stamped from the audit
         * snapshot holder (see [beginSnapshot]) beside
         * [toolCallId], joining the step to the call's audit
         * run. Empty for unguarded calls; persisted only when
         * non-empty.
         */
        var snapshotId: String = "",
        /**
         * vc111 (E3): the turn that owns this step — its
         * NovaTurnContext turnId, or "idle" for work outside a
         * turn. Stamped at creation from the current-owner
         * ThreadLocal (see withOwner / currentOwnerKey) by
         * emit / emitTool / emitRemote; live-model only, never
         * persisted. Wire ownership is a separate axis
         * (remoteStepIds) and is never selected on this field.
         */
        var ownerKey: String = "idle"
    ) : Episode() {
        /** vc88 CHANGE 23(ii): the stored title, normalized at
         *  construction through [cleanStepTitle] — the
         *  constructor's raw title never reaches a row.
         *  BUILD 67: the identity scrub rides the same seam —
         *  a title carrying an agent/tool identity token is
         *  stored in its scrubbed form ([scrubStepTitle]). */
        val title: String = scrubStepTitle(title)

        /** vc92 Lane B2 (E-1 kin): detail / target / tell are
         *  stored through [cleanStepText] the same way — at
         *  construction (from the constructor's raw values)
         *  and on every later assignment through these
         *  setters (done/fail settles, emitRemote updates), so
         *  a literal "null" can never persist in any of the
         *  three fields. */
        var detail: String = cleanStepText(detail)
            set(value) { field = cleanStepText(value) }
        var target: String = cleanStepText(target)
            set(value) { field = cleanStepText(value) }
        var tell: String = scrubIdentityInText(cleanStepText(tell))
            set(value) { field = scrubIdentityInText(cleanStepText(value)) }
        var doing: String = scrubIdentityInText(cleanStepText(doing))
            set(value) { field = scrubIdentityInText(cleanStepText(value)) }
        /** vc216 §STEPS-INFORMATION: [found] stored through
         *  [cleanStepText] like its siblings. */
        var found: String = cleanStepText(found)
            set(value) { field = cleanStepText(value) }

        /**
         * vc105: the wall-clock instant this step SETTLED
         * (left "running"), stamped ONLY by the settle door
         * ([settle] / NovaSteps.settleStep) — never assigned
         * anywhere else. 0 while running or unstamped. The
         * fade seams derive VISIBLE/HOLD/FADING/GONE from
         * (state, settledTs, now); persisted when > 0.
         */
        @Volatile var settledTs: Long = 0L

        /**
         * vc105: THE settle door for this step — the one
         * place state leaves/enters "running". Settling
         * stamps [settledTs] (first settle wins); any return
         * to "running" clears the stamp, so a live step can
         * never fade on a stale timestamp.
         */
        fun settle(newState: String) {
            state = newState
            if (newState == "running") settledTs = 0L
            else if (settledTs == 0L) settledTs = System.currentTimeMillis()
        }

        fun addSite(site: String) {
            sites.add(site)
            changed()
        }

        fun addDoc(name: String) {
            docs.add(name)
            changed()
        }

        fun termLine(line: String) {
            termLines.add(line)
            changed()
        }

        fun diff(line: String) {
            diffLines.add(line)
            changed()
        }

        fun done(detailText: String? = null) {
            if (detailText != null) detail = detailText
            settle("done")
            changed()
        }

        fun fail(detailText: String? = null) {
            if (detailText != null) detail = detailText
            settle("fail")
            changed()
        }

        override fun toJson(): JSONObject {
            val o = JSONObject()
                .put("kind", "step")
                .put("id", id).put("type", type).put("icon", icon)
                .put("title", title).put("detail", detail)
                .put("state", state).put("ts", ts)
                .put("target", target).put("origin", origin)
            if (tell.isNotEmpty()) o.put("tell", tell)
            if (doing.isNotEmpty()) o.put("doing", doing)
            if (settledTs > 0L) o.put("settledTs", settledTs)
            if (adds != null) o.put("adds", adds)
            if (dels != null) o.put("dels", dels)
            if (sites.isNotEmpty()) o.put("sites", JSONArray(sites))
            if (site.isNotEmpty()) o.put("site", site)
            if (docs.isNotEmpty()) o.put("docs", JSONArray(docs))
            if (termLines.isNotEmpty()) o.put("termLines", JSONArray(termLines))
            if (diffLines.isNotEmpty()) o.put("diff", JSONArray(diffLines))
            if (found.isNotEmpty()) o.put("found", found)
            if (via.isNotEmpty()) o.put("via", via)
            if (pics.isNotEmpty()) {
                val pa = JSONArray()
                for (p in pics) pa.put(JSONObject().put("image", p.image).put("link", p.link).put("label", p.label))
                o.put("pics", pa)
            }
            if (toolCallId.isNotEmpty()) o.put("toolCallId", toolCallId)
            if (snapshotId.isNotEmpty()) o.put("snapshotId", snapshotId)
            return o
        }

        private fun changed() {
            NovaStore.saveSoon()
            onLiveChanged?.invoke()
        }
    }

    /**
     * vc108 (Mechanism 3): the CURRENT-CALL HOLDER — the
     * smallest seam joining a tool call's id to the steps its
     * production emits. The step engine's funnel
     * (NovaChat.executeToolStepped — the one door every
     * dispatch road passes) calls [beginToolCall] with the
     * call's id around executeTool and [endToolCall] after;
     * [emit] / [emitTool] stamp the held id onto each Step they
     * create, so the step snapshot on the turn's nova message
     * carries the toolCallId and joins to the call's
     * NovaToolRecord record. ThreadLocal because roster workers
     * run in parallel on pool threads — each thread's calls
     * stamp only their own steps. No holder set → steps carry
     * no id, byte-identical to before vc108.
     */
    private val currentToolCall = ThreadLocal<String>()

    fun beginToolCall(toolCallId: String) {
        if (toolCallId.isEmpty()) currentToolCall.remove() else currentToolCall.set(toolCallId)
    }

    /**
     * LD-3: the CURRENT-SNAPSHOT HOLDER — the [beginToolCall]
     * mould, one seam over: the dispatch guard calls
     * [beginSnapshot] with the guarded call's minted
     * snapshot_id before the branch runs and [endSnapshot]
     * after it settles; [emit] / [emitTool] stamp the held id
     * onto each Step they create, so the step snapshot on the
     * turn's nova message carries the snapshotId beside the
     * toolCallId. No holder set → steps carry no id,
     * byte-identical to before LD-3.
     */
    private val currentSnapshot = ThreadLocal<String>()

    fun beginSnapshot(snapshotId: String) {
        if (snapshotId.isEmpty()) currentSnapshot.remove() else currentSnapshot.set(snapshotId)
    }

    fun endSnapshot() {
        currentSnapshot.remove()
    }

    fun currentSnapshotId(): String = currentSnapshot.get() ?: ""

    fun endToolCall() {
        currentToolCall.remove()
    }

    fun currentToolCallId(): String = currentToolCall.get() ?: ""

    /**
     * vc111 (E3): the CURRENT-OWNER HOLDER — the per-turn
     * keying seam, on the currentToolCall holder's precedent
     * (ThreadLocal, parallel-safe by construction: roster
     * workers and side turns run on their own threads and
     * stamp only their own episodes). A turn's thread runs
     * inside [withOwner] with its turnId; every episode
     * created on that thread (emit / emitTool / beginThinking,
     * and emitRemote on the wire thread) is stamped with that
     * key in its ownerKey field. No holder set → "idle", the
     * owner of all outside-a-turn work, byte-identical to the
     * pre-vc111 single-list behaviour.
     */
    private val currentOwner = ThreadLocal<String>()

    /** vc212 §THINK: the thinking-mint lock — beginThinking's
     *  check-and-mint runs under it, so two threads carrying
     *  the SAME owner key (a turn thread and a worker it
     *  spawned under withOwner) can never both see "no
     *  episode yet" and mint a second tab for one turn. */
    private val thinkMintLock = Any()

    /** The owner key episodes created on THIS thread belong to ("idle" when no turn scope is open). */
    fun currentOwnerKey(): String = currentOwner.get() ?: "idle"

    /**
     * Run [block] with [key] as this thread's current owner,
     * restoring the previous owner afterwards (nested scopes
     * and pooled worker threads keep their caller's owner).
     */
    fun <T> withOwner(key: String, block: () -> T): T {
        val prev = currentOwner.get()
        currentOwner.set(key)
        try {
            return block()
        } finally {
            if (prev == null) currentOwner.remove() else currentOwner.set(prev)
        }
    }

    /**
     * vc111 (E3): the UI owner — the turnId of the running
     * turn of the VISIBLE chat, driven by NovaChat as the
     * visible chat's turn starts and settles. [steps] (the UI
     * read) returns this owner's steps while it is set; null
     * (the shipped default, and the state until NovaChat
     * drives it) returns the whole live list exactly as
     * before vc111.
     */
    @Volatile var uiOwnerKey: String? = null

    /**
     * nova-concurrent lane (owner order 2026-11-23 14:09 EST
     * — "Nova works like Muse"): the UI owner SET — the
     * turnIds of every turn currently RUNNING on the visible
     * chat, driven by NovaChat at every claim/settle
     * transition of a visible-chat turn (the
     * markClaimedAndNotify / markSettledAndNotify funnels).
     * While the set is non-empty, [steps] (the UI read)
     * returns the steps of EVERY owner in it — the composite
     * multi-job view: no running job's steps are hidden
     * behind another job's, and a settled job leaves the
     * read exactly when the set empties. While the set is
     * empty the shipped [uiOwnerKey] read stands, unchanged.
     */
    @Volatile var uiRunningKeys: Set<String> = emptySet()

    /**
     * BUILD 69 (step-line handover, owner device report
     * 2026-11-24 07:41 EST): the ACTIVE owner — the one job
     * whose steps the face shows while several jobs run. The
     * composite read above shows every running job's steps
     * interleaved, so the step line stayed glued to whichever
     * job emitted last — in practice the FIRST job. From this
     * build the face follows the active job: NovaChat sets
     * this at the claim funnel when a job takes the face, and
     * hands it back at the settle funnel to the next running
     * job of the same chat (or null when none remain, and the
     * shipped reads stand again). While it names a live
     * owner, [steps] returns that owner's steps (+ wire).
     */
    @Volatile var activeOwnerKey: String? = null

    /** Episodes of the in-flight turn, in the order they happened. */
    val live = CopyOnWriteArrayList<Episode>()
    @Volatile var onLiveChanged: (() -> Unit)? = null

    /**
     * STEPS-BUILD-OVER (2026-11-25): owner keys whose turns
     * are open in the model right now — added at beginTurn,
     * removed at finishTurn (the turn's last steps-model
     * act, after its settle snapshotted and owner-drained
     * its episodes). drainAllSettledEpisodes spares every
     * episode an open turn owns, in any state: a live turn's
     * folded thinking episode and its finished steps are
     * its record, not the janitor's prey.
     */
    private val openTurns = java.util.concurrent.CopyOnWriteArraySet<String>()

    /**
     * vc60 G9: fired ONLY on an actual thinking-phase transition
     * (not-thinking → thinking, or thinking → not-thinking), from
     * beginThinking / foldThinking / finishTurn. The face wires
     * this to an immediate render so the box's birth and death
     * bypass the coalesced render. Null in fixtures / headless.
     */
    @Volatile var onThinkingPhaseChanged: (() -> Unit)? = null

    /**
     * vc62 J4 (RC-T3): fired on every thinking TEXT growth
     * (thought), separately from the phase
     * channel. The face wires this to a leading-edge throttled
     * immediate render (~120 ms): the first paint and
     * single-shot legs (sync, narration) always
     * paint on the leading edge, but a chunk landing inside
     * the 120 ms window schedules a trailing paint that only
     * fires if the episode is still open at the window's
     * edge — a mid-window chunk may therefore fold before
     * its trailing paint and never paint separately. (Before
     * this channel existed, the fold's immediate render
     * cancelled the 150 ms coalesced render, which is how
     * sync-leg and narration text never painted at all.)
     * Null in fixtures / headless.
     */
    @Volatile var onThinkingTextChanged: (() -> Unit)? = null

    // vc73 Amendment 9 (owner order 2026-11-18 04:52 EST): the
    // right-side work panel is REMOVED — the panel auto-open
    // callback that stood here is deleted with it. Steps are
    // still emitted and recorded exactly as before (the episode
    // model below is the chat's own data machinery); they
    // simply open nothing.

    // vc73 Amendment 12: the workTurn sink is REMOVED — since the
    // work panel's deletion (Amendment 9) nothing in the shipped
    // app reads the persisted workTurn record, so the sink and
    // its persistence were a write-only sink (W6 §5 evidence).
    // Steps still persist on their message via the steps /
    // episodes fields exactly as before.
    private fun fireThinkingText() {
        try {
            onThinkingTextChanged?.invoke()
        } catch (e: Exception) {
            // A broken listener never breaks the episode model.
        }
    }

    /**
     * vc92: the turn's ONE thinking episode (the first — and,
     * since this build, only — Thinking in the live list),
     * wherever it sits among the turn's steps. Before vc92 the
     * model looked only at the live TAIL, which is what let
     * every loop round mint its own episode after a step had
     * landed on top of the folded one.
     */
    /**
     * vc111 (E3): the thinking episode of the turn that owns
     * [ownerKey] — the first (and, since vc92, only) Thinking
     * in the live list carrying that owner.
     */
    fun turnThinking(ownerKey: String): Thinking? =
        live.filterIsInstance<Thinking>().firstOrNull { it.ownerKey == ownerKey }

    /** The CURRENT owner's thinking episode (this thread's turn — see currentOwnerKey). */
    fun turnThinking(): Thinking? = turnThinking(currentOwnerKey())

    /**
     * vc60 G9: the ONE definition of "she is in a thinking phase"
     * — the turn's thinking episode is open. Renderer and
     * fixture share this function. (vc92: the episode is the
     * turn's one episode, not necessarily the live tail — a
     * reopened episode sits at its original position, before
     * the steps it preceded.)
     * vc111 (E3): the phase is per-owner — this form reads the
     * CURRENT owner's phase; [isThinkingPhase] with a key reads
     * that owner's.
     */
    fun isThinkingPhase(): Boolean = isThinkingPhase(currentOwnerKey())

    /** vc111 (E3): [isThinkingPhase] for one named owner. */
    fun isThinkingPhase(ownerKey: String): Boolean {
        val th = turnThinking(ownerKey) ?: return false
        return th.open
    }

    private fun firePhaseIfChanged(was: Boolean) {
        firePhaseIfChanged(was, currentOwnerKey())
    }

    private fun firePhaseIfChanged(was: Boolean, ownerKey: String) {
        if (isThinkingPhase(ownerKey) != was) {
            try {
                onThinkingPhaseChanged?.invoke()
            } catch (e: Exception) {
                // A broken listener never breaks the episode model.
            }
        }
    }

    private fun foldThinkingInternal() {
        foldThinkingInternal(currentOwnerKey())
    }

    private fun foldThinkingInternal(ownerKey: String) {
        // vc92: folds the turn's ONE episode wherever it sits —
        // after a reopen it is no longer the live tail (the
        // steps it preceded sit after it), and a tail-only fold
        // would leave it open forever.
        // vc111 (E3): the fold is scoped to [ownerKey]'s episode.
        val th = turnThinking(ownerKey) ?: return
        if (th.open) {
            th.open = false
            onLiveChanged?.invoke()
        }
    }

    /** Every live step, all owners — the model's internal whole-list read (wire drains, tallies, evidence). */
    private fun allSteps(): List<Step> = live.filterIsInstance<Step>()

    /**
     * The UI read: the steps the chat face shows. vc111 (E3):
     * while [uiOwnerKey] is set, only that owner's steps —
     * plus wire-owned steps, which are the PC stream's and
     * stay visible whichever chat's turn the UI follows (wire
     * selection is by remoteStepIds, never by owner). While
     * [uiOwnerKey] is null this is the whole live list,
     * exactly as before vc111.
     */
    fun steps(): List<Step> {
        // BUILD 69: the active owner's read stands first —
        // while an active job names a live owner, the face
        // shows THAT job's steps (plus wire-owned steps, as
        // every read includes them), whichever other jobs are
        // also running behind the face.
        val active = activeOwnerKey
        if (active != null) {
            val all = allSteps()
            if (active in uiRunningKeys || all.any { it.ownerKey == active }) {
                return all.filter { it.ownerKey == active || it.id in remoteStepIds }
            }
        }
        // nova-concurrent lane: the composite read — while a
        // running set stands for the visible chat, every
        // running owner's steps show (plus wire-owned steps,
        // exactly as the single-owner read includes them).
        val set = uiRunningKeys
        if (set.isNotEmpty()) {
            return allSteps().filter { it.ownerKey in set || it.id in remoteStepIds }
        }
        val ui = uiOwnerKey ?: return allSteps()
        return allSteps().filter { it.ownerKey == ui || it.id in remoteStepIds }
    }

    /**
     * vc111 (E3): one owner's steps, strictly — the turn-read
     * pair to the UI read above (a settling turn's own record;
     * wire steps are NOT folded in — they attach through the
     * remote drain, never through a turn's snapshot).
     */
    fun steps(ownerKey: String): List<Step> = allSteps().filter { it.ownerKey == ownerKey }

    /**
     * STEP ENGINE (step-list lane, 2026-11-29 — owner redirect
     * 06:46 EST: "Give her a engine for it"): the EPISODE read
     * pair to [steps] — the per-turn step RECORD the engine
     * guarantees and both displays read. [episodes] with a key
     * is one turn's whole record in ledger (emission) order:
     * every step the turn took plus its thinking episodes at
     * their positions — nothing folded, nothing capped; the
     * record outlives the pill's 5-second hold because it IS
     * the live ledger the pill's own feeders read, held for
     * the turn's whole life. The no-key [episodes] is the
     * face read: [steps]' exact owner scoping (active owner,
     * then the running set, then the UI owner, else the whole
     * list) over episodes instead of steps alone, wire steps
     * included by the same remote-id rule; thinking episodes
     * scope by their owner key alone (they are never wire
     * episodes). One source for the pill and the step list —
     * the two can never disagree about what she did.
     */
    fun episodes(ownerKey: String): List<Episode> =
        live.filter { ep ->
            when (ep) {
                is Step -> ep.ownerKey == ownerKey
                is Thinking -> ep.ownerKey == ownerKey
            }
        }

    fun episodes(): List<Episode> {
        val active = activeOwnerKey
        if (active != null) {
            if (active in uiRunningKeys || allSteps().any { it.ownerKey == active }) {
                return live.filter { ep ->
                    when (ep) {
                        is Step -> ep.ownerKey == active || ep.id in remoteStepIds
                        is Thinking -> ep.ownerKey == active
                    }
                }
            }
        }
        val set = uiRunningKeys
        if (set.isNotEmpty()) {
            return live.filter { ep ->
                when (ep) {
                    is Step -> ep.ownerKey in set || ep.id in remoteStepIds
                    is Thinking -> ep.ownerKey in set
                }
            }
        }
        // vc212 §THINK: no UI owner — the face follows no turn,
        // so NO thinking episode renders here: another thread's
        // episode (a background job's, the idle owner's) is
        // never this view's tab; it renders in its own thread's
        // surface. Steps keep the shipped whole-list read.
        val ui = uiOwnerKey ?: return live.filter { it is Step }
        return live.filter { ep ->
            when (ep) {
                is Step -> ep.ownerKey == ui || ep.id in remoteStepIds
                is Thinking -> ep.ownerKey == ui
            }
        }
    }

    /** Begin a turn for the CURRENT owner (compat form — see [beginTurn] with a key). */
    fun beginTurn() {
        beginTurn(currentOwnerKey())
    }

    /**
     * vc111 (E3): begin [ownerKey]'s turn — clear only that
     * owner's episodes from the live list, so a parallel
     * turn's episodes survive another turn's start. The
     * wire-protection stash below is the shipped behaviour
     * exactly: wire-owned steps are protected regardless of
     * which owner stamped them, and leave the live list into
     * the stash. In a single-turn / idle flow every live
     * episode is the starting owner's or wire-owned, so the
     * result is the shipped empty live list.
     */
    fun beginTurn(ownerKey: String) {
        // STEPS-BUILD-OVER (2026-11-25): the model's own
        // live-turn bookkeeping — drainAllSettledEpisodes
        // reads it to tell a live turn's episodes from a
        // finished turn's leftovers.
        openTurns.add(ownerKey)
        // vc108: a new turn never inherits a current-call holder
        // a thrown tool production left set on this thread.
        currentToolCall.remove()
        // vc62 J4 (RC-S2): an in-flight PC stream must never be
        // silently discarded by a new turn. Wire-owned steps
        // still live here are snapshotted (steps-only) into the
        // protected stash first — NovaChat threads them onto a
        // note at this turn's head, or surfaceResult collects
        // them onto the result message, exactly once (the take
        // in takeProtectedRemoteSnapshot consumes the stash).
        // Phone-turn steps need no protection: their turn
        // already snapshotted them onto its terminal message.
        val wire = allSteps().filter { it.id in remoteStepIds }
        if (wire.isNotEmpty()) {
            val merged = JSONArray()
            val seen = HashSet<String>()
            protectedRemoteSnapshot?.let { old ->
                for (i in 0 until old.length()) {
                    val e = old.optJSONObject(i) ?: continue
                    if (seen.add(e.optString("id"))) merged.put(e)
                }
            }
            for (s in wire) {
                if (seen.add(s.id)) merged.put(s.toJson())
            }
            protectedRemoteSnapshot = merged
            remoteStepIds.clear()
            remoteTouched = false
        }
        // vc111 (E3): the wire steps left into the stash above;
        // of what remains, only this owner's episodes clear.
        val wireIds = wire.map { it.id }.toSet()
        live.removeAll(live.filter { e ->
            when (e) {
                is Step -> e.id in wireIds || e.ownerKey == ownerKey
                is Thinking -> e.ownerKey == ownerKey
            }
        }.toSet())
        onLiveChanged?.invoke()
    }

    /**
     * Account-switch reset (W-SEAL, 2026-11-16): the live feed
     * is process state, not store data — episodes produced
     * under the outgoing account (chat steps AND PC-streamed
     * steps alike) must not be visible under the incoming one.
     * Clearing the list drops the only references; nothing here
     * persists (a Step's own changed() save path is not called),
     * so the outgoing account's stored thread keeps its own
     * persisted episodes exactly as they were. [remoteActive]
     * and the finish stamp are session state and reset with it.
     */
    fun resetForAccountSwitch() {
        live.clear()
        remoteActive = false
        // vc62 J4: the remote-ownership bookkeeping is session
        // state too — the outgoing account's wire steps, frame
        // count and protected snapshot must not leak into the
        // incoming account's drains.
        remoteStepIds.clear()
        remoteTouched = false
        remoteFramesReceived = 0
        protectedRemoteSnapshot = null
        lastTurnFinishedAt = 0L
        // vc111 (E3): the UI owner names the outgoing account's
        // running turn — it resets with the rest of the session
        // state, so the incoming account's face starts from the
        // whole-list read until its own turn drives the key.
        uiOwnerKey = null
        onLiveChanged?.invoke()
    }

    /**
     * Open the turn's thinking episode. vc92 (owner device
     * report 2026-11-19 — seven Thinking tabs in one turn on
     * v15.5.2, and the same mint-per-round shape still live in
     * the vc91 base): ONE episode per turn. If this turn
     * already has an episode, it is REOPENED in place (same
     * id, same position, its earlier text kept) and returned —
     * later loop iterations append into it through [thought]
     * instead of minting a fresh tab. A new episode is created
     * only when the turn has none.
     */
    fun beginThinking(): Thinking {
        val was = isThinkingPhase()
        // vc212 §THINK (owner order 2026-12-01 — the duplicate-
        // thinking fix): the check-and-mint is ATOMIC under
        // thinkMintLock. Shipped, two threads of one turn
        // (the turn thread + a worker under the same owner
        // key) could both read turnThinking() == null and each
        // mint an episode — two thinking tabs for ONE turn,
        // the DUPLICATE_THINKING_IN_TURN defect of record.
        synchronized(thinkMintLock) {
            val existing = turnThinking()
            if (existing != null) {
                if (!existing.open) {
                    existing.open = true
                    onLiveChanged?.invoke()
                }
                firePhaseIfChanged(was)
                return existing
            }
            // vc111 (E3): the new episode belongs to this thread's
            // current owner (the reopen path above already returns
            // the current owner's own episode by construction).
            val th = Thinking(novaNewId(), ownerKey = currentOwnerKey())
            live.add(th)
            onLiveChanged?.invoke()
            firePhaseIfChanged(was)
            return th
        }
    }

    /**
     * vc92 fix 3 (owner screenshots, 2026-11-19): does this
     * text CARRY reasoning? Null, blank and the literal word
     * "null" (a brain leg's null reasoning stringified — the
     * same defect family [cleanStepTitle] guards for step
     * titles) carry none. One seam, shared by the write
     * guard in [thought], the persisted-record guard in
     * [snapshotEpisodes] and the renderer's own guard
     * (NovaStepsView.thinkingWordsFor).
     */
    fun thinkingTextCounts(text: String?): Boolean {
        if (text == null) return false
        val t = text.trim()
        return t.isNotEmpty() && t != "null"
    }

    /**
     * Her words for the current thinking episode (creates one
     * if needed).
     *
     * vc92 fix 2 (owner screenshots, 2026-11-19 — reasoning
     * rendered one word per line, as fragments): the text is
     * appended VERBATIM. The pre-fix body trimmed every
     * streamed fragment and joined fragments with "\n", so a
     * token-streamed reasoning channel landed as one fragment
     * per line with its spaces stripped — the collapsed
     * column he photographed. Reasoning now accumulates
     * exactly as answer text does in the brain legs
     * (StringBuilder.append per delta): continuous text, no
     * injected separators, no re-joining. A fragment that is
     * only whitespace still appends once real words are
     * open (it may be the space between two streamed words);
     * before any words it writes nothing.
     *
     * vc92 fix 3: a null/blank/literal-"null" write never
     * lands — it neither creates an episode nor enters one
     * that carries no words yet.
     */
    fun thought(text: String) {
        if (text.isEmpty()) return
        var th = turnThinking()
        if (th == null || !th.open) {
            if (!thinkingTextCounts(text)) return
            th = beginThinking()
        }
        if (th.text.isEmpty() && !thinkingTextCounts(text)) return
        th.text += text
        onLiveChanged?.invoke()
        // vc62 J4 (RC-T3): text growth gets its own paint door —
        // the throttled-immediate text channel, not only the
        // 150 ms coalescer the fold render cancels.
        fireThinkingText()
    }

    // UI THINK-FIX (owner correction 2026-11-16 20:41 EST):
    // there is deliberately NO status/label writer for a
    // thinking episode. vc62 J4's thoughtStatus — which let
    // the local leg REPLACE the episode's text with a
    // phone-owned status line naming the model — is REMOVED,
    // supplier and all: the only writer of a Thinking
    // episode's text is thought() above, fed exclusively by
    // the brain legs' real reasoning stream (and the model's
    // own pre-tool narration in NovaChat). A route with no
    // reasoning stream (the local brain) leaves the episode's
    // text empty and its box renders the plain header only —
    // never a model name or brain label in place of thinking.

    /** Fold the open thinking episode — a tool is being produced. */
    fun foldThinking() {
        foldThinking(currentOwnerKey())
    }

    /** vc111 (E3): fold one named owner's thinking episode (a settle on another thread folds the turn it settles, not its own). */
    fun foldThinking(ownerKey: String) {
        val was = isThinkingPhase(ownerKey)
        foldThinkingInternal(ownerKey)
        firePhaseIfChanged(was, ownerKey)
    }

    /**
     * vc105: the object-level settle door — every state=
     * write on a Step outside the Step class itself (all
     * the emitRemote wire paths) routes through here, so
     * every settled step carries its settle instant
     * whichever door settled it. [Step.done]/[Step.fail]
     * call the same door ([Step.settle]) directly.
     */
    private fun settleStep(s: Step, newState: String) {
        s.settle(newState)
    }

    fun emit(type: String, icon: String, title: String, detail: String = "", tell: String = "", doing: String = ""): Step {
        foldThinking()
        // vc111 (E3): the step belongs to this thread's current owner.
        val s = Step(novaNewId(), type, icon, title, detail, tell = tell, doing = doing, ownerKey = currentOwnerKey())
        s.toolCallId = currentToolCallId()
        s.snapshotId = currentSnapshotId()
        live.add(s)
        onLiveChanged?.invoke()
        return s
    }

    /**
     * STEP ENGINE: [emit] with the owner named outright — the
     * engine's door (NovaStepEngine.closeCall), which closes a
     * call on the dispatch thread and must stamp the step with
     * the CALL's turn and the CALL's id even where the thread's
     * current-owner holder names another turn (the roster
     * worker door dispatches under the parent context). The
     * step is built exactly as [emit] builds it — same
     * normalization seams, same snapshot stamp, the turn's
     * thinking folded first — only the ownership and the
     * tool-call join are the caller's explicit word.
     */
    fun emitOwned(
        ownerKey: String, type: String, icon: String, title: String,
        detail: String = "", tell: String = "", doing: String = "",
        toolCallId: String = ""
    ): Step {
        foldThinkingInternal(ownerKey)
        val s = Step(novaNewId(), type, icon, title, detail, tell = tell, doing = doing, ownerKey = ownerKey)
        s.toolCallId = toolCallId
        s.snapshotId = currentSnapshotId()
        live.add(s)
        onLiveChanged?.invoke()
        return s
    }

    // vc111 (E3): the step belongs to this thread's current owner.
    /**
     * Emit a step in the live-feed style: the tool actually in
     * use (icon + name) and the actual thing it touched — a file
     * path (phone or PC), a command, or a query.
     */
    fun emitTool(
        type: String, icon: String, title: String,
        target: String = "", origin: String = "phone", detail: String = "",
        site: String = "", tell: String = "", doing: String = ""
    ): Step {
        foldThinking()
        val s = Step(novaNewId(), type, icon, title, detail, target = target, origin = origin, site = site, tell = tell, doing = doing, ownerKey = currentOwnerKey())
        s.toolCallId = currentToolCallId(); s.snapshotId = currentSnapshotId()
        live.add(s)
        onLiveChanged?.invoke()
        return s
    }

    /** True while a PC-originated step stream owns the live list (no chat turn running). */
    @Volatile var remoteActive = false

    /**
     * vc62 J4 (RC-S1): remote ownership is tracked on CONTENT,
     * not on busyness. [remoteTouched] is set by emitRemote
     * whenever a wire frame creates or settles a step, even
     * while a phone turn is busy — the window the old
     * busy-gated latch lost. [remoteStepIds] names exactly the
     * live steps the wire created (a phone turn's own dispatch
     * step wears origin "pc" but is NOT wire-owned and is
     * never drained as remote content). [remoteFramesReceived]
     * counts the step frames handled since the last drain —
     * the per-job journal record (RC-S3) reads it at result
     * time.
     */
    @Volatile var remoteTouched = false
    @Volatile var remoteFramesReceived = 0
    private val remoteStepIds = java.util.concurrent.CopyOnWriteArraySet<String>()

    /** Wire-owned steps still awaiting their result: live ones, plus any beginTurn protected into the stash. */
    fun hasRemoteSteps(): Boolean =
        allSteps().any { it.id in remoteStepIds } || hasProtectedRemoteSteps()

    /**
     * vc62 J4: the freeze decision as a pure predicate, so the
     * fixture and surfaceResult share one truth: live remote
     * CONTENT freezes onto its result whenever the wire
     * touched the live list or the stream latched — the phone
     * being busy at frame time no longer strands the steps.
     * Content alone is not enough (a dispatch step is content
     * with no wire behind it), and a latch alone is not enough
     * (a frame-less job attaches nothing).
     */
    fun shouldFreezeRemote(hasRemoteSteps: Boolean, remoteActive: Boolean, remoteTouched: Boolean): Boolean =
        hasRemoteSteps && (remoteActive || remoteTouched)

    /** Steps beginTurn() protected from an in-flight PC stream, awaiting a note or the result. */
    @Volatile private var protectedRemoteSnapshot: JSONArray? = null

    fun hasProtectedRemoteSteps(): Boolean = (protectedRemoteSnapshot?.length() ?: 0) > 0

    /** Take the protected snapshot (consumes it — the steps attach exactly once). */
    fun takeProtectedRemoteSnapshot(): JSONArray? {
        val s = protectedRemoteSnapshot ?: return null
        protectedRemoteSnapshot = null
        return if (s.length() > 0) s else null
    }

    private fun markRemoteFrame() {
        remoteFramesReceived++
        remoteTouched = true
    }

    /**
     * A step frame streamed from the PC: it joins the same live
     * feed (monitor icon, origin "pc", the PC's own file paths
     * shown direct) — nothing the PC does runs hidden either.
     */
    /**
     * A step frame from the PC, translated at the boundary. Two
     * shapes exist on the wire and both are honoured:
     *  - the protocol-of-record shape (STORE-PROTOCOL-BRAINS):
     *    {type:'step', job, step, text, kind, ts} where `step`
     *    names the step, `text` is its detail, and `kind` ∈
     *    start|step|done|failed carries the lifecycle. A done/
     *    failed frame with no step name is the completion event
     *    for the currently running PC step — it settles it.
     *  - a rich shape carrying label/title, path, adds/dels,
     *    sites/docs/termLines/diff, site and an explicit state.
     * Before this translation the receiver read only the rich
     * fields, so spec-shaped steps never settled (panel Blocker,
     * re-roll).
     */
    /** The PC's end-of-task delivery notice text ("Task <status> -
     *  the answer is queued for your phone (<via>)."): a delivery
     *  notice, not step content — the result frame carries the
     *  job's real answer (vc58, D5/D9). */
    fun isQueuedNotice(text: String): Boolean = text.contains("answer is queued for your phone")

    /** A whole frame that is one of those notices. */
    fun isTaskNotice(frame: JSONObject): Boolean =
        frame.optString("type", "") == "task" && isQueuedNotice(frame.optString("text", ""))

    fun emitRemote(frame: JSONObject): Step {
        val kind = frame.optString("kind", "")
        val stateField = frame.optString("state", "")
        val stepName = frame.optString("step", "")
        val failed = stateField == "fail" || kind == "failed"
        val done = stateField == "done" || kind == "done"
        // vc58 (D5/D9, panel M1): the frame's text is sanitised
        // ONCE, here — a queued-notice text is content-filtered
        // on EVERY path below (named-step, completion, create),
        // whatever type the frame claims. Notice text settles
        // state; it is never step content.
        val text = frame.optString("text", "").let { if (isQueuedNotice(it)) "" else it }
        // vc58 (D5/D9): a task notice never becomes a step and its
        // text is never written into one. As a completion signal
        // it may settle the running PC step's STATE only; a
        // re-send changes nothing (the screenshot's flood of
        // identical red "Task error" rows came from these frames
        // each minting a fresh failed step). With nothing running
        // it is dropped entirely — an unadded sentinel is
        // returned because the signature promises a Step.
        if (isTaskNotice(frame)) {
            val cur = live.filterIsInstance<Step>().lastOrNull { it.origin == "pc" && it.state == "running" }
            if (cur != null) {
                if (done || failed) {
                    settleStep(cur, if (failed) "fail" else "done")
                    onLiveChanged?.invoke()
                }
                return cur
            }
            return live.filterIsInstance<Step>().lastOrNull { it.origin == "pc" }
                ?: Step(novaNewId(), "step", "monitor", "Working on your PC", origin = "pc")
        }
        val isCompletionEvent = (done || failed) && stepName.isEmpty() &&
            !frame.has("label") && !frame.has("title") && !frame.has("path")
        if (isCompletionEvent) {
            val cur = live.filterIsInstance<Step>().lastOrNull { it.origin == "pc" && it.state == "running" }
            if (cur != null) {
                settleStep(cur, if (failed) "fail" else "done")
                if (text.isNotEmpty()) cur.detail = text
                markRemoteFrame()
                onLiveChanged?.invoke()
                return cur
            }
        }
        // Update-2 fix (FREEZE-U1 residual 1): a frame that NAMES its
        // step talks to that step, never a new one. A done/failed frame
        // carrying a step name settles the named step in place; a
        // kind:"step" frame carrying a name updates the named running
        // step's detail (and appends any rich lists) in place.
        if (stepName.isNotEmpty() && (done || failed || kind == "step")) {
            val named = live.filterIsInstance<Step>().lastOrNull {
                it.origin == "pc" && it.title == stepName && (done || failed || it.state == "running")
            }
            if (named != null) {
                if (text.isNotEmpty() && text != named.title) named.detail = text
                // Rich lists append on update frames, but a
                // re-sent frame must not duplicate its entries.
                frame.optJSONArray("sites")?.let { arr -> for (i in 0 until arr.length()) { val v = arr.optString(i); if (v !in named.sites) named.sites.add(v) } }
                frame.optJSONArray("docs")?.let { arr -> for (i in 0 until arr.length()) { val v = arr.optString(i); if (v !in named.docs) named.docs.add(v) } }
                frame.optJSONArray("termLines")?.let { arr -> for (i in 0 until arr.length()) { val v = arr.optString(i); if (v !in named.termLines) named.termLines.add(v) } }
                frame.optJSONArray("diff")?.let { arr -> for (i in 0 until arr.length()) { val v = arr.optString(i); if (v !in named.diffLines) named.diffLines.add(v) } }
                frame.optJSONArray("pics")?.let { arr -> for (i in 0 until arr.length()) { val po = arr.optJSONObject(i) ?: continue; val pic = Pic(po.optString("image"), po.optString("link"), po.optString("label")); if (pic.image.isNotEmpty() && pic !in named.pics) named.pics.add(pic) } }
                if (frame.optString("found").isNotEmpty() && named.found.isEmpty()) named.found = frame.optString("found")
                if (frame.optString("via").isNotEmpty() && named.via.isEmpty()) named.via = frame.optString("via")
                if (frame.has("adds")) named.adds = frame.optInt("adds")
                if (frame.has("dels")) named.dels = frame.optInt("dels")
                if (failed) settleStep(named, "fail") else if (done) settleStep(named, "done")
                markRemoteFrame()
                onLiveChanged?.invoke()
                return named
            }
        }
        val title = frame.optString("label", "")
            .ifEmpty { frame.optString("title", "") }
            .ifEmpty { stepName }
            .ifEmpty { frame.optString("tool", "") }
            .ifEmpty { "Working on your PC" }
        val s = Step(
            novaNewId(),
            frame.optString("tool", "").ifEmpty { "step" },
            frame.optString("icon", "monitor"),
            title,
            if (text.isNotEmpty() && text != title) text else frame.optString("detail", ""),
            target = frame.optString("path", frame.optString("file", "")),
            origin = "pc",
            ts = if (frame.has("ts")) frame.optLong("ts") else System.currentTimeMillis(),
            // vc111 (E3): stamped with the receiving thread's
            // current owner like every creation seam — but wire
            // ownership stays the remoteStepIds axis: no wire
            // path ever selects on this field.
            ownerKey = currentOwnerKey()
        )
        if (frame.has("adds")) s.adds = frame.optInt("adds")
        if (frame.has("dels")) s.dels = frame.optInt("dels")
        s.site = frame.optString("site", "")
        s.tell = frame.optString("tell", "")
        s.doing = frame.optString("doing", "")
        frame.optJSONArray("sites")?.let { arr -> for (i in 0 until arr.length()) s.sites.add(arr.optString(i)) }
        frame.optJSONArray("docs")?.let { arr -> for (i in 0 until arr.length()) s.docs.add(arr.optString(i)) }
        frame.optJSONArray("termLines")?.let { arr -> for (i in 0 until arr.length()) s.termLines.add(arr.optString(i)) }
        frame.optJSONArray("diff")?.let { arr -> for (i in 0 until arr.length()) s.diffLines.add(arr.optString(i)) }
        frame.optJSONArray("pics")?.let { arr -> for (i in 0 until arr.length()) { val po = arr.optJSONObject(i) ?: continue; val img = po.optString("image"); if (img.isNotEmpty()) s.pics.add(Pic(img, po.optString("link"), po.optString("label"))) } }
        if (frame.optString("found").isNotEmpty()) s.found = frame.optString("found")
        if (done) settleStep(s, "done")
        if (failed) settleStep(s, "fail")
        // vc62 PANEL-FIX (func R3): a SETTLED copy of a step
        // that is still RUNNING live — the streamed-running +
        // bundled-settled overlap (a step streamed as running,
        // then bundled into the result as done/fail with its
        // detail filled and a different ts) — collapses into
        // the running step instead of minting a second row
        // that would leave a forever-running ghost beside the
        // done copy. The match is the episode identity
        // (origin pc + title + target, wire-owned live step);
        // ts and the running detail do NOT block it, and the
        // settled state (and its filled detail) wins. Only a
        // settled incoming copy collapses a running step this
        // way: a running incoming copy keeps the vc58 identity
        // rule below, so a genuine repeat (later ts, still
        // running) still shows as its own step.
        if (s.state == "done" || s.state == "fail") {
            val running = live.filterIsInstance<Step>().lastOrNull {
                it.origin == "pc" && it.id in remoteStepIds &&
                    it.title == s.title && it.target == s.target && it.state == "running"
            }
            if (running != null) {
                if (s.detail.isNotEmpty()) running.detail = s.detail
                if (s.adds != null) running.adds = s.adds
                if (s.dels != null) running.dels = s.dels
                if (s.site.isNotEmpty()) running.site = s.site
                if (running.doing.isEmpty() && s.doing.isNotEmpty()) running.doing = s.doing
                for (v in s.sites) if (v !in running.sites) running.sites.add(v)
                for (v in s.docs) if (v !in running.docs) running.docs.add(v)
                for (v in s.termLines) if (v !in running.termLines) running.termLines.add(v)
                for (v in s.diffLines) if (v !in running.diffLines) running.diffLines.add(v)
                settleStep(running, s.state)
                markRemoteFrame()
                onLiveChanged?.invoke()
                return running
            }
            // A settled copy of an already-settled step with
            // the same episode identity (title + detail +
            // target) is the same step re-delivered (e.g.
            // streamed to done, then bundled) — ts does not
            // block the match and no second row is minted.
            val settledDupe = live.filterIsInstance<Step>().lastOrNull {
                it.origin == "pc" && it.title == s.title && it.detail == s.detail &&
                    it.target == s.target && (it.state == "done" || it.state == "fail")
            }
            if (settledDupe != null) {
                markRemoteFrame()
                return settledDupe
            }
        }
        // vc58 (D9): a re-SENT frame (the same frame delivered
        // twice — same title, detail, state, TARGET and TS)
        // collapses into its step. A genuine repeat of the same
        // action is a different frame (a later ts) and always
        // shows: the feed reports the work actually done
        // (panel — identity is the frame's, not the text's).
        val dupe = live.filterIsInstance<Step>().lastOrNull {
            it.origin == "pc" && it.title == s.title && it.detail == s.detail &&
                it.state == s.state && it.target == s.target && it.ts == s.ts
        }
        if (dupe != null) {
            markRemoteFrame()
            return dupe
        }
        live.add(s)
        // vc62 J4: wire ownership is recorded on the step
        // itself — this id set is what the result drain and
        // the beginTurn protection select on.
        remoteStepIds.add(s.id)
        markRemoteFrame()
        onLiveChanged?.invoke()
        return s
    }

    /**
     * vc62 J4 (RC-S3): steps bundled INTO a result payload
     * (a PC that batches instead of streaming) are honoured:
     * each episode-shaped entry is translated through the
     * emitRemote-equivalent frame shape and ingested, so it
     * joins the live wire-owned population and the result
     * drain attaches it like a streamed step. Thinking
     * entries are skipped — the PC route creates no thinking
     * episode (the G9 wire limit stands). Returns how many
     * steps were ingested. Public as the fixture seam, on the
     * resolveResultText precedent.
     */
    fun ingestResultSteps(arr: JSONArray): Int {
        var n = 0
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (e.optString("kind") == "thinking") continue
            val title = e.optString("title", "").ifEmpty { e.optString("label", "") }
            if (title.isEmpty() && e.optString("detail", "").isEmpty()) continue
            val frame = JSONObject()
                .put("title", title)
                .put("text", e.optString("detail", ""))
                .put("detail", e.optString("detail", ""))
                .put("path", e.optString("target", e.optString("path", "")))
                .put("tool", e.optString("type", "step"))
                .put("icon", e.optString("icon", "monitor"))
                .put("site", e.optString("site", ""))
            if (e.optString("doing", "").isNotEmpty()) frame.put("doing", e.optString("doing", ""))
            val st = e.optString("state", "")
            if (st == "done" || st == "fail") frame.put("state", st)
            if (e.has("adds")) frame.put("adds", e.optInt("adds"))
            if (e.has("dels")) frame.put("dels", e.optInt("dels"))
            e.optJSONArray("sites")?.let { frame.put("sites", it) }
            e.optJSONArray("docs")?.let { frame.put("docs", it) }
            e.optJSONArray("termLines")?.let { frame.put("termLines", it) }
            e.optJSONArray("diff")?.let { frame.put("diff", it) }
            if (e.has("ts")) frame.put("ts", e.optLong("ts"))
            emitRemote(frame)
            n++
        }
        return n
    }

    /**
     * vc62 J4 (RC-S1): drain the wire-owned steps for their
     * result message — ONLY those steps (a running phone
     * turn's own steps stay live for its own snapshot),
     * clearing the remote bookkeeping with them.
     */
    fun drainRemoteSteps(): JSONArray {
        val mine = allSteps().filter { it.id in remoteStepIds }
        val arr = JSONArray()
        for (s in mine) arr.put(s.toJson())
        if (mine.isNotEmpty()) live.removeAll(mine.toSet())
        remoteStepIds.clear()
        remoteActive = false
        remoteTouched = false
        remoteFramesReceived = 0
        if (mine.isNotEmpty()) onLiveChanged?.invoke()
        return arr
    }

    /**
     * vc62 J4: everything a PC result may attach — the
     * beginTurn-protected stash first (those steps happened
     * first), then the live wire-owned drain, deduped by
     * episode id so a step attaches exactly once. Empty when
     * the job carried no steps at all.
     */
    fun collectRemoteForResult(): JSONArray {
        val out = JSONArray()
        val seen = HashSet<String>()
        takeProtectedRemoteSnapshot()?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                if (seen.add(e.optString("id"))) out.put(e)
            }
        }
        val drained = drainRemoteSteps()
        for (i in 0 until drained.length()) {
            val e = drained.optJSONObject(i) ?: continue
            if (seen.add(e.optString("id"))) out.put(e)
        }
        return out
    }

    /** Freeze the remote stream's episodes for attachment to its result message. */
    fun freezeRemote(): JSONArray {
        // vc111 (E3): the wire freeze keeps its shipped
        // whole-list shape (wire handling untouched in
        // substance) — the all-episodes snapshot, not the
        // per-owner public form.
        val snap = snapshotEpisodesAll()
        live.clear()
        remoteActive = false
        // vc62 J4: a full freeze consumes the remote
        // bookkeeping too (surfaceResult now drains through
        // collectRemoteForResult; this stays for compat).
        remoteStepIds.clear()
        remoteTouched = false
        remoteFramesReceived = 0
        protectedRemoteSnapshot = null
        onLiveChanged?.invoke()
        return snap
    }

    // vc73 Amendment 12: hasAnySteps() is REMOVED — its only caller
    // was the chat panel door, removed in this sweep.

    /** This turn's completed-step record, for the output check's evidence test. */
    fun turnEvidence(): String {
        // vc111 (E3): evidence stays the whole-list read it has
        // always been (allSteps, not the UI-filtered steps()).
        // vc164: every NovaChat reviewer now reads the keyed
        // form below; this whole-list form stands for the
        // record's own whole-turn reads.
        val done = allSteps().filter { it.state == "done" }
        if (done.isEmpty()) return ""
        return done.joinToString(" ") { "${it.title} ${it.detail} ${it.target}" }
    }

    /**
     * MULTI-JOB FREEZE 1 (vc164): the owner-keyed evidence —
     * the vc111 note's "next step", taken. With several jobs
     * running at once, the whole-list read above judges a
     * settling job partly on its siblings' steps; this form
     * reads only [ownerKey]'s own completed steps (the
     * [steps] (ownerKey) pattern). The settle-seam reviewers
     * in NovaChat read this form with the settling turn's id.
     */
    fun turnEvidence(ownerKey: String): String {
        val done = steps(ownerKey).filter { it.state == "done" }
        if (done.isEmpty()) return ""
        return done.joinToString(" ") { "${it.title} ${it.detail} ${it.target}" }
    }

    /** Turn end: fold the last thinking episode and stamp the finish time. */
    @Volatile var lastTurnFinishedAt: Long = 0

    /** Finish the CURRENT owner's turn (compat form — see [finishTurn] with a key). */
    fun finishTurn() {
        finishTurn(currentOwnerKey())
    }

    /**
     * vc111 (E3): finish [ownerKey]'s turn — fold THAT owner's
     * thinking episode and stamp the finish time, exactly as
     * the shipped finishTurn did for the one live turn. Other
     * owners' episodes are untouched.
     */
    fun finishTurn(ownerKey: String) {
        val was = isThinkingPhase(ownerKey)
        // vc73 Amendment 12: the workTurn record capture that stood
        // here is REMOVED with its sink (nothing read the record
        // after the work panel's deletion). Turn settlement is
        // unchanged: fold the last thinking episode, stamp the
        // finish time, fire the live listeners.
        foldThinkingInternal(ownerKey)
        // vc212 §THINK (owner order 2026-12-01): FOLD ON SETTLE
        // stands as the settle's motion — the fold above is
        // what closes the turn's episode on EVERY settle path
        // (this seam is the one every exit passes). The
        // episode then leaves the live set through the
        // terminal append's drain (drainSettledEpisodes),
        // which is also what carries it into the settled
        // record — the record seam (snapshotEpisodes) reads
        // AFTER this fold and must still find the episode
        // (vc92's one-tab contract), so finishTurn itself
        // removes nothing. The duplicate-tab fix rides the
        // other two §THINK parts: the atomic mint (one
        // episode per owner, even under racing threads) and
        // the render seam (episodes() paints only the
        // followed owner's episodes; the self-watch counts
        // that same seam).
        lastTurnFinishedAt = System.currentTimeMillis()
        // STEPS-BUILD-OVER (2026-11-25): finishTurn is the
        // turn's last steps-model act — NovaChat calls it
        // after the answer append snapshotted the turn's
        // episodes and drained them by owner — so the owner
        // closes here; anything of its still standing in
        // live after this is a genuine leftover.
        openTurns.remove(ownerKey)
        onLiveChanged?.invoke()
        firePhaseIfChanged(was, ownerKey)
    }

    /**
     * vc111: the STOPPED SETTLE — when a turn is stopped, every
     * one of its steps still "running" is re-stated "stopped"
     * (a legal Step.state since vc111), settled through the
     * step's own settle door so settledTs is stamped if unset.
     * Seated at the terminal snapshot: the caller settles, then
     * snapshots immediately, so the persisted record carries
     * the stopped states. Wire-owned steps are never re-stated
     * here — a PC job's steps are the wire's to settle, even
     * when they happen to carry this owner key. Returns how
     * many steps were re-stated.
     */
    fun settleInFlightAsStopped(ownerKey: String): Int =
        settleInFlightAtTurnEnd(ownerKey, "stopped")

    /**
     * BUILD 53 (HUNG_STEP_AFTER_TURN_END — Nova's own device
     * report, 2026-11-22 23:33 EST, step '20261122233232-htye'
     * "Correcting the diff" still "running" after its turn
     * ended): the TURN-END SWEEP — every step of the ending
     * turn that is still "running" is settled to [endState]
     * through the step's own settle door (settledTs stamped),
     * so no step can outlive its turn in the record the
     * renderer reads. The shipped stopped-settle above is
     * this door with "stopped"; a normal turn end passes
     * "done". Wire-owned steps are never re-stated here — a
     * PC job's steps are the wire's to settle, even when they
     * happen to carry this owner key. Returns how many steps
     * were re-stated. Seated by NovaChat's terminal append
     * BEFORE the turn's snapshot is taken, so the persisted
     * record (the store the renderer reads) carries the
     * settled states — a settle that lands only in the live
     * list would drain away with the turn and never reach
     * the display.
     */
    fun settleInFlightAtTurnEnd(ownerKey: String, endState: String): Int {
        var n = 0
        for (s in allSteps()) {
            if (s.ownerKey != ownerKey) continue
            if (s.id in remoteStepIds) continue
            if (s.state != "running") continue
            s.settle(endState)
            n++
        }
        if (n > 0) onLiveChanged?.invoke()
        return n
    }

    /**
     * BUILD 53 (HUNG_STEP rider): the sweep's verification
     * read — [ownerKey]'s steps still "running" that the
     * turn-end sweep may settle (wire-owned steps excluded,
     * exactly as the sweep excludes them). Empty after a
     * landed sweep; NovaChat checks it after sweeping and
     * journals any remainder, so a settle that did not land
     * reports itself instead of vanishing.
     */
    fun inFlightSteps(ownerKey: String): List<Step> =
        allSteps().filter { it.ownerKey == ownerKey && it.id !in remoteStepIds && it.state == "running" }

    /** Steps only (the in-chat feed's step list) — the CURRENT owner's steps (compat form). */
    fun snapshotJson(): JSONArray = snapshotJson(currentOwnerKey())

    /**
     * vc111 (E3): steps only, for one owner — that turn's own
     * step record, selected strictly by ownerKey (no wire-id
     * union: a turn's snapshot never sweeps in steps another
     * owner stamped, and wire steps attach to their result
     * through the remote drain instead). Wire steps stamped
     * on the idle thread carry owner "idle", so an idle
     * snapshot includes them exactly as the shipped global
     * snapshot did.
     */
    fun snapshotJson(ownerKey: String): JSONArray {
        val arr = JSONArray()
        for (s in steps(ownerKey)) arr.put(s.toJson())
        return arr
    }

    /** The shipped whole-list steps snapshot, kept for the global one-off doors (takeLiveSnapshot). */
    private fun snapshotJsonAll(): JSONArray {
        val arr = JSONArray()
        for (s in allSteps()) arr.put(s.toJson())
        return arr
    }

    /**
     * Take the live steps as a persisted snapshot and clear the
     * live list — for one-off work that happens outside a chat
     * turn (a phone job from the PC, a download, a video read):
     * the steps ride the work's own note in the thread instead of
     * evaporating at the next turn. Null when nothing is live.
     */
    fun takeLiveSnapshot(): JSONArray? {
        if (live.isEmpty()) return null
        // vc111 (E3): this is a GLOBAL one-off door (outside any
        // turn) — it keeps the shipped whole-list snapshot.
        val snap = snapshotJsonAll()
        live.clear()
        // vc62 J4: the taken steps are persisted by the caller —
        // their wire-ownership ids must not dangle over an
        // empty live list (the drain selects on live content).
        remoteStepIds.clear()
        onLiveChanged?.invoke()
        return if (snap.length() > 0) snap else null
    }

    /**
     * vc62 PANEL-FIX (func R2): the NON-DRAINING sibling of
     * [takeLiveSnapshot] for LOCAL one-off completions (the
     * screenshot door, the AppFlow approve repost). It takes
     * only the steps that are NOT wire-owned — the local
     * work's own steps — and removes only those from the live
     * list. Wire-owned steps stay live, untouched, with their
     * ownership ids and frame bookkeeping intact, so a local
     * completion landing during a PC stream cannot mis-attach
     * the PC's steps onto its own message; the result drain
     * still collects them afterwards. Null when no local
     * steps are live (a wire-only live list yields null, not
     * the wire steps). [takeLiveSnapshot] itself is unchanged
     * — the result/turn paths keep its full drain exactly as
     * J4-FIX built it.
     */
    fun takeLocalSnapshot(): JSONArray? {
        val mine = allSteps().filter { it.id !in remoteStepIds }
        if (mine.isEmpty()) return null
        val arr = JSONArray()
        for (s in mine) arr.put(s.toJson())
        live.removeAll(mine.toSet())
        onLiveChanged?.invoke()
        return if (arr.length() > 0) arr else null
    }

    /**
     * The persisted episode record: steps AND thinking episodes
     * in the order they happened (fold law, owner 2026-11-18
     * 07:48 EST; build order 2026-11-18 07:53 EST — vc75 WORK
     * DISPLAY build, superseding the tweaks 10+12 transient
     * law). A settled message keeps each thinking episode as a
     * folded box — open=false in the persisted JSON, with its
     * full text — tappable to re-read. Snapshotting never
     * mutates live state: an episode still open live is emitted
     * with open=false in the JSON copy only and stays open live.
     * Text-less thinking episodes are EXCLUDED from the
     * persisted record (pinned decision, vc75): the local-brain
     * route produces these (no reasoning stream, header-only
     * box) and there is nothing to re-read; the live box still
     * shows during the phase. [snapshotJson] stays steps-only
     * for its existing consumers.
     */
    fun snapshotEpisodes(): JSONArray = snapshotEpisodes(currentOwnerKey())

    /**
     * vc111 (E3): the persisted episode record for ONE owner —
     * that turn's steps and text-carrying thinking episodes, in
     * the order they happened, under the shipped rules above.
     * Other owners' episodes are neither read nor touched.
     */
    fun snapshotEpisodes(ownerKey: String): JSONArray =
        snapshotEpisodesFrom(live.filter { e ->
            when (e) {
                is Step -> e.ownerKey == ownerKey
                is Thinking -> e.ownerKey == ownerKey
            }
        })

    /** The shipped whole-list episode snapshot, kept for the wire freeze (freezeRemote). */
    private fun snapshotEpisodesAll(): JSONArray = snapshotEpisodesFrom(live)

    private fun snapshotEpisodesFrom(episodes: List<Episode>): JSONArray {
        val arr = JSONArray()
        for (e in episodes) {
            when (e) {
                is Step -> arr.put(e.toJson())
                is Thinking -> {
                    // vc92 fix 3: the literal-"null" episode is
                    // excluded with the text-less ones — it has
                    // nothing to re-read and must never persist
                    // as a tab.
                    if (thinkingTextCounts(e.text)) {
                        val j = e.toJson()
                        j.put("open", false)
                        arr.put(j)
                    }
                }
            }
        }
        return arr
    }

    /**
     * vc85 THINKING-TWICE FIX (owner device report 2026-11-18
     * 09:05 EST — v15.3.8 on his A16 rendered ONE turn's
     * thinking TWICE: the settled box folded at the top of her
     * message, and the same episode again, expanded, at the
     * live position BELOW her answer). Root cause:
     * [snapshotEpisodes] is non-draining BY DESIGN, and the
     * local turn's settle (NovaChat.appendNovaWithSteps)
     * attached the snapshot to the terminal message but left
     * the turn's episodes in [live] until the NEXT turn's
     * beginTurn cleared them; renderChat renders the live feed
     * whenever the list is non-empty, so the finished turn's
     * episodes painted a second time, in live shape, under her
     * answer. The settle therefore drains in the same breath:
     * once a turn's record rides its message, the turn's
     * episodes leave the live list. Wire-owned steps are
     * SPARED — a concurrent PC stream's steps are not this
     * turn's to drain; freezeRemote / collectRemoteForResult
     * own their exit (the ownership line [takeLocalSnapshot]
     * already draws). Thinking episodes are never wire-owned.
     * Text-less thinking episodes drain too — the turn is
     * over, and a leftover header-only episode would still
     * hold the live feed's list non-empty. Fires the live
     * listeners when anything actually left.
     */
    fun drainSettledEpisodes() {
        drainSettledEpisodes(currentOwnerKey())
    }

    /**
     * vc111 (E3): drain one owner's settled episodes — the
     * shipped drain above, scoped: only [ownerKey]'s episodes
     * leave the live list, and wire-owned steps are spared
     * exactly as shipped (a concurrent PC stream's steps are
     * not this turn's to drain, whatever owner stamped them).
     * In a single-turn flow this removes exactly what the
     * shipped global drain removed.
     */
    fun drainSettledEpisodes(ownerKey: String) {
        val doomed = live.filter { e ->
            val mine = when (e) {
                is Step -> e.ownerKey == ownerKey
                is Thinking -> e.ownerKey == ownerKey
            }
            mine && !(e is Step && e.id in remoteStepIds)
        }
        if (doomed.isEmpty()) return
        live.removeAll(doomed.toSet())
        onLiveChanged?.invoke()
    }

    /**
     * vc232 §STEPS-STAY-REAL (owner's phone report on build
     * 33, 2026-12-03 13:25 EST — when her message finishes,
     * the steps and the files-changed pill disappear): the
     * settle record's missing half. The settle snapshot
     * ([snapshotEpisodes]) selects strictly by ownerKey, but
     * the live feed the owner watches is the face read
     * ([episodes]) — and an episode the turn produced on a
     * thread outside the turn's withOwner scope (a door, a
     * background leg — stamped "idle" or another non-turn
     * key) stood in that feed and was MISSING from the
     * record, so the settled rail formed thinner than the
     * live rail — and when every visible step was such a
     * step, the message carried no record at all: no rail,
     * no pill, her words standing alone. These are the
     * episodes the snapshot missed, from the live ledger in
     * order, already normalized exactly as the snapshot
     * normalizes them (a thinking episode's JSON copy carries
     * open=false; a text-less thinking episode is excluded —
     * there is nothing to re-read): this turn's own life
     * only (ts >= [sinceMs], the turn's birth), never
     * wire-owned (the PC stream's steps keep their result
     * road — [collectRemoteForResult] owns their exit, so
     * they are never taken here), never another
     * still-running turn's ([excludeOwnerKeys] — their own
     * settle takes them), never an id already in the
     * snapshot. The caller merges them into the record and
     * drains exactly what the record took ([drainEpisodesByIds]),
     * so no episode lands on two messages and none lingers
     * live to paint twice.
     */
    fun settleExtras(
        ownerKey: String,
        alreadyIds: Set<String>,
        sinceMs: Long,
        excludeOwnerKeys: Set<String>
    ): JSONArray {
        val out = JSONArray()
        val taken = HashSet<String>()
        for (ep in live) {
            val id: String
            val owner: String
            val ts: Long
            when (ep) {
                is Step -> {
                    id = ep.id; owner = ep.ownerKey; ts = ep.ts
                }
                is Thinking -> {
                    id = ep.id; owner = ep.ownerKey; ts = ep.ts
                    if (!thinkingTextCounts(ep.text)) continue
                }
            }
            if (id in alreadyIds || !taken.add(id)) continue
            if (id in remoteStepIds) continue
            if (owner == ownerKey) continue
            if (owner in excludeOwnerKeys) continue
            if (ts < sinceMs) continue
            val j = ep.toJson()
            if (ep is Thinking) j.put("open", false)
            out.put(j)
        }
        return out
    }

    /**
     * vc232 §STEPS-STAY-REAL: the settle record whole — the
     * turn's owner snapshot plus [settleExtras]' extras,
     * merged in live-ledger order (an extra that happened
     * between two of the turn's steps stands between them
     * in the record, not appended at the end). Both inputs
     * are already normalized (thinking open=false); the
     * merge only orders them. Any wanted id the ledger no
     * longer shows (a concurrent drain) is appended after,
     * snapshot order first, so nothing the snapshot took is
     * ever lost by the merge.
     */
    fun mergeSettleRecord(snapshot: JSONArray, extras: JSONArray): JSONArray {
        val byId = HashMap<String, JSONObject>()
        val wanted = HashSet<String>()
        for (i in 0 until snapshot.length()) {
            val o = snapshot.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            byId[id] = o
            wanted.add(id)
        }
        for (i in 0 until extras.length()) {
            val o = extras.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            byId[id] = o
            wanted.add(id)
        }
        val out = JSONArray()
        val placed = HashSet<String>()
        for (ep in live) {
            val id = when (ep) {
                is Step -> ep.id
                is Thinking -> ep.id
            }
            val o = byId[id]
            if (o != null && placed.add(id)) out.put(o)
        }
        for (i in 0 until snapshot.length()) {
            val o = snapshot.optJSONObject(i) ?: continue
            if (placed.add(o.optString("id"))) out.put(o)
        }
        for (i in 0 until extras.length()) {
            val o = extras.optJSONObject(i) ?: continue
            if (placed.add(o.optString("id"))) out.put(o)
        }
        return out
    }

    /**
     * vc232 §STEPS-STAY-REAL: drain exactly the episodes
     * named by [ids] from the live list — the settle's other
     * half of the record it took (the owner-scoped drain
     * above cannot take episodes another key owns). Wire-owned
     * steps are never drained here, even if named: they exit
     * only through [collectRemoteForResult] on their result
     * road. Returns how many episodes left. Fires the live
     * listeners when anything actually left.
     */
    fun drainEpisodesByIds(ids: Set<String>): Int {
        if (ids.isEmpty()) return 0
        val doomed = live.filter { ep ->
            val id = when (ep) {
                is Step -> ep.id
                is Thinking -> ep.id
            }
            id in ids && id !in remoteStepIds
        }
        if (doomed.isEmpty()) return 0
        live.removeAll(doomed.toSet())
        onLiveChanged?.invoke()
        return doomed.size
    }

    /**
     * vc111 (E3): the shipped GLOBAL drain, kept whole for the
     * self-watch janitor (NovaMainActivity's stale-episode
     * sweep), whose job is precisely to clear settled episodes
     * no live turn still owns. Wire-owned steps are spared,
     * as shipped.
     *
     * STEPS-BUILD-OVER (2026-11-25): the filter now honors
     * the name and this doc's own contract — only SETTLED
     * episodes drain: episodes no open turn owns (the
     * [openTurns] bookkeeping) that are themselves settled
     * (a Step whose state is not "running"; a Thinking
     * episode that is not open). The shipped filter took
     * EVERY local episode in live, so a janitor pass fired
     * by a cross-turn miscount (see
     * NovaSelfWatch.thinkingTabsInTurn) gutted a
     * still-running parallel job's whole record — its
     * running steps and its thinking episode — and the
     * under-logo line lost that job's feed for its whole
     * life (monitor Episodes 25/30; StepsAgentsFeedFixture
     * SA4/SA6). A live turn's episodes are never the
     * janitor's to take, in any state: its folded thinking
     * episode and its finished steps are the record its
     * own settle snapshots.
     */
    fun drainAllSettledEpisodes() {
        val doomed = live.filter { e ->
            when (e) {
                is Step -> e.ownerKey !in openTurns && e.state != "running" && e.id !in remoteStepIds
                is Thinking -> e.ownerKey !in openTurns && !e.open
            }
        }
        if (doomed.isEmpty()) return
        live.removeAll(doomed.toSet())
        onLiveChanged?.invoke()
    }

    /**
     * vc75: display segmentation of her REAL thinking text for
     * the Copilot-form renderer (bold title + short paragraph;
     * owner order 2026-11-18 from the VS Code Copilot photo).
     * Pure seam — no Android, no store calls — so host fixtures
     * can call it. Returns (title, body) entries in order:
     *  - Normalize: split into lines, trim each, drop empties,
     *    join with single spaces, collapse whitespace runs.
     *  - Empty normalized text yields an empty list.
     *  - Split into sentences on boundaries after '.', '!' or
     *    '?' followed by a space (punctuation stays on the
     *    sentence).
     *  - Group sentences into segments of at most 3 sentences.
     *  - Per segment: if the first sentence is at most 80
     *    chars, title is that sentence and body is the remaining
     *    sentences joined with a space (may be ""). If the
     *    first sentence is over 80 chars, title is its leading
     *    words up to the last word boundary at or under 80
     *    chars (no ellipsis) and body is the first sentence's
     *    REMAINDER after the title cut, followed by the
     *    remaining sentences (vc88 CHANGE 23(iii): the body
     *    used to carry the FULL first sentence, so the title
     *    repeated as the body's opening line on screen) —
     *    title and body together carry every word exactly
     *    once: nothing lost, nothing repeated, nothing
     *    invented.
     */
    fun thinkingSegments(text: String): List<Pair<String, String>> {
        val normalized = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return emptyList()
        val sentences = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < normalized.length) {
            val c = normalized[i]
            if ((c == '.' || c == '!' || c == '?') && i + 1 < normalized.length && normalized[i + 1] == ' ') {
                sentences.add(normalized.substring(start, i + 1))
                start = i + 2
                i = start
            } else {
                i++
            }
        }
        if (start < normalized.length) {
            sentences.add(normalized.substring(start))
        }
        if (sentences.isEmpty()) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (segment in sentences.chunked(3)) {
            val first = segment[0]
            if (first.length <= 80) {
                out.add(first to segment.drop(1).joinToString(" "))
            } else {
                var titleLen = -1
                var b = 80
                while (b >= 1) {
                    if (b < first.length && first[b] == ' ') {
                        titleLen = b
                        break
                    }
                    b--
                }
                val title = if (titleLen >= 1) first.substring(0, titleLen) else first.substring(0, 80)
                // vc88 CHANGE 23(iii): the body is the first
                // sentence's remainder after the title cut —
                // never the whole sentence again (that was the
                // on-screen duplication: the bold title line,
                // then the same sentence as the body).
                val remainder = first.substring(title.length).trimStart()
                val bodyParts = ArrayList<String>()
                if (remainder.isNotEmpty()) bodyParts.add(remainder)
                bodyParts.addAll(segment.drop(1))
                out.add(title to bodyParts.joinToString(" "))
            }
        }
        return out
    }

    /**
     * vc90 CHANGE 10 (owner order 2026-11-18 21:38–21:40 EST —
     * "Make it like a type writer", then "Build that" on the
     * preview): the TYPEWRITER reveal for the thinking box. Her
     * thinking is REGULAR plain text now (the vc75 segmented
     * spine form is superseded for the box body), and it types
     * out character by character as she thinks. Pure seam —
     * the renderer (NovaStepsView.thinkingOpen) feeds it the
     * episode's full current words and the elapsed time since
     * the episode opened (its persisted ts); fixtures share
     * the same functions. Pace: [THINKING_TYPEWRITER_CHAR_MS]
     * per character, with the whole reveal capped at
     * [THINKING_TYPEWRITER_CAP_MS] (the pace compresses for
     * long texts, the same discipline as the vc88 answer
     * reveal's cap) so a long thought still lands promptly.
     * The prefix is monotonic in elapsed time, is always a
     * literal prefix of the text, and equals the full text at
     * and past the duration. An episode with no ts (0) reads
     * as fully revealed — settled/legacy records never type.
     */
    const val THINKING_TYPEWRITER_CHAR_MS: Long = 10L
    const val THINKING_TYPEWRITER_CAP_MS: Long = 6_000L

    fun thinkingRevealDurationMs(text: String): Long {
        if (text.isEmpty()) return 0L
        val raw = text.length * THINKING_TYPEWRITER_CHAR_MS
        return if (raw < THINKING_TYPEWRITER_CAP_MS) raw else THINKING_TYPEWRITER_CAP_MS
    }

    fun thinkingRevealPrefix(text: String, elapsedMs: Long): String {
        if (text.isEmpty()) return ""
        if (elapsedMs <= 0L) return ""
        val dur = thinkingRevealDurationMs(text)
        if (dur <= 0L || elapsedMs >= dur) return text
        val chars = (text.length.toLong() * elapsedMs / dur).toInt()
        return text.substring(0, chars.coerceIn(0, text.length))
    }

    // ---------- vc105 pure seams: header phrase, fade phases, end sequence ----------
    // The amended steps form (owner, 2026-11-19 19:00-19:10 EST).
    // These seams live in the MODEL (NovaSteps), not the view:
    // they are pure functions of the episode JSON + an explicit
    // clock, shared by the renderer (NovaStepsView / the face)
    // and the fixtures. The view owns no fade or phrase logic.

    /** Preview of record: the beat a settled step rests at full strength before fading. */
    const val STEP_FADE_HOLD_MS: Long = 450L

    /** Preview of record: every fade (step, bar, thinking) runs 800 ms. */
    const val FADE_MS: Long = 800L

    /**
     * One step's fade phase from (state, settledTs, now):
     * "VISIBLE" | "HOLD" | "FADING" | "GONE". The unsettled
     * guarantee is structural: a running step is VISIBLE for
     * ANY timestamps, and an unstamped settled step is
     * VISIBLE (the live first-seen net / CLEAN mode govern
     * it) — a step can only fade off a real settle stamp.
     */
    fun stepFadePhase(state: String, settledTs: Long, nowMs: Long): String = when {
        state == "running" -> "VISIBLE"
        settledTs <= 0L -> "VISIBLE"
        nowMs < settledTs + STEP_FADE_HOLD_MS -> "HOLD"
        nowMs < settledTs + STEP_FADE_HOLD_MS + FADE_MS -> "FADING"
        else -> "GONE"
    }

    /**
     * Fade progress 0f..1f over the FADE_MS window starting
     * at [fadeStartMs], cosine ease-in-out (the seam's
     * approximation of the preview's CSS ease; endpoints and
     * monotonicity are the pinned properties).
     */
    fun fadeProgress(fadeStartMs: Long, nowMs: Long): Float {
        if (nowMs <= fadeStartMs) return 0f
        if (nowMs >= fadeStartMs + FADE_MS) return 1f
        val t = (nowMs - fadeStartMs).toDouble() / FADE_MS.toDouble()
        return ((1.0 - kotlin.math.cos(Math.PI * t)) / 2.0).toFloat()
    }

    /** A step JSON's doing phrase, read through the same "null" guard as its tell. */
    fun stepDoing(s: JSONObject): String = cleanStepText(s.optString("doing"))

    /**
     * The header's step over RENDERABLE steps (the caller
     * filters through the render gate first): the last
     * running step, else the last step — the header keeps
     * the previous deed across gaps and at rest.
     */
    fun headerStepFor(steps: List<JSONObject>): JSONObject? =
        steps.lastOrNull { it.optString("state") == "running" } ?: steps.lastOrNull()

    /**
     * The ONE step the live zone builds, over RENDERABLE
     * steps (the caller filters through the render gate
     * first, same contract as [headerStepFor]): the index
     * of the last running step; else the index of the last
     * step whose [stepFadePhase] is not GONE; else -1. It
     * is the one step the live zone builds; the header names
     * the same step ([headerStepFor]), so header and zone
     * cannot disagree on sequential settles.
     */
    fun liveStepIndex(steps: List<JSONObject>, nowMs: Long): Int {
        val running = steps.indexOfLast { it.optString("state") == "running" }
        if (running >= 0) return running
        return steps.indexOfLast {
            stepFadePhase(it.optString("state"), it.optLong("settledTs"), nowMs) != "GONE"
        }
    }

    /**
     * The steps header's phrase (vc105 change 1 — the header
     * names exactly what she is doing; it never says
     * "Working"). Fallback chain for the header step:
     * doing -> title -> banned-word guard -> the step kind's
     * DOING-WORD ([doingWordFor]). The guard refuses both
     * "Working" (the [cleanStepTitle] blank-title fallback)
     * and the wire's "Working on your PC" fallback title on
     * this surface. "" only when there is no step at all.
     * BUILD 67: the chain's last link was the title-cased
     * TOOL NAME (NovaStepsView.toolNameFor) — the step line
     * spoke the dispatched tool's name whenever doing/title
     * failed the guard, which is the owner's "always showing
     * the agent name in the steps" report. The tool name is
     * gone from the chain; a scrubbed title carrying an
     * identity token never reaches the guard either
     * ([scrubStepTitle] at construction, re-applied here for
     * persisted records).
     */
    fun headerPhraseFor(steps: List<JSONObject>): String {
        val cur = headerStepFor(steps) ?: return ""
        stepDoing(cur).let { if (it.isNotEmpty() && !containsIdentity(it)) return it }
        val title = scrubStepTitle(cur.optString("title"))
        if (title.isNotEmpty() && title != "Working" && title != "Working on your PC") return title
        return doingWordFor(cur.optString("type"), cur.optString("icon"))
    }

    /** [headerPhraseFor] over a raw episode array: renderable steps only, in order. */
    fun headerPhraseForEpisodes(episodes: JSONArray): String {
        val steps = ArrayList<JSONObject>()
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "step") continue
            val type = e.optString("type")
            if (type == "brain" || type == "model") continue
            steps.add(e)
        }
        return headerPhraseFor(steps)
    }


    /** The end sequence's three anchor instants (ms wall clock) for one block. */
    data class BlockSequence(val lastStepGoneAt: Long, val barGoneAt: Long, val thinkingGoneAt: Long)

    /**
     * The block's end-sequence anchors, purely over the
     * episode JSON + the message's runSettledTs:
     *  - lastStepGoneAt = max over renderable settled steps
     *    of (settledTs + HOLD + FADE); [runSettledTs] when
     *    the block has no stamped settled step;
     *  - barGoneAt = lastStepGoneAt when the block changed
     *    no files, else lastStepGoneAt + FADE_MS;
     *  - thinkingGoneAt = barGoneAt + FADE_MS when a
     *    word-carrying thinking episode exists, else
     *    barGoneAt.
     * Legacy records (no stamps, runSettledTs == 0) read as
     * already complete: all anchors 0, so no historical
     * record ever replays an animation.
     */
    fun blockSequence(episodes: JSONArray, runSettledTs: Long): BlockSequence {
        var lastGone = 0L
        var files = 0
        val seenTargets = HashSet<String>()
        var hasThinking = false
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            when (e.optString("kind")) {
                "step" -> {
                    val type = e.optString("type")
                    if (type != "brain" && type != "model" &&
                        e.optString("state") != "running" && e.optLong("settledTs") > 0L
                    ) {
                        val gone = e.optLong("settledTs") + STEP_FADE_HOLD_MS + FADE_MS
                        if (gone > lastGone) lastGone = gone
                    }
                    if (e.has("adds") || e.has("dels")) {
                        val key = cleanStepText(e.optString("target"))
                        if (key.isEmpty() || seenTargets.add(key)) files++
                    }
                }
                "thinking" -> if (thinkingTextCounts(e.optString("text"))) hasThinking = true
            }
        }
        if (lastGone == 0L && runSettledTs <= 0L) return BlockSequence(0L, 0L, 0L)
        val lastStepGoneAt = if (lastGone > 0L) lastGone else runSettledTs
        val barGoneAt = if (files == 0) lastStepGoneAt else lastStepGoneAt + FADE_MS
        val thinkingGoneAt = if (hasThinking) barGoneAt + FADE_MS else barGoneAt
        return BlockSequence(lastStepGoneAt, barGoneAt, thinkingGoneAt)
    }

    /**
     * The folded Thinking tab's phase at run end: "TAB" at
     * full strength until [barGoneAt], "FADING" over the
     * next FADE_MS, then "GONE".
     */
    fun thinkingFadePhase(nowMs: Long, barGoneAt: Long): String = when {
        nowMs < barGoneAt -> "TAB"
        nowMs < barGoneAt + FADE_MS -> "FADING"
        else -> "GONE"
    }

    /**
     * The per-block door state machine (vc105 change 4):
     * "LIVE" | "LIVE_ORPHAN" | "RECORD" | "TRANSITIONAL" |
     * "CLEAN". TRANSITIONAL -> CLEAN is clock-derived from
     * the persisted anchors, never stored; RECORD is
     * reachable from CLEAN (and from TRANSITIONAL once the
     * sequence ends), and closing always lands on CLEAN.
     * Precedence (owner amendment 2026-11-19 23:26 EST —
     * folded is the resting state; the fold at sequence end
     * is unconditional): LIVE / LIVE_ORPHAN first, then
     * TRANSITIONAL, then RECORD, else CLEAN — for a settled
     * block with runSettledTs > 0 and a live anchor
     * (thinkingGoneAt > 0) the mode is TRANSITIONAL while
     * nowMs < thinkingGoneAt even when recordOpen is true,
     * so a tap during the end sequence does not freeze the
     * block open. The TRANSITIONAL leg also requires a real
     * anchor (thinkingGoneAt > 0 — folded in at the vc105
     * reconciliation from the renderer's copy: an
     * anchor-less block lands CLEAN at every clock, which
     * is §2.5's intent; no sequence [blockSequence] can
     * produce has runSettledTs > 0 with a zero anchor, so the
     * guard changes nothing on real records). Legacy
     * anchorless blocks (thinkingGoneAt == 0) therefore keep
     * their RECORD behaviour exactly as before.
     */
    fun blockMode(
        live: Boolean, settled: Boolean, recordOpen: Boolean,
        runSettledTs: Long, thinkingGoneAt: Long, nowMs: Long
    ): String = when {
        !settled && live -> "LIVE"
        !settled -> "LIVE_ORPHAN"
        runSettledTs > 0L && thinkingGoneAt > 0L && nowMs < thinkingGoneAt -> "TRANSITIONAL"
        recordOpen -> "RECORD"
        else -> "CLEAN"
    }

    /**
     * The fade ticker's drive condition over one block:
     * true while any renderable step is in its HOLD/FADING
     * window or the bar/thinking tail sequence is still
     * playing; false in RECORD and CLEAN, before any settle,
     * and at/after thinkingGoneAt. An open record never
     * drives the ticker in RECORD/CLEAN/LIVE — but a settled
     * block whose end sequence is still playing
     * (TRANSITIONAL) does drive it even while open, so the
     * unconditional fold at sequence end still plays under
     * a tap (owner amendment 2026-11-19 23:26 EST).
     *
     * vc105 reconciliation: the renderer's copy carried two
     * extra inputs — [live] / [settled] — feeding a
     * [blockMode] gate (RECORD/CLEAN never drive the ticker)
     * and a settled tail leg (a settled block's sequence is
     * pending from its settle until thinkingGoneAt, ahead of
     * the last step's gone instant). Both are folded in here
     * as trailing defaulted parameters: the original
     * four-argument shape (live = true, settled = false)
     * reads LIVE through the gate and keeps this seam's
     * original tail leg (nowMs >= lastStepGoneAt), so every
     * existing caller keeps its exact behaviour; the
     * renderer passes live/settled explicitly. The step loop
     * is also gated to renderable steps (type not brain /
     * model — the same gate [blockSequence] and
     * [headerPhraseForEpisodes] apply): a step that never
     * renders has no fade to repaint.
     */
    fun fadePending(
        episodes: JSONArray, runSettledTs: Long, recordOpen: Boolean, nowMs: Long,
        live: Boolean = true, settled: Boolean = false
    ): Boolean {
        val seq = blockSequence(episodes, runSettledTs)
        val mode = blockMode(live, settled, recordOpen, runSettledTs, seq.thinkingGoneAt, nowMs)
        if (recordOpen && mode != "TRANSITIONAL") return false
        if (mode == "RECORD" || mode == "CLEAN") return false
        for (i in 0 until episodes.length()) {
            val e = episodes.optJSONObject(i) ?: continue
            if (e.optString("kind") != "step") continue
            val type = e.optString("type")
            if (type == "brain" || type == "model") continue
            val phase = stepFadePhase(e.optString("state"), e.optLong("settledTs"), nowMs)
            if (phase == "HOLD" || phase == "FADING") return true
        }
        if (runSettledTs > 0L && nowMs < seq.thinkingGoneAt &&
            (settled || nowMs >= seq.lastStepGoneAt)
        ) return true
        return false
    }

    /**
     * The full live stream in order (steps + any open thinking episode at its position).
     * vc111 (E3): this stays the WHOLE live list in this build —
     * the per-owner partition lands on [steps] / the snapshot
     * and drain doors; partitioning the rendered live stream
     * by owner is the NovaChat/UI wiring's next step (see the
     * B2 report's census for the renderChat call sites).
     */
    fun liveEpisodes(): JSONArray {
        val arr = JSONArray()
        for (e in live) arr.put(e.toJson())
        return arr
    }

    /** The live files-changed tally over the running steps (tweak 11).
     *  vc93 A2-9: deduped by cleaned target — repeated edits
     *  to one file count as ONE file, with adds/dels summed
     *  across that file's steps; a step with an empty target
     *  counts once each, as before. Mirrors
     *  NovaStepsView.filesSummaryFor. */
    fun liveFilesSummary(): Triple<Int, Int, Int> {
        var files = 0
        var adds = 0
        var dels = 0
        val seen = HashSet<String>()
        for (s in allSteps()) {
            if (s.adds != null || s.dels != null) {
                val key = cleanStepText(s.target)
                if (key.isEmpty() || seen.add(key)) files++
                adds += s.adds ?: 0
                dels += s.dels ?: 0
            }
        }
        return Triple(files, adds, dels)
    }

    /** vc218 §DIFF-BAR-CLEAR: the files pill's count — the
     *  same summary over the UI read ([steps]: the active
     *  owner's steps + wire-owned), NOT the whole live list.
     *  The whole-list read let any residue — another owner's
     *  undrained steps, a background job's edits — hold the
     *  composer's files-changed pill up after the turn it
     *  belonged to had settled (owner device report,
     *  2026-12-02 07:40 EST: the line "stays on screen after
     *  the job ends"). The pill is a TURN-scoped display: it
     *  counts the live turn's files, and when that turn's
     *  steps drain at its settle the count is zero in the
     *  same breath. [liveFilesSummary] stands untouched for
     *  any whole-list reader; the pill is its only caller
     *  today and reads this scoped twin now. */
    fun uiFilesSummary(): Triple<Int, Int, Int> {
        var files = 0
        var adds = 0
        var dels = 0
        val seen = HashSet<String>()
        for (s in steps()) {
            if (s.adds != null || s.dels != null) {
                val key = cleanStepText(s.target)
                if (key.isEmpty() || seen.add(key)) files++
                adds += s.adds ?: 0
                dels += s.dels ?: 0
            }
        }
        return Triple(files, adds, dels)
    }

    /** vc218 §SHOW-USAGE: the named subsystem that executes a
     *  tool, keyed on the tool runner's own record (the call's
     *  registered name — NovaChat.executeTool's dispatch is the
     *  truth this mirrors: phone_hands runs in NovaPhoneHands,
     *  browser_job's deeds are NovaBrowserJob driving
     *  NovaAgentBrowser, the shell tools run in her Linux).
     *  Every other tool returns "" — its steps carry no
     *  subsystem name, because none stands behind them as a
     *  named subsystem; the display never invents one. */
    fun subsystemForTool(tool: String): String = when (tool) {
        "phone_hands" -> "NovaPhoneHands"
        "browser_job" -> "NovaAgentBrowser"
        "bash", "shell", "exec", "linuxRunCommand" -> "NovaLinux"
        else -> ""
    }

    /** vc218 §SHOW-USAGE: stamp [via] onto the live steps one
     *  tool call emitted (they carry its call id from
     *  beginToolCall). Only blank vias are stamped — a step
     *  that already names its machinery keeps its own record.
     *  Returns how many steps were stamped. */
    fun stampViaForCall(toolCallId: String, via: String): Int {
        if (toolCallId.isEmpty() || via.isEmpty()) return 0
        var n = 0
        for (s in allSteps()) {
            if (s.toolCallId == toolCallId && s.via.isEmpty()) {
                s.via = via
                n++
            }
        }
        if (n > 0) onLiveChanged?.invoke()
        return n
    }

    /** vc218 §DIFF-BAR-CLEAR: the pill's show decision, pure —
     *  it stands ONLY while a turn is live (hers busy, or a
     *  remote stream active) AND the live turn's count is
     *  non-zero. At settle both halves fall: the gate closes
     *  with the turn, and the drained count reads zero. */
    fun filesPillShows(busy: Boolean, remoteActive: Boolean, summary: Triple<Int, Int, Int>): Boolean =
        (busy || remoteActive) && summary.first > 0

    fun anyRunning(): Boolean = allSteps().any { it.state == "running" }
}
