package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaBookDoor — the Book's chat door: posting its plain-text
 * notes into a named chat, the unknown-sender suggestion
 * store, and the mail check that runs when the Book opens.
 *
 * Display notes are plain text shaped through NovaBookLines
 * from the live store; they wait on nothing and are NOT
 * registered in NovaPendingRequests. The waiting flows
 * (suggestions, setup, add) register under kind "book" —
 * NovaBookFlow owns those.
 */
object NovaBookDoor {

    /** The pending-registry id for the batched
     *  unknown-sender note. */
    const val SUGGESTIONS_PENDING_ID: String = "book-suggestions"

    // ---------- posting ----------

    /**
     * Append a message to the NAMED chat and fire the
     * transcript signal. When [chatId] is the active chat
     * (the ordinary case — a tool call, a flow, a tab door
     * all work in the chat he is looking at) this is
     * NovaChat.appendMessage's exact path, extras merge and
     * all. For a different named chat the same message
     * shape is appended to that chat's own array directly,
     * so a card can land in its chat without stealing the
     * active-chat position.
     */
    fun postNoteToChat(chatId: String, text: String, extra: JSONObject? = null) {
        val activeId = try {
            NovaStore.store().optString("activeChatId", "")
        } catch (e: Exception) {
            ""
        }
        if (chatId.isEmpty() || chatId == activeId) {
            NovaChat.appendMessage("note", text, extra)
            return
        }
        val chat = try {
            NovaChat.chatById(chatId)
        } catch (e: Exception) {
            null
        } ?: run {
            NovaChat.appendMessage("note", text, extra)
            return
        }
        val msgs = chat.optJSONArray("messages") ?: JSONArray().also { chat.put("messages", it) }
        val msg = JSONObject()
            .put("id", novaNewId())
            .put("kind", "note")
            .put("text", text)
            .put("ts", System.currentTimeMillis())
        if (extra != null) {
            val keys = extra.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                msg.put(k, extra.get(k))
            }
        }
        msgs.put(msg)
        NovaStore.saveNow()
        NovaChat.onTranscriptChanged?.invoke()
    }

    /** The active chat's id when one genuinely exists
     *  (never mints a chat to find out). */
    fun activeChatId(): String {
        val id = try {
            NovaStore.store().optString("activeChatId", "")
        } catch (e: Exception) {
            ""
        }
        if (id.isEmpty()) return ""
        return if (try { NovaChat.chatById(id) } catch (e: Exception) { null } != null) id else ""
    }

    /**
     * Post a display card into [chatId]: [card] is
     * "customer" | "record" | "pipeline" | "due";
     * [customerId] rides the rider for the customer and
     * record cards and is omitted otherwise. The note text
     * is the plain fallback naming what the card shows.
     */
    fun postCard(chatId: String, card: String, customerId: String? = null) {
        val lines: List<String> = when (card) {
            "customer", "record", "duplicate" -> {
                val id = customerId.orEmpty()
                val record = if (id.isEmpty()) null else try {
                    NovaBook.customerById(id)
                } catch (e: Exception) {
                    null
                }
                if (record == null) listOf("That record is no longer in the book.")
                else when (card) {
                    "customer" -> NovaBookLines.customerLines(record)
                    "duplicate" -> NovaBookLines.duplicateLines(record) +
                        "Open the record in the Book tab to merge or keep both."
                    else -> NovaBookLines.recordLines(record, full = false)
                }
            }
            "pipeline" -> NovaBookLines.pipelineLines()
            "due" -> NovaBookLines.dueLines(System.currentTimeMillis())
            else -> listOf("Nothing to show from the book.")
        }
        val lead = when (card) {
            "customer" -> "From the book — customer:"
            "record" -> "From the book — record:"
            "pipeline" -> "From the book — your pipeline:"
            "due" -> "From the book — what's due:"
            "duplicate" -> "From the book — a possible duplicate:"
            else -> "From the book:"
        }
        postNoteToChat(chatId, lead + "\n" + lines.joinToString("\n"))
    }

    // ---------- suggestions (the bookSuggestions store) ----------
    //
    // A suggestion is a waiting unknown-sender row in
    // NovaBook.suggestions(), never a customer:
    // {id, messageId, threadId, from, fromAddress, fromName,
    // subject, preview, ts}. Every row in the array is
    // WAITING (the overview's count reads the array's length
    // directly), so a dismissal REMOVES the row and records
    // the message id in the `bookDismissedSuggestions`
    // index beside it — the dismissal is stored, and the
    // same message can never be re-suggested. Track A
    // exposes no suggestion-add write (its classify header
    // names the caller as the storing party), so the write
    // lives here, in NovaBookMail's style: a direct store
    // write through NovaBook's own array seam, saved now,
    // with the change signal fired.

    /** The store key for dismissed suggestion message ids. */
    const val DISMISSED_KEY: String = "bookDismissedSuggestions"

    private fun dismissedArray(): JSONArray {
        val root = NovaStore.root()
        return root.optJSONArray(DISMISSED_KEY)
            ?: JSONArray().also { root.put(DISMISSED_KEY, it) }
    }

    private fun isDismissed(messageId: String): Boolean {
        val arr = try {
            dismissedArray()
        } catch (e: Exception) {
            return false
        }
        for (i in 0 until arr.length()) {
            if (arr.optString(i, "") == messageId) return true
        }
        return false
    }

    /** Every waiting suggestion row. */
    fun suggestions(): List<JSONObject> {
        val arr = try {
            NovaBook.suggestions()
        } catch (e: Exception) {
            return emptyList()
        }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** The suggestions still waiting on his word — every
     *  row in the array waits (see the header). */
    fun waitingSuggestions(): List<JSONObject> = suggestions()

    fun suggestionByMessageId(messageId: String): JSONObject? =
        suggestions().firstOrNull { it.optString("messageId", "") == messageId }

    /** The sender's display name inside a `from` string:
     *  the part before the angle bracket, unquoted; the
     *  address itself when no name rides it. Pure. */
    fun extractSenderName(fromDisplay: String, address: String): String {
        val lt = fromDisplay.indexOf('<')
        val name = (if (lt > 0) fromDisplay.substring(0, lt) else "").trim().trim('"').trim()
        return name.ifEmpty { address }
    }


    /**
     * Dismiss a suggestion by message id: the row is
     * removed and the dismissal stored in the dismissed
     * index, which suppresses re-suggestion for that
     * message forever. When no suggestions still wait, the
     * pending registration clears with it.
     */
    fun dismissSuggestion(messageId: String): Boolean {
        val arr = try {
            NovaBook.suggestions()
        } catch (e: Exception) {
            return false
        }
        var removed = false
        for (i in arr.length() - 1 downTo 0) {
            if (arr.optJSONObject(i)?.optString("messageId", "") == messageId) {
                arr.remove(i)
                removed = true
            }
        }
        if (!isDismissed(messageId)) dismissedArray().put(messageId)
        if (removed) {
            NovaStore.saveNow()
            fireBookChanged()
        }
        if (waitingSuggestions().isEmpty()) NovaPendingRequests.clear(SUGGESTIONS_PENDING_ID)
        return removed
    }

    /** Mark a suggestion handled because its sender became
     *  a customer through the add flow — the same stored
     *  dismissal, so the message never re-suggests. */
    fun consumeSuggestion(messageId: String): Boolean = dismissSuggestion(messageId)

    private fun fireBookChanged() {
        try {
            NovaBook.onBookChanged?.invoke()
        } catch (e: Exception) {
            // The change signal is a courtesy to surfaces;
            // the store write above is the truth.
        }
    }

    // ---------- the batched unknown-sender card ----------

    /**
     * Post ONE batched card for every waiting suggestion
     * into [chatId] (never one card per message) and
     * register it in NovaPendingRequests under kind "book" —
     * cleared when answered (the last waiting suggestion
     * dismissed or added). The card itself is rendered by
     * NovaBookFlow's card mechanism (the flow owns the
     * answers: Add as customer starts the prefilled add
     * flow; Not a customer dismisses through this door).
     * No waiting suggestions → nothing posts.
     */
    /**
     * vc140 (A5): the Book's proactive chat voice is an
     * OWNER SETTING — "bookChatProactive", default OFF
     * (owner defect report 2026-11-21 12:19 EST: "the
     * book keep popping up in my chat on its own"). While
     * off, the Book files and stores exactly as always —
     * suggestions stand on the tab, tasks stand in the
     * ledger — but nothing Book posts itself into a chat
     * uninvited: no suggestion cards from the mail looks,
     * no due-task reminders planned or spoken in chat.
     * His taps and asked-for Book work are never gated.
     * The standing flow's consumption is vc138's rebuilt
     * machinery, not this setting (named in the vc140
     * fence; not double-built here).
     */
    fun chatProactiveOn(): Boolean = try {
        NovaStore.settings().optBoolean("bookChatProactive", false)
    } catch (e: Exception) {
        false
    }

    fun postPendingSuggestionCard(chatId: String, fromOwnerTap: Boolean = false) {
        // vc140 (A5): the automatic callers (the Book-open
        // mail check, the mail looks) post only when the
        // owner's Book-in-chat setting is on; his own tap
        // on the tab's review row always posts.
        if (!fromOwnerTap && !chatProactiveOn()) return
        val waiting = waitingSuggestions()
        if (waiting.isEmpty()) return
        val names = waiting.joinToString(", ") {
            it.optString("fromName", "").ifEmpty { it.optString("fromAddress", "") }
        }
        val waitingLines = waiting.joinToString("\n") { s ->
            val name = s.optString("fromName", "").ifEmpty { s.optString("fromAddress", "") }
            val addr = s.optString("fromAddress", "")
            val subject = s.optString("subject", "").ifEmpty { "(no subject)" }
            "• New mail from $name${if (addr.isNotEmpty() && addr != name) " ($addr)" else ""} — $subject"
        }
        val text = if (waiting.size == 1) {
            "New mail from $names — not in the book:\n$waitingLines\nOpen the Book tab to add the sender or dismiss it."
        } else {
            "New mail from ${waiting.size} senders not in the book ($names):\n$waitingLines\nOpen the Book tab to add or dismiss them."
        }
        postNoteToChat(chatId, text)
        NovaPendingRequests.register(SUGGESTIONS_PENDING_ID, "book", "New mail — not in the book")
    }

    // ---------- the Book-open mail check ----------

    /**
     * The Book-open mail check — DISABLED: the mail service was
     * removed (owner order), so no inbox is fetched on Book
     * open and no inbound mail files itself. Kept as a no-op
     * so every caller stands unchanged.
     */
    fun checkMailOnOpen() {
        // No mail service is connected any more — nothing to check.
    }
}
