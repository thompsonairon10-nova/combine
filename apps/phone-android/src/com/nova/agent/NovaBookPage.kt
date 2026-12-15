package com.nova.agent

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * NovaBookPage — the Book tab's two screens (vc129): the
 * overview (with its Pipeline toggle) and one customer's
 * record. Built on the NovaFeedsPage page-construction
 * pattern: a scrolled column in the screen box, rendered
 * fresh on every show().
 *
 * The page holds NO state beyond the search query string
 * and the overview/pipeline toggle. It shapes NO display
 * line of its own: every line it renders comes from
 * NovaBookCardLines (the one shaping seam the chat cards
 * also consume, so the tab and a card in the thread can
 * never disagree) or from NovaBook's data seams
 * (profile / pipelineStripData / pipelineColumnsData /
 * suggestions / search), with amounts formatted only
 * through NovaBook.formatCents.
 */
object NovaBookPage {

    /** The overview's search query — the page's only text
     *  state; the list re-renders from NovaBook.search on
     *  every change. */
    private var searchQuery: String = ""

    /** The overview/pipeline toggle — the page's only view
     *  state. */
    private var showPipeline: Boolean = false

    // ---------- overview ----------

    fun page(act: NovaMainActivity, box: LinearLayout) {
        // The book's mail look (design §4.3): opening the
        // Book runs the one inbound check; the door is
        // quiet on failure.
        try { NovaBookDoor.checkMailOnOpen() } catch (e: Exception) { }

        val inner = scrollBox(act, box)
        val profile = try { NovaBook.profile() } catch (e: Exception) { JSONObject() }

        if (!profile.optBoolean("setupDone", false)) {
            // The preview's empty book: nothing is set up
            // yet, and setup itself lives in chat.
            NovaScreens.bodyText(
                act, inner,
                "Your book is empty. Nova sets it up with you in chat — what the business is, what your stages are called, and whether to start from your phone contacts."
            )
            NovaScreens.actionButton(act, inner, "Start setup in chat") {
                NovaBookFlow.startSetup(act)
            }
            return
        }

        // Business-name header, from the profile.
        val businessName = profile.optString("businessName", "")
        if (businessName.isNotEmpty()) {
            val head = NovaUi.text(act, businessName, 17f, act.theme.text, bold = true)
            head.setPadding(0, NovaUi.dp(act, 2), 0, NovaUi.dp(act, 2))
            inner.addView(head)
        }
        val sells = profile.optString("sells", "")
        if (sells.isNotEmpty()) NovaScreens.mutedText(act, inner, sells)

        val customerCount = try { NovaBook.search("").size } catch (e: Exception) { 0 }
        val skeleton = customerCount == 0

        // Overview / Pipeline toggle.
        val overviewBody = LinearLayout(act)
        overviewBody.orientation = LinearLayout.VERTICAL
        val pipelineBody = LinearLayout(act)
        pipelineBody.orientation = LinearLayout.VERTICAL
        val overviewChip = toggleChip(act, "Overview", !showPipeline)
        val pipelineChip = toggleChip(act, "Pipeline", showPipeline)
        val toggleRow = LinearLayout(act)
        toggleRow.orientation = LinearLayout.HORIZONTAL
        toggleRow.setPadding(0, NovaUi.dp(act, 6), 0, NovaUi.dp(act, 6))
        toggleRow.addView(overviewChip)
        toggleRow.addView(pipelineChip)
        inner.addView(toggleRow)
        fun applyToggle() {
            overviewBody.visibility = if (showPipeline) View.GONE else View.VISIBLE
            pipelineBody.visibility = if (showPipeline) View.VISIBLE else View.GONE
            styleToggleChip(act, overviewChip, !showPipeline)
            styleToggleChip(act, pipelineChip, showPipeline)
        }
        overviewChip.setOnClickListener { showPipeline = false; applyToggle() }
        pipelineChip.setOnClickListener { showPipeline = true; applyToggle() }
        inner.addView(overviewBody)
        inner.addView(pipelineBody)
        applyToggle()

        buildPipelineBody(act, pipelineBody)

        // The pipeline strip rides both overview states
        // (running and skeleton — at $0 when empty).
        overviewBody.addView(pipelineStrip(act))

        if (skeleton) {
            NovaScreens.section(act, overviewBody, "Due today")
            NovaScreens.mutedText(act, overviewBody, "Nothing due — the book is empty.")
            NovaScreens.bodyText(
                act, overviewBody,
                "All set — the book is ready and empty. When the first customer comes, add them with the button below — the form is right here in the tab — or tell Nova in chat and she'll start the card there."
            )
            // vc138 (FORM-IN-TAB ruling, 2026-11-21): the
            // skeleton book carries the same in-tab add
            // button as the running book.
            NovaScreens.actionButton(act, overviewBody, "+ New customer") {
                act.show("bookAdd")
            }
            standingDraftRow(act, overviewBody)
            return
        }

        // vc138 (FORM-IN-TAB ruling, 2026-11-21): the
        // button opens the in-tab form (NovaBookForm) —
        // adding inside the tab no longer bounces to chat;
        // the chat road stays for when he doesn't want to
        // go inside the tab.
        NovaScreens.actionButton(act, overviewBody, "+ New customer") {
            act.show("bookAdd")
        }
        standingDraftRow(act, overviewBody)

        // Unknown-sender suggestions wait on his word; the
        // row doors into chat, where the suggestion card
        // waits (design §4.3).
        val suggestionCount = try { NovaBook.suggestions().length() } catch (e: Exception) { 0 }
        if (suggestionCount > 0) {
            NovaScreens.row(
                act, overviewBody,
                "New mail — not in the book ($suggestionCount)",
                "Tap to review in chat",
                1
            ) {
                act.show("chat")
                val chatId = NovaChat.activeChat().optString("id", "")
                NovaBookDoor.postPendingSuggestionCard(chatId, fromOwnerTap = true)
            }
        }

        // vc140 (A5): the Book's proactive chat voice is
        // the owner's switch, here on the Book's own tab,
        // default OFF — while off the Book speaks in chat
        // only when spoken to; filing, the tab and
        // asked-for Book work are untouched either way.
        val bookChatOn = NovaBookDoor.chatProactiveOn()
        NovaScreens.row(
            act, overviewBody,
            if (bookChatOn) "Book in chat — On" else "Book in chat — Off",
            if (bookChatOn) {
                "The Book may post new-sender cards and due-task reminders in chat. Tap to turn off."
            } else {
                "The Book stays out of chat until you ask it. Tap to let it post new-sender cards and due-task reminders."
            },
            1
        ) {
            try {
                NovaStore.settings().put("bookChatProactive", !bookChatOn)
                NovaStore.saveNow()
            } catch (e: Exception) {
                // The row re-renders with the stored value.
            }
            act.show("book")
        }

        NovaScreens.section(act, overviewBody, "Due today")
        val dueLines = try {
            NovaBookCardLines.dueLines(System.currentTimeMillis())
        } catch (e: Exception) {
            emptyList<String>()
        }
        if (dueLines.isEmpty()) {
            NovaScreens.mutedText(act, overviewBody, "Nothing due today.")
        } else {
            for (line in dueLines) NovaScreens.bodyText(act, overviewBody, line)
        }

        NovaScreens.section(act, overviewBody, "Customers")
        val searchInput = NovaScreens.styledInput(act)
        searchInput.hint = "Search the book…"
        searchInput.setText(searchQuery)
        searchInput.setTextColor(act.theme.text)
        searchInput.setHintTextColor(act.theme.muted)
        overviewBody.addView(searchInput)
        val listBox = LinearLayout(act)
        listBox.orientation = LinearLayout.VERTICAL
        overviewBody.addView(listBox)
        renderCustomerList(act, listBox)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { }
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                if (q != searchQuery) {
                    searchQuery = q
                    renderCustomerList(act, listBox)
                }
            }
        })
    }

    /** The pipeline strip: one chip per stage — name,
     *  total, deal count — from NovaBook.pipelineStripData.
     *  When the seam returns nothing, the profile's stage
     *  names stand at $0 (the skeleton book's strip). */
    private fun pipelineStrip(act: NovaMainActivity): View {
        val scroll = HorizontalScrollView(act)
        scroll.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        scroll.addView(row)
        val strip = try { NovaBook.pipelineStripData() } catch (e: Exception) { emptyList<NovaBook.StageData>() }
        if (strip.isEmpty()) {
            val stages = try { NovaBook.stages() } catch (e: Exception) { emptyList<String>() }
            for (name in stages) {
                row.addView(stageChip(act, name, NovaBook.formatCents(0L), 0))
            }
            return scroll
        }
        for (item in strip) {
            row.addView(stageChip(act, item.name, NovaBook.formatCents(item.totalCents), item.count))
        }
        return scroll
    }

    private fun stageChip(act: NovaMainActivity, name: String, total: String, count: Int): View {
        val chip = LinearLayout(act)
        chip.orientation = LinearLayout.VERTICAL
        chip.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 8), NovaUi.dp(act, 12), NovaUi.dp(act, 8))
        chip.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
        chip.addView(NovaUi.text(act, name, 11f, act.theme.muted))
        val totalView = NovaUi.text(act, total, 15f, act.theme.text, bold = true)
        totalView.setPadding(0, NovaUi.dp(act, 2), 0, 0)
        chip.addView(totalView)
        chip.addView(NovaUi.text(act, if (count == 1) "1 deal" else "$count deals", 11.5f, act.theme.muted))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.rightMargin = NovaUi.dp(act, 8)
        chip.layoutParams = lp
        return chip
    }

    /** The searchable customer list: one card per record,
     *  its lines wholly from NovaBookCardLines.customerLines;
     *  a tap opens the record screen. */
    private fun renderCustomerList(act: NovaMainActivity, listBox: LinearLayout) {
        listBox.removeAllViews()
        val results = try { NovaBook.search(searchQuery) } catch (e: Exception) { emptyList<JSONObject>() }
        if (results.isEmpty()) {
            NovaScreens.mutedText(
                act, listBox,
                if (searchQuery.isEmpty()) "No customers yet." else "Nobody in the book matches that."
            )
            return
        }
        for (customer in results) {
            val customerId = customer.optString("id", "")
            val lines = try {
                NovaBookCardLines.customerLines(customer)
            } catch (e: Exception) {
                emptyList<String>()
            }
            val card = LinearLayout(act)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 10))
            card.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
            if (lines.isEmpty()) {
                card.addView(NovaUi.text(act, customer.optString("name", "Customer"), 14.5f, act.theme.text, bold = true))
            } else {
                lines.forEachIndexed { idx, line ->
                    if (idx == 0) {
                        card.addView(NovaUi.text(act, line, 14.5f, act.theme.text, bold = true))
                    } else {
                        val sub = NovaUi.text(act, line, 12.5f, act.theme.muted)
                        sub.setPadding(0, NovaUi.dp(act, 2), 0, 0)
                        card.addView(sub)
                    }
                }
            }
            if (customerId.isNotEmpty()) {
                card.setOnClickListener { act.show("bookCustomer", customerId) }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = NovaUi.dp(act, 8)
            listBox.addView(card, lp)
        }
    }

    /** The pipeline columns: one column per stage (name +
     *  total at its head) with its deals as cards, from
     *  NovaBook.pipelineColumnsData. NovaBookCardLines has
     *  no deal-line seam, so a deal card renders from the
     *  column data's own fields — title, customer, and the
     *  amount through NovaBook.formatCents only. */
    private fun buildPipelineBody(act: NovaMainActivity, body: LinearLayout) {
        val columns = try { NovaBook.pipelineColumnsData() } catch (e: Exception) { emptyList<List<NovaBook.PipelineDeal>>() }
        if (columns.isEmpty()) {
            NovaScreens.mutedText(act, body, "Nothing in the pipeline yet.")
            return
        }
        // Column heads (stage name + total) come from the
        // strip seam — pipelineColumnsData and
        // pipelineStripData share the one stage order.
        val stages = try { NovaBook.stages() } catch (e: Exception) { emptyList<String>() }
        val strip = try { NovaBook.pipelineStripData() } catch (e: Exception) { emptyList<NovaBook.StageData>() }
        val scroll = HorizontalScrollView(act)
        scroll.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        scroll.addView(row)
        body.addView(scroll)
        for (i in columns.indices) {
            val deals = columns[i]
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            val colLp = LinearLayout.LayoutParams(NovaUi.dp(act, 218), ViewGroup.LayoutParams.WRAP_CONTENT)
            colLp.rightMargin = NovaUi.dp(act, 10)
            row.addView(col, colLp)

            val head = LinearLayout(act)
            head.orientation = LinearLayout.VERTICAL
            head.setPadding(NovaUi.dp(act, 10), NovaUi.dp(act, 8), NovaUi.dp(act, 10), NovaUi.dp(act, 8))
            head.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
            head.addView(NovaUi.text(act, stages.getOrNull(i) ?: "", 11f, act.theme.muted))
            val headTotal = NovaBook.formatCents(strip.getOrNull(i)?.totalCents ?: 0L)
            val headTotalView = NovaUi.text(act, headTotal, 14.5f, act.theme.text, bold = true)
            headTotalView.setPadding(0, NovaUi.dp(act, 2), 0, 0)
            head.addView(headTotalView)
            col.addView(head)

            for (pd in deals) {
                val deal = pd.deal
                val customer = pd.customer
                val card = LinearLayout(act)
                card.orientation = LinearLayout.VERTICAL
                card.setPadding(NovaUi.dp(act, 10), NovaUi.dp(act, 9), NovaUi.dp(act, 10), NovaUi.dp(act, 9))
                card.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
                card.addView(NovaUi.text(act, deal.optString("title", ""), 13.5f, act.theme.text, bold = true))
                val custName = customer.optString("name", "")
                val custCompany = customer.optString("company", "")
                val customerLine = when {
                    custName.isNotEmpty() && custCompany.isNotEmpty() && custCompany != custName -> "$custName ($custCompany)"
                    custName.isNotEmpty() -> custName
                    else -> custCompany
                }
                if (customerLine.isNotEmpty()) {
                    val custView = NovaUi.text(act, customerLine, 12f, act.theme.muted)
                    custView.setPadding(0, NovaUi.dp(act, 2), 0, 0)
                    card.addView(custView)
                }
                val amountCents = NovaBook.dealAmountCents(deal)
                val amountLine = if (amountCents != null) NovaBook.formatCents(amountCents) else "no amount yet"
                val amountView = NovaUi.text(act, amountLine, 13f, act.theme.text)
                amountView.setPadding(0, NovaUi.dp(act, 4), 0, 0)
                card.addView(amountView)
                val dealCustomerId = customer.optString("id", "")
                if (dealCustomerId.isNotEmpty()) {
                    card.setOnClickListener { act.show("bookCustomer", dealCustomerId) }
                }
                val cardLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                cardLp.topMargin = NovaUi.dp(act, 8)
                col.addView(card, cardLp)
            }
        }
    }

    // ---------- one customer's record ----------

    fun customerPage(act: NovaMainActivity, box: LinearLayout, customerId: String) {
        val inner = scrollBox(act, box)

        val back = NovaUi.text(act, "‹ Back to the book", 14f, act.theme.text)
        back.setPadding(0, NovaUi.dp(act, 4), 0, NovaUi.dp(act, 10))
        back.setOnClickListener { act.show("book") }
        inner.addView(back)

        val record = findCustomer(customerId)
        if (record == null) {
            NovaScreens.mutedText(act, inner, "That customer is not in the book anymore.")
            return
        }

        // Record head: the record's own name + company.
        val name = record.optString("name", "Customer")
        val nameView = NovaUi.text(act, name, 19f, act.theme.text, bold = true)
        inner.addView(nameView)
        val company = record.optString("company", "")
        if (company.isNotEmpty()) NovaScreens.mutedText(act, inner, company)

        // The record's stored number drives Call / Message
        // (design §8.3): the number acted on is the record's,
        // read from the store, never re-typed.
        val phones = record.optJSONArray("phones")
        val number = if (phones != null && phones.length() > 0) {
            phones.optString(0, "")
        } else {
            record.optString("phone", "")
        }
        val hasNumber = number.isNotEmpty()

        // The record's stored address drives Email the same
        // way (design §4.2): the address acted on is the
        // record's first stored email, read from the store,
        // never re-typed — the book send operation's own
        // primary-email rule (NovaBookTool).
        val emails = record.optJSONArray("emails")
        var email = ""
        if (emails != null) {
            for (i in 0 until emails.length()) {
                val e = emails.optString(i, "").trim()
                if (e.isNotEmpty()) {
                    email = e
                    break
                }
            }
        }
        val hasEmail = email.isNotEmpty()

        val actions = LinearLayout(act)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(0, NovaUi.dp(act, 8), 0, NovaUi.dp(act, 4))
        inner.addView(actions)

        val callBtn = NovaScreens.styledButton(act)
        callBtn.text = "Call"
        callBtn.isEnabled = hasNumber
        if (hasNumber) {
            callBtn.setOnClickListener {
                runPhoneLeg {
                    NovaPhoneTools.runCallPhoneTool(
                        JSONObject().put("action", "place").put("target", number)
                    )
                }
            }
        }
        actions.addView(callBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val messageBtn = NovaScreens.styledButton(act)
        messageBtn.text = "Message"
        messageBtn.isEnabled = hasNumber
        val messageLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        messageLp.leftMargin = NovaUi.dp(act, 8)
        actions.addView(messageBtn, messageLp)

        // vc138: the record's Edit door — the same in-tab
        // form as Add, prefilled (NovaBookForm.editPage).
        // Before vc138 a record's fields could never be
        // corrected in the tab at all.
        NovaScreens.actionButton(act, inner, "Edit") {
            act.show("bookEdit", customerId)
        }

        val emailBtn = NovaScreens.styledButton(act)
        emailBtn.text = "Email"
        emailBtn.isEnabled = hasEmail
        val emailLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        emailLp.leftMargin = NovaUi.dp(act, 8)
        actions.addView(emailBtn, emailLp)

        if (!hasEmail) {
            // Disabled with the reason on its own line —
            // never a guessed address, never a silent
            // no-op, and no send is attempted (the
            // no-number line's own form).
            NovaScreens.mutedText(act, inner, "No email address on this record")
        } else {
            // Email reveals its compose row in place (the
            // Message row's own form — this app carries no
            // separate mail compose surface): the record's
            // address stands prefilled on the To line, his
            // subject and words go in the fields, and Send
            // email runs the real send seam
            // (NovaMail.sendMessage — caps, the messages
            // gate and the verified from-address inside it,
            // never bypassed) off the UI thread, filing the
            // landed send on the record exactly as the book
            // `send` operation does (NovaBook.fileEmailOut).
            // A refusal files nothing and its own words are
            // the result told in the thread.
            emailBtn.setOnClickListener {
                if (inner.findViewWithTag<View>("bookEmailRow") != null) return@setOnClickListener
                val row = LinearLayout(act)
                row.orientation = LinearLayout.VERTICAL
                row.tag = "bookEmailRow"
                NovaScreens.mutedText(act, row, "To: $email")
                val subjectInput = NovaScreens.styledInput(act)
                subjectInput.hint = "Subject"
                subjectInput.setTextColor(act.theme.text)
                subjectInput.setHintTextColor(act.theme.muted)
                row.addView(subjectInput)
                val bodyInput = NovaScreens.styledInput(act)
                bodyInput.hint = "Email to $name"
                bodyInput.setTextColor(act.theme.text)
                bodyInput.setHintTextColor(act.theme.muted)
                row.addView(bodyInput)
                NovaScreens.secondaryButton(act, row, "Send email") {
                    val subject = subjectInput.text.toString().trim()
                    val body = bodyInput.text.toString().trim()
                    if (subject.isEmpty()) {
                        NovaChat.surfaceNote("Email not sent — no subject was given.")
                        return@secondaryButton
                    }
                    if (body.isEmpty()) {
                        NovaChat.surfaceNote("Email not sent — no text was given; there is nothing to send.")
                        return@secondaryButton
                    }
                    runPhoneLeg {
                        when (val r = NovaMail.sendMessage(email, subject, body)) {
                            is NovaMail.SendMessageResult.Refused -> r.text
                            is NovaMail.SendMessageResult.Ok -> {
                                val fresh = findCustomer(customerId) ?: record
                                NovaBook.fileEmailOut(fresh, subject, r.messageId, r.threadId, null)
                                val idPhrase = if (r.messageId.isNotEmpty()) {
                                    " AgentMail named it message ${r.messageId}."
                                } else {
                                    ""
                                }
                                "Email sent to $name at $email — subject \"$subject\".$idPhrase It is filed on the record as an email_out entry."
                            }
                        }
                    }
                }
                val insertAt = inner.indexOfChild(actions) + 1
                inner.addView(row, insertAt)
            }
        }

        if (!hasNumber) {
            // Disabled with the reason on its own line —
            // never a guessed number, never a silent no-op,
            // and no tool call is made.
            NovaScreens.mutedText(act, inner, "No number on this record")
        } else {
            // Message reveals its compose row in place (the
            // sms send leg needs his words); the row is
            // view-local, added at most once.
            messageBtn.setOnClickListener {
                if (inner.findViewWithTag<View>("bookMessageRow") != null) return@setOnClickListener
                val row = LinearLayout(act)
                row.orientation = LinearLayout.VERTICAL
                row.tag = "bookMessageRow"
                val input = NovaScreens.styledInput(act)
                input.hint = "Message to $name"
                input.setTextColor(act.theme.text)
                input.setHintTextColor(act.theme.muted)
                row.addView(input)
                NovaScreens.secondaryButton(act, row, "Send text") {
                    val text = input.text.toString().trim()
                    if (text.isEmpty()) return@secondaryButton
                    runPhoneLeg {
                        NovaPhoneTools.runSmsTool(
                            JSONObject()
                                .put("action", "send")
                                .put("address", number)
                                .put("text", text)
                        )
                    }
                }
                val insertAt = inner.indexOfChild(actions) + 1
                inner.addView(row, insertAt)
            }
        }

        // Deal card + tasks + the FULL timeline, wholly
        // from the seam (full = true: the whole timeline,
        // no foot line).
        val lines = try {
            NovaBookCardLines.recordLines(record, true)
        } catch (e: Exception) {
            emptyList<String>()
        }
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        card.background = NovaUi.flatCard(act, NovaTheme.Radius.MEDIUM)
        if (lines.isEmpty()) {
            card.addView(NovaUi.text(act, "Nothing on this record yet.", 13.5f, act.theme.muted))
        } else {
            for (line in lines) {
                val tv = NovaUi.text(act, line, 13.5f, act.theme.text)
                tv.setPadding(0, NovaUi.dp(act, 3), 0, NovaUi.dp(act, 3))
                card.addView(tv)
            }
        }
        val cardLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        cardLp.topMargin = NovaUi.dp(act, 8)
        inner.addView(card, cardLp)
    }

    /** One record by id, resolved through the book's
     *  by-id seam (NovaBook.customerById). Null — an empty
     *  id, a deleted record, a failed read — renders the
     *  record screen's not-found line in customerPage. */
    private fun findCustomer(customerId: String): JSONObject? {
        if (customerId.isEmpty()) return null
        return try { NovaBook.customerById(customerId) } catch (e: Exception) { null }
    }

    /** A phone leg runs off the UI thread (the house
     *  pattern); its result is told in the thread. The
     *  leg's own bridge check + gate discipline stand
     *  inside the tool — this door adds none of its own. */
    private fun runPhoneLeg(leg: () -> String) {
        val t = Thread {
            val result = try {
                leg()
            } catch (e: Exception) {
                "That didn't go through: ${e.message ?: e.javaClass.simpleName}"
            }
            NovaChat.surfaceNote(result)
        }
        t.isDaemon = true
        t.name = "nova-book-phone"
        t.start()
    }

    // ---------- small view helpers (the Feeds pattern) ----------

    private fun toggleChip(act: NovaMainActivity, label: String, active: Boolean): android.widget.TextView {
        val tv = NovaUi.text(
            act, label, 13.5f,
            if (active) NovaTheme.onPrimary() else NovaTheme.secondaryText()
        )
        tv.setPadding(NovaUi.dp(act, 14), NovaUi.dp(act, 7), NovaUi.dp(act, 14), NovaUi.dp(act, 7))
        tv.background = if (active) {
            NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
        } else {
            NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.rightMargin = NovaUi.dp(act, 8)
        tv.layoutParams = lp
        return tv
    }

    private fun styleToggleChip(act: NovaMainActivity, chip: android.widget.TextView, active: Boolean) {
        chip.setTextColor(if (active) NovaTheme.onPrimary() else NovaTheme.secondaryText())
        chip.background = if (active) {
            NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
        } else {
            NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        }
    }

    private fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }

    /** vc138: the standing-draft row. When an add draft
     *  stands (left by the chat road, parked or not),
     *  NovaBookFlow.standingAddSummary names its state in
     *  one honest line, and the row offers the two doors
     *  on it: resume it in the in-tab form (the draft is
     *  adopted out of the flow into NovaBookForm), or
     *  clear it for good. Nothing renders when no draft
     *  stands. */
    private fun standingDraftRow(act: NovaMainActivity, parent: LinearLayout) {
        val summary = try {
            NovaBookFlow.standingAddSummary()
        } catch (e: Exception) {
            null
        } ?: return
        NovaScreens.section(act, parent, "Draft standing")
        NovaScreens.bodyText(act, parent, summary)
        NovaScreens.secondaryButton(act, parent, "Resume in the form") {
            val d = try {
                NovaBookFlow.adoptStandingAddDraft()
            } catch (e: Exception) {
                null
            }
            if (d != null) NovaBookForm.openAddWithDraft(act, d)
        }
        NovaScreens.secondaryButton(act, parent, "Clear the draft") {
            try { NovaBookFlow.discardStandingAddDraft() } catch (e: Exception) { }
            act.show("book")
        }
    }
}
