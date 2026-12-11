package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaInHand — the IN-HAND rule's machinery (BUILD 69,
 * owner report 2026-11-24 04:04 EST: she searches again
 * for what she already pulled up in the same chat).
 *
 * The rule, in her turn discipline (NovaAnswerStraight's
 * IN_HAND_BLOCK) and enforced here: if the thing asked for
 * is already in this chat — pulled up, shown, or answered
 * earlier in the conversation — she hands back THAT. She
 * does not search again for the same thing. Re-reading is
 * allowed only when:
 *  (a) it is no longer in the active chat (it fell out, or
 *      this is a new chat — a new chat holds no pulls, so
 *      this falls out of the per-chat record by itself);
 *  (b) the source may have changed since the pull AND
 *      freshness matters to the answer (he signals it:
 *      "has it changed", "the latest", …);
 *  (c) an exact verbatim quote is asked and what she holds
 *      is a summary, not the text (the pull was folded by a
 *      compaction since) — one targeted re-read.
 * A re-ask in his words — "pull it up again", "show me
 * that again", "the same one" — is the named cue family
 * for the in-hand road, never a fresh-search trigger.
 *
 * The record: every file/memory SEARCH she runs in a chat
 * (the device_files search surface — the one file/memory
 * search tool) is noted on the chat record itself, key
 * "inHandPulls", entries {label, ts, msgCount}: the search
 * label (its query or path), when it ran, and how many
 * messages the chat held then. A chat that has since
 * SHRUNK below a pull's msgCount no longer holds it
 * (exception a); a chat compacted after a pull holds it
 * as a summary (exception c's condition).
 *
 * Pure over the chat record's shapes: the
 * fixture drives the exact shipped decisions, including
 * the two-ask tool-call count.
 */
object NovaInHand {

    /** The cue family, in his words (the charter's three,
     *  plus their closest forms). Lowercase substring. */
    val CUES: List<String> = listOf(
        "pull it up again", "pull that up again", "pull it back up",
        "show me that again", "show it again", "show me again",
        "the same one", "that same one", "same one again",
        "bring it back up", "bring that back"
    )

    /** His freshness signals — exception (b)'s words. */
    val FRESHNESS_WORDS: List<String> = listOf(
        "has it changed", "changed since", "may have changed",
        "the latest", "newest version", "up to date", "fresh copy",
        "check for updates", "any updates"
    )

    fun cueIn(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return false
        return CUES.any { t.contains(it) }
    }

    fun freshnessIn(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return false
        return FRESHNESS_WORDS.any { t.contains(it) }
    }

    /** Is this call a file/memory SEARCH — the repeat-
     *  lookup surface? The device_files search and
     *  read_text actions (the memory/chat/storage search
     *  surface in one tool). Listings (files/photos) are
     *  not pulls of a named thing and never count. */
    fun isSearchCall(tool: String, argsJson: String): Boolean {
        if (tool.trim().lowercase() != "device_files") return false
        val action = try {
            JSONObject(argsJson).optString("action", "")
        } catch (e: Exception) {
            ""
        }
        return action == "search" || action == "read_text"
    }

    /** The pull's label from a search call's args: the
     *  query for a search, the path for a read. */
    fun labelFor(argsJson: String): String {
        val o = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            return ""
        }
        val q = o.optString("query", "").trim()
        if (q.isNotEmpty()) return q
        return o.optString("path", "").trim()
    }

    /** Note a pull on the record: returns a FRESH array
     *  (the chat-record idiom) — same-label pulls refresh
     *  in place, the list is capped at the newest 20. */
    fun notePull(pulls: JSONArray, label: String, nowMs: Long, msgCount: Int): JSONArray {
        val out = JSONArray()
        if (label.isNotBlank()) {
            out.put(
                JSONObject()
                    .put("label", label)
                    .put("ts", nowMs)
                    .put("msgCount", msgCount)
            )
        }
        for (i in 0 until pulls.length()) {
            val e = pulls.optJSONObject(i) ?: continue
            if (e.optString("label", "") == label) continue
            out.put(e)
            if (out.length() >= 20) break
        }
        return out
    }

    private fun significantWords(s: String): Set<String> =
        s.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 }
            .toSet()

    /** The pull a re-ask names: by the cue family (the
     *  newest pull), or by naming the same material (two or
     *  more significant words shared with a pull's label —
     *  the newest such pull). Null when the ask names
     *  nothing she holds. */
    fun pullFor(userText: String, pulls: JSONArray): JSONObject? {
        if (pulls.length() == 0) return null
        if (cueIn(userText)) return pulls.optJSONObject(0)
        val askWords = significantWords(userText)
        if (askWords.size < 2) return null
        for (i in 0 until pulls.length()) {
            val e = pulls.optJSONObject(i) ?: continue
            val shared = significantWords(e.optString("label", "")).intersect(askWords)
            if (shared.size >= 2) return e
        }
        return null
    }

    enum class Mode { HAND_BACK, SEARCH }

    data class Decision(val mode: Mode, val pullLabel: String, val reason: String)

    /**
     * The turn's decision, pure: [pulls] the chat's record,
     * [chatMsgCount] how many messages the chat holds NOW,
     * [compactedAt] the chat's last compaction instant (0 =
     * never), [verbatimAsked] the gate's exact-quote mode.
     */
    fun decide(
        userText: String,
        pulls: JSONArray,
        chatMsgCount: Int,
        compactedAt: Long,
        verbatimAsked: Boolean
    ): Decision {
        val pull = pullFor(userText, pulls)
            ?: return Decision(Mode.SEARCH, "", "nothing in hand for this ask")
        val label = pull.optString("label", "")
        // (a) it fell out of the active chat.
        if (pull.optInt("msgCount", 0) > chatMsgCount) {
            return Decision(Mode.SEARCH, label, "the pull fell out of this chat")
        }
        // (b) freshness matters and the source may have changed.
        if (freshnessIn(userText)) {
            return Decision(Mode.SEARCH, label, "freshness asked — the source may have changed")
        }
        // (c) an exact quote of a pull she now holds only as a summary.
        if (verbatimAsked && compactedAt > pull.optLong("ts", 0L)) {
            return Decision(Mode.SEARCH, label, "exact quote asked of a summarised pull — one targeted re-read")
        }
        return Decision(Mode.HAND_BACK, label, "already in this chat")
    }

    /** The per-turn prompt paragraph for a HAND_BACK turn:
     *  names the pull and the road, in her discipline's
     *  voice. */
    fun handBackBlock(pullLabel: String): String =
        "## In Hand — Do Not Search Again\n" +
            "Earlier in THIS chat you already pulled up \"$pullLabel\", and it is still in this conversation. " +
            "Hand back THAT — the same item, from what stands in this chat. Do NOT run a new file or memory search for it: " +
            "a re-ask (\"pull it up again\", \"show me that again\", \"the same one\") is the cue for the in-hand road, never a fresh-search trigger. " +
            "Re-reading is allowed only if it fell out of this chat, if the source may have changed and freshness matters to the answer, " +
            "or if an exact verbatim quote is asked and what you hold is a summary — none of those is this ask."

    /** The funnel refusal for a search call on a HAND_BACK
     *  turn: the pull is in hand; the search does not run. */
    fun refusalText(pullLabel: String): String =
        "Not run: \"$pullLabel\" is already in this chat — hand it back from the conversation instead of searching again for the same thing. " +
            "Re-reading is allowed only when it fell out of this chat, when the source may have changed and freshness matters, " +
            "or when an exact verbatim quote is asked of a summary."
}
