package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaCabinetFiling — vc116 (the cabinet), Mechanism 2:
 * session filing — ON HIS WORD ONLY (memory build 52,
 * owner's MEMORY LAW, 2026-11-22 18:46 EST: automatic
 * saving stops; she saves when he tells her to, summarised
 * — keep the good, delete what's not good).
 *
 * The extraction machinery is vc116's, unchanged in shape:
 * [fileChat] extracts a chat's tiered labels (an `l0`
 * one-liner and an `l1` overview, stored on the chat record
 * as its `cabinet` object) plus the facts and decisions the
 * conversation actually taught, and appends those facts and
 * decisions to her memory as ordinary records with provenance
 * {source:"session-filing", chatId, chatTitle, date} — the
 * conversion template (NovaChatSummaries) with its own source
 * value, so a filed fact can always be told apart from a
 * said-and-remembered one. A chat's unfiled span is its
 * messages past `cabinet.throughId`; a chat with no cabinet
 * files whole.
 *
 * What the memory law removed: the AUTOMATIC triggers.
 * vc116 filed a chat when she left it ([enqueue] at
 * chat-switch) and caught up at startup ([runStartupPass]
 * filing pending + unfiled chats). Both are GONE — filing
 * happens only through the deliberate doors: the save door
 * in NovaChatDoors ("save this session" and its kin) and
 * the delete-this-session flow, each of which calls
 * [fileChat] for the named chat on his word and reports the
 * outcome to him. Nothing files a chat as a side effect of
 * switching, settling or starting. The startup seat keeps
 * only [runStartupPass]'s label backfill — decoration on
 * records that already exist; it writes no memories and
 * files no chats.
 *
 * Filing DECORATES — it never exports, never retires a
 * transcript, never touches the chat's messages — so it
 * fails open under the decoration discipline: a failed or
 * empty extraction files NOTHING (no partial writes, the
 * chat byte-identical, coverage unmoved, so the next settle
 * retries) and journals one ("chat-filing","blocked-<cause>")
 * line. A successful filing journals one ("chat-filing",
 * "filed") line per chat. A pass that files nothing journals
 * nothing. Filing never throws into a caller.
 *
 * Dedupe against conversion (the two writers of one chat):
 * a fact or decision is skipped when a memory already exists
 * with the same chatId (source "session-filing" or
 * "chat-summary") whose text matches under [filingKey]
 * normalisation. Skips are counted in the journal line.
 * NovaChatSummaries.convert applies the same rule and
 * removes the superseded `cabinet` object in its own
 * transaction.
 *
 * The same pass backfills record labels: memories and goals
 * whose text exceeds NovaCabinet.LONG_TEXT_CHARS with no
 * valid stored label are labelled through the provider's
 * label mode and stamped via NovaCabinet.stampLabels,
 * bounded per pass ([backfillRecordLabels]).
 */
object NovaCabinetFiling {

    /** Transcript chars fed to one filing call at most: a
     *  chat that grew more files its oldest unfiled span now
     *  and the remainder at the next settle. */
    const val TRANSCRIPT_CAP: Int = 24_000

    /** Filing output caps, stated in the prompt and enforced
     *  again in [parseFiling]. */
    const val FACTS_CAP: Int = 12
    const val FACT_ITEM_CAP: Int = 300
    const val DECISIONS_CAP: Int = 8
    const val DECISION_ITEM_CAP: Int = 300

    /** Startup-pass bound: at most this many record labels
     *  per pass — a large store labels over several starts
     *  instead of storming. (vc116 also bounded chat filings
     *  per pass; the memory law removed automatic filing, so
     *  the filing bound is gone with its trigger.) */
    const val MAX_LABELS_PER_PASS: Int = 10

    /** Record text fed to one label call at most. */
    const val LABEL_INPUT_CAP: Int = 4_000

    /** The filing call's system prompt: the caps are stated
     *  here and enforced again in the parser. Evidence
     *  discipline is the conversion prompt's: only what is in
     *  the transcript, nothing inferred beyond it — and, by
     *  the memory law (2026-11-22 18:46 EST), only what is
     *  WORTH keeping: the summarise-and-keep-the-good half of
     *  his save word, stated in the prompt itself. */
    const val FILING_SYSTEM: String =
        "You are Nova, filing one of your own chats at your owner's word, so what it " +
            "taught you is kept without keeping the whole transcript in view. Reply " +
            "with ONLY a JSON object of the form {\"l0\": \"what the chat is about, " +
            "one line, at most 120 characters\", \"l1\": \"an overview of the chat, " +
            "at most 600 characters\", \"facts\": [\"each fact worth keeping, one " +
            "line each, at most 300 characters, at most 12\"], \"decisions\": " +
            "[\"each decision made, one line each, at most 300 characters, at most " +
            "8\"]}. When an overview of the chat so far is given, fold the new " +
            "conversation into it. Include only facts and decisions that are " +
            "actually in the conversation, and only what is worth keeping: " +
            "durable facts, decisions, preferences and commitments. Drop " +
            "chit-chat, superseded attempts and transient detail — what is " +
            "not worth keeping is not filed. No commentary, no markdown fences."

    /** The label call's system prompt (record backfill): one
     *  record's text in, its {l0, l1} labels out. */
    const val LABEL_SYSTEM: String =
        "You are Nova, labelling one record from your own memory so you can find " +
            "it by scanning. Reply with ONLY a JSON object of the form {\"l0\": " +
            "\"the record in one line, at most 120 characters\", \"l1\": \"an " +
            "overview of the record, at most 600 characters\"}. Stay with what " +
            "the record says. No commentary, no markdown fences."

    // ---------- the provider seam ----------

    /**
     * The extraction seam: (system, user) -> the model's raw
     * reply, or null when no leg produced one. Null from
     * every leg = filing failure (cause "provider"). The
     * fixture drives a fake; production is
     * [BrainFilingProvider]. Blocking: call from a worker
     * thread, never the face thread.
     */
    fun interface FilingProvider {
        fun extract(system: String, user: String): String?
    }

    /** Persistence seam: the transaction is reported as filed
     *  only after the loaded store confirms its write. Fixtures
     *  can force a failed commit and verify rollback. */
    fun interface FilingPersistence {
        fun save(store: JSONObject): Boolean
    }

    /**
     * Production provider: the SummaryProvider ladder's leg
     * shape (NovaChatSummaries.BrainSummaryProvider) — role
     * "chat" first, then the answering send. (vc212: the third
     * leg, the local brain's engineAnswer, leaves with the
     * local brain — the ladder is the two cloud legs, and a
     * failure on both reads as failure, never as a guess.)
     * An error or a blank reply on a leg falls through to the
     * next; null from every leg reads as failure, never as a
     * guess.
     */
    class BrainFilingProvider(private val ctx: Context) : FilingProvider {
        override fun extract(system: String, user: String): String? {
            val msgs = JSONArray().put(
                JSONObject().put("role", "user").put("content", user)
            )
            try {
                val reply = NovaBrains.sendSyncForRole(ctx, "chat", system, msgs, withTools = false)
                if (reply.error == null && !reply.text.isNullOrBlank()) return reply.text
            } catch (e: Exception) {
                // Fall through to the answering leg.
            }
            try {
                val reply = NovaBrains.sendSyncForAnswering(ctx, system, msgs)
                if (reply.error == null && !reply.text.isNullOrBlank()) return reply.text
            } catch (e: Exception) {
                // Fall through to the failure read below.
            }
            return null
        }
    }

    // ---------- the extraction shape + parser ----------

    /** One filing extraction: the chat's updated labels plus
     *  what the conversation taught, all caps already applied. */
    data class FilingExtraction(
        val l0: String,
        val l1: String,
        val facts: List<String>,
        val decisions: List<String>
    )

    /**
     * Parse a model reply into a [FilingExtraction]. PURE —
     * the host fixture drives it directly. The caps are
     * enforced HERE, whatever the prompt said: l0 at most
     * NovaCabinet.L0_CAP chars, l1 at most NovaCabinet.L1_CAP,
     * facts at most [FACTS_CAP] items of at most
     * [FACT_ITEM_CAP] chars, decisions at most [DECISIONS_CAP]
     * of at most [DECISION_ITEM_CAP] (items and lists are
     * truncated, blank items dropped). Null on unparseable
     * input. An extraction with a blank l0 AND no facts and
     * no decisions evidenced nothing — it is a refusal, and
     * also reads null.
     */
    fun parseFiling(raw: String?): FilingExtraction? {
        val o = jsonObjectOf(raw) ?: return null
        val l0 = o.optString("l0", "").trim().take(NovaCabinet.L0_CAP)
        val l1 = o.optString("l1", "").trim().take(NovaCabinet.L1_CAP)
        val facts = cappedItems(o.optJSONArray("facts"), FACTS_CAP, FACT_ITEM_CAP)
        val decisions = cappedItems(o.optJSONArray("decisions"), DECISIONS_CAP, DECISION_ITEM_CAP)
        if (l0.isEmpty() && facts.isEmpty() && decisions.isEmpty()) return null
        return FilingExtraction(l0, l1, facts, decisions)
    }

    /**
     * Parse a label-mode reply ({l0, l1}) for one record.
     * PURE. Caps applied as in [parseFiling]; null when the
     * reply is unparseable or its l0 is blank — a failed
     * label leaves the record untouched.
     */
    fun parseLabelReply(raw: String?): Pair<String, String?>? {
        val o = jsonObjectOf(raw) ?: return null
        val l0 = o.optString("l0", "").trim().take(NovaCabinet.L0_CAP)
        if (l0.isEmpty()) return null
        val l1 = o.optString("l1", "").trim().take(NovaCabinet.L1_CAP)
        return l0 to if (l1.isEmpty()) null else l1
    }

    /** The JSON object inside a raw reply, or null when the
     *  reply carries none that parses. */
    private fun jsonObjectOf(raw: String?): JSONObject? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(t.substring(start, end + 1))
        } catch (e: Exception) {
            null
        }
    }

    private fun cappedItems(arr: JSONArray?, cap: Int, itemCap: Int): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= cap) break
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s.take(itemCap))
        }
        return out
    }

    // ---------- dedupe ----------

    /**
     * The dedupe normalisation shared by filing and
     * conversion: trim, collapse internal whitespace runs to
     * one space, lowercase. Two texts that differ only in
     * spacing or case are the same filed item.
     */
    fun filingKey(text: String): String =
        text.trim().replace(Regex("\\s+"), " ").lowercase()

    /**
     * The [filingKey]s of every memory already filed from
     * [chatId] — by this pass (source "session-filing") or by
     * conversion (source "chat-summary"). The dedupe set both
     * writers check before appending.
     */
    fun existingFiledKeys(store: JSONObject, chatId: String): MutableSet<String> {
        val out = mutableSetOf<String>()
        val mems = store.optJSONArray("memories") ?: return out
        for (i in 0 until mems.length()) {
            val m = mems.optJSONObject(i) ?: continue
            if (m.optString("chatId", "") != chatId) continue
            val src = m.optString("source", "")
            if (src != "session-filing" && src != "chat-summary") continue
            val text = m.optString("text", "")
            if (text.isNotEmpty()) out.add(filingKey(text))
        }
        return out
    }

    // ---------- coverage: the unfiled span ----------

    /**
     * The chat's unfiled messages: everything past its
     * cabinet's `throughId`. A chat with no cabinet — or a
     * `throughId` no message carries any more — is unfiled
     * whole. A converted chat (it carries a `summary`) has
     * nothing to file: conversion superseded filing.
     */
    fun unfiledSpan(chat: JSONObject): List<JSONObject> {
        if (chat.has("summary") && chat.optJSONObject("summary") != null) return emptyList()
        val msgs = chat.optJSONArray("messages") ?: return emptyList()
        val all = mutableListOf<JSONObject>()
        for (i in 0 until msgs.length()) {
            msgs.optJSONObject(i)?.let { all.add(it) }
        }
        val cabinet = chat.optJSONObject("cabinet") ?: return all
        val throughId = cabinet.optString("throughId", "")
        if (throughId.isEmpty()) return all
        val idx = all.indexOfFirst { it.optString("id", "") == throughId }
        if (idx < 0) return all
        return all.subList(idx + 1, all.size)
    }

    /** True when the chat carries unfiled content: an unfiled
     *  span with at least one message holding text. */
    fun hasUnfiledContent(chat: JSONObject): Boolean =
        unfiledSpan(chat).any { it.optString("text", "").isNotBlank() }

    // ---------- filing one chat ----------

    enum class FilingOutcome {
        FILED, NO_UNFILED_CONTENT, BLOCKED_PROVIDER, BLOCKED_PARSE, BLOCKED_EMPTY,
        BLOCKED_PERSISTENCE, BLOCKED_TRANSACTION
    }

    /** A filing's outcome WITH its counts (memory build
     *  52): the deliberate doors report what was kept to him
     *  ("Saved this session: N facts, M decisions kept"), and
     *  counts come from the transaction itself — never from
     *  parsing the journal line. */
    data class FilingResult(
        val outcome: FilingOutcome,
        val facts: Int,
        val decisions: Int,
        val skipped: Int
    )

    /**
     * File ONE chat from [store] (the live object; the writes
     * land in it and are persisted when [store] IS the loaded
     * NovaStore root; the transaction commits only after the
     * store confirms its write.
     *
     * No unfiled content returns [FilingOutcome
     * .NO_UNFILED_CONTENT] without writing or journalling.
     * On extraction failure NOTHING is written — the chat
     * stays byte-identical and its coverage unmoved — and one
     * ("chat-filing","blocked-<cause>") line is journalled:
     * cause "provider" (every leg null/blank), "parse" (a
     * reply that carries no parseable JSON), or "empty" (a
     * parseable reply that evidenced nothing — a refusal).
     * A failed persistence rolls back the in-memory memory,
     * cabinet marker, and filed journal line, then reports
     * [FilingOutcome.BLOCKED_PERSISTENCE].
     * On success, in the one transaction: the chat's
     * `cabinet` object is put, each non-duplicate fact and
     * decision is appended to the store's memories with
     * "session-filing" provenance and its labels stamped via
     * NovaCabinet.stampLabels (a filed record's text at or
     * under the derivation threshold stores nothing — the
     * derived label serves; a longer one is stamped with its
     * derived l0 and no l1 — per-record model labels arrive
     * via the backfill), and one ("chat-filing","filed") line
     * is journalled. Never throws.
     */
    @Synchronized
    fun fileChat(store: JSONObject, chat: JSONObject, provider: FilingProvider): FilingOutcome =
        fileChatDetailed(store, chat, provider).outcome

    /** [fileChat] with the transaction's counts — the form
     *  the memory-law doors call (memory build 52). */
    @Synchronized
    fun fileChatDetailed(store: JSONObject, chat: JSONObject, provider: FilingProvider): FilingResult =
        fileChatDetailed(store, chat, provider, FilingPersistence { persistIfLoadedRoot(it) })

    @Synchronized
    fun fileChatDetailed(
        store: JSONObject,
        chat: JSONObject,
        provider: FilingProvider,
        persistence: FilingPersistence
    ): FilingResult {
        var rollback: (() -> Unit)? = null
        try {
            val chatId = chat.optString("id", "")
            val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
            val span = unfiledSpan(chat)
            if (span.none { it.optString("text", "").isNotBlank() }) {
                return FilingResult(FilingOutcome.NO_UNFILED_CONTENT, 0, 0, 0)
            }
            // Bound the filing at TRANSCRIPT_CAP chars of
            // transcript: include whole messages, oldest
            // first, until the next would pass the cap (the
            // first message is always included, even alone
            // over the cap — its text is truncated for the
            // call). The remainder files at the next settle.
            val included = mutableListOf<JSONObject>()
            var rendered = 0
            for (m in span) {
                val len = renderedLength(m)
                if (included.isNotEmpty() && rendered + len > TRANSCRIPT_CAP) break
                included.add(m)
                rendered += len
            }
            val spanChat = JSONObject()
                .put("title", chat.optString("title", ""))
                .put("messages", JSONArray().also { arr -> included.forEach { arr.put(it) } })
            val transcript = NovaChatExport.transcriptFor(spanChat).take(TRANSCRIPT_CAP)
            val user = filingUserPrompt(chat, transcript)

            val raw = try {
                provider.extract(FILING_SYSTEM, user)
            } catch (e: Exception) {
                null
            }
            if (raw.isNullOrBlank()) {
                NovaJournal.write(
                    "chat-filing", "blocked-provider",
                    "Chat '$title' ($chatId) was NOT filed: the filing provider produced no extraction on any leg, so the chat is untouched and its filing coverage is unmoved."
                )
                return FilingResult(FilingOutcome.BLOCKED_PROVIDER, 0, 0, 0)
            }
            val extraction = parseFiling(raw)
            if (extraction == null) {
                val parseable = jsonObjectOf(raw) != null
                val cause = if (parseable) "empty" else "parse"
                NovaJournal.write(
                    "chat-filing", "blocked-$cause",
                    if (parseable) {
                        "Chat '$title' ($chatId) was NOT filed: the extraction evidenced no labels, facts or decisions (a refusal), so the chat is untouched and its filing coverage is unmoved."
                    } else {
                        "Chat '$title' ($chatId) was NOT filed: the filing reply could not be parsed, so the chat is untouched and its filing coverage is unmoved."
                    }
                )
                return FilingResult(if (parseable) FilingOutcome.BLOCKED_EMPTY else FilingOutcome.BLOCKED_PARSE, 0, 0, 0)
            }

            // Success — the one transaction.
            var filedFacts = 0
            var filedDecisions = 0
            var skipped = 0
            val filedRecords = ArrayList<JSONObject>()
            synchronized(NovaStore.mutationLock) {
            val now = System.currentTimeMillis()
            val lastActivity = NovaChatSummaries.lastActivityMs(chat)
            val seen = existingFiledKeys(store, chatId)
            val priorMemories = store.optJSONArray("memories")
            val hadMemories = store.has("memories")
            val originalMemoryCount = priorMemories?.length() ?: 0
            val mems = priorMemories ?: JSONArray().also { store.put("memories", it) }
            val hadCabinet = chat.has("cabinet")
            val priorCabinet = chat.optJSONObject("cabinet")?.let { JSONObject(it.toString()) }
            val hadJournal = store.has("journal")
            val priorJournal = store.optJSONArray("journal")?.let { JSONArray(it.toString()) }
            rollback = {
                if (priorMemories == null) {
                    if (!hadMemories) store.remove("memories")
                } else {
                    while (priorMemories.length() > originalMemoryCount) {
                        priorMemories.remove(priorMemories.length() - 1)
                    }
                    store.put("memories", priorMemories)
                }
                if (hadCabinet && priorCabinet != null) chat.put("cabinet", priorCabinet)
                else chat.remove("cabinet")
                if (hadJournal && priorJournal != null) store.put("journal", priorJournal)
                else store.remove("journal")
            }
            // The vault lane: the records this filing appends,
            // collected so their notes can be rendered into
            // the vault in the same pass (below).
            fun fileItem(text: String, isDecision: Boolean) {
                val key = filingKey(text)
                if (key in seen) {
                    skipped++
                    return
                }
                seen.add(key)
                val rec = JSONObject()
                    .put("id", novaNewId())
                    .put("text", text)
                    .put("ts", now)
                    .put("source", "session-filing")
                    .put("chatId", chatId)
                    .put("chatTitle", title)
                    .put("date", lastActivity)
                // The filed record's labels, stamped in the
                // cabinet's one place: at or under the
                // threshold nothing is stored (the derived
                // label serves); above it the derived l0 is
                // stamped and l1 left to the backfill.
                NovaCabinet.stampLabels(rec, NovaCabinet.derivedL0(text), null)
                mems.put(rec)
                filedRecords.add(rec)
                if (isDecision) filedDecisions++ else filedFacts++
            }
            extraction.facts.forEach { fileItem(it, isDecision = false) }
            extraction.decisions.forEach { fileItem(it, isDecision = true) }

            val lastFiled = included.last()
            val covered = coveredMessages(chat, lastFiled)
            chat.put(
                "cabinet",
                JSONObject()
                    .put("l0", extraction.l0)
                    .put("l1", extraction.l1)
                    .put("throughId", lastFiled.optString("id", ""))
                    .put("msgCount", covered.size)
                    .put("bytes", covered.toString().toByteArray(Charsets.UTF_8).size)
                    .put("filedAt", now)
            )
            appendJournal(
                store, "filed",
                "$title ($chatId): $filedFacts facts, $filedDecisions decisions filed, $skipped duplicates skipped"
            )
            val persisted = try { persistence.save(store) } catch (e: Exception) { false }
            if (!persisted) {
                rollback?.invoke()
                rollback = null
                NovaJournal.write(
                    "chat-filing", "blocked-persistence",
                    "Chat '$title' ($chatId) was NOT filed: the store could not confirm its write, so the memories and filing coverage were rolled back."
                )
                return FilingResult(FilingOutcome.BLOCKED_PERSISTENCE, 0, 0, skipped)
            }
            rollback = null
            }
            // The vault lane: the filed records' notes and
            // the chat's cabinet card are rendered into the
            // vault in the same pass. The seam never throws
            // (and is wrapped regardless): a vault failure
            // never unmakes a filing — reconcile re-renders
            // the notes at the next startup.
            try {
                NovaMemoryVault.onChatFiled(store, chat, filedRecords)
            } catch (e: Exception) {
                // Decoration discipline, as everywhere here.
            }
            return FilingResult(FilingOutcome.FILED, filedFacts, filedDecisions, skipped)
        } catch (e: Exception) {
            try { rollback?.invoke() } catch (ignored: Exception) { }
            try {
                val chatId = chat.optString("id", "")
                val title = chat.optString("title", "Chat").ifEmpty { "Chat" }
                NovaJournal.write(
                    "chat-filing", "blocked-transaction",
                    "Chat '$title' ($chatId) was NOT filed: its filing transaction failed (${e.javaClass.simpleName}), and the in-memory changes were rolled back."
                )
            } catch (ignored: Exception) {
            }
            return FilingResult(FilingOutcome.BLOCKED_TRANSACTION, 0, 0, 0)
        }
    }

    /** The filing call's user prompt: the chat's existing
     *  cabinet l1 (when re-filing) folded ahead of the
     *  unfiled transcript span. */
    private fun filingUserPrompt(chat: JSONObject, transcript: String): String {
        val sb = StringBuilder()
        val prevL1 = chat.optJSONObject("cabinet")?.optString("l1", "")?.trim().orEmpty()
        if (prevL1.isNotEmpty()) {
            sb.append("Overview of this chat so far (from the last filing):\n")
                .append(prevL1).append("\n\n")
        }
        sb.append("Conversation since the last filing:\n").append(transcript)
        return sb.toString()
    }

    /** One message's length as NovaChatExport.transcriptText
     *  renders it ("You: " / "Nova: " plus the blank line;
     *  other kinds and empty texts render nothing). The
     *  secret-redaction scan may shift a rendered transcript
     *  by a few chars — the cap is a bound on the call's
     *  size, and the rendered transcript is additionally
     *  hard-taken at [TRANSCRIPT_CAP] before the call. */
    private fun renderedLength(m: JSONObject): Int {
        val text = m.optString("text", "")
        if (text.isEmpty()) return 0
        return when (m.optString("kind", "")) {
            "user" -> 5 + text.length + 2
            "nova" -> 6 + text.length + 2
            else -> 0
        }
    }

    /** Every message of the chat up to and including
     *  [lastFiled] — the covered span the cabinet's
     *  msgCount/bytes fingerprint describes. */
    private fun coveredMessages(chat: JSONObject, lastFiled: JSONObject): List<JSONObject> {
        val msgs = chat.optJSONArray("messages") ?: return listOf(lastFiled)
        val out = mutableListOf<JSONObject>()
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            out.add(m)
            if (m === lastFiled) break
        }
        return out
    }

    /** Save the live NovaStore root and return its verified
     *  result. A caller-supplied host store is committed in
     *  memory; its owner remains responsible for disk I/O. */
    private fun persistIfLoadedRoot(store: JSONObject): Boolean = try {
        !NovaStore.isLoaded() || store !== NovaStore.store() || NovaStore.saveNowVerified()
    } catch (e: Exception) {
        false
    }

    private fun appendJournal(store: JSONObject, stage: String, text: String) {
        val arr = store.optJSONArray("journal") ?: JSONArray().also { store.put("journal", it) }
        arr.put(
            JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("kind", "chat-filing")
                .put("stage", stage)
                .put("text", text)
        )
        while (arr.length() > 300) arr.remove(0)
    }

    // ---------- the startup pass: record labels only ----------

    /**
     * The startup pass — LABELS ONLY (memory build 52).
     * vc116's pass filed pending-enqueued chats and caught
     * up unfiled ones; the memory law (2026-11-22 18:46 EST)
     * removed every automatic filing trigger, enqueue
     * included, so what remains here is the record backfill
     * ([backfillRecordLabels]): decoration on records that
     * already exist — it writes no memories and files no
     * chats. Returns how many records were labelled (the
     * vc116 signature's count, re-based on the surviving
     * half). Blocking brain calls: call from a worker
     * thread. Never throws.
     */
    fun runStartupPass(ctx: Context?, store: JSONObject, provider: FilingProvider): Int {
        return try {
            backfillRecordLabels(store, provider)
        } catch (e: Exception) {
            // The pass decorates startup; it never breaks it.
            0
        }
    }

    /**
     * Label pre-existing long records: memories and goals
     * with text longer than NovaCabinet.LONG_TEXT_CHARS and
     * no valid stored label (absent or stale — the text
     * wins), oldest `ts` first across both arrays, at most
     * [MAX_LABELS_PER_PASS] per pass. Each is labelled
     * through the provider's label mode and stamped via
     * NovaCabinet.stampLabels; a failed label leaves its
     * record untouched. Returns how many records were
     * labelled. Never throws.
     */
    fun backfillRecordLabels(store: JSONObject, provider: FilingProvider): Int {
        var labelled = 0
        try {
            val candidates = mutableListOf<JSONObject>()
            for (key in listOf("memories", "goals")) {
                val arr = store.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i) ?: continue
                    if (rec.optString("text", "").length <= NovaCabinet.LONG_TEXT_CHARS) continue
                    if (NovaCabinet.storedL0(rec) != null) continue
                    candidates.add(rec)
                }
            }
            candidates.sortBy { it.optLong("ts", 0L) }
            for (rec in candidates.take(MAX_LABELS_PER_PASS)) {
                val text = rec.optString("text", "")
                val raw = try {
                    provider.extract(LABEL_SYSTEM, "Record text:\n" + text.take(LABEL_INPUT_CAP))
                } catch (e: Exception) {
                    null
                }
                val labels = parseLabelReply(raw) ?: continue
                NovaCabinet.stampLabels(rec, labels.first, labels.second)
                labelled++
            }
            if (labelled > 0) {
                NovaJournal.write(
                    "cabinet", "label-backfill",
                    "$labelled record label(s) backfilled (memories/goals with no valid label, oldest first)."
                )
                persistIfLoadedRoot(store)
            }
        } catch (e: Exception) {
            // Backfill decorates; a failure leaves every
            // record exactly as it was found.
        }
        return labelled
    }
}
