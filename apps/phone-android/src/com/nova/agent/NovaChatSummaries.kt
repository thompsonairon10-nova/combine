package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NovaChatSummaries — vc97 Item 6 (owner order 2026-11-19
 * 12:11 EST): her chats get the log-summarization treatment.
 *
 * A SETTLED chat older than 5 DAYS from its last activity is
 * converted: a summary she writes ({topic, decisions, facts})
 * REPLACES the full transcript in the chat store. The facts
 * also land in her memory (the store's "memories" array, with
 * provenance). The record keeps its id / title / lastActivity,
 * gains a `summary` object, and its messages become ONE note
 * message carrying the summary text — so the chat stays
 * listed (the panel reads the same `chats` array) and stays
 * searchable through the existing search leg, which scans
 * title + message text (NovaScreens.searchInto); the summary
 * object is also there for Item 4's summaries-first reads.
 *
 * SETTLED is the whole safety story. [isSettled] is the pure
 * record predicate (5-day rule + every live marker the chat
 * record and its messages carry). [convert] widens the net
 * with the store-neighbour markers (job-card drafts tied to
 * the chat) and the in-process session markers (gate asks,
 * pending cards, smart reply, an unsettled AutoRun, a turn
 * in flight — those are global state that belongs to the
 * ACTIVE chat, plus the per-chat compaction lock and turn-
 * reply capture, which name their chat). Any doubt = live:
 * an unknown last activity, an empty transcript, a marker
 * this file does not recognise the value of — none of those
 * ever convert. A chat with anything live is NEVER
 * summarized.
 *
 * Export-before-conversion: when a [PublishSeam] is passed,
 * the full transcript (rendered by NovaChatExport's existing
 * transcript seam, key-hiding scan included) is published
 * through the door and indexed in
 * <storeDir>/archive/exports.json (kind "chat-transcript",
 * the DESIGN CONTRACT's exports.json entry shape) BEFORE
 * anything is replaced. A failed publish or a failed index
 * write BLOCKS the conversion — the only copy is never
 * destroyed on a failed door.
 *
 * vc98 (Lane W4) closes vc97's named PARTIAL on this seam:
 * the production startup pass (NovaMainActivity, beside the
 * self-heal management pass) now PASSES the production
 * publisher — NovaArchive.productionPublisher, the
 * MediaStore door into Download/Nova-Exports — so the
 * automatic flow exports before it converts, and an export
 * failure blocks conversion with the transcript intact.
 * The no-arg [runPass] form is export-first too (see its
 * doc): there is no production path left that converts
 * without a prior export.
 *
 * Every conversion (and every blocked attempt) is journalled
 * via NovaJournal under kind "chat-summary".
 *
 * Threading: the production provider's brain call is
 * BLOCKING (NovaBrains.sendSyncForRole — the same seam
 * NovaChat.compactSummarize already calls synchronously), so
 * [runPass] / [convert] with the production provider must be
 * called from a worker thread, never the face thread. The
 * startup hook the coordinator applies does exactly that.
 */
object NovaChatSummaries {

    /** The 5-day rule (reading of record: 5 DAYS from last activity). */
    const val FIVE_DAYS_MS: Long = 5L * 24L * 3600L * 1000L

    const val EXPORT_KIND = "chat-transcript"

    /** The summary call's system prompt (mirrors the
     *  NovaChat.COMPACT_SUMMARY_SYSTEM house shape): the
     *  reply is parsed by [parseBrainSummary] — JSON first,
     *  then the TOPIC:/DECISIONS:/FACTS: line form, then a
     *  plain-text topic. */
    const val SUMMARY_SYSTEM: String =
        "You are Nova, summarizing one of your own settled chats so the full " +
            "transcript can be retired. Reply with ONLY a JSON object of the form " +
            "{\"topic\": \"what the chat was about, one line\", \"decisions\": " +
            "[\"each decision made, one line each\"], \"facts\": [\"each fact " +
            "worth keeping, one line each\"]}. Keep every line short and " +
            "concrete. Include only decisions and facts that are actually in " +
            "the transcript. No commentary, no markdown fences."

    // ---------- the summary seam ----------

    /** One chat summary: what it was about, the decisions, the facts worth keeping. */
    data class Summary(
        val topic: String,
        val decisions: List<String>,
        val facts: List<String>
    )

    /**
     * The provider seam: (chat, rendered transcript) -> a
     * summary, or null when no summary could be produced.
     * Null BLOCKS conversion (the transcript stays intact) —
     * a chat is never replaced by a summary that does not
     * exist. The fixture drives a fake; production is
     * [BrainSummaryProvider].
     */
    fun interface SummaryProvider {
        fun summarize(chat: JSONObject, transcript: String): Summary?
    }

    /**
     * Production provider: her existing brain seam, called
     * SYNCHRONOUSLY — the seam permits it (NovaBrains
     * .sendSyncForRole is a blocking round-trip, and
     * NovaChat.compactSummarize already calls it exactly
     * this way for compaction briefs, with the same
     * sendSyncForAnswering fallback leg). No Android Context
     * is reachable on the host / before the face initialises
     * (NovaChat.appCtx unset), and a brain error or an empty
     * reply both read as null: conversion is then BLOCKED,
     * never degraded to a guess. Call from a worker thread.
     */
    object BrainSummaryProvider : SummaryProvider {
        override fun summarize(chat: JSONObject, transcript: String): Summary? {
            val ctx = try {
                NovaChat.appCtx
            } catch (e: Exception) {
                null
            } ?: return null
            val msgs = JSONArray().put(
                JSONObject().put("role", "user").put("content", transcript)
            )
            try {
                val reply = NovaBrains.sendSyncForRole(ctx, "chat", SUMMARY_SYSTEM, msgs, withTools = false)
                if (reply.error == null) {
                    parseBrainSummary(reply.text)?.let { return it }
                }
            } catch (e: Exception) {
                // Fall through to the answering leg — the
                // compactSummarize precedent.
            }
            return try {
                val reply = NovaBrains.sendSyncForAnswering(ctx, SUMMARY_SYSTEM, msgs)
                if (reply.error != null) null else parseBrainSummary(reply.text)
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * FALLBACK provider — clearly marked, NOT the production
     * default and NOT wired into [runPass]'s no-arg form.
     * Deterministic and brain-free (title / first lines /
     * decision-shaped lines), so a caller with no reachable
     * brain can still produce SOME summary shape — but its
     * "facts" are excerpts, not understanding, so the
     * production pass blocks on a brain failure instead of
     * silently degrading to this. It exists for host use and
     * for any future explicit owner-facing offline door.
     */
    object ExtractiveSummaryProvider : SummaryProvider {
        override fun summarize(chat: JSONObject, transcript: String): Summary? {
            val msgs = chat.optJSONArray("messages") ?: return null
            if (msgs.length() == 0) return null
            var firstUser = ""
            val decisions = mutableListOf<String>()
            val facts = mutableListOf<String>()
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                val text = m.optString("text", "").trim()
                if (text.isEmpty()) continue
                if (m.optString("kind") == "user") {
                    if (firstUser.isEmpty()) firstUser = text
                    if (facts.size < 5) facts.add(text.take(200))
                }
                val lower = text.lowercase()
                if (decisions.size < 5 &&
                    ("decided" in lower || "agreed" in lower || "let's" in lower || "lets " in lower)
                ) {
                    decisions.add(text.take(200))
                }
            }
            val title = chat.optString("title", "").trim()
            val topic = when {
                title.isNotEmpty() && title != "New chat" -> title
                firstUser.isNotEmpty() -> firstUser.take(120)
                else -> "Chat"
            }
            return Summary(topic, decisions, facts)
        }
    }

    /**
     * Parse a brain reply into a [Summary]. Pure. Accepts the
     * JSON object form, the TOPIC:/DECISIONS:/FACTS: line
     * form (bullets under the latter two), or — a non-empty
     * reply in neither shape — the whole reply's first line
     * as the topic with no decisions/facts. Empty = null.
     */
    fun parseBrainSummary(text: String): Summary? {
        val t = text.trim()
        if (t.isEmpty()) return null
        try {
            val o = JSONObject(t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1))
            val topic = o.optString("topic", "").trim()
            if (topic.isNotEmpty()) {
                fun lines(key: String): List<String> {
                    val arr = o.optJSONArray(key) ?: return emptyList()
                    val out = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) out.add(s)
                    }
                    return out
                }
                return Summary(topic, lines("decisions"), lines("facts"))
            }
        } catch (e: Exception) {
            // Not the JSON form — try the line form below.
        }
        var topic = ""
        val decisions = mutableListOf<String>()
        val facts = mutableListOf<String>()
        var section = ""
        var sawHeader = false
        for (raw in t.lines()) {
            val line = raw.trim()
            val upper = line.uppercase()
            when {
                upper.startsWith("TOPIC:") -> {
                    sawHeader = true; section = "topic"
                    topic = line.substring(line.indexOf(':') + 1).trim()
                }
                upper.startsWith("DECISIONS:") || upper.startsWith("DECISION:") -> {
                    sawHeader = true; section = "decisions"
                    val rest = line.substring(line.indexOf(':') + 1).trim()
                    if (rest.isNotEmpty()) decisions.add(rest)
                }
                upper.startsWith("FACTS:") || upper.startsWith("FACT:") -> {
                    sawHeader = true; section = "facts"
                    val rest = line.substring(line.indexOf(':') + 1).trim()
                    if (rest.isNotEmpty()) facts.add(rest)
                }
                line.startsWith("- ") || line.startsWith("• ") -> {
                    val item = line.substring(2).trim()
                    if (item.isNotEmpty()) {
                        when (section) {
                            "decisions" -> decisions.add(item)
                            "facts" -> facts.add(item)
                        }
                    }
                }
            }
        }
        if (sawHeader && topic.isNotEmpty()) return Summary(topic, decisions, facts)
        val firstLine = t.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (firstLine.isNotEmpty()) {
            Summary(firstLine.take(200), emptyList(), emptyList())
        } else {
            null
        }
    }

    // ---------- the publish seam (export-before-conversion) ----------

    /**
     * The export door seam is W3's, taken as a parameter
     * exactly as the DESIGN CONTRACT's Item 6 entry point
     * specifies: [NovaArchive.Publisher] — publish(displayName,
     * mime, bytes) returns a human locator for where the file
     * landed and THROWS on failure; a throw (or a blank
     * locator) blocks conversion. Its one production
     * implementation is NovaArchive.MediaStorePublisher
     * (MediaStore IS_PENDING dance into Download/Nova-Exports);
     * the host fixture drives a fake writing to a temp dir.
     * [PublishSeam] is only this lane's name for that type.
     */
    // (The alias lives at the bottom of this file — a
    // top-level typealias cannot sit inside the object.)

    // ---------- last activity ----------

    /**
     * The chat's last-activity epoch ms. The real record has
     * NO lastActivity field (survey: {id, title, messages,
     * createdAt} + compaction bookkeeping), so: an explicit
     * `lastActivity` / `updatedAt` / `lastTs` field wins when
     * present and positive; otherwise the newest message `ts`;
     * otherwise `createdAt`. 0 = unknown — and unknown is
     * treated as LIVE everywhere below (doubt = live).
     */
    fun lastActivityMs(chat: JSONObject): Long {
        for (key in listOf("lastActivity", "updatedAt", "lastTs")) {
            val v = chat.optLong(key, 0L)
            if (v > 0) return v
        }
        var newest = 0L
        val msgs = chat.optJSONArray("messages")
        if (msgs != null) {
            for (i in 0 until msgs.length()) {
                val ts = msgs.optJSONObject(i)?.optLong("ts", 0L) ?: 0L
                if (ts > newest) newest = ts
            }
        }
        if (newest > 0) return newest
        return chat.optLong("createdAt", 0L)
    }

    // ---------- settled ----------

    private val LIVE_STATES = setOf(
        "running", "queued", "awaiting_human", "awaiting", "pending",
        "active", "streaming", "open", "in_progress", "in-progress"
    )

    private val LIVE_FLAG_KEYS = listOf(
        "live", "streaming", "typing", "busy", "compacting",
        "awaitingAnswer", "awaitingHuman", "pending", "openTask", "openRun"
    )

    private val LIVE_REF_KEYS = listOf(
        "runId", "autoRunId", "openTaskId", "taskId", "pendingCardId", "pendingAskId"
    )

    /**
     * Every live marker ON the chat record itself (and the
     * age / shape rules), as plain-words names — the survey
     * of record for this build (see W6-CHATS.md):
     * already-summarized, empty-transcript,
     * unknown-last-activity, younger-than-5-days,
     * live-flag:<key>, live-state:<value>, live-ref:<key>,
     * compacting-note-message (a compaction in flight leaves
     * this element in the messages), embedded-job-card-draft
     * (a message carrying a draft jobCard), unanswered-user-
     * message (the last message is his, with no reply
     * recorded after it), unanswered-options-card (the last
     * message carries options he has not chosen from).
     */
    fun liveMarkers(chat: JSONObject, now: Long): List<String> {
        val out = mutableListOf<String>()
        if (chat.has("summary") && chat.optJSONObject("summary") != null) {
            out.add("already-summarized")
        }
        val msgs = chat.optJSONArray("messages")
        if (msgs == null || msgs.length() == 0) {
            out.add("empty-transcript")
            return out
        }
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            if (m.optBoolean("chatSummary", false)) {
                if ("already-summarized" !in out) out.add("already-summarized")
            }
            if (m.optBoolean("compactingNote", false)) out.add("compacting-note-message")
            val card = m.optJSONObject("jobCard")
            if (card != null && card.optString("state", "") == "draft") {
                out.add("embedded-job-card-draft")
            }
        }
        val last = lastActivityMs(chat)
        if (last <= 0L) {
            out.add("unknown-last-activity")
        } else if (now - last <= FIVE_DAYS_MS) {
            out.add("younger-than-5-days")
        }
        for (key in LIVE_FLAG_KEYS) {
            if (chat.optBoolean(key, false)) out.add("live-flag:$key")
        }
        for (key in listOf("state", "status")) {
            val v = chat.optString(key, "").trim().lowercase()
            if (v in LIVE_STATES) out.add("live-state:$key=$v")
        }
        for (key in LIVE_REF_KEYS) {
            if (chat.optString(key, "").isNotEmpty()) out.add("live-ref:$key")
        }
        val lastMsg = msgs.optJSONObject(msgs.length() - 1)
        if (lastMsg != null) {
            if (lastMsg.optString("kind", "") == "user") out.add("unanswered-user-message")
            val opts = lastMsg.optJSONArray("options")
            if (opts != null && opts.length() > 0 && !lastMsg.has("chosenOption")) {
                out.add("unanswered-options-card")
            }
        }
        return out
    }

    /** The pure settled predicate (record markers + the 5-day rule only). */
    fun isSettled(chat: JSONObject, now: Long): Boolean = liveMarkers(chat, now).isEmpty()

    /**
     * Live markers in the chat's STORE NEIGHBOURS: a job-card
     * draft tied to this chat (the store's "jobCards" array,
     * NovaJobCards' registry — a draft awaits his Set /
     * Change-in-words tap). Cron records are NOT markers: a
     * job's deliverChatId names a delivery target, not live
     * work in the chat, and cronPending holds plain notice
     * strings with no chat tie (surveyed — see the report).
     */
    fun liveMarkersInStore(store: JSONObject, chat: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val id = chat.optString("id", "")
        if (id.isEmpty()) return out
        val cards = store.optJSONArray("jobCards")
        if (cards != null) {
            for (i in 0 until cards.length()) {
                val d = cards.optJSONObject(i) ?: continue
                if (d.optString("chatId", "") == id && d.optString("state", "") == "draft") {
                    out.add("job-card-draft")
                    break
                }
            }
        }
        return out
    }

    /**
     * Live markers in the in-process SESSION registries.
     * Per-chat where the registry names its chat (the
     * compaction lock, the turn-reply capture); the rest are
     * global waits that render / park in the ACTIVE chat's
     * thread (NovaGate.pending asks, NovaPendingCards
     * entries of every kind, NovaSmartReply's pending set,
     * NovaChat's busy / streaming / typing / queued state,
     * and any unsettled NovaAutoRun run — runs carry no
     * chatId, so by the doubt rule an in-flight run makes
     * the ACTIVE chat live and no other). NovaChat's pending
     * reminder capture (pendingReminder*) is private with no
     * accessor — it cannot be read through the existing
     * public surface; it belongs to the active chat and its
     * message also carries the reminder card shape, so the
     * report names it as the one surveyed marker this pass
     * cannot consult directly (patch specified there).
     * Every read is best-effort: a registry that throws reads
     * as a marker, never as silence (doubt = live).
     */
    fun liveSessionMarkers(store: JSONObject, chat: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val id = chat.optString("id", "")
        if (id.isEmpty()) return out
        try {
            if (NovaChat.isCompacting(id)) out.add("compacting")
        } catch (e: Exception) {
            out.add("compacting-unreadable")
        }
        try {
            if (NovaChat.turnReplyChatId == id) out.add("turn-reply-in-flight")
        } catch (e: Exception) {
            out.add("turn-state-unreadable")
        }
        val isActive = store.optString("activeChatId", "") == id
        if (isActive) {
            try {
                if (NovaChat.busy) out.add("turn-busy")
                if (NovaChat.streamingActive) out.add("streaming")
                if (NovaChat.typingActive) out.add("typing")
                if (NovaChat.queuedText != null) out.add("queued-message")
            } catch (e: Exception) {
                out.add("turn-state-unreadable")
            }
            try {
                if (NovaGate.pending.isNotEmpty()) out.add("gate-ask-pending")
            } catch (e: Exception) {
                out.add("gate-state-unreadable")
            }
            try {
                if (NovaChat.hasPendingReminderCapture()) out.add("pending-reminder-capture")
            } catch (e: Exception) {
                out.add("pending-reminder-unreadable")
            }
            try {
                if (!NovaPendingCards.isEmpty()) out.add("pending-card")
            } catch (e: Exception) {
                out.add("pending-card-unreadable")
            }
            try {
                if (NovaSmartReply.hasPending()) out.add("smart-reply-pending")
            } catch (e: Exception) {
                out.add("smart-reply-unreadable")
            }
            try {
                if (NovaAutoRun.allRuns().any { it.settledAt == 0L }) out.add("autorun-in-flight")
            } catch (e: Exception) {
                out.add("autorun-state-unreadable")
            }
        }
        return out
    }

    /** The full marker net [convert] applies: record + store + session. */
    fun allLiveMarkers(store: JSONObject, chat: JSONObject, now: Long): List<String> {
        val out = mutableListOf<String>()
        out.addAll(liveMarkers(chat, now))
        out.addAll(liveMarkersInStore(store, chat))
        out.addAll(liveSessionMarkers(store, chat))
        return out
    }

    // ---------- the export index (exports.json) ----------

    /**
     * The export index is W3's file with W3's writer: entries
     * are read through NovaArchive.exports and appended
     * through NovaArchive.appendExportIndex (the one writer —
     * {ts, kind, name, displayName, relativePath, holds,
     * bytes}, relativePath set by the writer to the door's
     * Download/Nova-Exports folder; the specific locator a
     * publish returned is recorded in this lane's conversion
     * journal line). These two helpers keep this lane's
     * call sites (and its fixture) on that single surface.
     */
    fun readExportIndex(storeDir: File): List<JSONObject> = NovaArchive.exports(storeDir)

    /** Append this conversion's entry via W3's writer.
     *  False on any failure (the writer throws on I/O
     *  failure rather than returning a status). */
    fun appendExportIndex(
        storeDir: File, ts: Long, kind: String, name: String,
        displayName: String, holds: String, bytes: Long
    ): Boolean {
        return try {
            NovaArchive.appendExportIndex(storeDir, ts, kind, name, displayName, holds, bytes)
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------- conversion ----------

    enum class Outcome {
        CONVERTED, NOT_FOUND, ALREADY_SUMMARIZED, NOT_SETTLED, PROVIDER_FAILED, EXPORT_FAILED
    }

    /** The summary as it lands in the chat's messages: one
     *  note message whose text the existing search leg scans. */
    fun summaryMessageText(title: String, summary: Summary): String {
        val sb = StringBuilder()
        sb.append("Summary of this chat — the full transcript was retired and replaced by this summary.")
        sb.append("\nTopic: ").append(summary.topic)
        if (summary.decisions.isNotEmpty()) {
            sb.append("\nDecisions:")
            for (d in summary.decisions) sb.append("\n- ").append(d)
        }
        if (summary.facts.isNotEmpty()) {
            sb.append("\nFacts:")
            for (f in summary.facts) sb.append("\n- ").append(f)
        }
        return sb.toString()
    }

    private fun findChat(store: JSONObject, chatId: String): JSONObject? {
        val arr = store.optJSONArray("chats") ?: return null
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (c.optString("id", "") == chatId) return c
        }
        return null
    }

    /**
     * Convert ONE chat. [store] is the store root (the loaded
     * NovaStore root in production); when it IS the loaded
     * root the conversion is saved through NovaStore. When
     * [publish] is non-null, export-first is requested: the
     * transcript is published and indexed BEFORE replacement
     * and any failure returns [Outcome.EXPORT_FAILED] with
     * the chat untouched. A null provider result returns
     * [Outcome.PROVIDER_FAILED], also untouched. Idempotent:
     * an already-summarized chat returns
     * [Outcome.ALREADY_SUMMARIZED] and is never re-converted.
     */
    @Synchronized
    fun convert(
        store: JSONObject,
        chatId: String,
        provider: SummaryProvider,
        publish: PublishSeam? = null,
        now: Long = System.currentTimeMillis(),
        storeDir: File? = null
    ): Outcome {
        val chat = findChat(store, chatId) ?: return Outcome.NOT_FOUND
        if (chat.has("summary") && chat.optJSONObject("summary") != null) {
            return Outcome.ALREADY_SUMMARIZED
        }
        val markers = allLiveMarkers(store, chat, now)
        if (markers.isNotEmpty()) {
            if ("already-summarized" in markers) return Outcome.ALREADY_SUMMARIZED
            return Outcome.NOT_SETTLED
        }
        val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
        val lastActivity = lastActivityMs(chat)
        val msgs = chat.optJSONArray("messages") ?: JSONArray()
        val originalMessageCount = msgs.length()
        val originalBytes = msgs.toString().toByteArray(Charsets.UTF_8).size
        // vc128 (§5.1): conversion retires the messages array
        // entire — and with it any edits arrays, so pre-edit
        // originals do NOT survive conversion (the export
        // carries the edited text only). The retirement is
        // counted and said, never silent: the count lands in
        // the summary object and in the conversion journal
        // line below.
        var editedMessagesRetired = 0
        for (i in 0 until msgs.length()) {
            val ed = msgs.optJSONObject(i)?.optJSONArray("edits")
            if (ed != null && ed.length() > 0) editedMessagesRetired++
        }
        val transcript = NovaChatExport.transcriptFor(chat)

        // Export BEFORE replacement — a failed door blocks.
        var exportLocator = ""
        if (publish != null) {
            val dir = storeDir ?: try {
                NovaStore.currentFile()?.parentFile
            } catch (e: Exception) {
                null
            }
            if (dir == null) {
                NovaJournal.write(
                    "chat-summary", "blocked-export",
                    "Chat '$title' ($chatId) was NOT converted: export-first was requested but no store directory is known, so the transcript could not be indexed."
                )
                return Outcome.EXPORT_FAILED
            }
            val name = NovaChatExport.exportFileName(title, "Text")
            val bytes = transcript.toByteArray(Charsets.UTF_8)
            exportLocator = try {
                publish.publish(name, NovaChatExport.mimeFor(".txt"), bytes).trim()
            } catch (e: Exception) {
                ""
            }
            if (exportLocator.isEmpty()) {
                NovaJournal.write(
                    "chat-summary", "blocked-export",
                    "Chat '$title' ($chatId) was NOT converted: exporting its full transcript failed, so the transcript stays intact."
                )
                return Outcome.EXPORT_FAILED
            }
            val holds =
                "chat transcript: $title — $originalMessageCount messages, ${bytes.size} bytes (chat $chatId)"
            if (!appendExportIndex(dir, now, EXPORT_KIND, name, title, holds, bytes.size.toLong())) {
                NovaJournal.write(
                    "chat-summary", "blocked-export",
                    "Chat '$title' ($chatId) was NOT converted: its transcript was exported to $exportLocator but the exports.json index write failed, so the transcript stays intact."
                )
                return Outcome.EXPORT_FAILED
            }
        }

        val summary = try {
            provider.summarize(chat, transcript)
        } catch (e: Exception) {
            null
        } ?: run {
            NovaJournal.write(
                "chat-summary", "blocked-provider",
                "Chat '$title' ($chatId) was NOT converted: the summary provider produced no summary, so the transcript stays intact."
            )
            return Outcome.PROVIDER_FAILED
        }
        val cleanSummary = Summary(
            summary.topic.trim().ifEmpty { title },
            summary.decisions.map { it.trim() }.filter { it.isNotEmpty() },
            summary.facts.map { it.trim() }.filter { it.isNotEmpty() }
        )

        // Facts AND decisions land in her memory, with
        // provenance (the NovaChat "remember" record shape:
        // {id, text, ts} — plus source / chatId / chatTitle /
        // date). vc116: conversion files its summary's
        // decisions[] as well as its facts[] (the gap the
        // cabinet's design named), and BOTH are deduped
        // against memories already filed from this chat —
        // by this conversion's own earlier items and by the
        // session filing pass (source "session-filing") —
        // under NovaCabinetFiling.filingKey normalisation, so
        // a chat filed live contributes only what conversion's
        // wider view adds. Skips are counted for the journal.
        // FREEZE COMPOSITION (vc116 on the vc111 chain): the
        // filing runs inside the chain's NovaStore.mutate (the
        // store's mutation lock); the counters are declared
        // outside the lambda because the conversion journal
        // line below reads them.
        var filedFacts = 0
        var filedDecisions = 0
        var skippedDuplicates = 0
        if (cleanSummary.facts.isNotEmpty() || cleanSummary.decisions.isNotEmpty()) {
            NovaStore.mutate {
                val mems = store.optJSONArray("memories")
                    ?: JSONArray().also { store.put("memories", it) }
                val seen = NovaCabinetFiling.existingFiledKeys(store, chatId)
                fun fileItem(text: String, isDecision: Boolean) {
                    val key = NovaCabinetFiling.filingKey(text)
                    if (key in seen) {
                        skippedDuplicates++
                        return
                    }
                    seen.add(key)
                    mems.put(
                        JSONObject()
                            .put("id", novaNewId())
                            .put("text", text)
                            .put("ts", now)
                            .put("source", "chat-summary")
                            .put("chatId", chatId)
                            .put("chatTitle", title)
                            .put("date", lastActivity)
                    )
                    if (isDecision) filedDecisions++ else filedFacts++
                }
                for (fact in cleanSummary.facts) fileItem(fact, isDecision = false)
                for (decision in cleanSummary.decisions) fileItem(decision, isDecision = true)
            }
        }

        // Replace the transcript in place: id / title /
        // createdAt and every other record field stand; the
        // derived lastActivity is now recorded explicitly;
        // stale compaction-prep fields (they referenced the
        // retired messages) are removed, as performCompact
        // removes them on its own commits.
        chat.put("lastActivity", lastActivity)
        // vc116: conversion supersedes filing — its summary
        // becomes the chat's L1 in this transaction, so the
        // cabinet object filing maintained is removed rather
        // than left as a second overview that can disagree.
        chat.remove("cabinet")
        chat.remove("preparedBrief")
        chat.remove("preparedBasisFirst")
        chat.remove("preparedBasisLast")
        chat.remove("preparedFoldCount")
        val decisionsArr = JSONArray()
        cleanSummary.decisions.forEach { decisionsArr.put(it) }
        val factsArr = JSONArray()
        cleanSummary.facts.forEach { factsArr.put(it) }
        chat.put(
            "summary",
            JSONObject()
                .put("topic", cleanSummary.topic)
                .put("decisions", decisionsArr)
                .put("facts", factsArr)
                .put("summarizedAt", now)
                .put("originalMessageCount", originalMessageCount)
                .put("originalBytes", originalBytes)
                .put("editedMessagesRetired", editedMessagesRetired)
        )
        val summaryMsg = JSONObject()
            .put("id", novaNewId())
            .put("kind", "note")
            .put("text", summaryMessageText(title, cleanSummary))
            .put("ts", now)
            .put("chatSummary", true)
        chat.put("messages", JSONArray().put(summaryMsg))

        NovaJournal.write(
            "chat-summary", "converted",
            "Chat '$title' ($chatId) converted to a summary at $now: topic '${cleanSummary.topic}'; " +
                "$filedFacts fact(s) and $filedDecisions decision(s) saved to memory, $skippedDuplicates duplicate(s) skipped; the summary lives in the chat record " +
                "(id $chatId) in the chat store; $originalMessageCount messages / $originalBytes bytes replaced; " +
                "editedMessagesRetired: $editedMessagesRetired (pre-edit originals retire with the transcript)" +
                (if (exportLocator.isNotEmpty()) "; full transcript exported first to $exportLocator and indexed in archive/exports.json." else ".")
        )
        try {
            if (NovaStore.isLoaded() && store === NovaStore.store()) NovaStore.saveNow()
        } catch (e: Exception) {
            // The in-memory conversion stands; the next save retries.
        }
        try {
            NovaChat.onTranscriptChanged?.invoke()
        } catch (e: Exception) {
        }
        return Outcome.CONVERTED
    }

    // ---------- the pass ----------

    /**
     * Scan the store's chats and convert every settled one,
     * in list order. Returns (chatId, outcome) for every chat
     * scanned. Export-first is the caller's [publish] seam:
     * the production form passes
     * NovaArchive.productionPublisher — the MediaStore door
     * into Download/Nova-Exports — so the pass exports and
     * indexes the full transcript BEFORE conversion, and an
     * export failure blocks conversion with the transcript
     * intact (vc98, Lane W4 — vc97's PARTIAL closed). A null
     * [publish] means no export was requested for THIS call;
     * the host fixture drives that form, production never
     * does. Memory build 52 (the owner's memory law,
     * 2026-11-22): there is NO automatic pass — nothing
     * invokes this at startup, and no production caller
     * stands at this build; the pass is the door a save
     * flow calls when one is asked for, on the owner's word.
     * Blocking brain calls: call from a worker thread.
     */
    fun runPass(
        store: JSONObject,
        provider: SummaryProvider,
        publish: PublishSeam?,
        now: Long = System.currentTimeMillis()
    ): List<Pair<String, Outcome>> {
        val arr = store.optJSONArray("chats") ?: return emptyList()
        val ids = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.optString("id", "")?.takeIf { it.isNotEmpty() }?.let { ids.add(it) }
        }
        val out = mutableListOf<Pair<String, Outcome>>()
        for (id in ids) {
            out.add(id to convert(store, id, provider, publish, now))
        }
        return out
    }

    /**
     * Production pass (see [runPass]): the loaded store,
     * [BrainSummaryProvider], and export-first through the
     * production publisher built from NovaChat.appCtx (the
     * Context the face binds at onCreate). If no Context is
     * reachable there is no export door, so the publisher
     * FAILS CLOSED — every publish throws, [convert] returns
     * EXPORT_FAILED and the transcript stays intact —
     * instead of the pass converting without a prior export.
     * Memory build 52: this is the only production form, and
     * nothing calls it automatically — no production caller
     * stands at this build; it is the door a save flow calls
     * when one is asked for, on the owner's word.
     */
    fun runPass(): List<Pair<String, Outcome>> {
        val publish: PublishSeam = try {
            NovaArchive.productionPublisher(NovaChat.appCtx)
        } catch (e: Exception) {
            object : PublishSeam {
                override fun publish(displayName: String, mime: String, bytes: ByteArray): String =
                    throw java.io.IOException(
                        "No export door is reachable, so the transcript was not exported."
                    )
            }
        }
        return runPass(NovaStore.store(), BrainSummaryProvider, publish, System.currentTimeMillis())
    }
}

/** This lane's name for the W3 publish seam (see the seam
 *  note inside NovaChatSummaries): the type IS
 *  NovaArchive.Publisher, so W3's production
 *  MediaStorePublisher passes straight into convert/runPass. */
typealias PublishSeam = NovaArchive.Publisher
