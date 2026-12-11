package com.nova.agent

import org.json.JSONObject
import java.util.Locale

/**
 * NovaBookTool — the `book` tool's executor (vc129 §6.1):
 * ONE tool, an operation enum, in the house's
 * one-tool-per-domain shape. The declaration lives in
 * NovaBook (oaBookTool / gBookTool); the dispatch branch
 * lives in NovaChat.executeTool; roster workers never reach
 * here (executeWorkerTool gains no book branch, §6.1).
 *
 * Every mutation goes through NovaBook's mutation functions
 * — this file holds no store writes of its own. Cards post
 * through NovaBookDoor.postCard as REFERENCE riders; the
 * card renders live from the store at view time, so the
 * prose result here only names what happened.
 *
 * TARGETING (§6.1, vc128's discipline restated for records):
 * a customer is named by name or company; exactly one match
 * acts, more than one lists the candidates and asks (and
 * mutates NOTHING), zero says so and offers the add machine.
 *
 * RESULT CONVENTION (the dispatch branch settles its step
 * from it): a refusal or a clarifying ask leads with
 * "Book: " — EXCEPT a book send's mail refusal, which is
 * NovaMail's own refusal text verbatim (the refusal IS the
 * result, §4.2). A landed operation never leads with
 * "Book: ".
 *
 * THE HONESTY GATE (§4.2 / B6): email timeline entries are
 * born ONLY in the mail seams. The `log` operation refuses
 * the email kinds outright; the `send` operation files an
 * email_out entry only on the send seam's Ok, with the
 * message id the provider actually returned.
 */
object NovaBookTool {

    /** The kinds `log` may file — deliberately NOT the email
     *  kinds (see the honesty gate in the header). */
    private val LOG_KINDS = setOf("call", "note", "payment", "deal", "task")
    private val EMAIL_KINDS = setOf("email_out", "email_in")

    /** How many cards one operation posts before it names the
     *  rest in prose instead — a search hit list is a list,
     *  not a card flood. */
    private const val CARD_CAP = 5

    fun execute(args: JSONObject, chatId: String): String {
        // The landed declaration (NovaBook.oaBookTool /
        // gBookTool — the contract of record) names the
        // operation argument "operation"; "op" is accepted
        // as the same intent's fallback spelling.
        val opArg = args.optString("operation", "").trim()
            .ifEmpty { args.optString("op", "").trim() }
        return when (opArg.lowercase()) {
            "overview" -> overview(chatId)
            "due" -> due(chatId)
            "search" -> search(args, chatId)
            "record" -> record(args, chatId)
            "add" -> add(chatId)
            "log" -> log(args)
            "move" -> move(args, chatId)
            "task" -> task(args, chatId)
            "send" -> send(args, chatId)
            "quiet" -> quiet(chatId)
            "duplicates" -> duplicates(chatId)
            "" -> "Book: no operation was given — use overview, due, search, record, add, log, move, task, send, quiet or duplicates. Nothing was changed."
            else -> "Book: unknown operation \"$opArg\" — use overview, due, search, record, add, log, move, task, send, quiet or duplicates. Nothing was changed."
        }
    }

    // ---------- targeting ----------

    private sealed class Target {
        data class One(val customer: JSONObject) : Target()
        data class Refusal(val text: String) : Target()
    }

    private fun candidateLine(c: JSONObject): String {
        val name = c.optString("name", "")
        val company = c.optString("company", "")
        return if (company.isNotEmpty() && company != name) "$name ($company)" else name.ifEmpty { company }
    }

    private fun displayName(c: JSONObject): String = candidateLine(c).ifEmpty { "that customer" }

    /** Resolve the operation's named customer (§6.1): the
     *  `customer` argument, falling back to `name` / `company`
     *  spellings of the same intent. */
    private fun target(args: JSONObject): Target {
        val named = args.optString("customer", "").trim()
            .ifEmpty { args.optString("name", "").trim() }
            .ifEmpty { args.optString("company", "").trim() }
        if (named.isEmpty()) {
            return Target.Refusal("Book: no customer was named — name the customer (or their company) and I'll work from the record. Nothing was changed.")
        }
        val matches = NovaBook.search(named)
        return when {
            matches.size == 1 -> Target.One(matches[0])
            matches.isEmpty() -> Target.Refusal(
                "Book: no customer matches \"$named\" — the book holds no record under that name or company. Nothing was changed. I can start the add flow to put them in the book — say the word, or use the book tool's add operation."
            )
            else -> Target.Refusal(
                "Book: \"$named\" matches more than one record — " +
                    matches.joinToString("; ") { candidateLine(it) } +
                    ". Name the one you mean; nothing was changed."
            )
        }
    }

    /** Resolve one deal on a record: by deal_id, then by the
     *  `deal` title, then — only when the record holds exactly
     *  one deal — that deal. Returns (deal, null) or
     *  (null, refusalText). */
    private fun targetDeal(customer: JSONObject, args: JSONObject): Pair<JSONObject?, String?> {
        val deals = customer.optJSONArray("deals")
        val list = mutableListOf<JSONObject>()
        if (deals != null) {
            for (i in 0 until deals.length()) deals.optJSONObject(i)?.let { list.add(it) }
        }
        if (list.isEmpty()) return null to "Book: ${displayName(customer)} has no deals on the record. Nothing was changed."
        val dealId = args.optString("deal_id", "").trim()
        if (dealId.isNotEmpty()) {
            val hit = list.firstOrNull { it.optString("id") == dealId }
            return if (hit != null) hit to null
            else null to "Book: no deal with that id is on ${displayName(customer)}'s record. Nothing was changed."
        }
        val title = args.optString("deal", "").trim()
        if (title.isNotEmpty()) {
            val hits = list.filter { it.optString("title", "").contains(title, ignoreCase = true) }
            return when {
                hits.size == 1 -> hits[0] to null
                hits.isEmpty() -> null to "Book: no deal matching \"$title\" is on ${displayName(customer)}'s record — the deals are: ${list.joinToString("; ") { it.optString("title", "") }}. Nothing was changed."
                else -> null to "Book: \"$title\" matches more than one deal on ${displayName(customer)}'s record — ${hits.joinToString("; ") { it.optString("title", "") }}. Name the one you mean; nothing was changed."
            }
        }
        if (list.size == 1) return list[0] to null
        return null to "Book: ${displayName(customer)} has ${list.size} deals — ${list.joinToString("; ") { it.optString("title", "") }}. Name the deal you mean; nothing was changed."
    }

    // ---------- small derivations over the record model (§1.2) ----------

    private fun money(cents: Long): String {
        val neg = cents < 0
        val a = kotlin.math.abs(cents)
        val grouped = String.format(Locale.US, "%,d", a / 100)
        val rem = (a % 100).toString().padStart(2, '0')
        return (if (neg) "-$" else "$") + grouped + "." + rem
    }

    private fun openDeals(customer: JSONObject, lastStage: Int): List<JSONObject> {
        val deals = customer.optJSONArray("deals") ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until deals.length()) {
            val d = deals.optJSONObject(i) ?: continue
            if (d.optInt("stage", 0) != lastStage) out.add(d)
        }
        return out
    }

    private fun openTasks(customer: JSONObject): List<JSONObject> {
        val tasks = customer.optJSONArray("tasks") ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until tasks.length()) {
            val t = tasks.optJSONObject(i) ?: continue
            if (!t.optBoolean("done", false)) out.add(t)
        }
        return out
    }

    private fun primaryEmail(customer: JSONObject): String? {
        val emails = customer.optJSONArray("emails") ?: return null
        for (i in 0 until emails.length()) {
            val e = emails.optString(i, "").trim()
            if (e.isNotEmpty()) return e
        }
        return null
    }

    // ---------- operations ----------

    private fun overview(chatId: String): String {
        NovaBookDoor.postCard(chatId, "pipeline", null)
        val customers = NovaBook.customers()
        val stages = NovaBook.stages()
        val lastStage = stages.size - 1
        var openCount = 0
        var worth = 0L
        for (i in 0 until customers.length()) {
            val c = customers.optJSONObject(i) ?: continue
            for (d in openDeals(c, lastStage)) {
                openCount++
                worth += NovaBook.dealAmountCents(d) ?: 0L
            }
        }
        return "Pipeline card posted in chat — the book holds ${customers.length()} customer(s); the pipeline is worth ${money(worth)} across $openCount open deal(s) (the last stage, ${stages.lastOrNull() ?: "Done"}, is money won and not counted in the worth)."
    }

    private fun due(chatId: String): String {
        NovaBookDoor.postCard(chatId, "due", null)
        val now = System.currentTimeMillis()
        val todayStart = NovaDueDate.startOfDay(now)
        var dueToday = 0
        var overdue = 0
        for (t in NovaBook.allOpenTasks()) {
            val dueAt = t.optLong("dueAt", 0L)
            if (dueAt <= 0L) continue
            when {
                dueAt < todayStart -> overdue++
                dueAt < todayStart + 86_400_000L -> dueToday++
            }
        }
        return when {
            dueToday == 0 && overdue == 0 -> "Due card posted in chat — nothing is due today and nothing is overdue in the book."
            overdue == 0 -> "Due card posted in chat — $dueToday task(s) due today, nothing overdue."
            dueToday == 0 -> "Due card posted in chat — nothing due today, but $overdue task(s) overdue (named as overdue on the card, never dropped)."
            else -> "Due card posted in chat — $dueToday task(s) due today and $overdue overdue."
        }
    }

    private fun search(args: JSONObject, chatId: String): String {
        val query = args.optString("query", "").trim()
            .ifEmpty { args.optString("customer", "").trim() }
            .ifEmpty { args.optString("name", "").trim() }
            .ifEmpty { args.optString("company", "").trim() }
        if (query.isEmpty()) {
            return "Book: search needs a name, company or address to look for. Nothing was changed."
        }
        val matches = NovaBook.search(query)
        if (matches.isEmpty()) {
            return "Book: no customer matches \"$query\" — the book holds no record under that name, company or address. Nothing was changed. I can start the add flow to put them in the book — say the word, or use the book tool's add operation."
        }
        val shown = matches.take(CARD_CAP)
        for (c in shown) NovaBookDoor.postCard(chatId, "customer", c.optString("id", ""))
        val names = matches.joinToString("; ") { candidateLine(it) }
        val extra = if (matches.size > shown.size) " Posted the first ${shown.size} as cards; the rest are named here." else ""
        return "Found ${matches.size} record(s) for \"$query\" — $names. Customer card(s) posted in chat.$extra"
    }

    private fun record(args: JSONObject, chatId: String): String {
        val customer = when (val t = target(args)) {
            is Target.Refusal -> return t.text
            is Target.One -> t.customer
        }
        val id = customer.optString("id", "")
        NovaBookDoor.postCard(chatId, "record", id)
        val stages = NovaBook.stages()
        val open = openDeals(customer, stages.size - 1)
        val tasks = openTasks(customer)
        return "Record card posted for ${displayName(customer)} — ${open.size} open deal(s), ${tasks.size} open task(s). The full record is in the Book tab; the card shows the last three timeline entries."
    }

    private fun add(chatId: String): String {
        NovaBookFlow.startAddInChat(chatId)
        return "Add flow started in chat — I'll ask one question at a time, name first, and the record is created only when the flow completes. Nothing is in the book yet."
    }

    private fun log(args: JSONObject): String {
        val kind = args.optString("kind", "").trim().lowercase()
        // The honesty gate first, unconditionally (B6d): an
        // email entry is born only in the mail seams, behind a
        // real send or a real received message — never from
        // words in a log call.
        if (kind in EMAIL_KINDS) {
            return "Book: a log cannot file an \"$kind\" entry — email entries are born only in the mail seams, when a real send or a real received message stands behind them. Nothing was filed."
        }
        if (kind !in LOG_KINDS) {
            return "Book: log needs a kind — call, note, payment, deal or task. Nothing was filed."
        }
        val text = args.optString("text", "").trim()
        if (text.isEmpty()) {
            return "Book: nothing to log — the entry needs its words. Nothing was filed."
        }
        val customer = when (val t = target(args)) {
            is Target.Refusal -> return t.text
            is Target.One -> t.customer
        }
        // NovaBook.appendEntry is the landed log seam: it
        // takes the record itself and refuses the email
        // kinds by construction (null) — the explicit
        // refusal above stands first with its named reason;
        // this is the backstop.
        val ok = NovaBook.appendEntry(customer, kind, text, "owner", null) != null
        return if (ok) {
            "Filed a $kind entry on ${displayName(customer)}'s record: \"$text\"."
        } else {
            "Book: that entry could not be filed — the record did not take it. Nothing was filed."
        }
    }

    private fun move(args: JSONObject, chatId: String): String {
        val customer = when (val t = target(args)) {
            is Target.Refusal -> return t.text
            is Target.One -> t.customer
        }
        val (deal, dealErr) = targetDeal(customer, args)
        if (deal == null) return dealErr ?: "Book: no deal could be resolved. Nothing was changed."
        val stages = NovaBook.stages()
        val stageArg = args.optString("stage", "").trim()
        val stageIndex = when {
            stageArg.isEmpty() -> -1
            stageArg.toIntOrNull() != null -> stageArg.toInt()
            else -> stages.indexOfFirst { it.equals(stageArg, ignoreCase = true) }
        }
        if (stageIndex !in stages.indices) {
            return "Book: no stage named \"$stageArg\" — the book's stages are: ${stages.joinToString(", ")}. Nothing was moved."
        }
        val ok = NovaBook.moveDeal(customer.optString("id", ""), deal.optString("id", ""), stageIndex)
        if (!ok) return "Book: that move did not land — the record did not take it. Nothing was changed."
        NovaBookDoor.postCard(chatId, "record", customer.optString("id", ""))
        return "Moved \"${deal.optString("title", "")}\" to ${stages[stageIndex]} on ${displayName(customer)}'s record. Record card posted in chat."
    }

    private fun task(args: JSONObject, chatId: String): String {
        val customer = when (val t = target(args)) {
            is Target.Refusal -> return t.text
            is Target.One -> t.customer
        }
        val customerId = customer.optString("id", "")
        val complete = args.optBoolean("done", false) ||
            args.optString("action", "").trim().equals("complete", ignoreCase = true)
        if (complete) {
            val open = openTasks(customer)
            if (open.isEmpty()) return "Book: ${displayName(customer)} has no open tasks to complete. Nothing was changed."
            val taskIdArg = args.optString("task_id", "").trim()
            val textArg = args.optString("text", "").trim()
            val task = when {
                taskIdArg.isNotEmpty() -> open.firstOrNull { it.optString("id") == taskIdArg }
                textArg.isNotEmpty() -> {
                    val hits = open.filter { it.optString("text", "").contains(textArg, ignoreCase = true) }
                    if (hits.size > 1) {
                        return "Book: \"$textArg\" matches more than one open task on ${displayName(customer)}'s record — ${hits.joinToString("; ") { it.optString("text", "") }}. Name the one you mean; nothing was changed."
                    }
                    hits.firstOrNull()
                }
                open.size == 1 -> open[0]
                else -> return "Book: ${displayName(customer)} has ${open.size} open tasks — ${open.joinToString("; ") { it.optString("text", "") }}. Name the one to complete; nothing was changed."
            } ?: return "Book: no open task matching that is on ${displayName(customer)}'s record. Nothing was changed."
            val ok = NovaBook.completeTask(customerId, task.optString("id", ""))
            if (!ok) return "Book: that task could not be completed — the record did not take it. Nothing was changed."
            // The editor-save precedent (§7.2): a book task
            // mutation re-runs the reminder sync in the same
            // breath, so a completed task's planned reminder
            // state is settled now, not at the next face open.
            // The planner is idempotent, so this composes with
            // NovaBook's own post-save sync if it also calls it.
            NovaChat.syncPlannedReminders()
            return "Marked done on ${displayName(customer)}'s record: \"${task.optString("text", "")}\"."
        }
        val text = args.optString("text", "").trim()
        if (text.isEmpty()) {
            return "Book: a task needs its words — say what the next step is. Nothing was set."
        }
        // The due date, when one is given, is read through the
        // sanctioned doors only: an epoch-ms dueAt, or a
        // yyyy-MM-dd `due` the editor's parser reads. An
        // unreadable date is named, never guessed.
        var dueAt: Long? = null
        // The declaration's spelling is due_at; dueAt is
        // accepted as the same intent's fallback.
        val dueKey = when {
            args.has("due_at") && !args.isNull("due_at") -> "due_at"
            args.has("dueAt") && !args.isNull("dueAt") -> "dueAt"
            else -> null
        }
        if (dueKey != null) {
            val v = args.optLong(dueKey, 0L)
            if (v > 0L) dueAt = v
        }
        val dueText = args.optString("due", "").trim()
        if (dueAt == null && dueText.isNotEmpty()) {
            dueAt = NovaDueDate.parseDueDateText(dueText)
                ?: return "Book: I couldn't read \"$dueText\" as a due date (yyyy-MM-dd), so no task was set — a date is never guessed. Nothing was changed."
        }
        // The declaration's spelling is time_min; timeMin
        // is accepted as the same intent's fallback.
        val timeMin: Int? = when {
            args.has("time_min") && !args.isNull("time_min") -> args.optInt("time_min")
            args.has("timeMin") && !args.isNull("timeMin") -> args.optInt("timeMin")
            else -> null
        }
        val created = NovaBook.addTask(customerId, text, dueAt, timeMin)
            ?: return "Book: that task could not be set — the record did not take it. Nothing was changed."
        NovaChat.syncPlannedReminders()
        val duePhrase = if (dueAt != null) " — due ${NovaDueDate.formatDueDateDisplay(dueAt)}" else ""
        return "Task set on ${displayName(customer)}'s record: \"$text\"$duePhrase."
    }

    private fun send(args: JSONObject, chatId: String): String {
        val customer = when (val t = target(args)) {
            is Target.Refusal -> return t.text
            is Target.One -> t.customer
        }
        // The recipient address comes FROM THE RECORD (§4.2) —
        // never from the call's arguments, so a book send
        // cannot be aimed off-book by a supplied address.
        val email = primaryEmail(customer)
            ?: return "Book: ${displayName(customer)} has no email address on the record — a book send takes its address from the record, and there isn't one. Nothing was sent."
        val isQuote = args.optString("kind", "").trim().equals("quote", ignoreCase = true)
        var deal: JSONObject? = null
        if (isQuote) {
            val (d, dealErr) = targetDeal(customer, args)
            if (d == null) return dealErr ?: "Book: a quote needs a deal on the record. Nothing was sent."
            deal = d
        } else if (args.optString("deal_id", "").isNotEmpty() || args.optString("deal", "").isNotEmpty()) {
            // A follow-up may name its deal for the record's
            // sake; an unresolvable one is named, not ignored.
            val (d, dealErr) = targetDeal(customer, args)
            if (d == null) return dealErr ?: "Book: no deal could be resolved. Nothing was sent."
            deal = d
        }
        val subject: String
        val body: String
        var quoteNo: String? = null
        if (isQuote) {
            val d = deal!!
            // The quote number derives at send time from the
            // book's filed quote sends (NovaBook.nextQuoteNo);
            // it is CLAIMED — set on the deal — only when the
            // send lands, below, so a refused send never burns
            // a number.
            quoteNo = NovaBook.nextQuoteNo()
            subject = args.optString("subject", "").trim()
                .ifEmpty { "Quote $quoteNo — ${d.optString("title", "")}" }
            body = NovaBook.composeQuoteBody(customer, d)
        } else {
            subject = args.optString("subject", "").trim()
            if (subject.isEmpty()) return "Book: a follow-up needs a subject. Nothing was sent."
            body = args.optString("text", "").trim()
            if (body.isEmpty()) return "Book: a follow-up needs its text — there is nothing to send. Nothing was sent."
        }
        // The seam carries the caps and the gate inside it
        // (NovaMail.sendMessage) — never bypassed from here.
        return when (val r = NovaMail.sendMessage(email, subject, body)) {
            is NovaMail.SendMessageResult.Refused -> r.text
            is NovaMail.SendMessageResult.Ok -> {
                NovaBook.fileEmailOut(customer, subject, r.messageId, r.threadId, quoteNo)
                if (isQuote && deal != null && quoteNo != null) {
                    NovaBook.setQuoteNo(customer.optString("id", ""), deal.optString("id", ""), quoteNo)
                }
                NovaBookDoor.postCard(chatId, "record", customer.optString("id", ""))
                val quotePhrase = if (quoteNo != null) " Quote $quoteNo." else ""
                val idPhrase = if (r.messageId.isNotEmpty()) " AgentMail named it message ${r.messageId}." else ""
                "Email sent to ${displayName(customer)} at $email — subject \"$subject\".$quotePhrase$idPhrase It is filed on the record as an email_out entry, and the record card is posted in chat."
            }
        }
    }

    private fun quiet(chatId: String): String {
        val now = System.currentTimeMillis()
        // The landed quiet seam is per-record (NovaBook
        // .isQuiet over NovaBook.customers(), the store's
        // live array) — the gone-quiet set is that filter.
        val list = mutableListOf<JSONObject>()
        val all = NovaBook.customers()
        for (i in 0 until all.length()) {
            val c = all.optJSONObject(i) ?: continue
            if (NovaBook.isQuiet(c, now)) list.add(c)
        }
        if (list.isEmpty()) {
            return "No one has gone quiet — every customer with an open deal has been in touch within the week."
        }
        val shown = list.take(CARD_CAP)
        for (c in shown) NovaBookDoor.postCard(chatId, "customer", c.optString("id", ""))
        val lines = list.map { c ->
            val days = (now - NovaBook.lastContactAt(c)) / 86_400_000L
            "${displayName(c)} (${days}d since last contact)"
        }
        val extra = if (list.size > shown.size) " Posted the first ${shown.size} as cards; all are named here." else ""
        return "Gone quiet — ${list.size} customer(s) with an open deal and no contact in over a week: ${lines.joinToString("; ")}. Customer card(s) posted in chat.$extra"
    }

    private fun duplicates(chatId: String): String {
        val pairs = NovaBook.duplicatePairs()
        if (pairs.isEmpty()) {
            return "No duplicate records — no two records in the book share an email, a phone number, or a name and company."
        }
        val shown = pairs.take(CARD_CAP)
        for ((a, _) in shown) NovaBookDoor.postCard(chatId, "duplicate", a.optString("id", ""))
        val lines = pairs.map { (a, b) -> "${displayName(a)} ↔ ${displayName(b)}" }
        val extra = if (pairs.size > shown.size) " Posted the first ${shown.size} as cards; all pairs are named here." else ""
        return "Possible duplicates — ${pairs.size} pair(s) share an email, a phone, or a name and company: ${lines.joinToString("; ")}. Duplicate card(s) posted in chat — merging is your word on the card, never automatic.$extra"
    }
}
