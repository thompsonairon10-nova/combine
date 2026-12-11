package com.nova.agent

import org.json.JSONObject

/**
 * NovaReminderSource — the ONE definition of the reminder
 * provenance / ready-words fields (vc83, ASSISTANT DUTIES
 * items 3+5; owner orders 2026-11-18).
 *
 * THE FIELDS — optional keys carried on BOTH reminder records
 * (the `reminders[]` list row and the `tracked` row), mirrored
 * exactly as `text`/`fireAt` are today:
 *  - `source` — which surface the reminder is about:
 *    "chat" (the default when absent) · "notification" ·
 *    "goal" · "idea" · "task" · "sms" · "call" · "email" ·
 *    "calendar".
 *  - `sourceRef` — the source item's id (notification key,
 *    goal/idea/task record id, Gmail message id, calendar
 *    event id), when there is one.
 *  - `suggestedReply` — ITEM 5's actual words: a complete
 *    reply he can send or say as-is, drafted by a brain turn
 *    at creation time under the ready-words law. Capped at
 *    [REPLY_CAP] chars at write. Absent/blank = none — dumb
 *    machinery (the receiver, the planner) never invents
 *    words after the fact.
 *  - `suggestion` — ITEM 4's closing next-step line for this
 *    reminder (an action offer, distinct from the sendable
 *    words).
 *  - `followedUp` — tracked row only: the fire follow-up has
 *    offered the words in chat exactly once.
 *  - `firedAt` — tracked row only: when the receiver last
 *    fired this reminder (posted or delivered in-app), so a
 *    recurring reminder's follow-up can offer once per
 *    occurrence without its status leaving "scheduled".
 *
 * MIGRATION LAW (the NovaDueDate pattern): the fields are
 * OPTIONAL; absent = legacy behaviour; no migration runs;
 * saving never adds the keys to a record nobody sourced;
 * writing a blank reply REMOVES the key.
 *
 * This file is pure (org.json only, no Android types) so the
 * host fixture Vc83ReminderSuggestFixture exercises the exact
 * shipped code, following NovaDueDate's precedent.
 */
object NovaReminderSource {

    const val SOURCE_KEY: String = "source"
    const val SOURCE_REF_KEY: String = "sourceRef"
    const val REPLY_KEY: String = "suggestedReply"
    const val SUGGESTION_KEY: String = "suggestion"
    const val FOLLOWED_UP_KEY: String = "followedUp"
    const val FIRED_AT_KEY: String = "firedAt"

    /** The known source vocabulary; anything else reads as "chat". */
    val SOURCES: Set<String> = setOf(
        "chat", "notification", "goal", "idea", "task",
        "sms", "call", "email", "calendar", "book"
    )

    /** Hard cap on stored ready words, enforced at write. */
    const val REPLY_CAP: Int = 480

    /** The record's source: the stored value when it is a
     *  known source, else "chat" (the legacy default). */
    fun readSource(o: JSONObject): String {
        val v = o.optString(SOURCE_KEY, "")
        return if (v in SOURCES) v else "chat"
    }

    /** Write provenance. An unknown source is stored as
     *  "chat"; a blank ref removes the ref key. */
    fun writeSource(o: JSONObject, source: String, sourceRef: String?) {
        o.put(SOURCE_KEY, if (source in SOURCES) source else "chat")
        if (sourceRef.isNullOrBlank()) o.remove(SOURCE_REF_KEY) else o.put(SOURCE_REF_KEY, sourceRef)
    }

    /** The source item's id, or "" when none rides. */
    fun readSourceRef(o: JSONObject): String = o.optString(SOURCE_REF_KEY, "")

    /** The ready words riding this record, or "" when none.
     *  Never invented here — a stored value or nothing. */
    fun readSuggestedReply(o: JSONObject): String = o.optString(REPLY_KEY, "").trim()

    /** Store ready words (trimmed, capped at [REPLY_CAP]).
     *  Blank words REMOVE the key — no empty-string residue. */
    fun writeSuggestedReply(o: JSONObject, words: String?) {
        val w = (words ?: "").trim()
        if (w.isEmpty()) o.remove(REPLY_KEY) else o.put(REPLY_KEY, w.take(REPLY_CAP))
    }

    /** Item 4's closing line riding this record, or "". */
    fun readSuggestion(o: JSONObject): String = o.optString(SUGGESTION_KEY, "").trim()

    /** Store the closing suggestion; blank removes the key. */
    fun writeSuggestion(o: JSONObject, line: String?) {
        val s = (line ?: "").trim()
        if (s.isEmpty()) o.remove(SUGGESTION_KEY) else o.put(SUGGESTION_KEY, s)
    }

    /** True once the fire follow-up has offered this record's
     *  words in chat (tracked rows only). */
    fun isFollowedUp(o: JSONObject): Boolean = o.optBoolean(FOLLOWED_UP_KEY, false)

    /** When the receiver last fired this reminder (posted or
     *  delivered in-app), or 0 when it never has. */
    fun readFiredAt(o: JSONObject): Long = o.optLong(FIRED_AT_KEY, 0L)

    /**
     * The shade body when a reminder fires (item 5 at fire
     * time): the reminder's own text, plus — when ready words
     * ride the record — the words block, exactly once. With
     * no words the result is BYTE-IDENTICAL to the record's
     * text (today's shipped shade body). A reminder is her
     * assistant artefact, not a notification relay, so the
     * plain-relay boundary does not bind this text.
     */
    fun fireBody(tracked: JSONObject): String {
        val text = tracked.optString("text", "")
        val words = readSuggestedReply(tracked)
        if (words.isEmpty()) return text
        return text + "\nWords ready: \u201C" + words + "\u201D"
    }

    /**
     * The chat follow-up line for a fired (or in-app
     * delivered) reminder — her separate assistant work,
     * appended in the thread after and apart from any relay:
     * the reminder, the words quoted ready to send when they
     * ride, the closing suggestion when it rides, and how he
     * acts on the words. Pure composition; the caller decides
     * whether this record is due a follow-up at all.
     */
    fun followUpLine(tracked: JSONObject): String {
        val text = tracked.optString("text", "")
        val words = readSuggestedReply(tracked)
        val suggestion = readSuggestion(tracked)
        val sb = StringBuilder()
        sb.append("Reminder: ").append(text)
        if (words.isNotEmpty()) {
            sb.append("\nWords ready to send: \u201C").append(words).append("\u201D")
            when (readSource(tracked)) {
                "notification", "sms" ->
                    sb.append("\nSay \u201Csend it\u201D and I'll send those words as your reply; give me your own words instead and I'll send yours.")
                "email" ->
                    sb.append("\nSay \u201Csend it\u201D and I'll send those words as your reply; give me your own words instead and I'll send yours.")
                "call" ->
                    sb.append("\nThose are words for you to say on the call — I won't say them for you. Say \u201Ccall\u201D and I'll put the call through.")
                else ->
                    sb.append("\nThey're yours to send or say as-is, edit, or ignore.")
            }
        }
        if (suggestion.isNotEmpty()) {
            sb.append("\nSuggestion: ").append(suggestion)
        }
        return sb.toString()
    }
}
