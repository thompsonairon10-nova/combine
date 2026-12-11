package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * NovaMail — vc118: SHE WORKS HER MAIL. The six mail tools
 * (email_list / email_read / email_search / email_send /
 * email_reply / email_draft) over the AgentMail door
 * (NovaSettingsEmail): schema builders + executors + the pure
 * parsers, in the NovaMessenger / NovaPhoneTools mould.
 *
 * The wire (Track B §1.1, provider-documented; the parent's
 * helper proves list + send shapes): every call is made
 * against the VERIFIED inbox — NovaSettingsEmail
 * .verifiedAddress(), which is also the inbox_id path segment
 * (the provider's id-is-the-address shape). No tool takes an
 * inbox parameter, and no from-address is ever invented. Every
 * path segment is URL-encoded with the helper's
 * quote(safe='') shape ([encodeSegment]). Transport is the
 * door's generalised Bearer caller; the key is read only
 * through the door's accessor, so the vault slot name lives
 * in exactly one file (the door's).
 *
 * THE GATE (Track B §3): email_send, email_reply and
 * email_draft action "send" call
 * NovaGate.awaitApproval("messages", label) BEFORE any send
 * HTTP — the shipped messages cap ("Sending messages &
 * email"), the Messenger/SMS shape, no new capability, no
 * bespoke card, no mandatory draft-first. Draft
 * create/list/get/update/delete are ungated (nothing has
 * left the account; every one is reversible). No scheduled
 * sending exists anywhere in this file: a draft that sent
 * itself later would bypass the gate at fire time.
 *
 * CAPS, enforced locally before the gate and before any
 * HTTP, never approve-then-truncate: list default 10 / max
 * 25 with previews clipped at 200 chars; read bodies capped
 * at 8,000 chars with the truncation marker naming the full
 * length (the cut happens here, before the result exists, so
 * the tool record holds exactly what the model saw); send
 * subject at most 200 chars, text at most 20,000, recipients
 * across to+cc+bcc at most 50. Over a cap is a named refusal.
 *
 * HONEST RESULTS: every executor returns ONE string. Success
 * is claimed only from the 2xx response's own named fields
 * (message_id / thread_id as present — never invented). A
 * failed or timed-out send is NOT silently retried: the
 * result says to check the inbox via email_list first,
 * because the first request may have completed.
 *
 * STEPPING (sibling convention): this executor emits NO
 * NovaSteps step itself — stepping belongs to the dispatch
 * branch in NovaChat.executeTool, which emits the step
 * (icon "mail") BEFORE calling the run*Tool executors and
 * settles it from the honest failure leads.
 *
 * vc129 (the Book): ONE structured send seam lives here —
 * [sendMessage] over the extracted sendMessageInternal, the
 * shipped send executor's body whole (caps → gate → HTTP →
 * parse), so the book's sends inherit the discipline
 * byte-identically and runEmailSendTool is a formatter over
 * the same seam. The list / search / read executors carry
 * the inbound filing pass (fileLook → NovaBookMail): after
 * parse, before format, each parsed item is classified
 * against the book and filed or suggested; the executors'
 * result text gains exactly one appended line naming what
 * was filed. [fetchInboxItems] is the structured list fetch
 * the Book opening's mail check rides.
 *
 * Test seam (null in production): [transportOverride]
 * replaces the HTTP call, in the NovaImage idiom.
 */
object NovaMail {

    /** AgentMail API base (the door's INBOXES_URL host + version). */
    const val BASE_URL = "https://api.agentmail.to/v0"

    /** The not-connected result, verbatim Track B §2.2 — the
     *  skill's own ON FAILURE line, made real. Returned before
     *  any HTTP whenever the door is not verified. */
    const val NOT_CONNECTED_RESULT =
        "Email is not connected — AgentMail has not been verified on this phone. Setup is in Settings › Email or on the AgentMail card in chat."

    const val LIST_DEFAULT = 10
    const val LIST_MAX = 25
    const val PREVIEW_CAP = 200
    const val BODY_CAP = 8_000
    const val SUBJECT_CAP = 200
    const val TEXT_CAP = 20_000
    const val RECIPIENT_CAP = 50

    /** Replaces the HTTP call in host fixtures: (method, url, jsonBody) -> (code, body). */
    @Volatile
    var transportOverride: ((method: String, url: String, jsonBody: String?) -> Pair<Int, String>)? = null

    // ================= schema builders =================

    const val EMAIL_LIST_DESC =
        "List email in Nova's verified AgentMail inbox, newest first — sender, subject, time and a preview (max 200 chars) per message. limit is optional (default 10, max 25); from, to and subject filters are optional. Previews only: email_read gets the full text. Reads only; sends nothing."

    const val EMAIL_READ_DESC =
        "Read one email in full from Nova's verified AgentMail inbox, by message_id (from email_list or email_search). Returns the header and the body text, capped at 8,000 chars with any truncation named. Reads only."

    const val EMAIL_SEARCH_DESC =
        "Search Nova's verified AgentMail inbox: the query is matched across sender, recipients, subject and body, and matches come back as previews, best first. If provider search does not answer, the result says so and reports a local search of the recent list instead. Reads only."

    const val EMAIL_SEND_DESC =
        "Send an email from Nova's verified AgentMail address. to is required (one address, or several separated by commas), subject is required (max 200 chars) and text is required (max 20,000 chars); cc and bcc are optional; 50 recipients max across to, cc and bcc. Plain text only, no attachments. Asks first under Sending messages & email unless that is Free; refused when Never."

    const val EMAIL_REPLY_DESC =
        "Reply to one email in Nova's verified AgentMail inbox by message_id; AgentMail threads the reply onto the original. text is required (max 20,000 chars); reply_all is optional. Asks first under Sending messages & email unless that is Free; refused when Never."

    const val EMAIL_DRAFT_DESC =
        "Drafts on Nova's AgentMail account — real server drafts. action is one of create (to, subject, text; cc, bcc and in_reply_to optional), list, get (draft_id), update (draft_id plus the fields to change), delete (draft_id), or send (draft_id; asks first under Sending messages & email, and sending deletes the draft). No scheduled sending."

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()
    private fun boolOa(desc: String): JSONObject = NovaToolSchema.boolOa(desc)
    private fun boolG(): JSONObject = NovaToolSchema.boolG()

    private fun oaTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.oaTool(name, desc, props, required)

    private fun gTool(name: String, desc: String, props: JSONObject, required: List<String>?): JSONObject =
        NovaToolSchema.gTool(name, desc, props, required)

    fun toolOaEmailList(): JSONObject = oaTool(
        "email_list", EMAIL_LIST_DESC,
        JSONObject()
            .put("limit", intOa("Default 10, max 25."))
            .put("from", strOa("Sender contains."))
            .put("to", strOa("Recipient contains."))
            .put("subject", strOa("Subject contains."))
            .put("labels", strOa("Label filter.")),
        null
    )

    fun toolGEmailList(): JSONObject = gTool(
        "email_list", EMAIL_LIST_DESC,
        JSONObject()
            .put("limit", intG())
            .put("from", strG())
            .put("to", strG())
            .put("subject", strG())
            .put("labels", strG()),
        null
    )

    fun toolOaEmailRead(): JSONObject = oaTool(
        "email_read", EMAIL_READ_DESC,
        JSONObject()
            .put("message_id", strOa("From email_list or email_search.")),
        listOf("message_id")
    )

    fun toolGEmailRead(): JSONObject = gTool(
        "email_read", EMAIL_READ_DESC,
        JSONObject()
            .put("message_id", strG()),
        listOf("message_id")
    )

    fun toolOaEmailSearch(): JSONObject = oaTool(
        "email_search", EMAIL_SEARCH_DESC,
        JSONObject()
            .put("query", strOa("The words to search for."))
            .put("limit", intOa("Default 10, max 25.")),
        listOf("query")
    )

    fun toolGEmailSearch(): JSONObject = gTool(
        "email_search", EMAIL_SEARCH_DESC,
        JSONObject()
            .put("query", strG())
            .put("limit", intG()),
        listOf("query")
    )

    fun toolOaEmailSend(): JSONObject = oaTool(
        "email_send", EMAIL_SEND_DESC,
        JSONObject()
            .put("to", strOa("One address, or several separated by commas."))
            .put("subject", strOa("Max 200 chars."))
            .put("text", strOa("The plain-text body. Max 20,000 chars."))
            .put("cc", strOa("Optional, comma-separated."))
            .put("bcc", strOa("Optional, comma-separated.")),
        listOf("to", "subject", "text")
    )

    fun toolGEmailSend(): JSONObject = gTool(
        "email_send", EMAIL_SEND_DESC,
        JSONObject()
            .put("to", strG())
            .put("subject", strG())
            .put("text", strG())
            .put("cc", strG())
            .put("bcc", strG()),
        listOf("to", "subject", "text")
    )

    fun toolOaEmailReply(): JSONObject = oaTool(
        "email_reply", EMAIL_REPLY_DESC,
        JSONObject()
            .put("message_id", strOa("The message being replied to."))
            .put("text", strOa("The reply text. Max 20,000 chars."))
            .put("reply_all", boolOa("Reply to all recipients.")),
        listOf("message_id", "text")
    )

    fun toolGEmailReply(): JSONObject = gTool(
        "email_reply", EMAIL_REPLY_DESC,
        JSONObject()
            .put("message_id", strG())
            .put("text", strG())
            .put("reply_all", boolG()),
        listOf("message_id", "text")
    )

    fun toolOaEmailDraft(): JSONObject = oaTool(
        "email_draft", EMAIL_DRAFT_DESC,
        JSONObject()
            .put(
                "action", JSONObject().put("type", "string")
                    .put("description", "create, list, get, update, delete or send.")
                    .put("enum", JSONArray().put("create").put("list").put("get").put("update").put("delete").put("send"))
            )
            .put("draft_id", strOa("For get, update, delete and send."))
            .put("to", strOa("For create and update."))
            .put("subject", strOa("For create and update."))
            .put("text", strOa("For create and update."))
            .put("cc", strOa("For create and update."))
            .put("bcc", strOa("For create and update."))
            .put("in_reply_to", strOa("Create only: the message_id this draft replies to."))
            .put("limit", intOa("List only. Default 10, max 25.")),
        listOf("action")
    )

    fun toolGEmailDraft(): JSONObject = gTool(
        "email_draft", EMAIL_DRAFT_DESC,
        JSONObject()
            .put(
                "action", JSONObject().put("type", "STRING")
                    .put("enum", JSONArray().put("create").put("list").put("get").put("update").put("delete").put("send"))
            )
            .put("draft_id", strG())
            .put("to", strG())
            .put("subject", strG())
            .put("text", strG())
            .put("cc", strG())
            .put("bcc", strG())
            .put("in_reply_to", strG())
            .put("limit", intG()),
        listOf("action")
    )

    // ================= pure helpers =================

    /** One URL path segment, the helper's quote(safe='') shape:
     *  everything outside the unreserved set is percent-encoded
     *  (an inbox address's @ becomes %40, a Message-ID's angle
     *  brackets are encoded). Pure. */
    fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** A query-string value (form encoding: a space is +). Pure. */
    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** Split a recipients field (comma/semicolon separated) into
     *  clean addresses. Pure. */
    fun splitRecipients(raw: String): List<String> =
        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    /** Recipients from a tool argument, which may be one string
     *  or a JSON array of strings. Pure. */
    fun recipientsFrom(args: JSONObject, key: String): List<String> {
        val arr = args.optJSONArray(key)
        if (arr != null) {
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim()
                if (v.isNotEmpty()) out.add(v)
            }
            return out
        }
        return splitRecipients(args.optString(key, ""))
    }

    /** A recipients value for a request body: the bare address
     *  when there is exactly one (the helper-proven shape), a
     *  JSON array otherwise. Pure. */
    fun recipientValue(list: List<String>): Any =
        if (list.size == 1) list[0] else JSONArray(list)

    /** The send caps, checked locally (Track B §2.3): returns
     *  the named refusal, or null when the send is inside every
     *  cap. Pure — the fixture pins the 50/51 and length edges
     *  here, and pins by source that this runs before the gate. */
    fun sendCapRefusal(totalRecipients: Int, subject: String, text: String): String? = when {
        totalRecipients > RECIPIENT_CAP ->
            "Email not sent — $totalRecipients recipients is over the $RECIPIENT_CAP-recipient limit for one email (to, cc and bcc combined). Nothing was sent."
        subject.length > SUBJECT_CAP ->
            "Email not sent — the subject is ${subject.length} chars, over the $SUBJECT_CAP-char limit. Nothing was sent; shorten the subject and ask again."
        text.length > TEXT_CAP ->
            "Email not sent — the text is ${text.length} chars, over the 20,000-char limit. Nothing was sent; shorten the text and ask again."
        else -> null
    }

    /** The reply cap (text only — threading and subject are the
     *  provider's). Pure. */
    fun replyCapRefusal(text: String): String? =
        if (text.length > TEXT_CAP)
            "Email reply not sent — the text is ${text.length} chars, over the 20,000-char limit. Nothing was sent; shorten the text and ask again."
        else null

    /** A list preview, clipped at the cap. Pure. */
    fun clipPreview(preview: String): String =
        if (preview.length > PREVIEW_CAP) preview.substring(0, PREVIEW_CAP) else preview

    /** A body at the cap, or cut at the cap with the explicit
     *  marker naming the full length (Track B §2.3, verbatim
     *  shape). Pure — the fixture pins 7,999 / 8,000 / 8,001. */
    fun capBody(body: String): String =
        if (body.length > BODY_CAP)
            body.substring(0, BODY_CAP) + "\n[… body truncated at 8,000 of ${body.length} chars — the rest is not in this result]"
        else body

    // ================= pure parsers (Android-free) =================

    data class MailItem(
        val messageId: String, val threadId: String, val from: String, val to: String,
        val subject: String, val timestamp: String, val labels: List<String>, val preview: String
    )

    data class MailListResult(val ok: Boolean, val items: List<MailItem>, val reason: String)

    data class FullMessage(
        val messageId: String, val threadId: String, val from: String, val to: String,
        val subject: String, val timestamp: String, val labels: List<String>,
        val text: String, val html: String, val extractedText: String, val extractedHtml: String,
        val attachmentNames: List<String>
    )

    data class MailResult(val ok: Boolean, val message: FullMessage?, val reason: String)

    data class SendResult(val ok: Boolean, val messageId: String, val threadId: String, val reason: String)

    /**
     * vc129 §4.2: the STRUCTURED result of the one send seam
     * ([sendMessage]) — the book's send operation consumes
     * this, never a formatted string. (Named SendMessageResult,
     * not SendResult: the parser's [SendResult] above already
     * holds that name in this object, and it is fixture-pinned
     * by the reply / draft-send legs.) [Ok] carries ONLY what
     * the provider's response named (message_id, and thread_id
     * when present — null when it named none); [Refused]
     * carries the exact refusal text the generic tool result
     * would have shown, so a refusal reads identically on
     * every surface.
     */
    sealed class SendMessageResult {
        data class Ok(val messageId: String, val threadId: String?) : SendMessageResult()
        data class Refused(val text: String) : SendMessageResult()
    }

    data class DraftItem(
        val draftId: String, val to: String, val cc: String, val bcc: String,
        val subject: String, val text: String, val preview: String, val labels: List<String>,
        val createdAt: String, val updatedAt: String, val inReplyTo: String
    )

    data class DraftListResult(val ok: Boolean, val drafts: List<DraftItem>, val reason: String)

    data class DraftResult(val ok: Boolean, val draft: DraftItem?, val reason: String)

    /** The provider's plain failure message from a body, or "". */
    private fun providerMessage(body: String): String = try {
        val root = JSONObject(body)
        val errObj = root.optJSONObject("error")
        val fromErr = errObj?.optString("message", "") ?: ""
        if (fromErr.isNotEmpty()) {
            fromErr
        } else {
            val m = root.optString("message", "")
            if (m.isNotEmpty()) m
            else {
                val e = root.opt("error")
                if (e is String) e else ""
            }
        }
    } catch (e: Exception) {
        ""
    }

    /** The shared failure reason every parser's failure arm
     *  uses (Track B §4.2), so 401/404/409/429 read the same in
     *  every tool's result. Pure. */
    fun parseMailError(code: Int, body: String): String {
        val msg = providerMessage(body)
        val base = when (code) {
            401, 403 -> "AgentMail refused the saved key (HTTP $code)"
            404 -> "AgentMail found nothing with that id in your inbox (HTTP 404)"
            409 -> "AgentMail refused that change (HTTP 409) — a draft that is sending cannot be changed"
            429 -> "AgentMail rate limit (HTTP 429) — try again later"
            else -> "AgentMail answered HTTP $code"
        }
        val sb = StringBuilder(base)
        if (msg.isNotEmpty()) sb.append(" — ").append(msg)
        if (code == 429) {
            val retry = try {
                val root = JSONObject(body)
                if (root.has("retry_after")) root.optLong("retry_after", 0) else 0L
            } catch (e: Exception) {
                0L
            }
            if (retry > 0) sb.append(" Retry after ${retry}s.")
        }
        return sb.toString()
    }

    /** A JSON value as display text: a string as itself, an
     *  object by its address/email/name, an array joined. */
    private fun anyText(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is JSONObject -> listOf("address", "email", "name")
            .firstNotNullOfOrNull { k -> v.optString(k, "").takeIf { it.isNotEmpty() } } ?: ""
        is JSONArray -> (0 until v.length()).map { anyText(v.opt(it)) }.filter { it.isNotEmpty() }.joinToString(", ")
        else -> v.toString()
    }

    private fun labelsOf(o: JSONObject): List<String> {
        val arr = o.optJSONArray("labels") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "")
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    private fun parseItem(o: JSONObject): MailItem = MailItem(
        messageId = o.optString("message_id", "").ifEmpty { o.optString("id", "") },
        threadId = o.optString("thread_id", ""),
        from = anyText(o.opt("from")),
        to = anyText(o.opt("to")),
        subject = o.optString("subject", ""),
        timestamp = o.optString("timestamp", "").ifEmpty { o.optString("created_at", "") }.ifEmpty { o.optString("date", "") },
        labels = labelsOf(o),
        preview = o.optString("preview", "")
    )

    private fun parseItems(arr: JSONArray): List<MailItem> {
        val out = mutableListOf<MailItem>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(parseItem(it)) }
        }
        return out
    }

    /**
     * A message list (Track B §4.2): tolerant of the shapes the
     * verify parser already tolerates (a "messages" array, a
     * "data" array, a bare array). A 2xx naming no messages is
     * an EMPTY list, not an error — an empty inbox is a truth.
     * Malformed JSON is a named failure.
     */
    fun parseMessageList(code: Int, body: String): MailListResult {
        if (code !in 200..299) return MailListResult(false, emptyList(), parseMailError(code, body))
        if (body.trimStart().startsWith("[")) {
            val arr = try { JSONArray(body) } catch (e: Exception) { null }
                ?: return MailListResult(false, emptyList(), "AgentMail answered, but the message list could not be read.")
            return MailListResult(true, parseItems(arr), "")
        }
        val root = try { JSONObject(body) } catch (e: Exception) {
            return MailListResult(false, emptyList(), "AgentMail answered, but the message list could not be read.")
        }
        val arr = root.optJSONArray("messages") ?: root.optJSONArray("data")
            ?: return MailListResult(true, emptyList(), "")
        return MailListResult(true, parseItems(arr), "")
    }

    /** Search results ride the list shape (Track B §4.2); the
     *  provider's highlight markers are provider chrome and are
     *  never read here, so they can never reach a result. */
    fun parseSearchResults(code: Int, body: String): MailListResult = parseMessageList(code, body)

    /** One full message (Track B §4.2): the parser returns every
     *  body field; the FORMATTER chooses (extracted_text, then
     *  text, then the named no-plain-text result) and truncates. */
    fun parseMessage(code: Int, body: String): MailResult {
        if (code !in 200..299) return MailResult(false, null, parseMailError(code, body))
        val root = try { JSONObject(body) } catch (e: Exception) {
            return MailResult(false, null, "AgentMail answered, but the message could not be read.")
        }
        val o = root.optJSONObject("message") ?: root.optJSONObject("data") ?: root
        val atts = mutableListOf<String>()
        val attArr = o.optJSONArray("attachments")
        if (attArr != null) {
            for (i in 0 until attArr.length()) {
                val a = attArr.optJSONObject(i) ?: continue
                val n = a.optString("filename", "").ifEmpty { a.optString("name", "") }.ifEmpty { a.optString("id", "") }
                if (n.isNotEmpty()) atts.add(n)
            }
        }
        return MailResult(
            true, FullMessage(
                messageId = o.optString("message_id", "").ifEmpty { o.optString("id", "") },
                threadId = o.optString("thread_id", ""),
                from = anyText(o.opt("from")),
                to = anyText(o.opt("to")),
                subject = o.optString("subject", ""),
                timestamp = o.optString("timestamp", "").ifEmpty { o.optString("created_at", "") }.ifEmpty { o.optString("date", "") },
                labels = labelsOf(o),
                text = o.optString("text", ""),
                html = o.optString("html", ""),
                extractedText = o.optString("extracted_text", ""),
                extractedHtml = o.optString("extracted_html", ""),
                attachmentNames = atts
            ), ""
        )
    }

    /** A send-shaped response (send, reply and draft-send all
     *  answer with a Message): success names ONLY what the
     *  response names. */
    fun parseSendResult(code: Int, body: String): SendResult {
        if (code !in 200..299) return SendResult(false, "", "", parseMailError(code, body))
        val root = try { JSONObject(body) } catch (e: Exception) {
            return SendResult(true, "", "", "")
        }
        val o = root.optJSONObject("message") ?: root.optJSONObject("data") ?: root
        return SendResult(
            true,
            o.optString("message_id", "").ifEmpty { o.optString("id", "") },
            o.optString("thread_id", ""),
            ""
        )
    }

    private fun parseDraftItem(o: JSONObject): DraftItem = DraftItem(
        draftId = o.optString("draft_id", "").ifEmpty { o.optString("id", "") },
        to = anyText(o.opt("to")),
        cc = anyText(o.opt("cc")),
        bcc = anyText(o.opt("bcc")),
        subject = o.optString("subject", ""),
        text = o.optString("text", ""),
        preview = o.optString("preview", ""),
        labels = labelsOf(o),
        createdAt = o.optString("created_at", ""),
        updatedAt = o.optString("updated_at", "").ifEmpty { o.optString("created_at", "") },
        inReplyTo = o.optString("in_reply_to", "")
    )

    fun parseDraftList(code: Int, body: String): DraftListResult {
        if (code !in 200..299) return DraftListResult(false, emptyList(), parseMailError(code, body))
        if (body.trimStart().startsWith("[")) {
            val arr = try { JSONArray(body) } catch (e: Exception) { null }
                ?: return DraftListResult(false, emptyList(), "AgentMail answered, but the draft list could not be read.")
            val out = mutableListOf<DraftItem>()
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseDraftItem(it)) }
            return DraftListResult(true, out, "")
        }
        val root = try { JSONObject(body) } catch (e: Exception) {
            return DraftListResult(false, emptyList(), "AgentMail answered, but the draft list could not be read.")
        }
        val arr = root.optJSONArray("drafts") ?: root.optJSONArray("data")
            ?: return DraftListResult(true, emptyList(), "")
        val out = mutableListOf<DraftItem>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(parseDraftItem(it)) }
        return DraftListResult(true, out, "")
    }

    fun parseDraft(code: Int, body: String): DraftResult {
        if (code !in 200..299) return DraftResult(false, null, parseMailError(code, body))
        val root = try { JSONObject(body) } catch (e: Exception) {
            return DraftResult(false, null, "AgentMail answered, but the draft could not be read.")
        }
        val o = root.optJSONObject("draft") ?: root.optJSONObject("data") ?: root
        return DraftResult(true, parseDraftItem(o), "")
    }

    // ================= formatters (pure) =================

    private fun formatListItem(index: Int, m: MailItem): String {
        val sb = StringBuilder()
        sb.append("\n").append(index).append(". ").append(m.subject.ifEmpty { "(no subject)" })
        sb.append("\n    From: ").append(m.from.ifEmpty { "(unknown sender)" })
        sb.append(" · To: ").append(m.to.ifEmpty { "(unknown recipient)" })
        if (m.timestamp.isNotEmpty()) sb.append(" · ").append(m.timestamp)
        sb.append("\n    message_id: ").append(m.messageId)
        if (m.threadId.isNotEmpty()) sb.append(" · thread_id: ").append(m.threadId)
        if (m.labels.isNotEmpty()) sb.append("\n    labels: ").append(m.labels.joinToString(", "))
        if (m.preview.isNotEmpty()) sb.append("\n    ").append(clipPreview(m.preview))
        return sb.toString()
    }

    private fun othersSuffix(others: List<String>): String =
        if (others.isEmpty()) ""
        else "\nNote: this account also holds ${others.size} other inbox(es) — ${others.joinToString(", ")} — which Nova does not read in this build."

    fun formatMessageList(address: String, items: List<MailItem>, others: List<String>): String {
        if (items.isEmpty()) return "Email in $address: no messages." + othersSuffix(others)
        val sb = StringBuilder(
            "Email in $address — ${items.size} message(s), newest first. Previews only — use email_read with a message_id for the full text:"
        )
        items.forEachIndexed { i, m -> sb.append(formatListItem(i + 1, m)) }
        sb.append(othersSuffix(others))
        return sb.toString()
    }

    /** The body the formatter shows: extracted_text preferred,
     *  text as the fallback, null when the message carries no
     *  plain text at all. Pure. */
    fun chosenBody(m: FullMessage): Pair<String, String>? = when {
        m.extractedText.isNotEmpty() -> "extracted" to m.extractedText
        m.text.isNotEmpty() -> "text" to m.text
        else -> null
    }

    fun formatMessage(address: String, m: FullMessage): String {
        val sb = StringBuilder("Email in $address — message ${m.messageId}")
        sb.append("\nFrom: ").append(m.from.ifEmpty { "(unknown sender)" })
        sb.append("\nTo: ").append(m.to.ifEmpty { "(unknown recipient)" })
        sb.append("\nSubject: ").append(m.subject.ifEmpty { "(no subject)" })
        if (m.timestamp.isNotEmpty()) sb.append("\nDate: ").append(m.timestamp)
        if (m.threadId.isNotEmpty()) sb.append("\nthread_id: ").append(m.threadId)
        if (m.labels.isNotEmpty()) sb.append("\nlabels: ").append(m.labels.joinToString(", "))
        if (m.attachmentNames.isNotEmpty()) {
            sb.append("\nAttachments: ").append(m.attachmentNames.joinToString(", "))
                .append(" (names only — attachment contents are not fetched in this build)")
        }
        val chosen = chosenBody(m)
        if (chosen == null) {
            sb.append("\n\nThis message has no plain-text body in this build — it may be HTML-only mail, and Nova does not pass raw HTML through as the body.")
        } else {
            if (chosen.first == "extracted") {
                sb.append("\n(Body is the extracted text — quoted history and boilerplate stripped. If this mail was forwarded, some content may only be in the full text.)")
            }
            sb.append("\n\n").append(capBody(chosen.second))
        }
        return sb.toString()
    }

    fun formatSearchResults(address: String, query: String, items: List<MailItem>): String {
        if (items.isEmpty()) return "Email search in $address for \"$query\": no matches."
        val sb = StringBuilder("Email search in $address for \"$query\" — ${items.size} result(s), best matches first. Previews only — use email_read with a message_id for the full text:")
        items.forEachIndexed { i, m -> sb.append(formatListItem(i + 1, m)) }
        return sb.toString()
    }

    /** The §1.2 fallback header, verbatim-pinned: the result
     *  SAYS it searched the recent list locally. */
    fun formatSearchFallback(address: String, query: String, items: List<MailItem>): String {
        val head = "Email search in $address — provider search did not answer, so this searched the recent list locally for \"$query\" (the newest 25, matched on sender, recipients, subject and preview)"
        if (items.isEmpty()) return "$head: no matches in the recent list."
        val sb = StringBuilder("$head — ${items.size} match(es). Previews only — use email_read with a message_id for the full text:")
        items.forEachIndexed { i, m -> sb.append(formatListItem(i + 1, m)) }
        return sb.toString()
    }

    /** The id clause of a send success: names ONLY what the
     *  response named — nothing is invented. */
    private fun idClause(r: SendResult): String = when {
        r.messageId.isNotEmpty() && r.threadId.isNotEmpty() -> " AgentMail named it message ${r.messageId} in thread ${r.threadId}."
        r.messageId.isNotEmpty() -> " AgentMail named it message ${r.messageId}."
        r.threadId.isNotEmpty() -> " AgentMail named the thread ${r.threadId}."
        else -> ""
    }

    fun formatSendSuccess(from: String, toDisplay: String, subject: String, r: SendResult): String =
        "Email sent from $from to $toDisplay — subject \"$subject\"." + idClause(r)

    fun formatReplySuccess(from: String, r: SendResult): String =
        "Email reply sent from $from." + idClause(r)

    fun formatDraftSendSuccess(from: String, r: SendResult): String =
        "Email sent from $from." + idClause(r) + " The draft is gone — sending a draft deletes it."

    fun formatDraft(d: DraftItem): String {
        val sb = StringBuilder("Draft ${d.draftId}")
        sb.append("\nTo: ").append(d.to.ifEmpty { "(no recipient yet)" })
        if (d.cc.isNotEmpty()) sb.append("\nCc: ").append(d.cc)
        if (d.bcc.isNotEmpty()) sb.append("\nBcc: ").append(d.bcc)
        sb.append("\nSubject: ").append(d.subject.ifEmpty { "(no subject)" })
        if (d.updatedAt.isNotEmpty()) sb.append("\nUpdated: ").append(d.updatedAt)
        if (d.inReplyTo.isNotEmpty()) sb.append("\nin_reply_to: ").append(d.inReplyTo)
        if (d.text.isNotEmpty()) sb.append("\n\n").append(capBody(d.text))
        return sb.toString()
    }

    fun formatDraftList(address: String, drafts: List<DraftItem>): String {
        if (drafts.isEmpty()) return "Email drafts on $address: no drafts."
        val sb = StringBuilder("Email drafts on $address — ${drafts.size} draft(s):")
        drafts.forEachIndexed { i, d ->
            sb.append("\n").append(i + 1).append(". ").append(d.subject.ifEmpty { "(no subject)" })
            sb.append("\n    To: ").append(d.to.ifEmpty { "(no recipient yet)" })
            if (d.updatedAt.isNotEmpty()) sb.append(" · ").append(d.updatedAt)
            sb.append("\n    draft_id: ").append(d.draftId)
            val pv = d.preview.ifEmpty { d.text }
            if (pv.isNotEmpty()) sb.append("\n    ").append(clipPreview(pv))
        }
        return sb.toString()
    }

    // ================= transport + preconditions =================

    /** One AgentMail call through the door's transport (or the
     *  fixture seam). [path] starts at /inboxes or is a full
     *  path under the base. */
    private fun callMail(method: String, path: String, jsonBody: String?): Pair<Int, String> {
        transportOverride?.let { return it(method, BASE_URL + path, jsonBody) }
        return NovaSettingsEmail.httpBearer(method, BASE_URL + path, NovaSettingsEmail.mailKey(), jsonBody)
    }

    private fun inboxPath(address: String): String = "/inboxes/${encodeSegment(address)}"

    /** The shared preconditions, in order, before any HTTP
     *  (Track B §2.2): not connected, no verified address, or
     *  an unreadable key all read as the one not-connected
     *  result — a from-address is never invented. */
    private fun preconditionFailure(): String? {
        if (!NovaSettingsEmail.isConnected()) return NOT_CONNECTED_RESULT
        if (NovaSettingsEmail.verifiedAddress().isEmpty()) return NOT_CONNECTED_RESULT
        if (NovaSettingsEmail.mailKey().isEmpty()) return NOT_CONNECTED_RESULT
        return null
    }

    private fun reached(e: Exception): String =
        "AgentMail could not be reached: ${e.message ?: e.javaClass.simpleName}"

    /** LD-4: the gate verdict itself, for the send packet —
     *  [gateOrRefusal] is this plus the shipped refusal text. */
    private fun gateVerdict(label: String): NovaGate.Verdict = try {
        NovaGate.awaitApproval("messages", label)
    } catch (e: Exception) {
        NovaGate.Verdict.GATE_ERROR
    }

    /** Gate-first helper returning null on ALLOW, or the exact
     *  refusal result on any other verdict. */
    private fun gateOrRefusal(label: String): String? {
        val verdict = gateVerdict(label)
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Email not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
    }

    /** LD-4: a sent email's road back, named in every send
     *  packet's outcome — a correction send; a sent email
     *  cannot be unsent and no delete road for sent mail
     *  stands in her tools. */
    private const val SEND_COMPENSATING: String =
        "send a correction — a sent email cannot be unsent, and no delete road for sent mail stands in her tools"

    // ================= request bodies (pure) =================

    /** The send body (Track B §1.1): {to, subject, text} plus
     *  cc/bcc when present. Plain text only — no html field. */
    fun buildSendBody(to: List<String>, cc: List<String>, bcc: List<String>, subject: String, text: String): JSONObject {
        val body = JSONObject()
            .put("to", recipientValue(to))
            .put("subject", subject)
            .put("text", text)
        if (cc.isNotEmpty()) body.put("cc", recipientValue(cc))
        if (bcc.isNotEmpty()) body.put("bcc", recipientValue(bcc))
        return body
    }

    /** A draft create body from the args present. Pure. */
    fun buildDraftCreateBody(args: JSONObject): JSONObject {
        val body = JSONObject()
        val to = recipientsFrom(args, "to")
        if (to.isNotEmpty()) body.put("to", recipientValue(to))
        val cc = recipientsFrom(args, "cc")
        if (cc.isNotEmpty()) body.put("cc", recipientValue(cc))
        val bcc = recipientsFrom(args, "bcc")
        if (bcc.isNotEmpty()) body.put("bcc", recipientValue(bcc))
        if (args.has("subject")) body.put("subject", args.optString("subject", ""))
        if (args.has("text")) body.put("text", args.optString("text", ""))
        val irt = args.optString("in_reply_to", "")
        if (irt.isNotEmpty()) body.put("in_reply_to", irt)
        return body
    }

    /** A draft update body: only the fields the args carry
     *  (omit = unchanged, per the provider's PATCH shape). Pure. */
    fun buildDraftUpdateBody(args: JSONObject): JSONObject {
        val body = JSONObject()
        if (args.has("to")) body.put("to", recipientValue(recipientsFrom(args, "to")))
        if (args.has("cc")) body.put("cc", recipientValue(recipientsFrom(args, "cc")))
        if (args.has("bcc")) body.put("bcc", recipientValue(recipientsFrom(args, "bcc")))
        if (args.has("subject")) body.put("subject", args.optString("subject", ""))
        if (args.has("text")) body.put("text", args.optString("text", ""))
        return body
    }

    // ================= vc129: inbound filing (§4.3) =================

    /**
     * The filing pass every mail look runs (vc129 §4.3): each
     * parsed item is classified by NovaBookMail against the
     * book — File files it onto that customer's record (via
     * NovaBookMail.fileInbound), Suggest records an
     * unknown-sender suggestion (via NovaBookDoor
     * .addSuggestion — the suggestion store write lives in
     * the door; NovaBookMail only classifies), Ignore does
     * nothing. Returns the ONE
     * line the executors append to their result naming what
     * was filed ("" when nothing was), in the design's shape:
     * "Book: filed 2 to records (Maria Lopez), 1 new sender
     * waiting on your word."
     *
     * Filing is idempotent inside NovaBookMail (the
     * bookFiledMail index): listing, searching and reading
     * the same mail any number of times files it once, and
     * fileInbound / addSuggestion report whether THIS look
     * newly filed / newly suggested, which is what the counts
     * here name. Guarded end to end: a filing failure never
     * breaks the mail result it rides on.
     *
     * When new suggestions appear, ONE batched unknown-sender
     * card is posted for the look (never one per message).
     * The chat it lands in is the ACTIVE chat: a tool
     * executor's chat is NovaChat's active chat — the same
     * chat NovaAgentMailDoor.postCard and
     * NovaCalendarDoor.postCard append to through
     * NovaChat.appendMessage, which takes no chat id because
     * it appends to the active chat. NovaBookDoor
     * .postPendingSuggestionCard takes the id explicitly, so
     * it is read here from NovaChat.activeChat() — the
     * precedent's source, named.
     */
    private fun fileLook(items: List<MailItem>): String {
        if (items.isEmpty()) return ""
        var filedCount = 0
        val filedNames = mutableListOf<String>()
        var newSuggestions = 0
        for (item in items) {
            try {
                when (val c = NovaBookMail.classify(item)) {
                    is NovaBookMail.Classify.File -> {
                        val customer = NovaBook.customerById(c.customerId)
                        if (customer != null && NovaBookMail.fileInbound(item, customer)) {
                            filedCount++
                            val n = customer.optString("name", "")
                            if (n.isNotEmpty() && n !in filedNames) filedNames.add(n)
                        }
                    }
                    is NovaBookMail.Classify.Suggest -> {
                        if (NovaBookDoor.addSuggestion(item)) newSuggestions++
                    }
                    is NovaBookMail.Classify.Ignore -> {
                        // Ignore: her own address, or no
                        // extractable address and no thread
                        // match — nothing files, nothing is
                        // suggested.
                    }
                }
            } catch (e: Exception) {
                // One bad item never blocks the look's result.
            }
        }
        if (newSuggestions > 0) {
            try {
                val chatId = NovaChat.activeChat().optString("id", "")
                if (chatId.isNotEmpty()) NovaBookDoor.postPendingSuggestionCard(chatId)
            } catch (e: Exception) {
                // The suggestion stands in bookSuggestions and
                // on the Book overview's row either way; the
                // card is a surface, not the record.
            }
        }
        if (filedCount == 0 && newSuggestions == 0) return ""
        // vc140 (A5): the trailing Book line rides a mail
        // answer only when the owner's Book-in-chat setting
        // is on — the filing itself is silent store work
        // and always stands; the line is Book speaking in
        // a conversation that did not ask about the Book.
        if (!NovaBookDoor.chatProactiveOn()) return ""
        val parts = mutableListOf<String>()
        if (filedCount > 0) {
            val names = if (filedNames.isNotEmpty()) " (${filedNames.joinToString(", ")})" else ""
            parts.add("filed $filedCount to records$names")
        }
        if (newSuggestions > 0) {
            parts.add(
                if (newSuggestions == 1) "1 new sender waiting on your word"
                else "$newSuggestions new senders waiting on your word"
            )
        }
        return "\nBook: " + parts.joinToString(", ") + "."
    }

    /**
     * A structured list fetch (vc129 §4.3): the same request
     * [runEmailListTool] makes (same verified inbox, same
     * parser), returned as items instead of text. Quiet by
     * contract — not connected, an HTTP failure or an
     * unparsable answer all read as an empty list, never as
     * "no new mail"; the caller (NovaBookDoor
     * .checkMailOnOpen) journals the look itself. Used by the
     * Book opening's mail check, which files what it returns
     * through the same NovaBookMail seam.
     */
    fun fetchInboxItems(limit: Int): List<MailItem> {
        if (preconditionFailure() != null) return emptyList()
        val address = NovaSettingsEmail.verifiedAddress()
        val n = limit.coerceIn(1, LIST_MAX)
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/messages?limit=" + n, null)
        } catch (e: Exception) {
            return emptyList()
        }
        // LD-2: the look's body is examined at the quarantine
        // seam too; this door stays quiet by contract — a
        // refused payload reads as an empty look here, and the
        // hold stands in the quarantine index and the journal.
        val clean = try {
            admitted("agentmail/email_list", "Email list failed", code, body, mailListSpec())
        } catch (r: NovaQuarantine.Refusal) {
            return emptyList()
        }
        val parsed = parseMessageList(code, clean)
        return if (parsed.ok) parsed.items else emptyList()
    }

    // ================= LD-2: the quarantine seam =================

    /** Examine a 2xx AgentMail body at the quarantine seam
     *  before the parsers believe it (NovaQuarantine — the
     *  general rules in contracts/connectors.md); non-2xx
     *  bodies pass through untouched, owned by the parsers'
     *  error paths. Throws NovaQuarantine.Refusal on a
     *  payload-level refusal; each executor catches it beside
     *  its own failure paths. */
    private fun admitted(source: String, lead: String, code: Int, body: String, spec: NovaQuarantine.Spec): String {
        if (code !in 200..299) return body
        return NovaQuarantine.inspectLive("agentmail", source, lead, "AgentMail", body, spec)
    }

    private fun mailListSpec() = NovaQuarantine.Spec(
        NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("messages", "data"),
        subjectKeys = listOf("message_id", "id")
    )

    private fun mailReadSpec() = NovaQuarantine.Spec(
        NovaQuarantine.Expect.STATE, subjectKeys = listOf("message_id", "id"),
        subjectRequired = true, stateUnwrapKeys = listOf("message", "data")
    )

    private fun draftListSpec() = NovaQuarantine.Spec(
        NovaQuarantine.Expect.RECORDS, wrapperKeys = listOf("drafts", "data"),
        subjectKeys = listOf("draft_id", "id", "message_id")
    )

    private fun draftSpec() = NovaQuarantine.Spec(
        NovaQuarantine.Expect.STATE, subjectKeys = listOf("draft_id", "id"),
        stateUnwrapKeys = listOf("draft", "data")
    )

    private fun anySpec() = NovaQuarantine.Spec(NovaQuarantine.Expect.ANY)

    // ================= executors =================

    fun runEmailListTool(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val limit = args.optInt("limit", LIST_DEFAULT).coerceIn(1, LIST_MAX)
        val sb = StringBuilder(inboxPath(address)).append("/messages?limit=").append(limit)
        for (k in listOf("from", "to", "subject", "labels")) {
            val v = args.optString(k, "")
            if (v.isNotEmpty()) sb.append("&").append(k).append("=").append(encodeQuery(v))
        }
        val (code, body) = try {
            callMail("GET", sb.toString(), null)
        } catch (e: Exception) {
            return "Email list failed — ${reached(e)}."
        }
        val parsed = try {
            parseMessageList(code, admitted("agentmail/email_list", "Email list failed", code, body, mailListSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok) return "Email list failed — ${parsed.reason}."
        // vc129 §4.3: the filing pass — after parse, before
        // format; the result text is the shipped formatter's,
        // plus the one appended line naming what was filed.
        return formatMessageList(address, parsed.items, NovaSettingsEmail.otherAddresses()) + fileLook(parsed.items)
    }

    fun runEmailReadTool(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val messageId = args.optString("message_id", "").trim()
        if (messageId.isEmpty()) {
            return "Email read failed: no message_id given — take one from an email_list or email_search result."
        }
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/messages/" + encodeSegment(messageId), null)
        } catch (e: Exception) {
            return "Email read failed — ${reached(e)}."
        }
        val parsed = try {
            parseMessage(code, admitted("agentmail/email_read", "Email read failed", code, body, mailReadSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok || parsed.message == null) return "Email read failed — ${parsed.reason}."
        // vc129 §4.3: the filing pass — the read message files
        // as a one-item look. The classifier works on MailItem,
        // so the full message is carried over field for field;
        // its preview is the shown body's head, clipped at the
        // door's own preview cap (the filing entry's text is
        // subject + preview, §4.3).
        val msg = parsed.message
        val asItem = MailItem(
            messageId = msg.messageId, threadId = msg.threadId, from = msg.from, to = msg.to,
            subject = msg.subject, timestamp = msg.timestamp, labels = msg.labels,
            preview = clipPreview(chosenBody(msg)?.second ?: "")
        )
        return formatMessage(address, msg) + fileLook(listOf(asItem))
    }

    fun runEmailSearchTool(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val query = args.optString("query", "").trim()
        if (query.isEmpty()) {
            return "Email search failed: no query given — say what to search for."
        }
        val limit = args.optInt("limit", LIST_DEFAULT).coerceIn(1, LIST_MAX)
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/messages/search?q=" + encodeQuery(query) + "&limit=" + limit, null)
        } catch (e: Exception) {
            return searchFallback(address, query, "provider search could not be reached")
        }
        if (code in 200..299) {
            val parsed = try {
                parseSearchResults(code, admitted("agentmail/email_search", "Email search failed", code, body, mailListSpec()))
            } catch (r: NovaQuarantine.Refusal) {
                return r.line
            }
            if (!parsed.ok) return "Email search failed — ${parsed.reason}."
            // vc129 §4.3: the filing pass, as in list and read.
            return formatSearchResults(address, query, parsed.items) + fileLook(parsed.items)
        }
        // §1.2 fallback: the search path did not answer — degrade
        // honestly to the documented list filters + a local match.
        return searchFallback(address, query, "provider search answered HTTP $code")
    }

    /** The search fallback: list the newest 25 and match the
     *  query locally over sender/recipients/subject/preview.
     *  The result header names the narrower search for what it
     *  is (formatSearchFallback). */
    private fun searchFallback(address: String, query: String, why: String): String {
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/messages?limit=" + LIST_MAX, null)
        } catch (e: Exception) {
            return "Email search failed — $why, and the recent-list fallback could not be reached either: ${e.message ?: e.javaClass.simpleName}."
        }
        val parsed = try {
            parseMessageList(code, admitted("agentmail/email_list", "Email list failed", code, body, mailListSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok) {
            return "Email search failed — $why, and the recent-list fallback failed too: ${parsed.reason}."
        }
        val q = query.lowercase()
        val hits = parsed.items.filter { m ->
            (m.from + " " + m.to + " " + m.subject + " " + m.preview).lowercase().contains(q)
        }
        // vc129 §4.3: the fallback look READ the newest 25 to
        // search them locally, so the filing pass runs over
        // what the look parsed (parsed.items), not only the
        // hits it shows — a look files what it saw.
        return formatSearchFallback(address, query, hits) + fileLook(parsed.items)
    }

    /**
     * THE one send discipline (vc129 §4.2): what shipped as
     * runEmailSendTool's body, extracted whole so every send
     * — the generic tool's and the book's — runs the identical
     * order with the identical strings: precondition →
     * empty-field refusals → CAPS → GATE → HTTP → parse. Caps
     * before the gate and before any HTTP: what he approves is
     * exactly what sends, never a truncation. Every refusal
     * text below is the shipped executor's own, verbatim; the
     * seam only changes WHO formats the outcome.
     */
    private fun sendMessageInternal(
        to: List<String>, cc: List<String>, bcc: List<String>,
        subject: String, text: String
    ): SendMessageResult {
        preconditionFailure()?.let { return SendMessageResult.Refused(it) }
        val address = NovaSettingsEmail.verifiedAddress()
        if (to.isEmpty()) return SendMessageResult.Refused("Email not sent — no recipient (to) was given.")
        if (subject.isEmpty()) return SendMessageResult.Refused("Email not sent — no subject was given.")
        if (text.isEmpty()) return SendMessageResult.Refused("Email not sent — no text was given; there is nothing to send.")
        sendCapRefusal(to.size + cc.size + bcc.size, subject, text)?.let { return SendMessageResult.Refused(it) }
        val label = "Send an email to ${to.joinToString(", ")}: \"$subject\" — ${text.take(300)}"
        // LD-4: the pre-send packet is minted inside the gate's
        // wait — the exact payload (the one string both the
        // packet and the transport carry), its recipients and
        // its hash filed before the transport can fire. No
        // packet, no transport.
        val payload = buildSendBody(to, cc, bcc, subject, text).toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "email_send", "agentmail",
            to + cc + bcc, payload, "messages", null
        )
        if (begin is NovaPackets.Begin.Failed) {
            return SendMessageResult.Refused("Email not sent — the pre-send packet could not be filed, so the send did not fire.")
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        val verdict = gateVerdict(label)
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return SendMessageResult.Refused("Email not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}.")
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return SendMessageResult.Refused("Email not sent — the pre-send packet could not be verified, so the send did not fire.")
        }
        val (code, body) = try {
            callMail("POST", inboxPath(address) + "/messages/send", payload)
        } catch (e: Exception) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return SendMessageResult.Refused("Email not sent — ${reached(e)}. The request may still have completed — check the inbox with email_list before sending again, so it is not sent twice.")
        }
        val parsed = try {
            parseSendResult(code, admitted("agentmail/email_send", "Email not sent", code, body, anySpec()))
        } catch (r: NovaQuarantine.Refusal) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return SendMessageResult.Refused(r.line)
        }
        if (!parsed.ok) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return SendMessageResult.Refused("Email not sent — ${parsed.reason}. If the send may have completed, check the inbox with email_list before sending again.")
        }
        if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "message_id=${parsed.messageId} thread_id=${parsed.threadId}", compensatingAction = SEND_COMPENSATING)
        return SendMessageResult.Ok(parsed.messageId, parsed.threadId.ifEmpty { null })
    }

    /**
     * The structured send door (vc129 §4.2): one recipient
     * address (a comma-separated string splits exactly as the
     * tool's does), a subject and a plain-text body, out
     * through the one seam above — caps, the "messages" gate
     * and the verified from-address are inherited inside it,
     * never bypassed. The book's send operation calls this
     * with the address FROM THE RECORD; on [SendMessageResult
     * .Ok] the caller files the send onto the record, and on
     * [SendMessageResult.Refused] nothing is filed anywhere —
     * the refusal IS the result.
     */
    fun sendMessage(to: String, subject: String, text: String): SendMessageResult =
        sendMessageInternal(splitRecipients(to), emptyList(), emptyList(), subject, text)

    fun runEmailSendTool(args: JSONObject): String {
        val to = recipientsFrom(args, "to")
        val cc = recipientsFrom(args, "cc")
        val bcc = recipientsFrom(args, "bcc")
        val subject = args.optString("subject", "")
        val text = args.optString("text", "")
        // vc129: the executor is now a formatter over the one
        // seam (sendMessageInternal) — its tool-visible results
        // are byte-identical to the shipped executor's: a
        // refusal is the seam's refusal text itself, and a
        // success is formatSendSuccess over the ids the seam
        // returned, with the shipped to/cc/bcc display.
        return when (val r = sendMessageInternal(to, cc, bcc, subject, text)) {
            is SendMessageResult.Refused -> r.text
            is SendMessageResult.Ok -> formatSendSuccess(
                NovaSettingsEmail.verifiedAddress(),
                (to + cc + bcc).joinToString(", "),
                subject,
                SendResult(true, r.messageId, r.threadId ?: "", "")
            )
        }
    }

    fun runEmailReplyTool(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val messageId = args.optString("message_id", "").trim()
        val text = args.optString("text", "")
        if (messageId.isEmpty()) return "Email reply not sent — no message_id given — take one from an email_list or email_search result."
        if (text.isEmpty()) return "Email reply not sent — no text was given; there is nothing to send."
        replyCapRefusal(text)?.let { return it }
        val label = "Reply by email to the sender of message $messageId: \"${text.take(300)}\""
        // LD-4: the reply's pre-send packet — the exact body
        // string is the payload; the message replied to is the
        // record id the packet carries.
        val body = JSONObject().put("text", text)
        if (args.optBoolean("reply_all", false)) body.put("reply_all", true)
        val payload = body.toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "email_reply", "agentmail",
            listOf("sender of message $messageId"), payload, "messages", messageId
        )
        if (begin is NovaPackets.Begin.Failed) {
            return "Email reply not sent — the pre-send packet could not be filed, so the reply did not fire."
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        val verdict = gateVerdict(label)
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email reply not sent — the pre-send packet could not be verified, so the reply did not fire."
        }
        val (code, respBody) = try {
            callMail("POST", inboxPath(address) + "/messages/" + encodeSegment(messageId) + "/reply", payload)
        } catch (e: Exception) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email reply not sent — ${reached(e)}. The request may still have completed — check the inbox with email_list before replying again, so it is not sent twice."
        }
        val parsed = try {
            parseSendResult(code, admitted("agentmail/email_reply", "Email reply not sent", code, respBody, anySpec()))
        } catch (r: NovaQuarantine.Refusal) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return r.line
        }
        if (!parsed.ok) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email reply not sent — ${parsed.reason}. If the reply may have completed, check the inbox with email_list before replying again."
        }
        if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "message_id=${parsed.messageId} thread_id=${parsed.threadId}", compensatingAction = SEND_COMPENSATING)
        return formatReplySuccess(address, parsed)
    }

    fun runEmailDraftTool(args: JSONObject): String {
        return when (args.optString("action", "")) {
            "create" -> runDraftCreate(args)
            "list" -> runDraftList(args)
            "get" -> runDraftGet(args)
            "update" -> runDraftUpdate(args)
            "delete" -> runDraftDelete(args)
            "send" -> runDraftSend(args)
            else -> "Unknown email_draft action — use create, list, get, update, delete or send."
        }
    }

    private fun runDraftCreate(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val (code, body) = try {
            callMail("POST", inboxPath(address) + "/drafts", buildDraftCreateBody(args).toString())
        } catch (e: Exception) {
            return "Email draft not created — ${reached(e)}."
        }
        val parsed = try {
            parseDraft(code, admitted("agentmail/email_draft", "Email draft not created", code, body, draftSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok || parsed.draft == null) return "Email draft not created — ${parsed.reason}."
        return "Email draft created on the account (not sent):\n" + formatDraft(parsed.draft)
    }

    private fun runDraftList(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val limit = args.optInt("limit", LIST_DEFAULT).coerceIn(1, LIST_MAX)
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/drafts?limit=" + limit, null)
        } catch (e: Exception) {
            return "Email draft list failed — ${reached(e)}."
        }
        val parsed = try {
            parseDraftList(code, admitted("agentmail/email_draft", "Email draft list failed", code, body, draftListSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok) return "Email draft list failed — ${parsed.reason}."
        return formatDraftList(address, parsed.drafts)
    }

    private fun runDraftGet(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val draftId = args.optString("draft_id", "").trim()
        if (draftId.isEmpty()) return "Email draft failed: no draft_id given — take one from email_draft list."
        val (code, body) = try {
            callMail("GET", inboxPath(address) + "/drafts/" + encodeSegment(draftId), null)
        } catch (e: Exception) {
            return "Email draft failed — ${reached(e)}."
        }
        val parsed = try {
            parseDraft(code, admitted("agentmail/email_draft", "Email draft failed", code, body, draftSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok || parsed.draft == null) return "Email draft failed — ${parsed.reason}."
        return formatDraft(parsed.draft)
    }

    private fun runDraftUpdate(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val draftId = args.optString("draft_id", "").trim()
        if (draftId.isEmpty()) return "Email draft failed: no draft_id given — take one from email_draft list."
        val (code, body) = try {
            callMail("PATCH", inboxPath(address) + "/drafts/" + encodeSegment(draftId), buildDraftUpdateBody(args).toString())
        } catch (e: Exception) {
            return "Email draft failed — ${reached(e)}."
        }
        val parsed = try {
            parseDraft(code, admitted("agentmail/email_draft", "Email draft failed", code, body, draftSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!parsed.ok || parsed.draft == null) return "Email draft failed — ${parsed.reason}."
        return "Email draft updated (not sent):\n" + formatDraft(parsed.draft)
    }

    private fun runDraftDelete(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val draftId = args.optString("draft_id", "").trim()
        if (draftId.isEmpty()) return "Email draft failed: no draft_id given — take one from email_draft list."
        val (code, body) = try {
            callMail("DELETE", inboxPath(address) + "/drafts/" + encodeSegment(draftId), null)
        } catch (e: Exception) {
            return "Email draft failed — ${reached(e)}."
        }
        if (code !in 200..299) {
            return "Email draft not deleted — ${parseMailError(code, body)}."
        }
        return "Email draft $draftId deleted."
    }

    private fun runDraftSend(args: JSONObject): String {
        preconditionFailure()?.let { return it }
        val address = NovaSettingsEmail.verifiedAddress()
        val draftId = args.optString("draft_id", "").trim()
        if (draftId.isEmpty()) return "Email not sent — no draft_id given — take one from email_draft list."
        // Read the draft first (an ungated read) so the gate
        // label names the true recipients, subject and text.
        val (getCode, getBody) = try {
            callMail("GET", inboxPath(address) + "/drafts/" + encodeSegment(draftId), null)
        } catch (e: Exception) {
            return "Email not sent — ${reached(e)}."
        }
        val draftParsed = try {
            parseDraft(getCode, admitted("agentmail/email_draft", "Email not sent", getCode, getBody, draftSpec()))
        } catch (r: NovaQuarantine.Refusal) {
            return r.line
        }
        if (!draftParsed.ok || draftParsed.draft == null) {
            return "Email not sent — the draft could not be read first: ${draftParsed.reason}."
        }
        val d = draftParsed.draft
        val label = "Send an email to ${d.to}: \"${d.subject}\" — ${d.text.take(300)}"
        // LD-4: the draft-send's packet — the payload is the
        // draft's own content (the transport posts an empty
        // body and the service sends the draft), and the draft
        // id is the record id the packet carries.
        val payloadObj = JSONObject()
            .put("to", d.to)
            .put("subject", d.subject)
            .put("text", d.text)
            .put("draft_id", draftId)
            .put("transport_body", "{}")
        if (d.cc.isNotEmpty()) payloadObj.put("cc", d.cc)
        if (d.bcc.isNotEmpty()) payloadObj.put("bcc", d.bcc)
        val payload = payloadObj.toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "email_draft", "agentmail",
            listOf(d.to), payload, "messages", draftId
        )
        if (begin is NovaPackets.Begin.Failed) {
            return "Email not sent — the pre-send packet could not be filed, so the send did not fire."
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        val verdict = gateVerdict(label)
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email not sent — the pre-send packet could not be verified, so the send did not fire."
        }
        val (code, body) = try {
            callMail("POST", inboxPath(address) + "/drafts/" + encodeSegment(draftId) + "/send", JSONObject().toString())
        } catch (e: Exception) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email not sent — ${reached(e)}. The request may still have completed — check the inbox with email_list before sending again, so it is not sent twice."
        }
        val parsed = try {
            parseSendResult(code, admitted("agentmail/email_send", "Email not sent", code, body, anySpec()))
        } catch (r: NovaQuarantine.Refusal) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return r.line
        }
        if (!parsed.ok) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = SEND_COMPENSATING)
            return "Email not sent — ${parsed.reason}. The draft is still on the account unless the send completed; check with email_list before trying again."
        }
        if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "message_id=${parsed.messageId} thread_id=${parsed.threadId}", compensatingAction = SEND_COMPENSATING)
        return formatDraftSendSuccess(address, parsed)
    }
}
