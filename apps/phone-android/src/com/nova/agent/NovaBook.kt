package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * NovaBook — vc129: the Book's record store and pure seams.
 *
 * THE RECORD (design §1.2): one JSONObject per customer in
 * the store's `bookCustomers` array — deals, tasks and the
 * unified timeline embedded, so the record moves, exports
 * and summarises whole. Money is integer cents
 * (`amountCents`); a deal with no stated amount carries
 * JSON null, counts in its stage's deal count, adds 0 to
 * its total and renders "no amount yet" — an amount is
 * never invented. Timeline kinds: call, email_out,
 * email_in, note, deal, task, payment, system; `by` is
 * "owner" (he told her), "nova" (she did it) or "mail"
 * (the filing seam).
 *
 * HOUSE PATTERN (the NovaChatSummaries / NovaReminderPlanner
 * mould): pure seams over the records + a thin store shell.
 * Every mutation mutates the arrays, stamps `updatedAt`,
 * persists with NovaStore.saveNow(), fires [onBookChanged]
 * and journals via NovaJournal under kind "book".
 * Corrections are journalled ON THE RECORD: a stage move,
 * an amount change and a merge each append a `system`
 * timeline entry naming the change — the timeline is the
 * record's history.
 *
 * HONESTY GATE (design §11 B6): email timeline entries are
 * born ONLY in the two mail seams. In this file that is
 * [fileEmailOut] — construction site #1, the send path of
 * §4.2. Site #2 is NovaBookMail.fileInbound. [appendEntry]
 * refuses the email kinds outright (its allow-list is the
 * non-email kinds), so no other code path here can mint
 * one, and a `log` naming an email kind is refused by the
 * same list.
 *
 * IDS: novaNewId() — the house precedent (NovaCalendarDoor's
 * events, NovaChat's chats and messages). Records, deals,
 * tasks and timeline entries all mint through it.
 */
object NovaBook {

    /** Gone-quiet threshold (design §1.4): 7 days. */
    const val QUIET_MS: Long = 7L * 24L * 3600L * 1000L

    /** Timeline kinds that count as CONTACT for
     *  [lastContactAt] (design §1.4) — deal, task and
     *  system entries are bookkeeping, not contact. */
    private val CONTACT_KINDS = setOf("call", "email_in", "email_out", "note", "payment")

    /** The kinds [appendEntry] may file — deliberately the
     *  NON-email kinds. The email kinds are absent, so a
     *  log naming one is refused here by construction. */
    private val LOGGABLE_KINDS = setOf("call", "note", "deal", "task", "payment", "system")

    /** The change signal (design §1.3): invoked by every
     *  mutation after the save, so the tab, the chat cards
     *  and every other surface re-render from the one store
     *  in the same moment. Wired in NovaMainActivity. */
    var onBookChanged: (() -> Unit)? = null

    // ---------- store access (the lazy pattern) ----------

    /** The live `bookCustomers` array (seeded by
     *  NovaStore.ensureTopLevelDefaults; created here on
     *  first touch when an older store predates the seed —
     *  the NovaChat.chats() lazy pattern). */
    fun customers(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("bookCustomers")
        if (arr == null) {
            arr = JSONArray()
            root.put("bookCustomers", arr)
        }
        return arr
    }

    /** The live `bookSuggestions` array — unknown-sender
     *  suggestions waiting on his word (design §4.3).
     *  Never customers. */
    fun suggestions(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("bookSuggestions")
        if (arr == null) {
            arr = JSONArray()
            root.put("bookSuggestions", arr)
        }
        return arr
    }

    /** The live `bookFiledMail` array — message-id strings,
     *  the idempotency index for inbound filing (§4.3). */
    fun filedMail(): JSONArray {
        val root = NovaStore.store()
        var arr = root.optJSONArray("bookFiledMail")
        if (arr == null) {
            arr = JSONArray()
            root.put("bookFiledMail", arr)
        }
        return arr
    }

    /** The business profile, lazily created beside the
     *  arrays (design §1.1): {businessName, sells, stages,
     *  setupDone, createdAt}. The stage list is the
     *  business's own — setup offers the usual four, but
     *  they are an offer, not a constant, so a fresh
     *  profile starts with no stages. */
    fun profile(): JSONObject {
        val root = NovaStore.store()
        var p = root.optJSONObject("bookProfile")
        if (p == null) {
            p = JSONObject()
                .put("businessName", "")
                .put("sells", "")
                .put("stages", JSONArray())
                .put("setupDone", false)
                .put("createdAt", System.currentTimeMillis())
            root.put("bookProfile", p)
        }
        return p
    }

    /** The business's stage names, in order. The LAST stage
     *  is the Done-equivalent (design §1.4). */
    fun stages(): List<String> {
        val arr = profile().optJSONArray("stages") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    /** One customer by id, or null. */
    fun customerById(id: String): JSONObject? {
        if (id.isEmpty()) return null
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (c.optString("id", "") == id) return c
        }
        return null
    }

    // ---------- record part access ----------

    private fun dealsOf(customer: JSONObject): JSONArray {
        var arr = customer.optJSONArray("deals")
        if (arr == null) {
            arr = JSONArray()
            customer.put("deals", arr)
        }
        return arr
    }

    private fun tasksOf(customer: JSONObject): JSONArray {
        var arr = customer.optJSONArray("tasks")
        if (arr == null) {
            arr = JSONArray()
            customer.put("tasks", arr)
        }
        return arr
    }

    private fun timelineOf(customer: JSONObject): JSONArray {
        var arr = customer.optJSONArray("timeline")
        if (arr == null) {
            arr = JSONArray()
            customer.put("timeline", arr)
        }
        return arr
    }

    /** One deal on a record by id, or null. */
    fun dealById(customer: JSONObject, dealId: String): JSONObject? {
        val arr = customer.optJSONArray("deals") ?: return null
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            if (d.optString("id", "") == dealId) return d
        }
        return null
    }

    /** One task on a record by id, or null. */
    fun taskById(customer: JSONObject, taskId: String): JSONObject? {
        val arr = customer.optJSONArray("tasks") ?: return null
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            if (t.optString("id", "") == taskId) return t
        }
        return null
    }

    /** A deal's amount in cents, or null when the deal
     *  carries no amount (absent key or JSON null — never
     *  read as 0-as-an-amount; totals treat null as 0). */
    fun dealAmountCents(deal: JSONObject): Long? {
        if (!deal.has("amountCents") || deal.isNull("amountCents")) return null
        return deal.optLong("amountCents", 0L)
    }

    // ---------- normalisation (matching only — stored
    // values keep their given form, emails lowercased) ----------

    fun normalizeEmail(raw: String): String = raw.trim().lowercase(Locale.US)

    private fun normalizePhone(raw: String): String = raw.filter { it.isDigit() }

    private fun normalizeNamePart(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    // ---------- the mutation discipline ----------

    /** Stamp, save, signal, journal — in that order, the
     *  one discipline every mutation in this file (and the
     *  mail filing seam, through [appendFiledEntry]) ends
     *  with. A listener failure never fails the mutation:
     *  the save has already landed. */
    private fun persist(customer: JSONObject?, stage: String, text: String) {
        customer?.put("updatedAt", System.currentTimeMillis())
        // LD-3: snapshot-in-the-call at the Book's one funnel —
        // the snapshot is minted here, inside persist, over the
        // settled on-disk body (still the prior state) BEFORE
        // the save lands the write. No snapshot, no landing:
        // the save is skipped and the refusal is journalled in
        // persist's own voice below.
        val ld3 = NovaAudit.guardPersist(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, "book-$stage")
        if (ld3 is NovaAudit.GuardOutcome.Refused) {
            NovaJournal.write("book", "persist-refused", "A Book write did not land: no snapshot could be minted inside the call, so the save was skipped. $text")
            return
        }
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        NovaStore.saveNow()
        if (ld3Run != null) NovaAudit.settlePersist(ld3Run, "book-$stage")
        try {
            onBookChanged?.invoke()
        } catch (e: Exception) {
            // The record stands; the next render reads the store.
        }
        NovaJournal.write("book", stage, text)
    }

    /** A timeline entry for the NON-email kinds — the one
     *  builder [appendEntry] and the system-entry legs use.
     *  Email entries are never built here: they are built
     *  inline by the two mail seams only (see the header). */
    private fun newEntry(kind: String, text: String, by: String, ref: JSONObject?): JSONObject =
        JSONObject()
            .put("id", novaNewId())
            .put("ts", System.currentTimeMillis())
            .put("kind", kind)
            .put("text", text)
            .put("by", by)
            .put("ref", ref ?: JSONObject())

    private fun refWith(vararg pairs: Pair<String, String?>): JSONObject {
        val ref = JSONObject()
        for ((k, v) in pairs) if (!v.isNullOrEmpty()) ref.put(k, v)
        return ref
    }

    // ---------- mutations ----------

    /** Create a customer record. Emails are stored
     *  normalised (lowercase, trimmed, deduped); phones
     *  trimmed and deduped. Returns the new record.
     *  vc138: [address] and [notes] are the tab form's two
     *  fields (the approved Book-inside preview) — stored
     *  only when he stated them, absent otherwise, so
     *  records born before the form carry neither key. */
    fun addCustomer(
        name: String,
        company: String,
        emails: List<String>,
        phones: List<String>,
        source: String,
        contactId: String?,
        address: String = "",
        notes: String = ""
    ): JSONObject {
        val now = System.currentTimeMillis()
        val emailArr = JSONArray()
        emails.map { normalizeEmail(it) }.filter { it.isNotEmpty() }.distinct().forEach { emailArr.put(it) }
        val phoneArr = JSONArray()
        phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { phoneArr.put(it) }
        val c = JSONObject()
            .put("id", novaNewId())
            .put("name", name.trim())
            .put("company", company.trim())
            .put("emails", emailArr)
            .put("phones", phoneArr)
            .put("source", source)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("deals", JSONArray())
            .put("tasks", JSONArray())
            .put("timeline", JSONArray())
        if (!contactId.isNullOrEmpty()) c.put("contactId", contactId)
        if (address.trim().isNotEmpty()) c.put("address", address.trim())
        if (notes.trim().isNotEmpty()) c.put("notes", notes.trim())
        customers().put(c)
        persist(c, "add-customer", "Customer added: ${c.optString("name")} (${c.optString("id")}).")
        return c
    }

    /** vc138: write a record's own fields from the tab's
     *  edit form — the edit seam the Book never had. The
     *  values are his, stated on the form; emails/phones
     *  normalise exactly as [addCustomer] normalises them,
     *  and address/notes follow the same stated-or-absent
     *  rule. The edit itself is named on the record's
     *  timeline (a `system` entry — every correction to
     *  what a record says stands on the record, book.md).
     *  False when there is no such record. */
    fun updateCustomer(
        id: String,
        name: String,
        company: String,
        emails: List<String>,
        phones: List<String>,
        address: String,
        notes: String
    ): Boolean {
        val c = customerById(id) ?: return false
        c.put("name", name.trim())
        c.put("company", company.trim())
        val emailArr = JSONArray()
        emails.map { normalizeEmail(it) }.filter { it.isNotEmpty() }.distinct().forEach { emailArr.put(it) }
        c.put("emails", emailArr)
        val phoneArr = JSONArray()
        phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { phoneArr.put(it) }
        c.put("phones", phoneArr)
        if (address.trim().isNotEmpty()) c.put("address", address.trim()) else c.remove("address")
        if (notes.trim().isNotEmpty()) c.put("notes", notes.trim()) else c.remove("notes")
        timelineOf(c).put(
            newEntry("system", "Record edited — the customer's details were updated in the Book tab.", "owner", null)
        )
        persist(c, "edit-customer", "Customer edited in the tab: ${c.optString("name")} (${c.optString("id")}).")
        return true
    }

    /** vc138: write a deal's title, stage and amount from
     *  the tab's edit form, in one seam (the form saves
     *  the job as one act). [amountSet] false = the deal
     *  carries no amount (stored as JSON null, never
     *  0-as-an-amount — the same law as [addDeal]). A
     *  `system` timeline entry names the update. False
     *  when there is no such record or deal, or the stage
     *  is outside the business's list. */
    fun updateDeal(
        customerId: String,
        dealId: String,
        title: String,
        stage: Int,
        amountSet: Boolean,
        amountCents: Long?
    ): Boolean {
        val c = customerById(customerId) ?: return false
        val d = dealById(c, dealId) ?: return false
        val stageNames = stages()
        if (stage < 0) return false
        if (stageNames.isNotEmpty() && stage >= stageNames.size) return false
        d.put("title", title.trim())
        d.put("stage", stage)
        if (amountSet && amountCents != null) d.put("amountCents", amountCents) else d.put("amountCents", JSONObject.NULL)
        d.put("updatedAt", System.currentTimeMillis())
        timelineOf(c).put(
            newEntry(
                "system",
                "Deal updated — '${d.optString("title")}' (${stageNames.getOrNull(stage) ?: "stage ${stage + 1}"}).",
                "owner",
                refWith("dealId" to dealId)
            )
        )
        persist(c, "edit-deal", "Deal '${d.optString("title")}' updated in the tab for ${c.optString("name")}.")
        return true
    }

    /** Add a deal to a record. [stage] is an index into
     *  [stages]; [amountCents] null = no amount yet (stored
     *  as JSON null, never 0-as-an-amount). Null return =
     *  no such customer, or a stage outside the list. */

    /** Add a deal to a record. [stage] is an index into
     *  [stages]; [amountCents] null = no amount yet (stored
     *  as JSON null, never 0-as-an-amount). Null return =
     *  no such customer, or a stage outside the list. */
    fun addDeal(
        customerId: String,
        title: String,
        stage: Int,
        amountCents: Long?,
        note: String?
    ): JSONObject? {
        val c = customerById(customerId) ?: return null
        val stageNames = stages()
        if (stage < 0) return null
        if (stageNames.isNotEmpty() && stage >= stageNames.size) return null
        val now = System.currentTimeMillis()
        val d = JSONObject()
            .put("id", novaNewId())
            .put("title", title.trim())
            .put("stage", stage)
            .put("note", note?.trim() ?: "")
            .put("createdAt", now)
            .put("updatedAt", now)
        if (amountCents != null) d.put("amountCents", amountCents) else d.put("amountCents", JSONObject.NULL)
        dealsOf(c).put(d)
        persist(c, "add-deal", "Deal added for ${c.optString("name")}: '${d.optString("title")}'.")
        return d
    }

    /** [addDeal] with the stage named instead of indexed —
     *  the name resolves against [stages] (case-insensitive);
     *  an unknown name adds nothing. */
    fun addDeal(
        customerId: String,
        title: String,
        stage: String,
        amountCents: Long?,
        note: String?
    ): JSONObject? {
        val idx = stages().indexOfFirst { it.equals(stage.trim(), ignoreCase = true) }
        if (idx < 0) return null
        return addDeal(customerId, title, idx, amountCents, note)
    }

    /** Move a deal to the stage at index [stage]. Appends a
     *  `system` timeline entry naming the move — the
     *  correction is journalled on the record (§1.2). */
    fun moveDeal(customerId: String, dealId: String, stage: Int): Boolean {
        val c = customerById(customerId) ?: return false
        val d = dealById(c, dealId) ?: return false
        val stageNames = stages()
        if (stage < 0 || stage >= stageNames.size) return false
        val from = stageNames.getOrNull(d.optInt("stage", -1)) ?: "stage ${d.optInt("stage", -1)}"
        val to = stageNames[stage]
        if (d.optInt("stage", -1) == stage) return false
        d.put("stage", stage)
        d.put("updatedAt", System.currentTimeMillis())
        timelineOf(c).put(
            newEntry(
                "system",
                "Deal moved — '${d.optString("title")}' from $from to $to.",
                "nova",
                refWith("dealId" to dealId)
            )
        )
        persist(c, "move-deal", "Deal '${d.optString("title")}' moved from $from to $to for ${c.optString("name")}.")
        return true
    }

    /** [moveDeal] with the stage named instead of indexed. */
    fun moveDeal(customerId: String, dealId: String, stage: String): Boolean {
        val idx = stages().indexOfFirst { it.equals(stage.trim(), ignoreCase = true) }
        if (idx < 0) return false
        return moveDeal(customerId, dealId, idx)
    }

    /** Set (or, with null, clear) a deal's amount. Appends
     *  a `system` timeline entry naming the change. */
    fun setAmount(customerId: String, dealId: String, amountCents: Long?): Boolean {
        val c = customerById(customerId) ?: return false
        val d = dealById(c, dealId) ?: return false
        if (amountCents != null) d.put("amountCents", amountCents) else d.put("amountCents", JSONObject.NULL)
        d.put("updatedAt", System.currentTimeMillis())
        val named = if (amountCents != null) formatCents(amountCents) else "no amount"
        timelineOf(c).put(
            newEntry(
                "system",
                "Amount set — '${d.optString("title")}' is now $named.",
                "nova",
                refWith("dealId" to dealId)
            )
        )
        persist(c, "set-amount", "Amount for '${d.optString("title")}' (${c.optString("name")}) set to $named.")
        return true
    }

    /** Record the quote number a landed send carried, on
     *  the deal itself (design §4.2 — the number is stored
     *  on the deal when the send lands, and never reused). */
    fun setQuoteNo(customerId: String, dealId: String, quoteNo: String): Boolean {
        val c = customerById(customerId) ?: return false
        val d = dealById(c, dealId) ?: return false
        d.put("quoteNo", quoteNo)
        d.put("updatedAt", System.currentTimeMillis())
        persist(c, "set-quote-no", "Quote $quoteNo recorded on '${d.optString("title")}' (${c.optString("name")}).")
        return true
    }

    /** Add a task to a record. [dueAt] rides NovaDueDate's
     *  law — null clears/absent = undated, 0 is never a
     *  date; [timeMin] is minutes past midnight, optional. */
    fun addTask(customerId: String, text: String, dueAt: Long?, timeMin: Int?): JSONObject? {
        val c = customerById(customerId) ?: return null
        val t = JSONObject()
            .put("id", novaNewId())
            .put("text", text.trim())
            .put("done", false)
            .put("createdAt", System.currentTimeMillis())
        NovaDueDate.writeDueAt(t, dueAt)
        if (timeMin != null) t.put("timeMin", timeMin)
        tasksOf(c).put(t)
        persist(c, "add-task", "Task added for ${c.optString("name")}: '${t.optString("text")}'.")
        return t
    }

    /** Mark a task done. False when there is no such task
     *  or it was already done. */
    fun completeTask(customerId: String, taskId: String): Boolean {
        val c = customerById(customerId) ?: return false
        val t = taskById(c, taskId) ?: return false
        if (t.optBoolean("done", false)) return false
        t.put("done", true)
        persist(c, "complete-task", "Task completed for ${c.optString("name")}: '${t.optString("text")}'.")
        return true
    }

    /**
     * File a timeline entry of one of the NON-email kinds
     * (call / note / deal / task / payment / system) — the
     * `log` seam. An email kind is REFUSED (null, no write):
     * email entries are born only in the mail seams
     * (honesty gate B6d). Returns the filed entry.
     */
    fun appendEntry(
        customer: JSONObject,
        kind: String,
        text: String,
        by: String,
        ref: JSONObject?
    ): JSONObject? {
        if (kind !in LOGGABLE_KINDS) return null
        val entry = newEntry(kind, text, by, ref)
        timelineOf(customer).put(entry)
        persist(customer, "log", "Logged $kind for ${customer.optString("name")}: $text")
        return entry
    }

    /**
     * Append an entry a mail seam has ALREADY built, under
     * the book's mutation discipline (stamp, save, signal,
     * journal). This seam builds nothing — the entry's
     * construction lives in the seam that calls it
     * (NovaBookMail.fileInbound is construction site #2) —
     * so the honesty gate's two-sites rule stands.
     */
    fun appendFiledEntry(customer: JSONObject, entry: JSONObject, journalText: String) {
        timelineOf(customer).put(entry)
        persist(customer, "file-mail", journalText)
    }

    /**
     * CONSTRUCTION SITE #1 (design §4.2): file a sent email
     * on the record. Called ONLY with what a real send
     * returned (the message id the door named) — a refused
     * or failed send never reaches here, so no entry is
     * ever minted from nothing (honesty gate B6). The
     * entry: kind email_out, by nova, text
     * "Email sent — <subject>", ref carrying the send's
     * message id, thread and quote number when present.
     * Returns the filed entry.
     */
    fun fileEmailOut(
        customer: JSONObject,
        subject: String,
        messageId: String,
        threadId: String?,
        quoteNo: String?
    ): JSONObject {
        val ref = JSONObject()
            .put("mailMessageId", messageId)
        if (!threadId.isNullOrEmpty()) ref.put("threadId", threadId)
        if (!quoteNo.isNullOrEmpty()) ref.put("quoteNo", quoteNo)
        val entry = JSONObject()
            .put("id", novaNewId())
            .put("ts", System.currentTimeMillis())
            .put("kind", "email_out")
            .put("text", "Email sent — $subject")
            .put("by", "nova")
            .put("ref", ref)
        timelineOf(customer).put(entry)
        persist(
            customer, "email-out",
            "Email filed on ${customer.optString("name")}: '$subject' (message $messageId)."
        )
        return entry
    }

    /**
     * Merge [loserId]'s record into [survivorId]'s (design
     * §1.5 — she flags, he decides; this runs only on his
     * word): the loser's deals, tasks and timeline fold
     * into the survivor (entries keep their `ts`; the
     * merged timeline reads in time order), the loser's
     * emails and phones join the survivor's so nothing is
     * lost, the survivor gains a `system` entry naming the
     * merge and the loser's name, and the loser is removed.
     */
    fun mergeCustomers(survivorId: String, loserId: String): Boolean {
        if (survivorId.isEmpty() || loserId.isEmpty() || survivorId == loserId) return false
        val survivor = customerById(survivorId) ?: return false
        val loser = customerById(loserId) ?: return false
        val loserName = loser.optString("name", "")
        val sDeals = dealsOf(survivor)
        val lDeals = loser.optJSONArray("deals")
        if (lDeals != null) for (i in 0 until lDeals.length()) lDeals.optJSONObject(i)?.let { sDeals.put(it) }
        val sTasks = tasksOf(survivor)
        val lTasks = loser.optJSONArray("tasks")
        if (lTasks != null) for (i in 0 until lTasks.length()) lTasks.optJSONObject(i)?.let { sTasks.put(it) }
        val sTimeline = timelineOf(survivor)
        val lTimeline = loser.optJSONArray("timeline")
        if (lTimeline != null) for (i in 0 until lTimeline.length()) lTimeline.optJSONObject(i)?.let { sTimeline.put(it) }
        // The folded timeline reads in time order.
        val entries = mutableListOf<JSONObject>()
        for (i in 0 until sTimeline.length()) sTimeline.optJSONObject(i)?.let { entries.add(it) }
        entries.sortBy { it.optLong("ts", 0L) }
        val sorted = JSONArray()
        entries.forEach { sorted.put(it) }
        survivor.put("timeline", sorted)
        // Contact details fold too — nothing is lost.
        val sEmails = stringList(survivor.optJSONArray("emails")).map { normalizeEmail(it) }.toMutableList()
        for (e in stringList(loser.optJSONArray("emails"))) {
            val n = normalizeEmail(e)
            if (n.isNotEmpty() && n !in sEmails) sEmails.add(n)
        }
        val emailArr = JSONArray()
        sEmails.forEach { emailArr.put(it) }
        survivor.put("emails", emailArr)
        val sPhones = stringList(survivor.optJSONArray("phones")).toMutableList()
        for (p in stringList(loser.optJSONArray("phones"))) {
            if (p !in sPhones) sPhones.add(p)
        }
        val phoneArr = JSONArray()
        sPhones.forEach { phoneArr.put(it) }
        survivor.put("phones", phoneArr)
        timelineOf(survivor).put(
            newEntry(
                "system",
                "Records merged — $loserName's record was folded into this one.",
                "nova",
                JSONObject()
            )
        )
        val arr = customers()
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("id", "") == loserId) {
                arr.remove(i)
                break
            }
        }
        persist(survivor, "merge", "Records merged: $loserName ($loserId) folded into ${survivor.optString("name")} ($survivorId).")
        return true
    }

    // ---------- derivations (pure reads over the store) ----------

    /** The greatest `ts` over the record's CONTACT entries
     *  (design §1.4); the record's `createdAt` when it has
     *  no contact entries at all. */
    fun lastContactAt(customer: JSONObject): Long {
        var best = 0L
        val timeline = customer.optJSONArray("timeline")
        if (timeline != null) {
            for (i in 0 until timeline.length()) {
                val e = timeline.optJSONObject(i) ?: continue
                if (e.optString("kind", "") !in CONTACT_KINDS) continue
                val ts = e.optLong("ts", 0L)
                if (ts > best) best = ts
            }
        }
        return if (best > 0L) best else customer.optLong("createdAt", 0L)
    }

    /** An open deal = a deal whose stage is not the last
     *  stage (design §1.4). With no stages defined, no deal
     *  reads open. */
    fun hasOpenDeal(customer: JSONObject): Boolean {
        val stageCount = stages().size
        if (stageCount == 0) return false
        val deals = customer.optJSONArray("deals") ?: return false
        for (i in 0 until deals.length()) {
            val d = deals.optJSONObject(i) ?: continue
            if (d.optInt("stage", -1) in 0 until stageCount - 1) return true
        }
        return false
    }

    /** Gone quiet (design §1.4): an open deal exists AND
     *  the last contact is older than [QUIET_MS]. */
    fun isQuiet(customer: JSONObject, now: Long): Boolean =
        hasOpenDeal(customer) && now - lastContactAt(customer) > QUIET_MS

    /** One stage's pipeline figures: its name, its deals'
     *  count and their total in cents (null amounts add 0). */
    data class StageData(val name: String, val count: Int, val totalCents: Long)

    /** The pipeline strip (design §1.4): one [StageData]
     *  per stage, in stage order. */
    fun pipelineStripData(): List<StageData> {
        val stageNames = stages()
        val counts = IntArray(stageNames.size)
        val totals = LongArray(stageNames.size)
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val deals = c.optJSONArray("deals") ?: continue
            for (j in 0 until deals.length()) {
                val d = deals.optJSONObject(j) ?: continue
                val s = d.optInt("stage", -1)
                if (s !in stageNames.indices) continue
                counts[s]++
                totals[s] += dealAmountCents(d) ?: 0L
            }
        }
        return stageNames.mapIndexed { idx, name -> StageData(name, counts[idx], totals[idx]) }
    }

    /** The pipeline's worth (design §1.4): the sum over
     *  every stage EXCEPT the last — money still in play.
     *  The last stage's total is money won and stands on
     *  its own chip. */
    fun pipelineWorthCents(): Long =
        pipelineStripData().dropLast(1).sumOf { it.totalCents }

    /** One deal in its pipeline column, with its record —
     *  a column line needs the customer beside the deal. */
    data class PipelineDeal(val customer: JSONObject, val deal: JSONObject)

    /** The pipeline columns (design §2.3): per stage, in
     *  stage order, the deals sitting in it. */
    fun pipelineColumnsData(): List<List<PipelineDeal>> {
        val stageNames = stages()
        val columns = List(stageNames.size) { mutableListOf<PipelineDeal>() }
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val deals = c.optJSONArray("deals") ?: continue
            for (j in 0 until deals.length()) {
                val d = deals.optJSONObject(j) ?: continue
                val s = d.optInt("stage", -1)
                if (s in columns.indices) columns[s].add(PipelineDeal(c, d))
            }
        }
        return columns
    }

    /** One due task with its record; [overdue] marks a due
     *  day before today (said as overdue, never dropped). */
    data class DueTask(val customer: JSONObject, val task: JSONObject, val overdue: Boolean)

    /**
     * Due today + overdue (design §7.1): dated tasks (read
     * through NovaDueDate.readDueAt — 0/absent never a
     * date), not done, whose due day is today or earlier,
     * oldest due first.
     */
    fun dueTasks(now: Long): List<DueTask> {
        val today = NovaDueDate.startOfDay(now)
        val out = mutableListOf<DueTask>()
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val tasks = c.optJSONArray("tasks") ?: continue
            for (j in 0 until tasks.length()) {
                val t = tasks.optJSONObject(j) ?: continue
                if (t.optBoolean("done", false)) continue
                val due = NovaDueDate.readDueAt(t) ?: continue
                if (due > today) continue
                out.add(DueTask(c, t, overdue = due < today))
            }
        }
        return out.sortedBy { NovaDueDate.readDueAt(it.task) ?: Long.MAX_VALUE }
    }

    /**
     * Every DATED open task across the book, flattened for
     * the reminder planner's book source (design §7.2):
     * {taskId, customerId, customerName, text, dueAt,
     * timeMin} — timeMin is JSON null when the task carries
     * none. Oldest due first.
     */
    fun allOpenTasks(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val tasks = c.optJSONArray("tasks") ?: continue
            for (j in 0 until tasks.length()) {
                val t = tasks.optJSONObject(j) ?: continue
                if (t.optBoolean("done", false)) continue
                val due = NovaDueDate.readDueAt(t) ?: continue
                val row = JSONObject()
                    .put("taskId", t.optString("id", ""))
                    .put("customerId", c.optString("id", ""))
                    .put("customerName", c.optString("name", ""))
                    .put("text", t.optString("text", ""))
                    .put("dueAt", due)
                if (t.has("timeMin") && !t.isNull("timeMin")) row.put("timeMin", t.optInt("timeMin"))
                else row.put("timeMin", JSONObject.NULL)
                out.add(row)
            }
        }
        return out.sortedBy { it.optLong("dueAt", Long.MAX_VALUE) }
    }

    /** Search the book over name / company / emails /
     *  phones (design §2.3 — the page's search and the
     *  tool's `search` read the same seam). A blank query
     *  returns every record. */
    fun search(query: String): List<JSONObject> {
        val q = query.trim().lowercase(Locale.US)
        val out = mutableListOf<JSONObject>()
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (q.isEmpty()) {
                out.add(c)
                continue
            }
            val hay = StringBuilder()
                .append(c.optString("name", "")).append('\n')
                .append(c.optString("company", "")).append('\n')
                .append(stringList(c.optJSONArray("emails")).joinToString("\n")).append('\n')
                .append(stringList(c.optJSONArray("phones")).joinToString("\n"))
                .toString().lowercase(Locale.US)
            if (hay.contains(q)) out.add(c)
        }
        return out
    }

    /**
     * Duplicate pairs (design §1.5): two records sharing a
     * normalised email or phone, or sharing normalised
     * name+company. Pairs are flagged, never merged
     * silently — merging is [mergeCustomers], on his word.
     */
    fun duplicatePairs(): List<Pair<JSONObject, JSONObject>> {
        val records = mutableListOf<JSONObject>()
        val arr = customers()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { records.add(it) }
        val out = mutableListOf<Pair<JSONObject, JSONObject>>()
        for (a in records.indices) {
            for (b in a + 1 until records.size) {
                if (isDuplicatePair(records[a], records[b])) out.add(records[a] to records[b])
            }
        }
        return out
    }

    private fun isDuplicatePair(a: JSONObject, b: JSONObject): Boolean {
        val aEmails = stringList(a.optJSONArray("emails")).map { normalizeEmail(it) }.filter { it.isNotEmpty() }.toSet()
        val bEmails = stringList(b.optJSONArray("emails")).map { normalizeEmail(it) }.filter { it.isNotEmpty() }.toSet()
        if (aEmails.intersect(bEmails).isNotEmpty()) return true
        val aPhones = stringList(a.optJSONArray("phones")).map { normalizePhone(it) }.filter { it.isNotEmpty() }.toSet()
        val bPhones = stringList(b.optJSONArray("phones")).map { normalizePhone(it) }.filter { it.isNotEmpty() }.toSet()
        if (aPhones.intersect(bPhones).isNotEmpty()) return true
        val aName = normalizeNamePart(a.optString("name", ""))
        val bName = normalizeNamePart(b.optString("name", ""))
        val aCompany = normalizeNamePart(a.optString("company", ""))
        val bCompany = normalizeNamePart(b.optString("company", ""))
        return aName.isNotEmpty() && aName == bName && aCompany.isNotEmpty() && aCompany == bCompany
    }

    // ---------- money + quotes (pure) ----------

    /** Cents as a display figure: 0 → "$0.00", 5 →
     *  "$0.05", 123456 → "$1,234.56". Pure. */
    fun formatCents(cents: Long): String {
        val neg = cents < 0
        val abs = if (neg) -cents else cents
        val dollars = String.format(Locale.US, "%,d", abs / 100)
        val rem = (abs % 100).toInt().toString().padStart(2, '0')
        return (if (neg) "-$" else "$") + dollars + "." + rem
    }

    /**
     * A quote's body, composed from the record (design
     * §4.2): the deal's title, the record's amount
     * formatted, the business's name from the profile —
     * the amount in the email IS the record's amount, one
     * truth, no re-typing. A deal with no amount says so
     * instead of carrying an invented figure. Pure.
     */
    fun composeQuoteBody(customer: JSONObject, deal: JSONObject): String {
        val biz = profile().optString("businessName", "").trim()
        val title = deal.optString("title", "").trim()
        val amount = dealAmountCents(deal)
        val sb = StringBuilder()
        val name = customer.optString("name", "").trim()
        if (name.isNotEmpty()) sb.append("Hi ").append(name).append(",\n\n")
        sb.append("Quote for ").append(title.ifEmpty { "the work" }).append(": ")
        if (amount != null) sb.append(formatCents(amount)).append(".")
        else sb.append("amount to be confirmed.")
        if (biz.isNotEmpty()) sb.append("\n\n— ").append(biz)
        return sb.toString()
    }

    /**
     * The next quote number (design §4.2): the count of
     * the book's filed quote sends — timeline entries
     * whose ref carries a quoteNo — plus one, as a plain
     * decimal string. Derived at send time from the filed
     * entries themselves, so a number is never reused:
     * the filed entry is permanent.
     */
    fun nextQuoteNo(): String {
        var count = 0
        val arr = customers()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val timeline = c.optJSONArray("timeline") ?: continue
            for (j in 0 until timeline.length()) {
                val e = timeline.optJSONObject(j) ?: continue
                val ref = e.optJSONObject("ref") ?: continue
                if (ref.optString("quoteNo", "").isNotEmpty()) count++
            }
        }
        return (count + 1).toString()
    }

    // ---------- the `book` tool declaration (design §6.1) ----------
    // One tool, operation enum — the house's one-tool-per-
    // domain shape. Descriptions stay tight: the WORKING
    // seat's budget is nearly full, and the trim order of
    // record shortens descriptions before any seat loses
    // the tool.

    const val BOOK_DESC =
        "The customer book: records with deals, tasks, a timeline. Ops: overview, due (today + overdue), search, record, add, log (call/note/payment/deal/task — email kinds refused), move, task, send (email at the record address; a quote carries the deal amount), quiet, duplicates. amount_cents is integer cents; omit for no amount."

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()
    private fun boolOa(desc: String): JSONObject = NovaToolSchema.boolOa(desc)
    private fun boolG(): JSONObject = NovaToolSchema.boolG()

    private fun opOa(): JSONObject {
        val e = JSONArray()
        for (v in listOf("overview", "due", "search", "record", "add", "log", "move", "task", "send", "quiet", "duplicates")) e.put(v)
        return JSONObject().put("type", "string").put("description", "Operation.").put("enum", e)
    }

    private fun opG(): JSONObject {
        val e = JSONArray()
        for (v in listOf("overview", "due", "search", "record", "add", "log", "move", "task", "send", "quiet", "duplicates")) e.put(v)
        return JSONObject().put("type", "STRING").put("enum", e)
    }

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun oaBookTool(): JSONObject = oaTool(
        "book", BOOK_DESC,
        JSONObject()
            .put("operation", opOa())
            .put("op", strOa("Operation, fallback spelling."))
            .put("customer", strOa("Customer or company."))
            .put("name", strOa("Name fallback."))
            .put("company", strOa("Company fallback."))
            .put("query", strOa("For search."))
            .put("kind", strOa("Log kind / quote."))
            .put("text", strOa("Log / task / send text."))
            .put("stage", strOa("Stage, for move."))
            .put("amount_cents", intOa("Integer cents."))
            .put("due_at", intOa("Due day, epoch ms."))
            .put("dueAt", intOa("due_at, fallback spelling."))
            .put("due", strOa("Due date, yyyy-MM-dd."))
            .put("time_min", intOa("Minutes past midnight."))
            .put("timeMin", intOa("time_min, fallback spelling."))
            .put("task_id", strOa("Task id."))
            .put("deal_id", strOa("Deal id."))
            .put("deal", strOa("Deal title."))
            .put("done", boolOa("Task: mark done."))
            .put("action", strOa("Task action: complete."))
            .put("subject", strOa("Send subject.")),
        listOf("operation")
    )

    fun gBookTool(): JSONObject = gTool(
        "book", BOOK_DESC,
        JSONObject()
            .put("operation", opG())
            .put("op", strG())
            .put("customer", strG())
            .put("name", strG())
            .put("company", strG())
            .put("query", strG())
            .put("kind", strG())
            .put("text", strG())
            .put("stage", strG())
            .put("amount_cents", intG())
            .put("due_at", intG())
            .put("dueAt", intG())
            .put("due", strG())
            .put("time_min", intG())
            .put("timeMin", intG())
            .put("task_id", strG())
            .put("deal_id", strG())
            .put("deal", strG())
            .put("done", boolG())
            .put("action", strG())
            .put("subject", strG()),
        listOf("operation")
    )
}
