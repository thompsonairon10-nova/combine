package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaSmartReply — vc88 CHANGE 27 (owner order 2026-11-18
 * 15:49 EST, style line owner-confirmed 15:52 EST): SMART
 * REPLY. When an incoming MESSAGE notification is relayed
 * into the chat thread (the G22 relay, NovaChat
 * .relayPendingNotifications / NovaContext.relayCompose),
 * three reply suggestions drafted in HIS voice ride the
 * relay message, and his pick sends through the EXISTING
 * notification-reply machinery under the EXISTING gate.
 *
 * STYLES (his verbatim MESSAGING ASSISTANT block, the same
 * three names NovaPersona.PERSONA_TEXT carries — one
 * mechanism, no second drafting path):
 *   1. Natural and casual. 2. Funny and witty.
 *   3. Confident and direct.
 *
 * STYLE PROFILE: [SAMPLES_KEY] in NovaStore — up to
 * [SAMPLES_CAP] of his recent sent messages IN NOVA CHAT
 * (his user messages that became ordinary turns, recorded
 * by [recordUserSample] from NovaChat.sendUser — the one
 * legitimate in-app source). No SMS-store reads, no other
 * apps' data, nothing scraped. HONEST BOUND: before any
 * samples exist the profile is empty and the drafting
 * prompt falls back to [FALLBACK_STYLE_LINE] — a plain
 * "write like a real person texting, short and natural"
 * instruction, never a claimed knowledge of his style.
 *
 * DRAFTING: ONE background brain call through the non-turn
 * send path (NovaBrains.sendSyncForRole, role "smartreply"
 * — the NovaFeedsDevice / NovaSkills idiom), made from the
 * relay's own background leg in NovaChat (never the UI
 * thread, never blocking the relay): any failure, error or
 * unparseable reply yields NO suggestions and the relay
 * posts exactly as it always has.
 *
 * SENDING: a pick never sends silently. [sendPicked] runs
 * NovaGate.awaitApproval under cap "messages" — the SAME
 * cap the existing notification-reply legs use
 * (NovaPhoneTools.notifReply, NovaChatDoors' "reply to
 * notification N" door) — BEFORE [deliverReply] is reached:
 * under Ask his tap on the approval card is the
 * authorization, under Free it sends, under Never it
 * refuses. Case (a): the notification carries an inline
 * reply action -> [deliverReply] sends through
 * NovaNotificationListener.reply (the RemoteInput action
 * on the live shade entry — the shipped reply plumbing).
 * Case (b): no reply action -> nothing is faked: the pick
 * says so plainly and offers the hands path (he opens the
 * source app with "open <app>" and answers there).
 */
object NovaSmartReply {

    /** NovaStore key for his texting-style samples. */
    const val SAMPLES_KEY: String = "textingStyleSamples"

    /** Sample cap: the most recent samples kept. */
    const val SAMPLES_CAP: Int = 12

    /** NovaPendingRequests id for the waiting smart-reply set. */
    const val PENDING_ID: String = "smartreply-pending"

    /** NovaPendingRequests kind for the waiting set. */
    const val PENDING_KIND: String = "smartreply"

    /** The empty-profile fallback instruction (see header). */
    const val FALLBACK_STYLE_LINE: String =
        "No samples of his writing are saved yet, so write like a real person texting, short and natural."

    /** The three style names, his verbatim block's order. */
    val STYLE_NAMES: List<String> = listOf("Natural and casual", "Funny and witty", "Confident and direct")

    /** The drafting system line: the three styles, named. */
    const val DRAFT_SYSTEM: String =
        "You are Nova's smart-reply drafter. Given an incoming message, draft exactly three short reply options the phone's owner could send, written to sound like him. Style 1: Natural and casual. Style 2: Funny and witty. Style 3: Confident and direct. Reply with exactly three lines, numbered 1. 2. 3., one reply per line, no other text."

    /** The plain framing line the relay message carries
     *  under the numbered suggestions (her framing stays
     *  plain/professional per the vc83 relay rule; the
     *  suggestions themselves are HIS voice). */
    const val PICK_LINE: String =
        "Reply 1, 2 or 3 to send one — or write your own."

    /** The custom-text line: his own words ride the same
     *  gated send when he says "send: <text>". */
    const val CUSTOM_LINE: String =
        "Or say send: followed by your own words to send those instead."

    // ---------- message classification (pure) ----------

    /**
     * Is a captured record a MESSAGE notification? The relay
     * path's own selection is NovaNotificationListener
     * .isRelayPending (unrelayed + still standing + says
     * something) — that predicate is untouched and stays the
     * relay's. Smart Reply drafts only for records that are
     * ALSO messages, judged from the record's own fields:
     * Android's message category ("msg" — the value
     * Notification.CATEGORY_MESSAGE carries, read off the
     * record's stored "category") OR a live inline-reply
     * action (canReply — a notification he can answer inline
     * is a message for this purpose). Everything else relays
     * plain, exactly as before.
     */
    fun isMessageNotification(category: String?, canReply: Boolean): Boolean =
        category == "msg" || canReply

    /** [isMessageNotification] over a captured record. */
    fun isMessageRecord(e: JSONObject): Boolean =
        isMessageNotification(e.optString("category", ""), e.optBoolean("canReply", false))

    // ---------- style profile (pure) ----------

    /**
     * Fold one of his sent messages into the samples array
     * (pure): blank texts and slash commands are not style;
     * the array keeps the newest [SAMPLES_CAP], oldest
     * dropped. Returns the (mutated) array for the caller to
     * store under [SAMPLES_KEY].
     */
    fun collectSample(samples: JSONArray, text: String): JSONArray {
        val t = text.trim()
        if (t.isEmpty() || t.startsWith("/")) return samples
        samples.put(t)
        while (samples.length() > SAMPLES_CAP) samples.remove(0)
        return samples
    }

    /** The stored samples as plain strings (pure). */
    fun samplesFrom(samples: JSONArray?): List<String> {
        if (samples == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until samples.length()) {
            val s = samples.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    // ---------- drafting prompt + parse (pure) ----------

    /**
     * The drafting prompt (pure): the incoming message (app,
     * sender/title, text — the conversation context the
     * record carries) plus how he writes — his stored
     * samples presented as "how he writes" examples, or
     * [FALLBACK_STYLE_LINE] when the profile is empty.
     */
    fun buildDraftPrompt(app: String, sender: String, incomingText: String, samples: List<String>): String {
        val sb = StringBuilder()
        sb.append("Incoming message")
        if (app.isNotEmpty()) sb.append(" in ").append(app)
        if (sender.isNotEmpty()) sb.append(" from ").append(sender)
        sb.append(": \"").append(incomingText).append("\"")
        sb.append("\n\nHow he writes (his own recent messages — match this voice, length and tone):")
        if (samples.isEmpty()) {
            sb.append("\n").append(FALLBACK_STYLE_LINE)
        } else {
            for (s in samples) sb.append("\n- \"").append(s).append("\"")
        }
        sb.append("\n\nDraft the three replies now: 1. Natural and casual. 2. Funny and witty. 3. Confident and direct.")
        return sb.toString()
    }

    /**
     * Parse a drafting reply into the three suggestions
     * (pure): numbered lines 1./2./3. (also "1)" / "1:"), in
     * order; anything that does not yield exactly three
     * non-empty suggestions yields null — a failed draft is
     * no draft, and the relay posts without suggestions.
     */
    fun parseSuggestions(raw: String?): List<String>? {
        if (raw.isNullOrBlank()) return null
        val found = mutableListOf<String>()
        for (line in raw.lines()) {
            val m = Regex("""^\s*([123])[.):]\s*(.+)$""").find(line.trim()) ?: continue
            val n = m.groupValues[1].toInt()
            if (n == found.size + 1) found.add(m.groupValues[2].trim())
        }
        return if (found.size == 3 && found.all { it.isNotEmpty() }) found else null
    }

    // ---------- relay composition seam (pure) ----------

    /**
     * The numbered suggestions block the relay message
     * carries (pure): the three suggestions numbered, then
     * the plain pick line and the custom-text line. Empty
     * when there are no suggestions to carry.
     */
    fun suggestionsBlock(suggestions: List<String>?): String {
        if (suggestions == null || suggestions.size != 3) return ""
        val sb = StringBuilder()
        sb.append("Reply ideas for that message:")
        suggestions.forEachIndexed { i, s -> sb.append("\n").append(i + 1).append(". ").append(s) }
        sb.append("\n").append(PICK_LINE)
        sb.append("\n").append(CUSTOM_LINE)
        return sb.toString()
    }

    /**
     * The relay-composition seam (pure): the composed relay
     * text with the suggestions block appended. Suggestions
     * are OPTIONAL — null/empty leaves the relay text
     * byte-identical (drafting failure never touches the
     * relay).
     */
    fun relayWithSuggestions(relayText: String, suggestions: List<String>?): String {
        val block = suggestionsBlock(suggestions)
        return if (block.isEmpty()) relayText else relayText + "\n\n" + block
    }

    // ---------- the pending set ----------

    /** One waiting smart-reply set: the notification it
     *  answers (shade key, package, app, sender) + the three
     *  drafted texts + whether the notification carries an
     *  inline reply action at all. */
    data class PendingSet(
        val notifKey: String,
        val pkg: String,
        val app: String,
        val sender: String,
        val suggestions: List<String>,
        val canReply: Boolean
    )

    @Volatile
    var pending: PendingSet? = null
        private set

    fun hasPending(): Boolean = pending != null

    /**
     * Hold a freshly drafted set as THE pending set (the
     * latest relay's set replaces any older one) and
     * register it with NovaPendingRequests (kind "smartreply")
     * so the Change 21 flow covers him out-of-app: the
     * review icon and the card-waiting notification name it
     * while it waits.
     */
    fun setPending(set: PendingSet) {
        pending = set
        // vc89 Change 10: never the package name (an internal
        // identifier) in the owner-facing card title.
        val who = set.app.ifEmpty { "a message" }
        NovaPendingRequests.register(PENDING_ID, PENDING_KIND, "Smart reply — $who")
    }

    /** Drop the pending set (picked, sent, refused or
     *  superseded) and clear its pending-card registration. */
    fun clearPending() {
        pending = null
        NovaPendingRequests.clear(PENDING_ID)
    }

    /** Account-switch seal: a pending set is the outgoing
     *  account's live wait — it dies with the switch. */
    fun resetForAccountSwitch() {
        clearPending()
    }

    // ---------- pick grammar (pure) ----------

    /** What his message means against a pending set. */
    sealed class Pick {
        data class Chosen(val text: String) : Pick()
        data class Custom(val text: String) : Pick()
        object Cancel : Pick()
        object None : Pick()
    }

    /**
     * The pick/edit grammar (pure), matched against the
     * pending set's suggestions:
     *  - "1" / "2" / "3"            -> that numbered suggestion;
     *  - the exact suggestion text  -> that suggestion
     *    (case-insensitive, trimmed);
     *  - "send: <his own words>"    -> his own words instead
     *    ("send <words>" without the colon is also taken);
     *  - "cancel" / "skip" / "never mind" -> drop the set,
     *    send nothing;
     *  - anything else              -> None (an ordinary
     *    message; the set stays pending).
     */
    fun matchPick(raw: String, suggestions: List<String>): Pick {
        val t = raw.trim()
        if (t.isEmpty() || suggestions.size != 3) return Pick.None
        val low = t.lowercase()
        if (low == "cancel" || low == "skip" || low == "never mind") return Pick.Cancel
        if (t == "1" || t == "2" || t == "3") return Pick.Chosen(suggestions[t.toInt() - 1])
        for (s in suggestions) {
            if (t.equals(s, ignoreCase = true)) return Pick.Chosen(s)
        }
        val sendM = Regex("""^send\s*:\s*(.+)$""", RegexOption.IGNORE_CASE).find(t)
            ?: Regex("""^send\s+(.+)$""", RegexOption.IGNORE_CASE).find(t)
        if (sendM != null) {
            val words = sendM.groupValues[1].trim()
            // The standing "send it" / "send the reply" doors
            // (vc83 item 5, further down NovaChatDoors) keep
            // their phrases — they are never a custom text.
            val wl = words.lowercase()
            if (words.isNotEmpty() && wl != "it" && !wl.startsWith("it ") &&
                wl != "the reply" && wl != "that reply"
            ) {
                return Pick.Custom(words)
            }
        }
        return Pick.None
    }

    // ---------- style profile: device legs ----------

    /**
     * Record one of his sent Nova-chat messages as a style
     * sample (device leg): folds it into the [SAMPLES_KEY]
     * array in the loaded store and saves soon. Called from
     * NovaChat.sendUser for messages that became ordinary
     * turns only — door-handled commands and smart-reply
     * picks (consumed by the door below before they can
     * reach that seat) are never samples. Silent no-op on
     * any failure: sampling must never break a turn.
     */
    fun recordUserSample(text: String) {
        try {
            if (!NovaStore.isLoaded()) return
            val root = NovaStore.store()
            val arr = root.optJSONArray(SAMPLES_KEY) ?: JSONArray().also { root.put(SAMPLES_KEY, it) }
            val before = arr.length()
            collectSample(arr, text)
            if (arr.length() != before || arr.optString(arr.length() - 1, "") == text.trim()) {
                NovaStore.saveSoon()
            }
        } catch (e: Exception) {
            // Silent by design (see above).
        }
    }

    /** His current samples, read from the loaded store. */
    fun currentSamples(): List<String> = try {
        if (!NovaStore.isLoaded()) emptyList()
        else samplesFrom(NovaStore.store().optJSONArray(SAMPLES_KEY))
    } catch (e: Exception) {
        emptyList()
    }

    // ---------- drafting: device leg ----------

    /**
     * Draft the three suggestions for one captured record
     * (device leg — call ONLY from a background thread):
     * ONE brain call through NovaBrains.sendSyncForRole
     * (role "smartreply", no tools) with [buildDraftPrompt]
     * over his current samples. Any error, empty reply or
     * unparseable reply returns null — the caller posts the
     * relay without suggestions.
     */
    fun draftForRecord(ctx: Context, rec: JSONObject): List<String>? {
        return try {
            val app = rec.optString("app", "").ifEmpty { rec.optString("pkg", "") }
            val sender = rec.optString("title", "")
            val text = rec.optString("text", "")
            val prompt = buildDraftPrompt(app, sender, text, currentSamples())
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
            val reply = NovaBrains.sendSyncForRole(ctx, "smartreply", DRAFT_SYSTEM, msgs, withTools = false)
            if (reply.error != null) null else parseSuggestions(reply.text)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- sending: the gated leg ----------

    /**
     * The delivery leg (case (a)): send [text] as the reply
     * to the shade notification [key] through the shipped
     * reply plumbing — NovaNotificationListener.reply, the
     * RemoteInput action on the live shade entry (the same
     * call NovaBridge.replyToNotification and
     * NovaPhoneTools' reply leg make). "OK: …" on success.
     * NEVER called without the gate in [sendPicked] first.
     */
    fun deliverReply(key: String, text: String): String = try {
        NovaNotificationListener.reply(key, text)
    } catch (e: Exception) {
        "BLOCKED: Sending that reply failed: ${e.message}"
    }

    /**
     * Send one picked/custom text for the pending set
     * (device leg — call ONLY from a background thread: the
     * gate parks the thread under Ask). Order is the law:
     * the NovaGate check under cap "messages" runs FIRST;
     * [deliverReply] is reached only on ALLOW. Returns the
     * plain-words outcome line for the thread.
     */
    fun sendPicked(set: PendingSet, text: String): String {
        if (!set.canReply || set.notifKey.isEmpty()) {
            // Case (b): no inline reply action — no send is
            // faked; the hands path is named by the caller.
            return "NO_REPLY_ACTION"
        }
        val verdict = NovaGate.awaitApproval(
            "messages",
            "Smart reply to ${set.sender.ifEmpty { set.app }}: “$text”"
        )
        if (verdict != NovaGate.Verdict.ALLOW) {
            return "Not sent — ${NovaGate.refusalText(verdict, "Sending messages & email")}."
        }
        val r = deliverReply(set.notifKey, text)
        return if (r.startsWith("OK")) "Sent to ${set.sender.ifEmpty { set.app }}: “$text”"
        else "The reply did not send: $r"
    }

    // ---------- the chat door ----------

    /**
     * The smart-reply door (called from NovaChatDoors
     * .tryHandle while a set is pending): consumes a pick /
     * edit / cancel per [matchPick]; anything else is None
     * and the message falls through to the ordinary routes
     * with the set still pending. A chosen/custom pick runs
     * its gated send on a background thread (the gate parks
     * under Ask — never the caller's thread). Returns true
     * when the message WAS the door's.
     */
    fun tryHandlePick(raw: String): Boolean {
        val set = pending ?: return false
        return when (val pick = matchPick(raw, set.suggestions)) {
            is Pick.None -> false
            is Pick.Cancel -> {
                clearPending()
                NovaChat.appendMessage("note", "Smart reply dropped — nothing was sent.")
                NovaJournal.logAction("Smart reply cancelled by the owner", "done")
                true
            }
            is Pick.Chosen -> {
                dispatchSend(set, pick.text)
                true
            }
            is Pick.Custom -> {
                dispatchSend(set, pick.text)
                true
            }
        }
    }

    private fun dispatchSend(set: PendingSet, text: String) {
        if (!set.canReply || set.notifKey.isEmpty()) {
            // Case (b), stated plainly at pick time: this
            // notification carries no inline reply action, so
            // there is no send from here — the hands path is
            // opening the source app and answering there.
            clearPending()
            // vc89 Change 10: never the package name (an internal
            // identifier) in an owner-facing note.
            val app = set.app.ifEmpty { "the app" }
            NovaChat.appendMessage(
                "note",
                "That notification from $app has no reply action, so I can't send a reply to it from here — nothing was sent. Open $app (say “open $app”) and answer there; your words were: “$text”"
            )
            NovaJournal.logAction("Smart reply pick had no reply action — hands path named, nothing sent", "done")
            return
        }
        Thread {
            val step = NovaSteps.emit("tool", "mail", "Send smart reply", "", tell = "I'm sending your reply to ${set.sender.ifEmpty { set.app }} now — “$text”, exactly as you picked it.", doing = "Sending your reply")
            val outcome = sendPicked(set, text)
            val sent = outcome.startsWith("Sent to ")
            if (sent) clearPending()
            if (sent) step.done(outcome) else step.fail(outcome)
            NovaJournal.logAction("Smart reply send", if (sent) "done" else "failed")
            NovaChat.noteWithIdleSteps(outcome)
        }.start()
        NovaChat.appendMessage("note", "Sending that reply — the Sending messages approval applies, as always.")
    }
}
