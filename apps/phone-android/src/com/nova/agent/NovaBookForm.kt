package com.nova.agent

import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaBookForm — the Book tab's in-tab customer form
 * (vc138): the Add customer form and the Edit customer
 * form are one surface, per the owner-APPROVED design of
 * record (~/workspace/nova-ui-walkthrough/book-inside-preview.html)
 * and the owner's FORM-IN-TAB ruling (2026-11-21): inside
 * the Book tab the form is the primary road for adding a
 * customer; the chat road is the side road.
 *
 * The form builds NO add logic of its own. On Save it
 * fills the one form draft shape the charter fixes
 * ({name, company, emails[], phones[], address, notes,
 * hasDeal, dealTitle, stageIdx, amountSet, amountCents,
 * nextText, nextDueAt?, editDealId, origNextText}) and
 * hands it to NovaBookFlow's own finish seams
 * (formDuplicate / formCreate / formMerge / formEdit) —
 * the same finish the chat machine runs, so the tab and
 * chat can never create a record two different ways.
 * Amounts are formatted only through NovaBook.formatCents,
 * and a blank amount is no amount — never an invented
 * figure.
 *
 * State discipline follows NovaBookPage's own pattern:
 * the field values live in this object's vars, and every
 * step (stage chip tap, Save, Back to the form) re-renders
 * the screen through act.show, reading the state back in.
 */
object NovaBookForm {

    // ---------- form state (the page's field values) ----------

    private var fName: String = ""
    private var fCompany: String = ""
    private var fPhone: String = ""
    private var fEmail: String = ""
    private var fAddress: String = ""
    private var fDealTitle: String = ""
    private var fStageIdx: Int = 0
    private var fAmountText: String = ""
    private var fNextText: String = ""
    private var fNotes: String = ""

    /** The inline error line standing on the form or the
     *  review, or "" when there is none. */
    private var errorLine: String = ""

    /** Which form stands: false = add, true = edit of
     *  [formCustomerId]. */
    private var formEditMode: Boolean = false
    private var formCustomerId: String = ""

    /** The record the edit form's values were prefilled
     *  from, so a re-render (stage chip, a failed Save)
     *  never re-prefills over what he has typed. "" when
     *  the edit form has not been loaded. */
    private var loadedEditId: String = ""

    /** Edit-only draft legs: the first deal's id ("" when
     *  the record has no deal — the form's job section is
     *  then adding the first job) and the next step's
     *  original text, so the finish can tell a changed
     *  next step from an untouched one. */
    private var editDealId: String = ""
    private var origNextText: String = ""

    // ---------- review state ----------

    /** The draft standing at review, or null when the form
     *  itself stands. [reviewDup] is the duplicate the
     *  finish's check found, or null. */
    private var reviewDraft: JSONObject? = null
    private var reviewDup: JSONObject? = null

    /** Which form the standing review belongs to, so a
     *  review left by one screen never renders on the
     *  other. */
    private var reviewIsEdit: Boolean = false
    private var reviewEditId: String = ""

    // The live inputs of the standing render, so a stage
    // chip tap can capture what he has typed before the
    // re-render throws the views away.
    private var inName: EditText? = null
    private var inCompany: EditText? = null
    private var inPhone: EditText? = null
    private var inEmail: EditText? = null
    private var inAddress: EditText? = null
    private var inDeal: EditText? = null
    private var inAmount: EditText? = null
    private var inNext: EditText? = null
    private var inNotes: EditText? = null

    // ---------- entry points ----------

    /** The Add customer form (owner ruling, FORM-IN-TAB,
     *  2026-11-21): the Book tab's "+ New customer" button
     *  lands here, inside the tab — no bounce to chat. */
    fun addPage(act: NovaMainActivity, box: LinearLayout) {
        // An edit form left standing (never cancelled or
        // saved) does not bleed into a fresh add.
        if (loadedEditId.isNotEmpty()) clearState()
        formEditMode = false
        formCustomerId = ""
        if (reviewDraft != null && reviewIsEdit) {
            reviewDraft = null
            reviewDup = null
        }
        val draft = reviewDraft
        if (draft != null) {
            renderReview(act, box, draft, edit = false, customerId = "")
            return
        }
        renderForm(act, box, edit = false, customerId = "")
    }

    /** The Edit customer form: the same form as
     *  [addPage], prefilled from the record (see
     *  [prefillFromRecord]). A record that is gone renders
     *  the not-found line and a way back. */
    fun editPage(act: NovaMainActivity, box: LinearLayout, customerId: String) {
        formEditMode = true
        formCustomerId = customerId
        if (reviewDraft != null && (!reviewIsEdit || reviewEditId != customerId)) {
            reviewDraft = null
            reviewDup = null
        }
        val draft = reviewDraft
        if (draft != null) {
            renderReview(act, box, draft, edit = true, customerId = customerId)
            return
        }
        if (loadedEditId != customerId) {
            val record = try { NovaBook.customerById(customerId) } catch (e: Exception) { null }
            if (record == null) {
                val inner = scrollBox(act, box)
                NovaScreens.mutedText(act, inner, "That customer is not in the book anymore.")
                NovaScreens.secondaryButton(act, inner, "Back to the book") {
                    act.show("book")
                }
                return
            }
            prefillFromRecord(record)
            loadedEditId = customerId
        }
        renderForm(act, box, edit = true, customerId = customerId)
    }

    /** Seed the add form from a standing add draft the
     *  chat road left behind (the Book tab's "Resume in
     *  the form" button): NovaBookFlow.adoptStandingAddDraft
     *  hands the draft over, and its values stand in the
     *  form's fields when the form opens. */
    fun openAddWithDraft(act: NovaMainActivity, d: JSONObject) {
        clearState()
        fName = d.optString("name", "")
        fCompany = d.optString("company", "")
        fPhone = firstOf(d.optJSONArray("phones"))
        fEmail = firstOf(d.optJSONArray("emails"))
        fAddress = d.optString("address", "")
        fNotes = d.optString("notes", "")
        if (d.optBoolean("hasDeal", false)) {
            fDealTitle = d.optString("dealTitle", "")
            fStageIdx = d.optInt("stageIdx", 0)
        }
        if (d.optBoolean("amountSet", false)) {
            fAmountText = NovaBook.formatCents(d.optLong("amountCents", 0L))
        }
        fNextText = d.optString("nextText", "")
        act.show("bookAdd")
    }

    // ---------- the form render ----------

    /** The form itself: the preview's fields — Name
     *  (required), Company, Phone, Email, Address, then
     *  the "First job" section (job title, stage chips,
     *  amount, next step) and Notes. */
    private fun renderForm(act: NovaMainActivity, box: LinearLayout, edit: Boolean, customerId: String) {
        val inner = scrollBox(act, box)

        if (errorLine.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, errorLine)
        }

        inName = field(act, inner, "Name", "Who are they?", fName)
        inCompany = field(act, inner, "Company", "Their business, if they have one", fCompany)
        inPhone = field(act, inner, "Phone", "(555) 000-0000", fPhone)
        inEmail = field(act, inner, "Email", "name@example.com", fEmail)
        inAddress = field(act, inner, "Address", "Street, city", fAddress)

        // The preview's "First job" section: in edit mode
        // on a record with no deal, this same section is
        // adding the record's first job.
        NovaScreens.section(act, inner, "First job")
        inDeal = field(act, inner, "Job", "What do they want done?", fDealTitle)

        // Stage chips: the business's own stage names, or
        // the usual four when the profile carries none.
        NovaScreens.mutedText(act, inner, "Stage")
        val stages = stageNames()
        if (fStageIdx < 0 || fStageIdx >= stages.size) fStageIdx = 0
        val chipScroll = HorizontalScrollView(act)
        chipScroll.isHorizontalScrollBarEnabled = false
        val chipRow = LinearLayout(act)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipScroll.addView(chipRow)
        for (i in stages.indices) {
            chipRow.addView(stageChip(act, stages[i], i == fStageIdx) {
                captureInputs()
                fStageIdx = i
                reshow(act)
            })
        }
        inner.addView(chipScroll)

        inAmount = field(act, inner, "Amount", "Leave blank if it isn't set yet", fAmountText)
        inNext = field(act, inner, "Next step", "e.g. Call to confirm Friday's time", fNextText)
        inNotes = field(act, inner, "Notes", "Anything worth remembering about them", fNotes)
        inNotes?.minLines = 3

        NovaScreens.actionButton(act, inner, if (edit) "Save changes" else "Save customer") {
            onSave(act, edit, customerId)
        }
        NovaScreens.secondaryButton(act, inner, "Cancel") {
            clearState()
            if (edit) act.show("bookCustomer", customerId) else act.show("book")
        }
    }

    /** One labelled field in the preview's shape: a muted
     *  label over a styled input standing at [value]. */
    private fun field(
        act: NovaMainActivity,
        parent: LinearLayout,
        label: String,
        hint: String,
        value: String
    ): EditText {
        NovaScreens.mutedText(act, parent, label)
        val input = NovaScreens.styledInput(act)
        input.hint = hint
        input.setText(value)
        input.setTextColor(act.theme.text)
        input.setHintTextColor(act.theme.muted)
        parent.addView(input)
        return input
    }

    /** A stage chip in NovaBookPage's toggle-chip
     *  treatment: the selected stage wears the primary
     *  fill, the rest the secondary. */
    private fun stageChip(
        act: NovaMainActivity,
        label: String,
        selected: Boolean,
        onTap: () -> Unit
    ): android.widget.TextView {
        val tv = NovaUi.text(
            act, label, 13.5f,
            if (selected) NovaTheme.onPrimary() else NovaTheme.secondaryText()
        )
        tv.setPadding(NovaUi.dp(act, 14), NovaUi.dp(act, 7), NovaUi.dp(act, 14), NovaUi.dp(act, 7))
        tv.background = if (selected) {
            NovaUi.flatPrimary(act, NovaTheme.Radius.MEDIUM)
        } else {
            NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.rightMargin = NovaUi.dp(act, 8)
        tv.layoutParams = lp
        tv.setOnClickListener { onTap() }
        return tv
    }

    /** The business's stage names for the chips: the
     *  profile's own list, falling back to the flow's
     *  usual four when the profile carries none. */
    private fun stageNames(): List<String> {
        val stages = try { NovaBook.stages() } catch (e: Exception) { emptyList<String>() }
        return if (stages.isEmpty()) NovaBookFlow.USUAL_STAGES else stages
    }

    // ---------- save + review ----------

    /** Save on the form: capture, validate (a name is
     *  required; a stated amount must parse — a non-blank
     *  unparseable amount is an inline error and nothing
     *  is saved), build the draft, run the finish's
     *  duplicate check, and stand at the review. */
    private fun onSave(act: NovaMainActivity, edit: Boolean, customerId: String) {
        captureInputs()
        val draft = buildDraft(edit) ?: run {
            // buildDraft named the problem in errorLine;
            // the form re-renders with his values standing.
            reshow(act)
            return
        }
        errorLine = ""
        reviewDraft = draft
        reviewIsEdit = edit
        reviewEditId = if (edit) customerId else ""
        reviewDup = try {
            if (edit) NovaBookFlow.formDuplicate(draft, excludeId = customerId)
            else NovaBookFlow.formDuplicate(draft)
        } catch (e: Exception) {
            null
        }
        reshow(act)
    }

    /** The review render: what will be created (or what
     *  the edit will write), as NovaBookFlow.summaryLines
     *  shapes it, then the decision buttons. A duplicate
     *  turns the review into the duplicate decision
     *  inline — in add mode Merge / Add anyway / Back; in
     *  edit mode Save anyway / Back only (merging an edit
     *  into another record is not a decision this surface
     *  makes silently, so no merge button stands here). */
    private fun renderReview(
        act: NovaMainActivity,
        box: LinearLayout,
        draft: JSONObject,
        edit: Boolean,
        customerId: String
    ) {
        val inner = scrollBox(act, box)

        if (errorLine.isNotEmpty()) {
            NovaScreens.bodyText(act, inner, errorLine)
        }

        NovaScreens.section(act, inner, if (edit) "Check the changes" else "Check it before it goes in")
        val lines = try {
            NovaBookFlow.summaryLines(draft)
        } catch (e: Exception) {
            emptyList<String>()
        }
        for (line in lines) NovaScreens.bodyText(act, inner, line)

        val dup = reviewDup
        if (dup != null) {
            val dupName = dup.optString("name", "")
            val dupCompany = dup.optString("company", "")
            val named = when {
                dupName.isNotEmpty() && dupCompany.isNotEmpty() && dupCompany != dupName ->
                    "$dupName ($dupCompany)"
                dupName.isNotEmpty() -> dupName
                else -> dupCompany
            }
            NovaScreens.bodyText(
                act, inner,
                "This looks like $named already in the book."
            )
            if (!edit) {
                NovaScreens.actionButton(act, inner, "Merge into existing") {
                    val merged = try {
                        NovaBookFlow.formMerge(draft, dup)
                    } catch (e: Exception) {
                        false
                    }
                    if (merged) {
                        clearState()
                        act.show("book")
                    } else {
                        errorLine = "That didn't go through — the records could not be merged."
                        reshow(act)
                    }
                }
                NovaScreens.secondaryButton(act, inner, "Add anyway") {
                    createFromReview(act, draft)
                }
            } else {
                NovaScreens.bodyText(
                    act, inner,
                    "Saving anyway writes these changes onto this record; the other record stands as it is."
                )
                NovaScreens.actionButton(act, inner, "Save anyway") {
                    editFromReview(act, customerId, draft)
                }
            }
            NovaScreens.secondaryButton(act, inner, "Back to the form") {
                reviewDraft = null
                reviewDup = null
                errorLine = ""
                reshow(act)
            }
            return
        }

        if (edit) {
            NovaScreens.actionButton(act, inner, "Save changes") {
                editFromReview(act, customerId, draft)
            }
        } else {
            NovaScreens.actionButton(act, inner, "Create customer") {
                createFromReview(act, draft)
            }
        }
        NovaScreens.secondaryButton(act, inner, "Back to the form") {
            reviewDraft = null
            reviewDup = null
            errorLine = ""
            reshow(act)
        }
    }

    /** The review's create leg (add mode): the finish's
     *  own create. An empty id is a failure, said plainly
     *  on the review — nothing pretends the record stands. */
    private fun createFromReview(act: NovaMainActivity, draft: JSONObject) {
        val newId = try {
            NovaBookFlow.formCreate(draft)
        } catch (e: Exception) {
            ""
        }
        if (newId.isEmpty()) {
            errorLine = "That didn't go through — the record could not be created."
            reshow(act)
            return
        }
        clearState()
        act.show("book")
    }

    /** The review's save leg (edit mode): the finish's
     *  own edit. A false is a failure, said plainly on the
     *  review, and the form's values still stand. */
    private fun editFromReview(act: NovaMainActivity, customerId: String, draft: JSONObject) {
        val saved = try {
            NovaBookFlow.formEdit(customerId, draft)
        } catch (e: Exception) {
            false
        }
        if (!saved) {
            errorLine = "That didn't go through — the changes could not be saved."
            reshow(act)
            return
        }
        clearState()
        act.show("bookCustomer", customerId)
    }

    // ---------- draft building + prefill ----------

    /** Build the charter's form draft from the standing
     *  field state. Null — with [errorLine] named — when
     *  the name is missing or a stated amount does not
     *  parse; nothing is saved on either failure. */
    private fun buildDraft(edit: Boolean): JSONObject? {
        val name = fName.trim()
        if (name.isEmpty()) {
            errorLine = "A name is needed — who are they?"
            return null
        }
        val amountText = fAmountText.trim()
        var amountSet = false
        var amountCents = 0L
        if (amountText.isNotEmpty()) {
            val parsed = try {
                NovaBookFlow.parseAmountCents(amountText)
            } catch (e: Exception) {
                null
            }
            if (parsed == null) {
                errorLine = "That amount doesn't read as a number — fix it, or leave the amount blank."
                return null
            }
            amountSet = true
            amountCents = parsed
        }
        val dealTitle = fDealTitle.trim()
        val nextRaw = fNextText.trim()
        var nextText = ""
        var nextDueAt: Long? = null
        if (nextRaw.isNotEmpty()) {
            val parsedNext = try {
                NovaBookFlow.parseNextStep(nextRaw, System.currentTimeMillis())
            } catch (e: Exception) {
                nextRaw to null
            }
            nextText = parsedNext.first
            nextDueAt = parsedNext.second
        }
        val emails = JSONArray()
        if (fEmail.trim().isNotEmpty()) emails.put(fEmail.trim())
        val phones = JSONArray()
        if (fPhone.trim().isNotEmpty()) phones.put(fPhone.trim())
        val d = JSONObject()
            .put("name", name)
            .put("company", fCompany.trim())
            .put("emails", emails)
            .put("phones", phones)
            .put("address", fAddress.trim())
            .put("notes", fNotes.trim())
            .put("hasDeal", dealTitle.isNotEmpty())
            .put("dealTitle", dealTitle)
            .put("stageIdx", fStageIdx)
            .put("amountSet", amountSet)
            .put("amountCents", amountCents)
            .put("nextText", nextText)
        if (nextDueAt != null) d.put("nextDueAt", nextDueAt)
        if (edit) {
            d.put("editDealId", editDealId)
            d.put("origNextText", origNextText)
        }
        return d
    }

    /** Prefill the edit form from the record: its own
     *  fields, its first deal as the job (title, stage,
     *  amount — blank when the deal carries none), and
     *  its first open task as the next step, carried as
     *  [origNextText] so the finish can tell a changed
     *  next step from an untouched one. */
    private fun prefillFromRecord(record: JSONObject) {
        fName = record.optString("name", "")
        fCompany = record.optString("company", "")
        fPhone = firstOf(record.optJSONArray("phones")).ifEmpty { record.optString("phone", "") }
        fEmail = firstOf(record.optJSONArray("emails"))
        fAddress = record.optString("address", "")
        fNotes = record.optString("notes", "")
        fDealTitle = ""
        fStageIdx = 0
        fAmountText = ""
        editDealId = ""
        val deals = record.optJSONArray("deals")
        if (deals != null && deals.length() > 0) {
            val deal = deals.optJSONObject(0)
            if (deal != null) {
                fDealTitle = deal.optString("title", "")
                fStageIdx = deal.optInt("stage", 0)
                val cents = try { NovaBook.dealAmountCents(deal) } catch (e: Exception) { null }
                fAmountText = if (cents != null) NovaBook.formatCents(cents) else ""
                editDealId = deal.optString("id", "")
            }
        }
        fNextText = ""
        origNextText = ""
        val tasks = record.optJSONArray("tasks")
        if (tasks != null) {
            for (i in 0 until tasks.length()) {
                val t = tasks.optJSONObject(i) ?: continue
                if (!t.optBoolean("done", false)) {
                    fNextText = t.optString("text", "")
                    origNextText = fNextText
                    break
                }
            }
        }
        errorLine = ""
        reviewDraft = null
        reviewDup = null
        reviewIsEdit = false
        reviewEditId = ""
    }

    // ---------- small state helpers ----------

    /** Read the standing render's inputs back into the
     *  field state, before a re-render throws them away. */
    private fun captureInputs() {
        inName?.let { fName = it.text.toString() }
        inCompany?.let { fCompany = it.text.toString() }
        inPhone?.let { fPhone = it.text.toString() }
        inEmail?.let { fEmail = it.text.toString() }
        inAddress?.let { fAddress = it.text.toString() }
        inDeal?.let { fDealTitle = it.text.toString() }
        inAmount?.let { fAmountText = it.text.toString() }
        inNext?.let { fNextText = it.text.toString() }
        inNotes?.let { fNotes = it.text.toString() }
    }

    /** Re-show whichever form screen stands. */
    private fun reshow(act: NovaMainActivity) {
        if (formEditMode) act.show("bookEdit", formCustomerId) else act.show("bookAdd")
    }

    /** Drop every trace of the standing form: fields,
     *  review, error, and the edit load marker. */
    private fun clearState() {
        fName = ""
        fCompany = ""
        fPhone = ""
        fEmail = ""
        fAddress = ""
        fDealTitle = ""
        fStageIdx = 0
        fAmountText = ""
        fNextText = ""
        fNotes = ""
        errorLine = ""
        formEditMode = false
        formCustomerId = ""
        loadedEditId = ""
        editDealId = ""
        origNextText = ""
        reviewDraft = null
        reviewDup = null
        reviewIsEdit = false
        reviewEditId = ""
        inName = null
        inCompany = null
        inPhone = null
        inEmail = null
        inAddress = null
        inDeal = null
        inAmount = null
        inNext = null
        inNotes = null
    }

    /** The first entry of a string array, or "" when the
     *  array is absent or empty. */
    private fun firstOf(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        return arr.optString(0, "")
    }

    /** The page-construction pattern (NovaBookPage's own
     *  copy): a scrolled, padded column in the screen box. */
    private fun scrollBox(act: NovaMainActivity, box: LinearLayout): LinearLayout {
        val scroll = ScrollView(act)
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.setPadding(NovaUi.dp(act, 16), NovaUi.dp(act, 12), NovaUi.dp(act, 16), NovaUi.dp(act, 16))
        scroll.addView(inner)
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return inner
    }
}
