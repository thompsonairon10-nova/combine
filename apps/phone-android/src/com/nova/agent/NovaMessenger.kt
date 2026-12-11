package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaMessenger — the `messenger` model tool (vc86 / v15.4.9).
 *
 * The defect of record: Nova told the owner she has no Messenger
 * tools. This file is the whole tool — schema builders + executor —
 * mirroring the shipped NovaChatDoors patterns (the toolOa* /
 * toolG* schema shapes, the honest-string executor shape,
 * bridge() through NovaBridgeHost, NovaGate for sends).
 *
 * Mechanism: there is no Messenger API on this phone. Nova works
 * Messenger (package [MESSENGER_PACKAGE], com.facebook.orca) with
 * her own accessibility hands, exactly like every other app:
 * openApp → readScreenStructured → NovaAutoRun.parseStructured →
 * the PURE extraction core below → clickText / typeText / tap /
 * swipe through the EXISTING NovaBridge methods. No method was
 * added to NovaBridge.java. The one leg that never opens the app
 * is "unread", answered from the notification listener's captured
 * record (NovaStore INBOX_KEY, pkg == com.facebook.orca).
 *
 * STEPPING (sibling convention): like runGoogleTool, this executor
 * emits NO NovaSteps step itself — stepping belongs to the
 * dispatch branch. The coordinator wires NovaChat.executeTool's
 * "messenger" branch exactly like its "google_workspace" branch:
 * emit a step (icon "mail", title per action) BEFORE calling
 * [runMessengerTool], settle it fail when the result starts with
 * one of the honest-failure leads below ("Messenger is not
 * installed", "Messenger: accessibility", "Messenger: the phone
 * bridge", "Messenger send not sent", "Unknown messenger action",
 * "Messenger conversations failed", "Messenger thread failed",
 * "Messenger send failed", "Messenger is showing"), done
 * otherwise. NovaChatDoors' own chat doors emit their own steps
 * because they have no dispatch branch; a model tool does.
 *
 * HONEST FAILURES — named plainly, never fabricated: Messenger
 * not installed; accessibility service not enabled; bridge not
 * ready; Messenger showing a login/checkpoint wall; conversation
 * not found; composer/send control not found; send not verified.
 * A result only claims what a screen read actually showed.
 */
object NovaMessenger {

    const val MESSENGER_PACKAGE = "com.facebook.orca"

    /** LD-4: a driven send's road back, named in its packet. */
    private const val DRIVEN_COMPENSATING: String =
        "send a correction message in the same thread — a sent message cannot be unsent by her; where Messenger itself offers unsend, that is the owner's road in the app"

    /** Bounded upward scrolls for read_thread (args may lower it). */
    const val MAX_SCROLLS = 5
    const val DEFAULT_SCROLLS = 2

    private fun bridge(): NovaBridge? = NovaBridgeHost.bridge

    // ================= schema builders =================

    const val MESSENGER_TOOL_DESC =
        "Work Facebook Messenger on THIS phone with Nova's accessibility hands. Actions: \"conversations\" (the live app's list: names, last-message snippets, unread markers); \"read_thread\" (the conversation named by \"contact\": its visible messages in order, scrolling up for older ones — \"scrolls\", default 2, max 5); \"send\" (send \"message\" to the conversation named by \"contact\" — through the Calls & texts approval first: asks unless Calls & texts is Free, refused when Never; success is claimed only when the sent message is seen on screen afterwards); \"unread\" (the phone's captured notification record, newest first). Failures are reported honestly by name (not installed, accessibility off, login wall, conversation not found, send not verified) — relay them, never invent a conversation or a message."

    fun toolOaMessenger(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function", JSONObject()
                .put("name", "messenger")
                .put("description", MESSENGER_TOOL_DESC)
                .put(
                    "parameters", JSONObject()
                        .put("type", "object")
                        .put(
                            "properties", JSONObject()
                                .put("action", JSONObject().put("type", "string").put("enum", JSONArray().put("conversations").put("read_thread").put("send").put("unread")))
                                .put("contact", JSONObject().put("type", "string").put("description", "Conversation / contact name for read_thread and send, as shown in the Messenger list."))
                                .put("message", JSONObject().put("type", "string").put("description", "The message text for send."))
                                .put("scrolls", JSONObject().put("type", "integer").put("description", "read_thread only: how many times to scroll up for older messages (0-5, default 2)."))
                        )
                        .put("required", JSONArray().put("action"))
                )
        )

    fun toolGMessenger(): JSONObject = JSONObject()
        .put("name", "messenger")
        .put("description", MESSENGER_TOOL_DESC)
        .put(
            "parameters", JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("enum", JSONArray().put("conversations").put("read_thread").put("send").put("unread")))
                        .put("contact", JSONObject().put("type", "STRING"))
                        .put("message", JSONObject().put("type", "STRING"))
                        .put("scrolls", JSONObject().put("type", "INTEGER"))
                )
                .put("required", JSONArray().put("action"))
        )

    // ================= pure extraction core =================
    // Everything in this section is Android-free: inputs are the
    // raw structured-screen string exactly as
    // NovaAccessibilityService.readScreenStructured() returns it
    // ("OK: structured screen read" + FIELD lines — parsed by the
    // shipped NovaAutoRun.parseStructured / FIELD_RE) or the
    // notification inbox JSONArray. Host-fixture provable.

    data class Conversation(
        val name: String,
        val snippet: String,
        val timeText: String,
        val unread: Boolean
    )

    data class ThreadMessage(
        val sender: String,
        val text: String,
        val outgoing: Boolean
    )

    data class InboxItem(
        val title: String,
        val text: String,
        val whenMs: Long
    )

    /** Chrome labels that are Messenger UI furniture, never a
     *  conversation name or a message. Matched exactly (trimmed,
     *  case-insensitive) against a field's whole display text. */
    private val CHROME = setOf(
        "chats", "messenger", "stories", "people", "calls", "marketplace",
        "search", "search messenger", "new message", "create group",
        "create a group", "active now", "active", "see more", "archived",
        "message requests", "spam", "home", "watch", "notifications",
        "menu", "profile", "settings", "back", "more options", "search…"
    )

    private val TIME_RE = Regex(
        """^(?:\d{1,2}:\d{2}\s?(?:AM|PM|am|pm)|\d{1,2}:\d{2}|Mon|Tue|Wed|Thu|Fri|Sat|Sun|Yesterday|Today|\d{1,2}/\d{1,2}(?:/\d{2,4})?|\d+\s?(?:m|h|d|w|min|hr)s?)$"""
    )

    private fun displayText(f: NovaAutoRun.FieldLine): String =
        NovaSocialPlumbing.displayText(f)

    /** Login / checkpoint wall detection, pure. Returns a short
     *  wall kind ("login wall" / "checkpoint wall") or null. A wall
     *  is only called when login furniture is present AND no
     *  conversation/thread content markers are — a thread that
     *  merely mentions the word "password" is not a wall. */
    fun detectWall(structuredRaw: String?, flat: String?): String? {
        val hay = ((structuredRaw ?: "") + "\n" + (flat ?: "")).lowercase()
        if (hay.isEmpty() || hay.startsWith("blocked")) return null
        val checkpoint = hay.contains("checkpoint") || hay.contains("confirm your identity") ||
            hay.contains("two-factor") || hay.contains("two factor") ||
            hay.contains("we need to confirm") || hay.contains("account suspended")
        if (checkpoint) return "checkpoint wall"
        val loginFurniture = (hay.contains("log in") || hay.contains("login")) &&
            (hay.contains("password") || hay.contains("messenger") || hay.contains("facebook") ||
                hay.contains("create new account") || hay.contains("forgot password"))
        if (!loginFurniture) return null
        // Content markers that prove we are past the wall.
        val pastWall = hay.contains("type a message") || hay.contains("search messenger") ||
            hay.contains("active now") || hay.contains("message requests")
        return if (pastWall) null else "login wall"
    }

    /**
     * Conversation list from a structured read of Messenger's
     * Chats screen. Fields are clustered into rows by vertical
     * band (a new band starts when a field's top is more than
     * [ROW_BAND_PX] below the band's first top — one Messenger row
     * is name + snippet + time stacked inside that height).
     * Within a band, in (top, left) order: the first text is the
     * name, a whole-field time token is the time, the next text
     * is the snippet. Unread = any band field mentioning "unread"
     * (Messenger's content descriptions carry it) — never guessed
     * from styling the read cannot see.
     */
    private const val ROW_BAND_PX = 110

    fun extractConversations(structuredRaw: String?): List<Conversation> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractConversationsFromFields(NovaAutoRun.parseStructured(structuredRaw))
    }

    fun extractConversationsFromFields(fields: List<NovaAutoRun.FieldLine>): List<Conversation> {
        val usable = fields.filter { f ->
            !f.editable && displayText(f).isNotEmpty() &&
                displayText(f).lowercase() !in CHROME
        }.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))
        if (usable.isEmpty()) return emptyList()
        val bands = mutableListOf<MutableList<NovaAutoRun.FieldLine>>()
        for (f in usable) {
            val band = bands.lastOrNull()
            if (band == null || f.bounds[1] - band.first().bounds[1] > ROW_BAND_PX) {
                bands.add(mutableListOf(f))
            } else {
                band.add(f)
            }
        }
        val out = mutableListOf<Conversation>()
        for (band in bands) {
            val texts = band.map { displayText(it) }.filter { it.isNotEmpty() }
            if (texts.isEmpty()) continue
            val name = texts.first()
            // A lone chrome-ish or one-word furniture band is not
            // a conversation (e.g. a section header that survived).
            if (band.size == 1 && name.length <= 2) continue
            var timeText = ""
            var snippet = ""
            for (t in texts.drop(1)) {
                if (timeText.isEmpty() && TIME_RE.matches(t.trim())) {
                    timeText = t.trim()
                } else if (snippet.isEmpty()) {
                    snippet = t
                } else if (timeText.isEmpty()) {
                    // Trailing " · 9:41 AM" style suffix on the snippet.
                    val m = Regex("""^(.*?)\s*[·•]\s*(\d{1,2}:\d{2}\s?(?:AM|PM|am|pm)?|Yesterday|Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s*$""").find(t)
                    if (m != null) {
                        if (snippet.isEmpty()) snippet = m.groupValues[1].trim()
                        timeText = m.groupValues[2].trim()
                    }
                }
            }
            // Snippet carrying its own " · time" suffix.
            if (timeText.isEmpty() && snippet.contains("·")) {
                val m = Regex("""^(.*?)\s*[·•]\s*(\d{1,2}:\d{2}\s?(?:AM|PM|am|pm)?|Yesterday|Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s*$""").find(snippet)
                if (m != null) {
                    snippet = m.groupValues[1].trim()
                    timeText = m.groupValues[2].trim()
                }
            }
            val unread = band.any {
                (it.label + " " + it.text + " " + it.hint).lowercase().contains("unread")
            }
            if (name.isNotEmpty()) out.add(Conversation(name, snippet, timeText, unread))
        }
        return out
    }

    /**
     * Thread messages from a structured read of one open
     * conversation, oldest first (screen order). The header band
     * (topmost text) names the other party unless [contactHint]
     * is given; the editable composer field and chrome are
     * excluded. A message is OUTGOING ("You") when its field sits
     * in the right-hand part of the screen (centre beyond 62% of
     * the widest right edge seen) — Messenger right-aligns the
     * owner's bubbles; everything else belongs to the other party.
     * Sender attribution beyond that geometry is never invented:
     * group-thread speakers the geometry cannot separate are all
     * reported under the thread name.
     */
    fun extractThreadMessages(structuredRaw: String?, contactHint: String = ""): List<ThreadMessage> {
        if (structuredRaw.isNullOrEmpty() || structuredRaw.startsWith("BLOCKED")) return emptyList()
        return extractThreadFromFields(NovaAutoRun.parseStructured(structuredRaw), contactHint)
    }

    fun extractThreadFromFields(
        fields: List<NovaAutoRun.FieldLine>,
        contactHint: String = ""
    ): List<ThreadMessage> {
        val sorted = fields.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))
        val screenRight = sorted.maxOfOrNull { it.bounds[2] } ?: 0
        val other = contactHint.trim().ifEmpty {
            sorted.firstOrNull { !it.editable && displayText(it).isNotEmpty() && displayText(it).lowercase() !in CHROME }
                ?.let { displayText(it) } ?: "Them"
        }
        val out = mutableListOf<ThreadMessage>()
        var prevField: NovaAutoRun.FieldLine? = null
        var prevText = ""
        for (f in sorted) {
            val t = displayText(f)
            // The same bubble can surface twice (a node and its
            // clickable parent carrying the same text at the same
            // bounds) — collapse that exact re-report only.
            val dupe = prevField != null && prevText == t &&
                prevField!!.bounds.contentEquals(f.bounds)
            prevField = f
            prevText = t
            if (dupe) continue
            if (f.editable) continue // the composer is not a message
            if (t.isEmpty() || t.lowercase() in CHROME) continue
            if (t == other && f.bounds[1] < 200) continue // the header name itself
            if (TIME_RE.matches(t)) continue // a lone timestamp divider
            val outgoing = screenRight > 0 && (f.bounds[0] + f.bounds[2]) / 2 > screenRight * 62 / 100
            out.add(ThreadMessage(if (outgoing) "You" else other, t, outgoing))
        }
        return out
    }

    /**
     * Messenger entries from the captured notification record,
     * pure: [inbox] is the store's INBOX_KEY array (records shaped
     * by NovaNotificationListener.recordJson: pkg / title / text /
     * when / gone). Only com.facebook.orca, still standing (not
     * gone), newest first, capped at 20. This is a NOTIFICATION
     * record — it proves a notification arrived, not that a
     * message is unread inside Messenger, and the result text
     * says exactly that.
     */
    fun messengerInboxEntries(inbox: JSONArray?): List<InboxItem> {
        if (inbox == null) return emptyList()
        val out = mutableListOf<InboxItem>()
        for (i in 0 until inbox.length()) {
            val e = inbox.optJSONObject(i) ?: continue
            if (e.optString("pkg", "") != MESSENGER_PACKAGE) continue
            if (e.optBoolean("gone", false)) continue
            val title = e.optString("title", "")
            val text = e.optString("text", "")
            if (title.isEmpty() && text.isEmpty()) continue
            val whenMs = if (e.optLong("when", 0) > 0) e.optLong("when", 0) else e.optLong("capturedAt", 0)
            out.add(InboxItem(title, text, whenMs))
        }
        return out.sortedByDescending { it.whenMs }.take(20)
    }

    // ================= executor =================

    /** The messenger tool's executor (NovaChat.executeTool routes
     *  here). Runs on the chat worker thread — the send gate parks
     *  the caller, exactly like the sibling doors. */
    fun runMessengerTool(args: JSONObject): String {
        return when (args.optString("action", "")) {
            "conversations" -> actionConversations()
            "read_thread" -> actionReadThread(args)
            "send" -> actionSend(args)
            "unread" -> actionUnread()
            else -> "Unknown messenger action — use conversations, read_thread, send or unread."
        }
    }

    // ---------- shared device legs ----------

    /** Pre-flight for the app-opening actions. Returns the bridge
     *  when Messenger can be worked, or null with [fail] set to
     *  the honest named failure. Order: bridge → installed →
     *  accessibility (each is a distinct named failure). */
    private fun readyBridge(fail: (String) -> String): Pair<NovaBridge?, String?> {
        val b = bridge()
            ?: return null to fail("Messenger: the phone bridge is not ready, so no action ran. Try again when Nova is fully open.")
        val installed = try {
            b.appInstalled(MESSENGER_PACKAGE) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (installed.startsWith("NOTFOUND")) {
            return null to fail("Messenger is not installed on this phone (package $MESSENGER_PACKAGE was not found). Install Facebook Messenger, then ask me again.")
        }
        val acc = try {
            NovaAccessibilityService.isEnabled()
        } catch (e: Exception) {
            false
        }
        if (!acc) {
            return null to fail("Messenger: accessibility service is not enabled — Nova's hands and eyes are off, so she cannot open or read Messenger. Turn on Nova in Android Settings › Accessibility, then ask again.")
        }
        return b to null
    }

    /** Open Messenger and read its screen. Returns the bridge's
     *  structured read + flat read, or null with [fail] set. */
    private fun openMessenger(b: NovaBridge, fail: (String) -> String): Pair<String, String>? {
        val opened = try {
            b.openApp(MESSENGER_PACKAGE) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (opened.startsWith("NOTFOUND")) {
            fail("Messenger is not installed on this phone (package $MESSENGER_PACKAGE was not found). Install Facebook Messenger, then ask me again.")
            return null
        }
        if (!opened.startsWith("OK")) {
            fail("Messenger could not be opened: $opened")
            return null
        }
        sleep(1500)
        val structured = readStructured(b)
        val flat = readFlat(b)
        val wall = detectWall(structured, flat)
        if (wall != null) {
            fail("Messenger is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Messenger and finish that step, then ask me again.")
            return null
        }
        if (structured == null) {
            fail("Messenger opened but its screen could not be read (the structured read came back blocked). Nothing was inferred from an unread screen.")
            return null
        }
        return structured to flat
    }

    private fun readStructured(b: NovaBridge): String? = NovaSocialPlumbing.readStructured(b)

    private fun readFlat(b: NovaBridge): String = NovaSocialPlumbing.readFlat(b)

    private fun sleep(ms: Long) = NovaSocialPlumbing.sleep(ms)

    /** Open the named conversation from the Chats list. Returns
     *  true when the tap landed; on failure [fail] carries the
     *  named reason (wall / not found / tap refused). */
    private fun openThread(b: NovaBridge, contact: String, fail: (String) -> String): Boolean {
        val first = openMessenger(b, fail) ?: return false
        val convs = extractConversations(first.first)
        val match = convs.firstOrNull { it.name.equals(contact, ignoreCase = true) }
            ?: convs.firstOrNull { it.name.contains(contact, ignoreCase = true) }
            ?: convs.firstOrNull { contact.contains(it.name, ignoreCase = true) }
        // Even when list extraction is thin, a visible name can
        // still be tapped directly — try the match's name, else
        // the asked-for name, and judge by the tap's own result.
        val tapName = match?.name ?: contact
        val tapped = try {
            b.clickText(tapName) ?: ""
        } catch (e: Exception) {
            ""
        }
        if (!tapped.startsWith("OK")) {
            fail(
                if (convs.isEmpty())
                    "Messenger conversation not found: no conversation list could be read, and “$contact” was not visible to tap. Nothing was opened."
                else
                    "Messenger conversation not found: “$contact” is not in the conversation list I could read (${convs.joinToString(", ") { it.name }}). Check the name as it appears in Messenger, then ask me again."
            )
            return false
        }
        sleep(1000)
        val wall = detectWall(readStructured(b), readFlat(b))
        if (wall != null) {
            fail("Messenger is showing a $wall — it is asking for a sign-in or an identity check that only the owner can complete. Open Messenger and finish that step, then ask me again.")
            return false
        }
        return true
    }

    // ---------- actions ----------

    private fun actionConversations(): String {
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (b, pre) = readyBridge(fail)
        if (b == null) return pre ?: failure ?: "Messenger conversations failed: the phone bridge is not ready."
        val screen = openMessenger(b, fail) ?: return failure ?: "Messenger conversations failed: Messenger could not be opened."
        val convs = extractConversations(screen.first)
        if (convs.isEmpty()) {
            return "Messenger conversations: Messenger is open but no conversations could be read from its list screen — the screen may still be loading, or Messenger changed its layout. Nothing was invented; ask me again in a moment."
        }
        val sb = StringBuilder("Messenger conversations (${convs.size}):")
        convs.forEachIndexed { i, c ->
            sb.append("\n${i + 1}. ${c.name}")
            if (c.snippet.isNotEmpty()) sb.append(" — ${c.snippet}")
            if (c.timeText.isNotEmpty()) sb.append(" · ${c.timeText}")
            if (c.unread) sb.append(" [unread]")
        }
        return sb.toString()
    }

    private fun actionReadThread(args: JSONObject): String {
        val contact = args.optString("contact", "")
            .ifEmpty { args.optString("name", "") }
            .ifEmpty { args.optString("thread", "") }
            .ifEmpty { args.optString("conversation", "") }
            .ifEmpty { args.optString("to", "") }
            .trim()
        if (contact.isEmpty()) {
            return "Messenger thread failed: no contact given — name the conversation (contact) to read, as it appears in Messenger."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (b, pre) = readyBridge(fail)
        if (b == null) return pre ?: failure ?: "Messenger thread failed: the phone bridge is not ready."
        if (!openThread(b, contact, fail)) {
            return failure ?: "Messenger thread failed: the conversation could not be opened."
        }
        val scrolls = args.optInt("scrolls", DEFAULT_SCROLLS).coerceIn(0, MAX_SCROLLS)
        var messages = extractThreadMessages(readStructured(b), contact)
        // Bounded upward scrolls for older messages: each older
        // screen's messages are prepended, screen order kept.
        var doneScrolls = 0
        while (doneScrolls < scrolls) {
            val fields = NovaAutoRun.parseStructured(readStructured(b))
            val right = fields.maxOfOrNull { it.bounds[2] } ?: 1080
            val bottom = fields.maxOfOrNull { it.bounds[3] } ?: 1920
            val cx = right / 2
            val swiped = try {
                b.swipe(cx, bottom * 72 / 100, cx, bottom * 32 / 100) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (!swiped.startsWith("OK")) break
            sleep(700)
            val older = extractThreadMessages(readStructured(b), contact)
            if (older.isEmpty()) break
            val fresh = older.filter { o -> messages.none { it.text == o.text && it.sender == o.sender } }
            if (fresh.isEmpty()) break
            messages = fresh + messages
            doneScrolls++
        }
        if (messages.isEmpty()) {
            return "Messenger thread with $contact: the conversation opened but no messages could be read from its screen — it may be empty, still loading, or laid out differently. Nothing was invented."
        }
        val sb = StringBuilder("Messenger thread with $contact (${messages.size} message${if (messages.size == 1) "" else "s"}, oldest first):")
        for (m in messages) sb.append("\n${m.sender}: ${m.text}")
        return sb.toString()
    }

    private fun actionSend(args: JSONObject): String {
        val contact = args.optString("contact", "")
            .ifEmpty { args.optString("name", "") }
            .ifEmpty { args.optString("thread", "") }
            .ifEmpty { args.optString("conversation", "") }
            .ifEmpty { args.optString("to", "") }
            .trim()
        val message = args.optString("message", "")
            .ifEmpty { args.optString("text", "") }
            .trim()
        if (contact.isEmpty()) {
            return "Messenger send failed: no contact given — name the conversation (contact) to send to."
        }
        if (message.isEmpty()) {
            return "Messenger send failed: no message given — there is nothing to send."
        }
        // LD-4: the driven send's pre-send packet, minted
        // inside the gate's wait below — the composed message
        // and its recipient filed before Messenger is opened.
        // No packet, no transport.
        val payload = JSONObject().put("contact", contact).put("message", message).toString()
        val begin = NovaPackets.beginSend(
            NovaPackets.loadedStoreDir(), "messenger", "messenger",
            listOf(contact), payload, "callsTexts", null
        )
        if (begin is NovaPackets.Begin.Failed) {
            return "Messenger send not sent — the pre-send packet could not be filed, so nothing was sent."
        }
        val guard = (begin as? NovaPackets.Begin.Ready)?.guard
        // GATE FIRST (standing rule, exactly like the sibling
        // doors): a Messenger send speaks as the owner, so the
        // Calls & texts approval is resolved before Messenger is
        // opened or anything is typed. callsTexts follows its
        // standing mode like every other cap (vc88 Change 8):
        // Free proceeds without asking, Never refuses here
        // plainly, and Ask first parks on the owner's answer.
        val verdict = try {
            NovaGate.awaitApproval("callsTexts", "Send a Messenger message to $contact: “$message”")
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        if (guard != null) NovaPackets.recordSendVerdict(guard, verdict)
        if (verdict != NovaGate.Verdict.ALLOW) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Messenger send not sent — ${NovaGate.refusalText(verdict, "Calls & texts")}."
        }
        if (guard != null && !NovaPackets.transportAllowed(guard)) {
            NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Messenger send not sent — the pre-send packet could not be verified, so nothing was sent."
        }
        var failure: String? = null
        val fail: (String) -> String = { failure = it; it }
        val (b, pre) = readyBridge(fail)
        if (b == null) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return pre ?: failure ?: "Messenger send failed: the phone bridge is not ready."
        }
        if (!openThread(b, contact, fail)) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return failure ?: "Messenger send failed: the conversation could not be opened."
        }
        // Type into the composer: focus it by its bounds when the
        // structured read shows the editable field, then type by
        // its paired label, falling back to the focused field.
        val fields = NovaAutoRun.parseStructured(readStructured(b))
        val composer = fields.firstOrNull { it.editable }
        if (composer != null) {
            try {
                b.tap((composer.bounds[0] + composer.bounds[2]) / 2, (composer.bounds[1] + composer.bounds[3]) / 2)
            } catch (e: Exception) {
            }
            sleep(300)
        }
        val labels = listOfNotNull(
            composer?.label?.takeIf { it.isNotEmpty() },
            composer?.hint?.takeIf { it.isNotEmpty() },
            "Type a message",
            "Message",
            ""
        ).distinct()
        var typed = ""
        for (label in labels) {
            typed = try {
                b.typeText(label, message) ?: ""
            } catch (e: Exception) {
                ""
            }
            if (typed.startsWith("OK")) break
        }
        if (!typed.startsWith("OK")) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Messenger send failed: the message could not be typed into the composer for $contact (${typed.ifEmpty { "the typing door did not answer" }}). Nothing was sent."
        }
        // Tap the send control: a clickable field naming "send"
        // by its bounds when visible, else clickText("Send").
        sleep(300)
        val afterType = NovaAutoRun.parseStructured(readStructured(b))
        val sendField = afterType.firstOrNull { f ->
            f.clickable && !f.editable &&
                (f.label.contains("send", ignoreCase = true) || f.text.contains("send", ignoreCase = true) ||
                    f.hint.contains("send", ignoreCase = true))
        }
        var tapped = ""
        if (sendField != null) {
            tapped = try {
                b.tap((sendField.bounds[0] + sendField.bounds[2]) / 2, (sendField.bounds[1] + sendField.bounds[3]) / 2) ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            tapped = try {
                b.clickText("Send") ?: ""
            } catch (e: Exception) {
                ""
            }
        }
        if (!tapped.startsWith("OK")) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = false, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            return "Messenger send failed: the message was typed for $contact but the send control could not be tapped ($tapped). The send is NOT claimed — check Messenger before retrying, the typed text may still be sitting in the composer."
        }
        // Verify from a fresh screen read: the sent text must be
        // visible as a thread message. No appearance, no success.
        sleep(900)
        val verifyRaw = readStructured(b)
        val verifyFlat = readFlat(b)
        val seenInThread = extractThreadMessages(verifyRaw, contact).any { it.outgoing && it.text.contains(message) }
        val seenInFlat = verifyFlat.contains(message)
        return if (seenInThread || seenInFlat) {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = true, resultText = "verified on screen in the thread with $contact", compensatingAction = DRIVEN_COMPENSATING)
            NovaJournal.logAction("Messenger message sent to $contact", "done")
            "Messenger message sent to $contact and verified on screen: “$message”"
        } else {
            if (guard != null) NovaPackets.settleSend(guard, verdict, fired = true, ok = false, resultText = null, compensatingAction = DRIVEN_COMPENSATING)
            NovaJournal.logAction("Messenger message to $contact — send not verified", "failed")
            "Messenger send not verified: the send control was tapped for $contact, but “$message” does not appear in the thread on the screen read afterwards. It may still be sending, or Messenger may have laid the thread out differently — check Messenger before retrying, so it is not sent twice."
        }
    }

    private fun actionUnread(): String {
        val inbox = try {
            NovaStore.root().optJSONArray(NovaNotificationListener.INBOX_KEY)
        } catch (e: Exception) {
            null
        }
        val items = messengerInboxEntries(inbox)
        if (items.isEmpty()) {
            return "Messenger unread: no Messenger notifications are in the phone's captured notification record right now. That record only holds notifications the phone actually received while notification access was on — it does not prove there is nothing unread inside Messenger itself."
        }
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        val sb = StringBuilder("Messenger notifications in the captured record (${items.size}, newest first — these are notifications the phone received, not a read of Messenger itself):")
        for (it in items) {
            sb.append("\n• ")
            if (it.whenMs > 0) sb.append(fmt.format(java.util.Date(it.whenMs))).append(" ")
            if (it.title.isNotEmpty()) sb.append(it.title)
            if (it.text.isNotEmpty()) sb.append(if (it.title.isNotEmpty()) ": " else "").append(it.text)
        }
        return sb.toString()
    }
}
