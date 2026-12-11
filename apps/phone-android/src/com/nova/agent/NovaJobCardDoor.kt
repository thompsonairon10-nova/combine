package com.nova.agent

import android.content.Context
import org.json.JSONObject

/**
 * vc87 piece 12 (JOB CARDS): the thin card door, mirroring
 * NovaCalendarDoor.postCard's division — the door decides,
 * the payload rides, NovaChat appends. tryHandle returns a
 * rider {lead, card:{cardId, snapshot}} when the pure
 * classifier claims the ask (creating the UNARMED draft via
 * NovaJobCards), else null and the turn falls through to the
 * cron door exactly as today. It claims only create-shaped
 * asks it can fully parse: hooks, job management and
 * approvals are the cron door's shapes and never reach the
 * claim test (NovaJobCardParse.classify mirrors them out).
 */
object NovaJobCardDoor {

    fun tryHandle(ctx: Context, chatId: String, msg: String): JSONObject? {
        // Build 65 §12: the live question sort gates the door —
        // a question is answered as a question, never carded
        // (the pure layer mirrors the same test for its JVM
        // proof; both layers are pinned by JobCardSortFixture).
        if (NovaAnswerStraight.isQuestionLike(msg)) return null
        val cls = NovaJobCardParse.classify(msg, System.currentTimeMillis())
        if (!cls.optBoolean("card")) return null
        val draft = NovaJobCards.createDraft(ctx, chatId, msg) ?: return null
        val lead = when (draft.optString("type")) {
            "reminder" -> "Here's the reminder — tap anything to change it, then Set."
            "message" -> "Here's that message job as I read it — tap any line to change it, then Set."
            else -> "Here's that job as I read it — tap any line to change it, then Set."
        }
        val card = JSONObject()
            .put("cardId", draft.optString("cardId"))
            .put("snapshot", draft)
        return JSONObject().put("lead", lead).put("card", card)
    }
}
