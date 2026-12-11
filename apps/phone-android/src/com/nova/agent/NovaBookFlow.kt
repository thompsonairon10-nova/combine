package com.nova.agent

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Calendar

/**
 * NovaBookFlow — the Book's setup and add-a-customer
 * machines, run in chat (the AgentMail door's pattern: a
 * door holding phase state, rendering step rows on a card,
 * phases advanced by card taps and by chat answers alike).
 *
 * State lives in the store as `bookFlow`
 * {kind, step, draft, chatId, parked} — the job-card
 * registry precedent — so a flow survives chat switches:
 * leaving mid-flow and returning RESUMES at the draft's
 * step, never restarts. One question at a time; every
 * answer is a store write to the draft the moment it
 * lands. A skipped question is re-asked once, then the
 * flow parks (the draft stands) — a value is never
 * invented to keep a flow moving.
 *
 * Answers reach the flow ON ITS CARD (vc138, owner
 * ruling 2026-11-21: her flows drive step to step with
 * cards, as her chat's own cards do): card taps and the
 * card's own field call [handleAnswer] directly (the
 * AgentMail card precedent). A typed chat message is
 * NEVER consumed as a flow answer — [tryHandle], the
 * door hook in NovaChat.localRoute → NovaChatDoors,
 * claims only the flow's cancel family and releases it;
 * every other message falls through untouched, before
 * any draft write, so an instruction sent mid-flow
 * routes onward and runs as itself. (Before vc138 the
 * hook consumed every message in any chat as the answer
 * — the defect the owner's 2026-11-21 screenshot proved:
 * "Turn off Bluetooth" stored as a company, then as a
 * deal title.) Adding and editing also live in the Book
 * tab's form (NovaBookForm), which fills the same draft
 * shape and finishes through this object's own finish
 * (the formDuplicate / formCreate / formMerge / formEdit
 * entries) — one machine, two drivers, no second logic.
 */
object NovaBookFlow {

    /** The rider key on a book flow card message. */
    const val RIDER_KEY: String = "bookFlowCard"

    /** The pending-registry id for the live flow card. */
    const val FLOW_PENDING_ID: String = "book-flow"

    /** The usual four stages, offered at setup — an offer,
     *  never a constant imposed on the book. */
    val USUAL_STAGES: List<String> = listOf("New", "Quoted", "Booked", "Done")

    // Step names (the design's state names, verbatim).
    const val ASK_NAME = "ASK_NAME"
    const val ASK_SELLS = "ASK_SELLS"
    const val ASK_STAGES = "ASK_STAGES"
    const val ASK_STAGE_NAMES = "ASK_STAGE_NAMES"
    const val ASK_CONTACTS = "ASK_CONTACTS"
    const val PULL = "PULL"
    const val SHORTLIST = "SHORTLIST"
    const val ASK_WHO = "ASK_WHO"
    const val ASK_COMPANY = "ASK_COMPANY"
    const val ASK_DEAL = "ASK_DEAL"
    const val ASK_STAGE = "ASK_STAGE"
    const val ASK_AMOUNT = "ASK_AMOUNT"
    const val ASK_NEXT = "ASK_NEXT"
    const val CONFIRM = "CONFIRM"

    /** The steps whose answer is a free value: on the card
     *  they carry a field (vc138 card-driven road) — the
     *  value is typed ON the card, never harvested from a
     *  chat message. */
    private val CARD_FIELD_STEPS: Set<String> = setOf(
        ASK_NAME, ASK_SELLS, ASK_STAGE_NAMES, SHORTLIST,
        ASK_WHO, ASK_COMPANY, ASK_DEAL, ASK_AMOUNT, ASK_NEXT
    )
    const val DUP_DECIDE = "DUP_DECIDE"
    const val DONE = "DONE"

    // ---------- contacts pull seam (Gate 2) ----------

    /** One pull candidate: a name, its real numbers from
     *  the address book, and the contact's row id when the
     *  read carries one (the shipped bridge text protocol
     *  carries none, so the default read leaves it ""). */
    data class Candidate(val name: String, val numbers: List<String>, val contactId: String)

    /** The pull's outcome: the candidates, or the refusal
     *  in the bridge's own BLOCKED wording. */
    sealed class PullOutcome {
        data class Ok(val candidates: List<Candidate>) : PullOutcome()
        data class Blocked(val reasonText: String) : PullOutcome()
    }

    /**
     * Gate 2's injectable seam. The default performs the
     * shipped bridge contacts read exactly as
     * NovaPhoneTools.runContactsTool's "list" leg does
     * (NovaBridge.listContacts over the bridge host); the
     * bridge's own BLOCKED wording becomes the Blocked
     * reason verbatim. Gate 1 is conversational and lives
     * in the machine: this reader is invoked ONLY after
     * his ASK_CONTACTS yes, and the shortlist it feeds is
     * confirmed by him before anyone becomes a customer —
     * with Gate 1 answered "no" the reader is never
     * invoked at all.
     */
    var contactsReader: () -> PullOutcome = { defaultContactsRead() }

    private fun defaultContactsRead(): PullOutcome {
        val b = try {
            NovaBridgeHost.bridge
        } catch (e: Exception) {
            null
        } ?: return PullOutcome.Blocked("BLOCKED: the phone bridge is not ready, so no contacts were read.")
        val r = try {
            b.listContacts(100)
        } catch (e: Exception) {
            return PullOutcome.Blocked("BLOCKED: Reading contacts failed: ${e.message}")
        }
        return parseContactsResult(r)
    }

    /**
     * Parse the bridge's list protocol ("OK: ..." with
     * "Name — number (Type)" lines, "NOTFOUND: ..." for an
     * empty book, "BLOCKED: ..." for a refused read) into a
     * pull outcome. A refusal is never dressed as an empty
     * list. Pure.
     */
    fun parseContactsResult(raw: String): PullOutcome {
        val s = raw.trim()
        return when {
            s.startsWith("BLOCKED:") -> PullOutcome.Blocked(s)
            s.startsWith("NOTFOUND:") -> PullOutcome.Ok(emptyList())
            s.startsWith("OK:") -> {
                val byName = LinkedHashMap<String, MutableList<String>>()
                for (line in s.lines().drop(1)) {
                    val l = line.trim()
                    if (!l.contains(" — ")) continue
                    val noType = if (l.lastIndexOf(" (") > 0) l.substring(0, l.lastIndexOf(" (")) else l
                    val parts = noType.split(" — ", limit = 2)
                    if (parts.size < 2) continue
                    val name = parts[0].trim()
                    val number = parts[1].trim()
                    if (name.isEmpty() || number.isEmpty()) continue
                    val list = byName.getOrPut(name) { mutableListOf() }
                    if (number !in list) list.add(number)
                }
                PullOutcome.Ok(byName.map { (name, numbers) -> Candidate(name, numbers, "") })
            }
            else -> PullOutcome.Blocked(s.ifEmpty { "BLOCKED: Reading contacts failed." })
        }
    }

    // ---------- flow state (the store is the truth) ----------

    private fun flow(): JSONObject? = try {
        NovaStore.root().optJSONObject("bookFlow")?.takeIf { it.optString("kind", "").isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    fun isActive(): Boolean {
        val f = flow() ?: return false
        return !f.optBoolean("parked", false)
    }

    fun currentKind(): String = flow()?.optString("kind", "") ?: ""

    fun currentStep(): String = flow()?.optString("step", "") ?: ""

    private fun draft(f: JSONObject): JSONObject =
        f.optJSONObject("draft") ?: JSONObject().also { f.put("draft", it) }

    private fun save(f: JSONObject) {
        NovaStore.saveNow()
        syncPending()
    }

    private fun clearFlow() {
        try {
            NovaStore.root().remove("bookFlow")
            NovaStore.saveNow()
        } catch (e: Exception) {
        }
        NovaPendingCards.clear(FLOW_PENDING_ID)
    }

    private fun syncPending() {
        val f = flow()
        if (f != null && !f.optBoolean("parked", false) && f.optString("step", "") != DONE) {
            val label = if (f.optString("kind") == "setup") "Book setup" else "Add a customer"
            NovaPendingCards.register(FLOW_PENDING_ID, "book", label)
        } else {
            NovaPendingCards.clear(FLOW_PENDING_ID)
        }
    }

    private fun refresh() {
        NovaChat.onTranscriptChanged?.invoke()
    }

    private fun fireBookChanged() {
        try {
            NovaBook.onBookChanged?.invoke()
        } catch (e: Exception) {
        }
    }

    /** A note into the flow's own chat (the active chat
     *  when the flow names none). */
    private fun note(text: String) {
        val chatId = flow()?.optString("chatId", "") ?: ""
        NovaBookDoor.postNoteToChat(chatId, text)
    }

    // ---------- step rows + the one question (pure over the flow) ----------

    private fun stepLabels(kind: String): List<String> =
        if (kind == "setup") listOf("Business name", "What it sells", "Stage names", "Phone contacts", "Shortlist")
        else listOf("Name", "Company", "Deal", "Stage", "Amount", "Next step", "Review", "Duplicate check")

    private fun stepIndex(kind: String, step: String): Int =
        if (kind == "setup") {
            when (step) {
                ASK_NAME -> 0
                ASK_SELLS -> 1
                ASK_STAGES, ASK_STAGE_NAMES -> 2
                ASK_CONTACTS, PULL -> 3
                SHORTLIST -> 4
                else -> 5
            }
        } else {
            when (step) {
                ASK_WHO -> 0
                ASK_COMPANY -> 1
                ASK_DEAL -> 2
                ASK_STAGE -> 3
                ASK_AMOUNT -> 4
                ASK_NEXT -> 5
                CONFIRM -> 6
                DUP_DECIDE -> 7
                else -> 8
            }
        }

    /** The card's visible steps for the live flow — each
     *  row is (label, state) with state done | live | todo,
     *  the AgentMail stepRows shape. */
    fun stepRows(): List<Pair<String, String>> {
        val f = flow() ?: return emptyList()
        val kind = f.optString("kind")
        val cur = stepIndex(kind, f.optString("step"))
        return stepLabels(kind).mapIndexed { i, label ->
            label to when {
                i < cur -> "done"
                i == cur -> "live"
                else -> "todo"
            }
        }
    }

    /**
     * The record a draft will create, as lines — the
     * review the finish shows BEFORE anything is created
     * (vc138 draft hygiene: a draft carrying answers is
     * never silently finalised from stale state). Pure
     * over the draft; shared by the chat machine's CONFIRM
     * step and the tab form's review block, so both roads
     * show the same record. Only what stands is named.
     */
    fun summaryLines(d: JSONObject): List<String> {
        val lines = mutableListOf<String>()
        lines.add(d.optString("name", "").ifEmpty { "No name yet" })
        val company = d.optString("company", "")
        if (company.isNotEmpty()) lines.add(company)
        val emails = jsonList(d.optJSONArray("emails"))
        if (emails.isNotEmpty()) lines.add("Email: ${emails.joinToString(", ")}")
        val phones = jsonList(d.optJSONArray("phones"))
        if (phones.isNotEmpty()) lines.add("Phone: ${phones.joinToString(", ")}")
        val address = d.optString("address", "")
        if (address.isNotEmpty()) lines.add("Address: $address")
        if (d.optBoolean("hasDeal", false)) {
            val stages = try { NovaBook.stages() } catch (e: Exception) { USUAL_STAGES }
            val stageName = stages.getOrNull(d.optInt("stageIdx", 0)) ?: USUAL_STAGES.getOrNull(d.optInt("stageIdx", 0)) ?: ""
            val amount = if (d.optBoolean("amountSet", false)) {
                NovaBook.formatCents(d.optLong("amountCents", 0L))
            } else {
                "no amount yet"
            }
            lines.add("Deal: ${d.optString("dealTitle", "").ifEmpty { "Untitled deal" }} — $stageName — $amount")
        } else {
            lines.add("No deal yet")
        }
        val nextText = d.optString("nextText", "")
        if (nextText.isNotEmpty()) {
            val due = if (d.has("nextDueAt")) {
                " — due ${NovaDueDate.formatDueDateDisplay(d.optLong("nextDueAt", 0L))}"
            } else {
                ""
            }
            lines.add("Next step: $nextText$due")
        }
        val notes = d.optString("notes", "")
        if (notes.isNotEmpty()) lines.add("Notes: $notes")
        return lines
    }

    /** The one question the live step asks, worded from the
     *  draft as it stands. */
    fun questionText(): String {
        val f = flow() ?: return ""
        val d = draft(f)
        return when (f.optString("step")) {
            ASK_NAME -> "What's the business called?"
            ASK_SELLS -> "What does ${d.optString("businessName", "").ifEmpty { "the business" }} sell — the short version?"
            ASK_STAGES -> "Your pipeline stages — the usual four are ${USUAL_STAGES.joinToString(" · ")}. " +
                "Say \"keep\" to take them, or say \"rename\" and I'll take new names from you."
            ASK_STAGE_NAMES -> {
                val have = d.optJSONArray("customStages")?.length() ?: 0
                "Stage ${have + 1} of 4 — what should it be called? " +
                    "Say \"keep the rest\" to fill the remaining stages with the usual names."
            }
            ASK_CONTACTS -> "Want to start the list from your phone contacts? Answer yes or no — " +
                "nothing is added without your word on the shortlist either way."
            PULL -> "Pulling your contacts…"
            SHORTLIST -> "These are the contacts I found. Answer \"all\" to add everyone, " +
                "\"these: 1, 3\" for just those numbers, or \"none\"."
            ASK_WHO -> "Who's the customer? Give me their name."
            ASK_COMPANY -> "What's their company? Say \"skip\" if there isn't one to name."
            ASK_DEAL -> "What's the deal — its title? Say \"no deal yet\" if there isn't one."
            ASK_STAGE -> {
                val stages = try { NovaBook.stages() } catch (e: Exception) { USUAL_STAGES }
                "Which stage is the deal at? ${stages.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("  ")}"
            }
            ASK_AMOUNT -> "What's it worth? Give an amount like 1200 or \$1,200 — " +
                "or say \"skip\" and the deal carries no amount yet."
            ASK_NEXT -> "What's the next step? You can add a due day — \"Call to confirm by Thursday\", " +
                "or a date like 2026-11-27. Say \"skip\" for no next step."
            CONFIRM -> "Here's what will be created:\n" + summaryLines(d).joinToString("\n")
            DUP_DECIDE -> {
                val existing = existingName(d.optString("dupExistingId", ""))
                "That looks like a record already in the book — $existing. " +
                    "Add anyway, merge into the existing record, or cancel?"
            }
            else -> ""
        }
    }

    private fun existingName(id: String): String {
        if (id.isEmpty()) return "an existing record"
        val rec = try {
            NovaBook.customerById(id)
        } catch (e: Exception) {
            null
        } ?: return "an existing record"
        val name = rec.optString("name", "").ifEmpty { "an existing record" }
        val company = rec.optString("company", "")
        return if (company.isNotEmpty()) "$name ($company)" else name
    }

    // ---------- the flow card ----------

    /** Post the flow card into the flow's chat (a note
     *  carrying the bookFlowCard rider; the card renders
     *  live from the store state, the AgentMail pattern). */
    fun postFlowCard() {
        val f = flow() ?: return
        val lead = if (f.optString("kind") == "setup") {
            "Let's set up your book — one question at a time:"
        } else {
            "Let's add a customer — one question at a time:"
        }
        NovaBookDoor.postNoteToChat(
            f.optString("chatId", ""), lead,
            JSONObject().put(RIDER_KEY, JSONObject().put("mode", "flow"))
        )
    }

    /**
     * The flow card renderer — step rows, the live question
     * and the buttons for the steps a card can answer
     * (stage chips, keep / yes / no, the duplicate decision,
     * the shortlist's all / none), plus the suggestion
     * card's mode (the batched unknown-sender card
     * NovaBookDoor posts rides this same mechanism). An old
     * card whose flow is gone renders the standing state.
     */
    fun cardView(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.background = NovaUi.flatCard(act, 16)
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        if (rider.optString("mode", "") == "suggestions") {
            wrap.addView(NovaUi.text(act, "Book — New mail", 14f, NovaTheme.chatInk(), bold = true))
            val waiting = NovaBookDoor.waitingSuggestions()
            if (waiting.isEmpty()) {
                wrap.addView(NovaUi.text(act, "No new-mail suggestions are waiting.", 12.5f, t.muted))
                return wrap
            }
            for (s in waiting) {
                val name = s.optString("fromName", "").ifEmpty { s.optString("fromAddress", "") }
                val addr = s.optString("fromAddress", "")
                val subject = s.optString("subject", "").ifEmpty { "(no subject)" }
                val line = NovaUi.text(
                    act,
                    "New mail from $name${if (addr.isNotEmpty() && addr != name) " ($addr)" else ""} — $subject",
                    12.5f, t.text
                )
                line.setPadding(0, NovaUi.dp(act, 6), 0, 0)
                wrap.addView(line)
                val messageId = s.optString("messageId", "")
                NovaScreens.actionButton(act, wrap, "Add as customer") {
                    startAddFromSuggestion(act, messageId)
                }
                NovaScreens.secondaryButton(act, wrap, "Not a customer") {
                    NovaBookDoor.dismissSuggestion(messageId)
                    refresh()
                }
            }
            return wrap
        }

        val f = flow()
        wrap.addView(
            NovaUi.text(
                act,
                if (f?.optString("kind") == "setup") "Book — Setup" else "Book — Add a customer",
                14f, NovaTheme.chatInk(), bold = true
            )
        )
        if (f == null) {
            val profile = try {
                NovaBook.profile()
            } catch (e: Exception) {
                null
            }
            val line = if (profile != null && profile.optBoolean("setupDone", false)) {
                "Setup is done — ${profile.optString("businessName", "your business")} is in the book."
            } else {
                "No book flow is running right now — say \"set up the book\" or \"add a customer\" and I'll start it here."
            }
            val v = NovaUi.text(act, line, 12.5f, t.muted)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
            return wrap
        }

        for ((label, state) in stepRows()) {
            val mark = when (state) {
                "done" -> "✓"
                "live" -> "…"
                else -> "·"
            }
            val row = NovaUi.text(
                act, "$mark $label", 12.5f,
                if (state == "done") t.muted else t.text
            )
            row.setPadding(0, NovaUi.dp(act, 3), 0, 0)
            wrap.addView(row)
        }
        if (f.optBoolean("parked", false)) {
            val v = NovaUi.text(act, "Parked — the draft stands. Say the word and I'll pick it back up at this step.", 12.5f, t.muted)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
            return wrap
        }
        val q = questionText()
        if (q.isNotEmpty()) {
            val v = NovaUi.text(act, q, 12.5f, t.text)
            v.setPadding(0, NovaUi.dp(act, 6), 0, 0)
            wrap.addView(v)
        }
        // vc138: a free-text step carries its field ON the
        // card — the value is typed here and lands through
        // the same handleAnswer the taps use; his chat
        // messages are never the answer (see the header).
        if (f.optString("step") in CARD_FIELD_STEPS) {
            val input = NovaScreens.styledInput(act)
            input.hint = "Type it here"
            input.setTextColor(t.text)
            input.setHintTextColor(t.muted)
            wrap.addView(input)
            NovaScreens.actionButton(act, wrap, "Answer") {
                handleAnswer(input.text.toString())
            }
        }
        when (f.optString("step")) {
            ASK_STAGES -> {
                NovaScreens.actionButton(act, wrap, "Keep these stages") { handleAnswer("keep") }
                NovaScreens.secondaryButton(act, wrap, "Rename them") { handleAnswer("rename") }
            }
            ASK_STAGE_NAMES -> {
                NovaScreens.secondaryButton(act, wrap, "Keep the rest") { handleAnswer("keep the rest") }
            }
            ASK_CONTACTS -> {
                NovaScreens.actionButton(act, wrap, "Yes — pull my contacts") { handleAnswer("yes") }
                NovaScreens.secondaryButton(act, wrap, "No — start empty") { handleAnswer("no") }
            }
            ASK_DEAL -> {
                NovaScreens.secondaryButton(act, wrap, "No deal yet") { handleAnswer("no deal yet") }
            }
            ASK_STAGE -> {
                val stages = try { NovaBook.stages() } catch (e: Exception) { USUAL_STAGES }
                for ((i, s) in stages.withIndex()) {
                    NovaScreens.secondaryButton(act, wrap, s) { chooseStage(i) }
                }
            }
            ASK_AMOUNT -> {
                NovaScreens.secondaryButton(act, wrap, "Skip — no amount yet") { handleAnswer("skip") }
            }
            ASK_NEXT -> {
                NovaScreens.secondaryButton(act, wrap, "Skip — no next step") { handleAnswer("skip") }
            }
            CONFIRM -> {
                NovaScreens.actionButton(act, wrap, "Create customer") { confirmCreate() }
            }
            DUP_DECIDE -> {
                NovaScreens.actionButton(act, wrap, "Merge into existing") { handleAnswer("merge") }
                NovaScreens.secondaryButton(act, wrap, "Add anyway — keep both") { handleAnswer("add anyway") }
                NovaScreens.dangerButton(act, wrap, "Cancel") { handleAnswer("cancel") }
            }
            SHORTLIST -> {
                NovaScreens.actionButton(act, wrap, "Add all") { handleAnswer("all") }
                NovaScreens.secondaryButton(act, wrap, "Add none") { handleAnswer("none") }
            }
        }
        NovaScreens.dangerButton(act, wrap, "Cancel this") { cancelFlow() }
        return wrap
    }

    // ---------- entries ----------

    /** Begin (or resume) a flow of [kind] bound to
     *  [chatId]. A live flow of the same kind resumes at
     *  its step; a flow of the other kind is stashed whole
     *  (its draft stands) and restored when its own entry
     *  is called again. Posts the flow card + the question. */
    private fun beginFlow(kind: String, chatId: String, announce: Boolean = true): JSONObject {
        val root = NovaStore.root()
        var f = flow()
        if (f != null && f.optString("kind") != kind) {
            root.put("bookFlowStash_" + f.optString("kind"), f)
            root.remove("bookFlow")
            f = null
        }
        if (f == null) {
            val stash = root.optJSONObject("bookFlowStash_$kind")
            if (stash != null) {
                root.remove("bookFlowStash_$kind")
                root.put("bookFlow", stash)
                f = stash
            }
        }
        if (f == null) {
            val created = JSONObject()
                .put("kind", kind)
                .put("step", if (kind == "setup") ASK_NAME else ASK_WHO)
                .put("draft", JSONObject())
            root.put("bookFlow", created)
            f = created
        }
        val live = f!!
        live.put("chatId", chatId)
        live.put("parked", false)
        save(live)
        postFlowCard()
        if (announce) {
            val resumed = draft(live).length() > 0
            note(
                (if (resumed) "Picking back up where we left off. " else "") + questionText()
            )
        }
        refresh()
        return live
    }

    /** The Book tab's "Start setup in chat" door: switch to
     *  chat and start (or resume) the setup machine. */
    fun startSetup(act: NovaMainActivity) {
        act.runOnUiThread { act.show("chat") }
        beginFlow("setup", NovaBookDoor.activeChatId())
    }

    /** The Book tab's "+ New customer" door: switch to chat
     *  and start (or resume) the add machine. */
    fun startAdd(act: NovaMainActivity) {
        act.runOnUiThread { act.show("chat") }
        beginFlow("add", NovaBookDoor.activeChatId())
    }

    /** The book tool's add entry: the add machine, started
     *  in the named chat (no activity switch — he is
     *  already talking there). */
    fun startAddInChat(chatId: String) {
        beginFlow("add", chatId)
    }

    /**
     * The unknown-sender card's "Add as customer": the add
     * machine with ASK_WHO / ASK_COMPANY prefilled from the
     * suggestion's mail (the sender's name, and the sender's
     * address as the record's first email), entering at
     * ASK_DEAL. The suggestion is consumed when the record
     * lands (or the flow is cancelled after deciding).
     */
    fun startAddFromSuggestion(act: NovaMainActivity, messageId: String) {
        val suggestion = NovaBookDoor.suggestionByMessageId(messageId)
        act.runOnUiThread { act.show("chat") }
        val alreadyMine = flow()?.let {
            it.optString("kind") == "add" &&
                draft(it).optString("suggestionMessageId", "") == messageId
        } == true
        val f = beginFlow("add", NovaBookDoor.activeChatId(), announce = alreadyMine)
        val d = draft(f)
        if (d.optString("suggestionMessageId", "") != messageId) {
            val fresh = JSONObject()
            if (suggestion != null) {
                fresh.put("name", suggestion.optString("fromName", ""))
                fresh.put("company", "")
                val addr = suggestion.optString("fromAddress", "")
                if (addr.isNotEmpty()) fresh.put("emails", JSONArray().put(addr))
            }
            fresh.put("source", "mail")
            fresh.put("suggestionMessageId", messageId)
            f.put("draft", fresh)
            f.put("step", ASK_DEAL)
            save(f)
            note("Starting from that mail — ${questionText()}")
            refresh()
        }
    }

    // ---------- the chat-answer hook ----------

    /**
     * The cancel family the chat hook claims (vc138): the
     * flow's own three words, extended to their natural
     * family per the 2026-11-21 consumption audit. A closed
     * set, matched on the whole message — value-shaped text
     * is never reclassified, and nothing outside this set
     * is claimed from chat at all.
     */
    private val FLOW_CANCEL_WORDS: Set<String> = setOf(
        "cancel", "stop", "never mind", "nevermind",
        "cancel this", "cancel that", "cancel it",
        "cancel the flow", "cancel this flow",
        "drop it", "drop this", "forget it", "forget this",
        "forget the flow", "scrap that", "scrap it"
    )

    /**
     * The door hook (see the file header for the router it
     * belongs in), vc138 semantics: a typed chat message is
     * NEVER consumed as a flow answer — answers live on the
     * flow's card. The hook claims exactly one shape: the
     * cancel family, which releases the flow through
     * [cancelFlow] (the word is the message's whole purpose,
     * so claiming it is the handling). EVERY other message
     * returns false untouched — before any draft write or
     * skip strike — and continues through the router's
     * remaining doors to the brain, so an instruction sent
     * mid-flow ("Turn off Bluetooth") is routed onward and
     * runs as itself. Returns true only when it cancelled.
     */
    fun tryHandle(text: String): Boolean {
        val f = flow() ?: return false
        if (f.optBoolean("parked", false)) return false
        if (f.optString("step", "").isEmpty() || f.optString("step") == DONE) return false
        val low = text.trim().lowercase().trimEnd('.', '!')
        if (low in FLOW_CANCEL_WORDS) {
            cancelFlow()
            return true
        }
        return false
    }

    /** Advance the machine by one answer (chat or card —
     *  both land here). */
    fun handleAnswer(raw: String) {
        val f = flow() ?: return
        val kind = f.optString("kind")
        val step = f.optString("step")
        val d = draft(f)
        val text = raw.trim()
        val low = text.lowercase()

        // The duplicate decision owns its own "cancel".
        if (step != DUP_DECIDE && (low == "cancel" || low == "stop" || low == "never mind")) {
            cancelFlow()
            return
        }

        when (kind) {
            "setup" -> handleSetupAnswer(f, d, step, text, low)
            "add" -> handleAddAnswer(f, d, step, text, low)
        }
    }

    /** The CONFIRM step's Create tap: the summary has been
     *  shown (the card + the note carry it); his tap runs
     *  the machine's own finish — the duplicate check, then
     *  DUP_DECIDE or the create, exactly as before vc138. */
    fun confirmCreate() {
        val f = flow() ?: return
        if (f.optString("kind") != "add" || f.optString("step") != CONFIRM) return
        runDuplicateCheck(f, draft(f))
    }

    private fun handleSetupAnswer(f: JSONObject, d: JSONObject, step: String, text: String, low: String) {
        when (step) {
            ASK_NAME -> {
                if (!usable(text, low)) return
                d.put("businessName", text)
                advance(f, ASK_SELLS)
            }
            ASK_SELLS -> {
                if (!usable(text, low)) return
                d.put("sells", text)
                advance(f, ASK_STAGES)
            }
            ASK_STAGES -> {
                when {
                    low == "keep" || low == "keep these" || low == "keep them" -> {
                        d.put("stages", JSONArray(USUAL_STAGES))
                        advance(f, ASK_CONTACTS)
                    }
                    low == "rename" || low.startsWith("rename") -> {
                        d.put("customStages", JSONArray())
                        advance(f, ASK_STAGE_NAMES)
                    }
                    else -> skipOrPark()
                }
            }
            ASK_STAGE_NAMES -> {
                if (low == "keep the rest" || low == "keep") {
                    val have = d.optJSONArray("customStages") ?: JSONArray().also { d.put("customStages", it) }
                    while (have.length() < 4) have.put(USUAL_STAGES[have.length()])
                    d.put("stages", have)
                    advance(f, ASK_CONTACTS)
                    return
                }
                if (!usable(text, low)) return
                val have = d.optJSONArray("customStages") ?: JSONArray().also { d.put("customStages", it) }
                // One answer may carry several names ("New, Quoted").
                for (part in text.split(',', ';')) {
                    val n = part.trim()
                    if (n.isNotEmpty() && have.length() < 4) have.put(n)
                }
                if (have.length() >= 4) {
                    d.put("stages", have)
                    advance(f, ASK_CONTACTS)
                } else {
                    save(f)
                    note(questionText())
                    refresh()
                }
            }
            ASK_CONTACTS -> {
                when {
                    isYes(low) -> {
                        f.put("step", PULL)
                        save(f)
                        refresh()
                        runPull()
                    }
                    isNo(low) -> finishSetup(0)
                    else -> skipOrPark()
                }
            }
            SHORTLIST -> handleShortlistAnswer(text, low)
            else -> Unit
        }
    }

    private fun handleAddAnswer(f: JSONObject, d: JSONObject, step: String, text: String, low: String) {
        when (step) {
            ASK_WHO -> {
                if (!usable(text, low)) return
                d.put("name", text)
                advance(f, ASK_COMPANY)
            }
            ASK_COMPANY -> {
                // Company is a may-be-empty field: "skip"
                // here is a valid answer, not a skipped
                // question.
                d.put("company", if (low == "skip" || low == "none" || low == "no company") "" else text)
                clearSkip(d)
                advance(f, ASK_DEAL)
            }
            ASK_DEAL -> {
                if (low == "no deal yet" || low == "no deal" || low == "none") {
                    d.put("hasDeal", false)
                    clearSkip(d)
                    advance(f, ASK_NEXT)
                    return
                }
                if (!usable(text, low)) return
                d.put("hasDeal", true)
                d.put("dealTitle", text)
                advance(f, ASK_STAGE)
            }
            ASK_STAGE -> {
                val stages = try { NovaBook.stages() } catch (e: Exception) { USUAL_STAGES }
                val idx = stageIndexFor(text, stages)
                if (idx == null) {
                    skipOrPark()
                    return
                }
                d.put("stageIdx", idx)
                clearSkip(d)
                advance(f, ASK_AMOUNT)
            }
            ASK_AMOUNT -> {
                if (low == "skip" || low == "no amount" || low == "no amount yet" || low == "none") {
                    d.put("amountSet", false)
                    clearSkip(d)
                    advance(f, ASK_NEXT)
                    return
                }
                val cents = parseAmountCents(text)
                if (cents == null) {
                    skipOrPark()
                    return
                }
                d.put("amountSet", true)
                d.put("amountCents", cents)
                clearSkip(d)
                advance(f, ASK_NEXT)
            }
            ASK_NEXT -> {
                if (low == "skip" || low == "none" || low == "no next step") {
                    clearSkip(d)
                    // vc138: the finish re-shows what will be
                    // created (CONFIRM) before the duplicate
                    // check runs — never a silent finalise.
                    advance(f, CONFIRM)
                    return
                }
                if (!usable(text, low)) return
                val (taskText, due) = parseNextStep(text, System.currentTimeMillis())
                d.put("nextText", taskText)
                if (due != null) d.put("nextDueAt", due)
                clearSkip(d)
                advance(f, CONFIRM)
            }
            DUP_DECIDE -> {
                when {
                    low.startsWith("merge") -> {
                        val existing = try {
                            NovaBook.customerById(d.optString("dupExistingId", ""))
                        } catch (e: Exception) {
                            null
                        }
                        if (existing == null) {
                            note("That existing record is no longer in the book, so there's nothing to merge into — the draft stands; say \"add anyway\" or \"cancel\".")
                            refresh()
                        } else {
                            finalizeMerge(existing)
                        }
                    }
                    low.startsWith("add anyway") || low.startsWith("keep both") || low == "add" -> finalizeAdd()
                    low == "cancel" -> {
                        consumeDraftSuggestion(d)
                        clearFlow()
                        note("Cancelled — nothing was added to the book.")
                        refresh()
                    }
                    else -> skipOrPark()
                }
            }
            else -> Unit
        }
    }

    // ---------- answer machinery ----------

    /** A usable answer is non-blank and not the bare word
     *  "skip" (the steps where "skip" is a valid value
     *  handle it before ever calling this). An unusable
     *  answer runs the skip discipline. */
    private fun usable(text: String, low: String): Boolean {
        if (text.isNotEmpty() && low != "skip") return true
        skipOrPark()
        return false
    }

    private fun clearSkip(d: JSONObject) {
        d.remove("skipStep")
        d.remove("skipCount")
    }

    /**
     * The skip discipline: a skipped (or unreadable)
     * question is re-asked ONCE; a second skip parks the
     * flow with its draft standing — never an invented
     * value, never a silent drop.
     */
    private fun skipOrPark() {
        val f = flow() ?: return
        val d = draft(f)
        val step = f.optString("step")
        val count = if (d.optString("skipStep", "") == step) d.optInt("skipCount", 0) else 0
        if (count >= 1) {
            f.put("parked", true)
            clearSkip(d)
            save(f)
            NovaPendingCards.clear(FLOW_PENDING_ID)
            NovaJournal.write("book", "flow", "Book ${f.optString("kind")} flow parked at $step — the draft stands.")
            note("I'll park that there — the draft stands, and I'll pick it back up at this same question when you're ready.")
            refresh()
            return
        }
        d.put("skipStep", step)
        d.put("skipCount", count + 1)
        save(f)
        note("I still need that one — ${questionText()}")
        refresh()
    }

    private fun advance(f: JSONObject, nextStep: String) {
        f.put("step", nextStep)
        save(f)
        note(questionText())
        refresh()
    }

    /** Cancel the live flow outright: the draft is dropped
     *  (a parked draft is resumed-and-cancelled the same
     *  way), the pending registration clears, and the
     *  thread says so. */
    fun cancelFlow() {
        val f = flow() ?: return
        consumeDraftSuggestion(draft(f))
        val kind = f.optString("kind")
        clearFlow()
        NovaJournal.write("book", "flow", "Book $kind flow cancelled by the owner; the draft was dropped.")
        NovaBookDoor.postNoteToChat(
            f.optString("chatId", ""),
            if (kind == "setup") "Setup cancelled — nothing was saved, and the book stays as it was."
            else "Cancelled — nothing was added to the book."
        )
        refresh()
    }

    private fun consumeDraftSuggestion(d: JSONObject) {
        val mid = d.optString("suggestionMessageId", "")
        if (mid.isNotEmpty()) NovaBookDoor.consumeSuggestion(mid)
    }

    private fun isYes(low: String): Boolean =
        low == "yes" || low == "y" || low == "yeah" || low == "yep" || low == "sure" || low == "ok" || low == "okay" ||
            low.startsWith("yes")

    private fun isNo(low: String): Boolean =
        low == "no" || low == "n" || low == "nope" || low.startsWith("no ")

    /** A stage answer: a 1-based number, or a stage name
     *  (exact, then unique-prefix, case-insensitive). */
    private fun stageIndexFor(text: String, stages: List<String>): Int? {
        val t = text.trim()
        t.toIntOrNull()?.let { n -> if (n in 1..stages.size) return n - 1 }
        stages.indexOfFirst { it.equals(t, ignoreCase = true) }.let { if (it >= 0) return it }
        val hits = stages.withIndex().filter { it.value.lowercase().startsWith(t.lowercase()) && t.isNotEmpty() }
        return if (hits.size == 1) hits[0].index else null
    }

    private fun chooseStage(idx: Int) {
        val f = flow() ?: return
        if (f.optString("step") != ASK_STAGE) return
        val stages = try { NovaBook.stages() } catch (e: Exception) { USUAL_STAGES }
        if (idx !in stages.indices) return
        val d = draft(f)
        d.put("stageIdx", idx)
        clearSkip(d)
        advance(f, ASK_AMOUNT)
    }

    // ---------- money + due parsing (pure) ----------

    /**
     * An amount answer as integer cents: "1200", "$1,200",
     * "1200.50", "1.2k" (k = thousand dollars). Exact —
     * BigDecimal, never a float; null when the text is not
     * an amount, so the machine re-asks instead of guessing
     * a figure.
     */
    fun parseAmountCents(raw: String): Long? {
        var s = raw.trim().lowercase().removePrefix("$").replace(",", "").replace(" ", "")
        if (s.isEmpty()) return null
        var multiplier = BigDecimal.ONE
        if (s.endsWith("k")) {
            multiplier = BigDecimal(1000)
            s = s.dropLast(1)
        }
        val bd = try {
            BigDecimal(s)
        } catch (e: Exception) {
            return null
        }
        if (bd.signum() < 0) return null
        return try {
            bd.multiply(multiplier).movePointRight(2).longValueExact()
        } catch (e: Exception) {
            null
        }
    }

    private val WEEKDAYS: Map<String, Int> = mapOf(
        "monday" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY, "thursday" to Calendar.THURSDAY,
        "friday" to Calendar.FRIDAY, "saturday" to Calendar.SATURDAY,
        "sunday" to Calendar.SUNDAY
    )

    /** The next day-of-week [dow] at start of day, counting
     *  today when today is that day. */
    private fun nextWeekday(nowMs: Long, dow: Int): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = NovaDueDate.startOfDay(nowMs)
        while (c.get(Calendar.DAY_OF_WEEK) != dow) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /**
     * Split a next-step answer into (task text, due day?).
     * The due rides NovaDueDate's sanctioned text door
     * (parseDueDateText, yyyy-MM-dd) first; weekday names,
     * "tomorrow" and "today" resolve against the calendar
     * on top of it. A trailing due phrase ("… by Thursday")
     * is lifted out of the task text; a due named mid-text
     * still dates the task but leaves his words whole.
     */
    fun parseNextStep(raw: String, nowMs: Long): Pair<String, Long?> {
        var text = raw.trim()
        var due: Long? = null
        val dateMatch = Regex("""\d{4}-\d{2}-\d{2}""").find(text)
        if (dateMatch != null) due = NovaDueDate.parseDueDateText(dateMatch.value)
        if (due == null) {
            val low = text.lowercase()
            for ((name, dow) in WEEKDAYS) {
                if (Regex("""\b$name\b""").containsMatchIn(low)) {
                    due = nextWeekday(nowMs, dow)
                    break
                }
            }
            if (due == null && Regex("""\btomorrow\b""").containsMatchIn(low)) {
                due = NovaDueDate.startOfDay(nowMs + 86_400_000L)
            }
            if (due == null && Regex("""\btoday\b""").containsMatchIn(low)) {
                due = NovaDueDate.startOfDay(nowMs)
            }
        }
        if (due != null) {
            val strip = Regex(
                """(?i)[\s,]+(?:by|due|on)?\s*(tomorrow|today|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\d{4}-\d{2}-\d{2})\s*\.?$"""
            )
            val m = strip.find(text)
            if (m != null) {
                val kept = text.substring(0, m.range.first).trim().trimEnd(',').trim()
                if (kept.isNotEmpty()) text = kept
            }
        }
        return text to due
    }

    // ---------- the contacts pull + shortlist (setup) ----------

    /**
     * Gate 2, run only on Gate 1's yes: invoke the reader
     * seam. Blocked → the flow says so in chat in the
     * bridge's own words, the refusal is journalled, and
     * setup completes without contacts. Ok → the
     * candidates stand in the draft and the machine moves
     * to SHORTLIST (Gate 1's second half: nobody becomes a
     * customer until he answers the shortlist).
     */
    private fun runPull() {
        val f = flow() ?: return
        val d = draft(f)
        val outcome = try {
            contactsReader()
        } catch (e: Exception) {
            PullOutcome.Blocked("BLOCKED: Reading contacts failed: ${e.message}")
        }
        when (outcome) {
            is PullOutcome.Blocked -> {
                NovaJournal.write("book", "contacts-pull", "Contacts pull refused: ${outcome.reasonText}")
                note(outcome.reasonText)
                finishSetup(0)
            }
            is PullOutcome.Ok -> {
                if (outcome.candidates.isEmpty()) {
                    note("Your address book gave me no contacts with phone numbers to start from — the book starts empty.")
                    finishSetup(0)
                    return
                }
                val arr = JSONArray()
                for (c in outcome.candidates) {
                    arr.put(
                        JSONObject().put("name", c.name)
                            .put("numbers", JSONArray(c.numbers))
                            .put("contactId", c.contactId)
                    )
                }
                d.put("candidates", arr)
                val list = outcome.candidates.mapIndexed { i, c ->
                    "${i + 1}. ${c.name} — ${c.numbers.joinToString(", ")}"
                }.joinToString("\n")
                f.put("step", SHORTLIST)
                save(f)
                note("Contacts found:\n$list")
                note(questionText())
                refresh()
            }
        }
    }

    /** The shortlist answer: "all", "none", or a selection
     *  ("these: 1, 3", a bare number list, or names). The
     *  chosen candidates become customers (source
     *  "contacts", their contactId carried) and setup
     *  completes. */
    private fun handleShortlistAnswer(text: String, low: String) {
        val f = flow() ?: return
        val d = draft(f)
        val arr = d.optJSONArray("candidates") ?: JSONArray()
        val all = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { all.add(it) }
        val chosen: List<JSONObject> = when {
            low == "all" || low == "everyone" || low == "add all" -> all
            low == "none" || low == "no" || low == "add none" -> emptyList()
            else -> {
                val sel = low.removePrefix("these:").removePrefix("these").trim()
                val picked = mutableListOf<JSONObject>()
                for (tok in sel.split(',', ' ', ';')) {
                    val t = tok.trim()
                    if (t.isEmpty()) continue
                    val n = t.toIntOrNull()
                    if (n != null) {
                        all.getOrNull(n - 1)?.let { if (it !in picked) picked.add(it) }
                    } else {
                        all.filter { it.optString("name").lowercase().contains(t) }
                            .forEach { if (it !in picked) picked.add(it) }
                    }
                }
                if (picked.isEmpty()) {
                    skipOrPark()
                    return
                }
                picked
            }
        }
        var added = 0
        for (c in chosen) {
            val numbers = c.optJSONArray("numbers")
            val phones = mutableListOf<String>()
            if (numbers != null) for (i in 0 until numbers.length()) phones.add(numbers.optString(i))
            try {
                NovaBook.addCustomer(
                    c.optString("name"), "",
                    emptyList(), phones, "contacts",
                    c.optString("contactId", "").ifEmpty { null }
                )
                added++
            } catch (e: Exception) {
                NovaJournal.write("book", "contacts-pull", "Adding contact ${c.optString("name")} failed: ${e.message}")
            }
        }
        finishSetup(added)
    }

    /** Setup's DONE: the profile lands (businessName,
     *  sells, stages, setupDone) in the store's bookProfile
     *  object, the flow clears, and the skeleton book shows
     *  itself as a pipeline card in the chat. */
    private fun finishSetup(contactsAdded: Int) {
        val f = flow() ?: return
        val d = draft(f)
        val chatId = f.optString("chatId", "")
        val profile = NovaBook.profile()
        profile.put("businessName", d.optString("businessName", ""))
        profile.put("sells", d.optString("sells", ""))
        profile.put("stages", d.optJSONArray("stages") ?: JSONArray(USUAL_STAGES))
        if (!profile.has("createdAt")) profile.put("createdAt", System.currentTimeMillis())
        profile.put("setupDone", true)
        NovaStore.saveNow()
        fireBookChanged()
        val business = d.optString("businessName", "").ifEmpty { "Your business" }
        clearFlow()
        NovaJournal.write("book", "setup", "Book setup completed for $business ($contactsAdded contact(s) added).")
        NovaBookDoor.postNoteToChat(
            chatId,
            "Setup's done — $business is in the book." +
                (if (contactsAdded > 0) " $contactsAdded contact(s) became customers from your shortlist." else " The book starts empty — say \"add a customer\" whenever you're ready.")
        )
        NovaBookDoor.postCard(chatId, "pipeline", null)
        refresh()
    }

    // ---------- the add machine's finish ----------

    private fun jsonList(arr: JSONArray?): List<String> {
        val out = mutableListOf<String>()
        if (arr != null) for (i in 0 until arr.length()) {
            val v = arr.optString(i, "")
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    /**
     * Create the draft's record through Track A's seams:
     * NovaBook.addCustomer for the record, then addDeal /
     * addTask for the draft's deal and next step (an
     * unstated amount rides addDeal as null — never an
     * invented figure). Returns the new record's id, or ""
     * when the create failed.
     */
    private fun createRecordFromDraft(d: JSONObject): String {
        val customer = try {
            NovaBook.addCustomer(
                d.optString("name", ""), d.optString("company", ""),
                jsonList(d.optJSONArray("emails")), jsonList(d.optJSONArray("phones")),
                d.optString("source", "").ifEmpty { "chat" }, null,
                d.optString("address", ""), d.optString("notes", "")
            )
        } catch (e: Exception) {
            return ""
        }
        val id = customer.optString("id", "")
        if (id.isEmpty()) return ""
        if (d.optBoolean("hasDeal", false)) {
            try {
                NovaBook.addDeal(
                    id, d.optString("dealTitle", ""), d.optInt("stageIdx", 0),
                    if (d.optBoolean("amountSet", false)) d.optLong("amountCents", 0L) else null,
                    ""
                )
            } catch (e: Exception) {
                NovaJournal.write("book", "add", "Deal for ${d.optString("name")} failed to attach: ${e.message}")
            }
        }
        val nextText = d.optString("nextText", "")
        if (nextText.isNotEmpty()) {
            try {
                NovaBook.addTask(
                    id, nextText,
                    if (d.has("nextDueAt")) d.optLong("nextDueAt", 0L) else null,
                    null
                )
            } catch (e: Exception) {
                NovaJournal.write("book", "add", "Next step for ${d.optString("name")} failed to attach: ${e.message}")
            }
        }
        return id
    }

    private fun normalizePart(s: String): String =
        s.trim().lowercase().replace(Regex("\\s+"), " ")

    /**
     * The duplicate check, run BEFORE the record is
     * finalised. NovaBook.duplicatePairs() reads only
     * records already IN the book (it takes no draft), so
     * the draft is compared against the book directly,
     * under the design's own §1.5 rules: a shared email
     * (compared through NovaBook.normalizeEmail), a shared
     * phone, or the same name AND company (company
     * non-empty). A hit parks the machine at DUP_DECIDE
     * with the pair named; no hit finalises.
     */
    /**
     * The duplicate comparison itself, pure over the book
     * (vc138 refactor — ONE core for both roads): the first
     * record in the book the draft duplicates, under the
     * rules stated at [runDuplicateCheck], or null.
     * [excludeId] skips one record — the edit form checking
     * a record against the book must not collide the record
     * with itself.
     */
    fun duplicateOf(d: JSONObject, excludeId: String = ""): JSONObject? {
        val draftEmails = jsonList(d.optJSONArray("emails")).map { NovaBook.normalizeEmail(it) }.filter { it.isNotEmpty() }.toSet()
        val draftPhones = jsonList(d.optJSONArray("phones")).map { it.replace(Regex("[^0-9]"), "") }.filter { it.isNotEmpty() }.toSet()
        val draftName = normalizePart(d.optString("name", ""))
        val draftCompany = normalizePart(d.optString("company", ""))
        val customers = try {
            NovaBook.customers()
        } catch (e: Exception) {
            null
        } ?: return null
        for (i in 0 until customers.length()) {
            val c = customers.optJSONObject(i) ?: continue
            if (excludeId.isNotEmpty() && c.optString("id", "") == excludeId) continue
            val cEmails = jsonList(c.optJSONArray("emails")).map { NovaBook.normalizeEmail(it) }.toSet()
            val cPhones = jsonList(c.optJSONArray("phones")).map { it.replace(Regex("[^0-9]"), "") }.toSet()
            val sharedContact = draftEmails.intersect(cEmails).isNotEmpty() ||
                draftPhones.intersect(cPhones).isNotEmpty()
            val sameNameCompany = draftCompany.isNotEmpty() &&
                draftName == normalizePart(c.optString("name", "")) &&
                draftCompany == normalizePart(c.optString("company", ""))
            if (sharedContact || sameNameCompany) return c
        }
        return null
    }

    private fun runDuplicateCheck(f: JSONObject, d: JSONObject) {
        val hit = duplicateOf(d)
        if (hit == null) {
            finalizeAdd()
            return
        }
        d.put("dupExistingId", hit.optString("id"))
        save(f)
        advance(f, DUP_DECIDE)
    }

    // ---------- the tab form's finish (vc138) ----------

    /** The form's duplicate check: the machine's own
     *  comparison ([duplicateOf]) with the record being
     *  edited excluded. The form renders the decision
     *  inline from the returned record. */
    fun formDuplicate(d: JSONObject, excludeId: String = ""): JSONObject? = duplicateOf(d, excludeId)

    /**
     * The form's create: the draft lands through the
     * machine's own [createRecordFromDraft] — the same
     * seams, the same normalisation — with no chat
     * posting (the tab re-renders on the book's change
     * signal). A record born in the tab says so in its
     * source. Returns the new record's id, or "" when the
     * create failed.
     */
    fun formCreate(d: JSONObject): String {
        if (d.optString("source", "").isEmpty()) d.put("source", "tab")
        val id = createRecordFromDraft(d)
        if (id.isNotEmpty()) {
            NovaJournal.write("book", "add", "Customer added to the book from the Book tab form: ${d.optString("name", "")}.")
            fireBookChanged()
        }
        return id
    }

    /**
     * The form's merge decision: the draft is created and
     * folded into [existing] through NovaBook.mergeCustomers
     * — the same merge the chat machine's DUP_DECIDE leg
     * runs — with no chat posting.
     */
    fun formMerge(d: JSONObject, existing: JSONObject): Boolean {
        if (d.optString("source", "").isEmpty()) d.put("source", "tab")
        val newId = createRecordFromDraft(d)
        val existingId = existing.optString("id", "")
        if (newId.isEmpty() || existingId.isEmpty()) return false
        val merged = try {
            NovaBook.mergeCustomers(existingId, newId)
        } catch (e: Exception) {
            false
        }
        if (merged) {
            NovaJournal.write("book", "add", "Tab-form draft merged into the existing record: ${existing.optString("name", "")}.")
            fireBookChanged()
        }
        return merged
    }

    /**
     * The form's edit finish: the record's fields through
     * NovaBook.updateCustomer, the draft's job through
     * updateDeal (the record's deal named by `editDealId`)
     * or addDeal (the record had none), and a CHANGED next
     * step as a new task — the prefilled task stands as it
     * was; an edit never silently rewrites or drops it.
     * False when the record is gone.
     */
    fun formEdit(customerId: String, d: JSONObject): Boolean {
        val ok = try {
            NovaBook.updateCustomer(
                customerId,
                d.optString("name", ""), d.optString("company", ""),
                jsonList(d.optJSONArray("emails")), jsonList(d.optJSONArray("phones")),
                d.optString("address", ""), d.optString("notes", "")
            )
        } catch (e: Exception) {
            false
        }
        if (!ok) return false
        if (d.optBoolean("hasDeal", false)) {
            val amount = if (d.optBoolean("amountSet", false)) d.optLong("amountCents", 0L) else null
            val dealId = d.optString("editDealId", "")
            try {
                if (dealId.isNotEmpty()) {
                    NovaBook.updateDeal(
                        customerId, dealId, d.optString("dealTitle", ""),
                        d.optInt("stageIdx", 0), d.optBoolean("amountSet", false), amount
                    )
                } else {
                    NovaBook.addDeal(
                        customerId, d.optString("dealTitle", ""),
                        d.optInt("stageIdx", 0), amount, ""
                    )
                }
            } catch (e: Exception) {
                NovaJournal.write("book", "add", "Edit-form deal for ${d.optString("name")} failed to save: ${e.message}")
            }
        }
        val nextText = d.optString("nextText", "")
        if (nextText.isNotEmpty() && nextText != d.optString("origNextText", "")) {
            try {
                NovaBook.addTask(
                    customerId, nextText,
                    if (d.has("nextDueAt")) d.optLong("nextDueAt", 0L) else null,
                    null
                )
            } catch (e: Exception) {
                NovaJournal.write("book", "add", "Edit-form next step for ${d.optString("name")} failed to save: ${e.message}")
            }
        }
        fireBookChanged()
        return true
    }

    // ---------- standing add drafts (vc138) ----------

    /** A standing ADD flow object — the live slot's flow
     *  when it is an add, else the stashed add (a flow of
     *  the other kind stashes whole, see beginFlow). */
    private fun standingAddFlow(): JSONObject? {
        val f = flow()
        if (f != null && f.optString("kind") == "add") return f
        val stash = try {
            NovaStore.root().optJSONObject("bookFlowStash_add")
        } catch (e: Exception) {
            null
        }
        return stash?.takeIf { it.optString("kind", "") == "add" }
    }

    private fun clearStandingAdd() {
        val f = flow()
        if (f != null && f.optString("kind") == "add") {
            clearFlow()
        }
        try {
            if (NovaStore.root().has("bookFlowStash_add")) {
                NovaStore.root().remove("bookFlowStash_add")
                NovaStore.saveNow()
            }
        } catch (e: Exception) {
        }
    }

    /**
     * The Book tab's honest line for an abandoned add
     * draft (vc138): whose name is in it, which step it
     * stands at, and whether it is parked — or null when
     * no add draft stands (a fresh flow with no answers
     * yet is not a standing draft). The draft's answers
     * stand exactly as they were left; nothing here
     * finalises or drops them.
     */
    fun standingAddSummary(): String? {
        val f = standingAddFlow() ?: return null
        val d = draft(f)
        if (d.length() == 0 && !f.optBoolean("parked", false)) return null
        val who = d.optString("name", "").ifEmpty { "no name yet" }
        val label = stepLabels("add").getOrNull(stepIndex("add", f.optString("step", ""))) ?: "a step"
        val parked = if (f.optBoolean("parked", false)) ", parked" else ""
        return "Add-customer draft standing — $who, at the ${label.lowercase()} step$parked. " +
            "Its answers stand exactly as they were left."
    }

    /**
     * Resume a standing add draft IN THE TAB FORM: the
     * draft is handed over (a copy) and the flow that held
     * it clears — the form becomes the draft's one driver,
     * and its finish is the form's review, so the answers
     * are re-shown before anything is created.
     */
    fun adoptStandingAddDraft(): JSONObject? {
        val f = standingAddFlow() ?: return null
        val copy = try {
            JSONObject(draft(f).toString())
        } catch (e: Exception) {
            return null
        }
        consumeDraftSuggestion(draft(f))
        clearStandingAdd()
        NovaJournal.write("book", "flow", "Standing add draft moved into the Book tab form.")
        refresh()
        return copy
    }

    /** Clear a standing add draft from the tab: dropped,
     *  journalled, and NOT posted into any chat (the tab
     *  is where he cleared it; the tab re-renders). */
    fun discardStandingAddDraft() {
        val f = standingAddFlow() ?: return
        consumeDraftSuggestion(draft(f))
        clearStandingAdd()
        NovaJournal.write("book", "flow", "Standing add draft cleared from the Book tab; nothing was added.")
        refresh()
    }

    /** DONE, add-anyway leg: the record is created through
     *  NovaBook.addCustomer (+ deal/task) and its record
     *  card posts into the chat. */
    private fun finalizeAdd() {
        val f = flow() ?: return
        val d = draft(f)
        val chatId = f.optString("chatId", "")
        val newId = createRecordFromDraft(d)
        val name = d.optString("name", "").ifEmpty { "That customer" }
        consumeDraftSuggestion(d)
        clearFlow()
        NovaJournal.write("book", "add", "Customer added to the book: $name.")
        if (newId.isEmpty()) {
            NovaBookDoor.postNoteToChat(chatId, "That add did not go through — the record could not be created. The draft is gone; say the word and we'll add $name again.")
        } else {
            NovaBookDoor.postNoteToChat(chatId, "Added $name to the book.")
            NovaBookDoor.postCard(chatId, "record", newId)
        }
        refresh()
    }

    /**
     * DONE, merge leg: the draft is created and then
     * folded into the surviving record through
     * NovaBook.mergeCustomers — the same merge the
     * duplicates op and the duplicate card run: deals,
     * tasks and contact lists fold over, the dropped
     * record's timeline carries over, and the merge is
     * named on the survivor's timeline. The survivor's
     * record card posts.
     */
    private fun finalizeMerge(existing: JSONObject) {
        val f = flow() ?: return
        val d = draft(f)
        val chatId = f.optString("chatId", "")
        val existingId = existing.optString("id", "")
        val newId = createRecordFromDraft(d)
        val merged = newId.isNotEmpty() && existingId.isNotEmpty() && try {
            NovaBook.mergeCustomers(existingId, newId)
        } catch (e: Exception) {
            false
        }
        val name = existing.optString("name", "").ifEmpty { "the existing record" }
        consumeDraftSuggestion(d)
        clearFlow()
        if (merged) {
            NovaJournal.write("book", "add", "Add-flow draft merged into the existing record: $name.")
            NovaBookDoor.postNoteToChat(chatId, "Merged into $name's record — everything from the new draft is on it now.")
            NovaBookDoor.postCard(chatId, "record", existingId)
        } else {
            NovaJournal.write("book", "add", "Add-flow merge into $name failed; the new record stands on its own.")
            NovaBookDoor.postNoteToChat(
                chatId,
                "That merge did not go through — the new record stands in the book on its own, next to $name's."
            )
            if (newId.isNotEmpty()) NovaBookDoor.postCard(chatId, "record", newId)
        }
        refresh()
    }
}
