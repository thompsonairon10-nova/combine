package com.nova.agent

import org.json.JSONObject

/**
 * NovaStepEngine — the STEP ENGINE (step-list lane, 2026-11-29;
 * owner redirect 06:46 EST: "Give her a engine for it").
 *
 * THE DEFECT IT CLOSES. Step emission used to be voluntary per
 * dispatch branch: inside NovaChat.executeTool's sixty-branch
 * dispatch, a branch that remembered to emit wore a step and a
 * branch that didn't left the action invisible — so the pill's
 * line and any list built on the feed could only ever show the
 * actions whose authors happened to speak. Nothing in the loop
 * guaranteed a step per action.
 *
 * THE ENGINE. Every tool dispatch in a turn routes through the
 * one funnel (NovaChat.executeToolStepped — the turn loop's
 * rounds, its reaction calls and the roster worker door alike),
 * and the funnel closes every call here:
 *
 *  - ADOPTED: a step the branch itself authored for the call
 *    (joined by the vc108 tool-call id the funnel's holder
 *    stamps at emission) stands as the call's step, in the
 *    branch's own words — the engine never duplicates it and
 *    never rewrites it.
 *  - EMITTED: a call no branch stepped gains the engine's own
 *    step, appended to the turn's record in emission order,
 *    named in her doing-words for the action's family
 *    ([doingFor] — NovaSteps' own doing-word seam, the same
 *    words the pill speaks) and settled from how the call
 *    ended: failed when the dispatch threw or a loop door
 *    refused the call at the funnel head (the refusal is
 *    re-derived from the loop's own pure refusal seams, the
 *    same ones the funnel head consulted), done otherwise.
 *
 * THE RECORD. A turn's record is its episodes in NovaSteps'
 * live ledger (NovaSteps.episodes — the read pair built with
 * this engine): every step she took and her thinking episodes
 * at their positions, in order, nothing folded, nothing
 * capped, held for the turn's whole life — it outlives the
 * pill's 5-second hold by construction, because the pill's own
 * feeders read the same ledger. The pill reads the record's
 * latest step through its shipped feeders (form untouched);
 * the step list reads the whole record through [rows]. One
 * source: no step stands in the list that the engine did not
 * emit or adopt from a real action, and no action she takes
 * goes unstepped.
 *
 * HER WORDS. A row carries the step's words IN FULL (owner,
 * 06:45 EST): a step's own sentence first (its tell — her one
 * plain sentence for the step, wired at the emit sites), then
 * its settled detail (a failure's honest wording rides there),
 * and only when a step carries neither does the row fall back
 * to the step's doing phrase — for an engine-emitted step that
 * phrase IS its whole words; nothing fuller exists in the
 * machinery and nothing is invented for show. A thinking row
 * carries the episode's thinking text whole (through the
 * standing identity scrub every thinking surface applies),
 * or the phase word "Thinking" while no words stand yet.
 */
object NovaStepEngine {

    /**
     * Close one dispatched call (see the class head): returns
     * "adopted" when a branch-authored step already stands for
     * the call, "emitted" when the engine appended its own,
     * "error" when the close itself failed — the funnel
     * ignores the word (a step-engine failure never breaks her
     * turn), the fixture asserts on it. Never throws.
     */
    fun closeCall(ctx: NovaTurnContext, call: NovaBrains.ToolCall, threw: Boolean, out: String = ""): String {
        return try {
            // A repeated web query was refused before any request
            // ran. Its first refusal already authored one explicit
            // step; later identical retries stay invisible rather
            // than becoming duplicate synthetic work rows.
            if ((NovaLoop.isRepeatedSearchRefusal(out) ||
                    NovaLoop.isRepeatedFetchRefusal(out)) &&
                NovaSteps.steps(ctx.turnId).none { it.toolCallId == call.id }
            ) return "repeated-search-skipped"
            val mine = NovaSteps.steps(ctx.turnId).filter { it.toolCallId == call.id }
            val failed = threw ||
                NovaLoop.sendRefusalFor(ctx.sendClass, call.name) != null ||
                NovaLoop.doorRefusalFor(ctx.loopDoorClosed, call.name) != null
            val stashedPayload = try { NovaStepPayload.consumeStepPayload() } catch (e: Exception) { null }
            // vc238 §DEEP-PARTS (build 146 — owner, 2026-12-07):
            // the step's TARGET, stamped at this shared seam
            // from the call's own arguments — the path, url,
            // query or title field the tool itself defines —
            // so the record names what the call acted on even
            // where the branch that ran it stamped none.
            // Blanks-only, like every seam fill: a target the
            // branch stamped stands untouched. The call named
            // its target whether it landed or failed, so the
            // stamp is not gated on the outcome.
            val argTarget = argTargetOf(call.argsJson)
            if (mine.isNotEmpty()) {
                // vc216 §STEPS-INFORMATION: an adopted branch
                // step gets BLANKS-ONLY fill from the result —
                // a field the branch filled is never
                // overwritten; failures/refusals derive
                // nothing (their lines stand as settled).
                for (st in mine) {
                    try {
                        if (argTarget.isNotEmpty() && st.target.isEmpty()) st.target = argTarget
                    } catch (e: Exception) { }
                }
                if (!failed) {
                    for (st in mine) {
                        try {
                            if (stashedPayload != null) NovaStepPayload.fillStep(st, stashedPayload, blanksOnly = true)
                            if (out.isNotEmpty()) NovaStepPayload.fillStep(st, NovaStepPayload.deriveGeneric(out), blanksOnly = true)
                            // vc238 §DEEP-PARTS: the settle's
                            // findings line — where the payload
                            // fills above left it blank, the
                            // output's own first substance line,
                            // clipped the way the payload seam
                            // clips it, stands as the step's
                            // result line in its dropdown.
                            if (st.found.isEmpty() && out.isNotEmpty()) {
                                val f = NovaStepPayload.foundOf(out)
                                if (f.isNotEmpty()) NovaStepPayload.fillFound(st, f)
                            }
                        } catch (e: Exception) { }
                    }
                }
                return "adopted"
            }
            val icon = iconFor(call.name)
            val doing = doingFor(call.name)
            val step = NovaSteps.emitOwned(
                ctx.turnId, "tool", icon, doing,
                doing = doing, toolCallId = call.id
            )
            if (argTarget.isNotEmpty() && step.target.isEmpty()) {
                try { step.target = argTarget } catch (e: Exception) { }
            }
            if (failed) {
                step.fail()
            } else {
                step.done()
                // vc216 §STEPS-INFORMATION: an engine-emitted
                // step gains the generic payload from its
                // result (§1.4) — the floor under every family.
                try {
                    if (stashedPayload != null) NovaStepPayload.fillStep(step, stashedPayload)
                    if (out.isNotEmpty()) NovaStepPayload.fillStep(step, NovaStepPayload.deriveGeneric(out), blanksOnly = true)
                    // vc238 §DEEP-PARTS: the same settle
                    // findings net as the adopted path.
                    if (step.found.isEmpty() && out.isNotEmpty()) {
                        val f = NovaStepPayload.foundOf(out)
                        if (f.isNotEmpty()) NovaStepPayload.fillFound(step, f)
                    }
                } catch (e: Exception) { }
            }
            "emitted"
        } catch (e: Exception) {
            "error"
        }
    }

    /** vc238 §DEEP-PARTS: the target a tool call names in
     *  its own arguments — the first non-blank string among
     *  the fields the tools themselves define for what they
     *  act on (path, then url, then query, then title).
     *  Only a string the call actually carries stamps;
     *  a missing, blank or non-string field names nothing
     *  and nothing is inferred from the tool's name. */
    private fun argTargetOf(argsJson: String): String {
        val a = try { JSONObject(argsJson) } catch (e: Exception) { return "" }
        for (k in listOf("path", "url", "query", "title", "command")) { // spec clone §4.2: command stamped last, blanks-only (owner-ordered 2026-12-15)
            val raw = try { a.opt(k) } catch (e: Exception) { null }
            if (raw is String && raw.isNotBlank()) return raw.trim()
        }
        return ""
    }

    /**
     * The icon family a tool name belongs to — the last-resort
     * naming for a call no branch stepped, keyed on the same
     * families NovaSteps.doingWordFor and NovaStepsView's icon
     * map already speak. A name outside every family wears the
     * generic tool icon.
     */
    fun iconFor(toolName: String): String = when (toolName) {
        "web_search" -> "search"
        "web_fetch" -> "fetch"
        "device_files", "dropbox" -> "folder"
        "download_file", "nova_update" -> "download"
        "build_project" -> "build"
        "generate_image" -> "image"
        "device_calendar", "nova_calendar" -> "calendar"
        "nova_tabs", "book", "skill_shelf" -> "book"
        "email_list", "email_read", "email_search", "email_send",
        "email_draft", "email_reply", "messenger", "sms" -> "mail"
        "call_phone" -> "call"
        "contacts", "notifications", "spotify" -> "phone"
        "phone_hands" -> "tap"
        "self_view" -> "eye"
        "self_drive", "phone_batch" -> "automation"
        "self_maintain", "phone_settings" -> "wrench"
        "bash", "cli_hub" -> "terminal"
        "edit_chat_message", "rewrite_doc" -> "edit"
        "github" -> "code"
        "plaid" -> "file"
        "apps" -> "apps"
        "browser_job", "facebook", "instagram" -> "web"
        "link", "snaga_bridge" -> "link"
        "speak" -> "voicenote"
        "zoom" -> "video"
        else -> "tool"
    }

    /** Her doing-words for a tool name: the doing-word seam's
     *  word for the name's family — the same phrase the pill
     *  would speak for a step of that kind. */
    fun doingFor(toolName: String): String =
        NovaSteps.doingWordFor("tool", iconFor(toolName))

    /** One turn's whole record, in order (see the class head). */
    fun record(ownerKey: String): List<NovaSteps.Episode> = NovaSteps.episodes(ownerKey)

    /** The face's record — the visible chat's turns, scoped
     *  exactly as the pill's own UI read scopes them. */
    fun faceRecord(): List<NovaSteps.Episode> = NovaSteps.episodes()

    /** One row of the step list: a record episode wearing its
     *  display words. [phrase] is the step's pill phrase
     *  through NovaUnderLogo's own chain — carried so the list
     *  and the pill can be proven never to disagree; [words]
     *  is what the row SHOWS (her words in full, see the class
     *  head). [current] marks the step she is on. */
    data class Row(
        val id: String,
        val kind: String,
        val phrase: String,
        val words: String,
        val icon: String,
        val state: String,
        val current: Boolean,
        /** vc216 §STEPS-INFORMATION: the step's findings
         *  line, carried from its record ("" when none). */
        val found: String = ""
    )

    /**
     * Project a record into the step list's rows — pure, in
     * record order, EVERY episode a row: nothing truncated,
     * nothing folded, no cap (owner, 06:44 EST: "Expand it to
     * you cant no more"). A long turn's list scrolls; every
     * step is there to be seen.
     */
    fun rows(episodes: List<NovaSteps.Episode>): List<Row> = episodes.map { ep ->
        when (ep) {
            is NovaSteps.Step -> {
                val phrase = NovaUnderLogo.lineFor(ep.doing, ep.title, ep.type, ep.icon)
                val words = when {
                    ep.tell.isNotBlank() -> ep.tell
                    ep.detail.isNotBlank() -> ep.detail
                    phrase.isNotEmpty() -> phrase
                    else -> NovaSteps.doingWordFor(ep.type, ep.icon)
                }
                Row(
                    id = ep.id,
                    kind = "step",
                    phrase = phrase,
                    words = words,
                    icon = NovaStepsView.stepIconResFor(ep.type, ep.icon) ?: "",
                    state = ep.state,
                    current = ep.state == "running",
                    found = ep.found
                )
            }
            is NovaSteps.Thinking -> {
                val text = NovaSteps.scrubIdentityInText(ep.text).trim()
                Row(
                    id = ep.id,
                    kind = "thinking",
                    phrase = NovaUnderLogo.thinkingLineFor(),
                    words = if (text.isNotEmpty()) text else NovaUnderLogo.thinkingLineFor(),
                    icon = "",
                    state = if (ep.open) "running" else "done",
                    current = ep.open
                )
            }
        }
    }
}
