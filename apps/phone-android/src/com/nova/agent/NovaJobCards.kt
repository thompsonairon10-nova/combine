package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * vc87 piece 12 (JOB CARDS): the Android/store layer over the
 * pure NovaJobCardParse. Drafts live in the store root under
 * "jobCards" (a JSONArray, the cronJobs precedent): {cardId,
 * type, chatId, state: draft|armed|words|gone, fields:
 * {<key>:{value, edited, defaulted}}, schedule, name, guard,
 * jobId?, error?, createdTs, rawAsk}. A draft is created
 * UNARMED — nothing calls NovaCron.createJob until Set
 * (armDraft) — and an abandoned draft is inert data: it never
 * arms, never fires.
 *
 * COORDINATOR DECISION (vc87, 2026-11-18): reminders are
 * cron-backed (§1.3 Option A) — a reminder card's Set calls
 * NovaCron.createJob with the composed task "Remind him:
 * <what>", the named supersession of the vc76 out-of-scope
 * line that kept reminders on the vc74 leg. Card-set reminders
 * therefore live in the cron job list (pause/delete/run-now
 * all work on them), not the Settings reminders list.
 */
object NovaJobCards {

    const val KEY = "jobCards"

    fun registry(): JSONArray =
        NovaStore.store().optJSONArray(KEY) ?: JSONArray().also { NovaStore.store().put(KEY, it) }

    fun draft(cardId: String): JSONObject? {
        val arr = registry()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            if (d.optString("cardId") == cardId) return d
        }
        return null
    }

    /** Parse → registry → the stored draft (null when the ask
     *  does not pre-fill — the caller falls through). */
    fun createDraft(ctx: Context, chatId: String, raw: String): JSONObject? {
        val hasHook = NovaJobCardParse.hasApproveHook(NovaCron.hooks())
        val pre = NovaJobCardParse.prefill(raw, System.currentTimeMillis(), hasHook)
        if (!pre.optBoolean("ok")) return null
        val d = JSONObject()
            .put("cardId", novaNewId())
            .put("type", pre.optString("type"))
            .put("chatId", chatId)
            .put("state", "draft")
            .put("fields", pre.optJSONObject("fields") ?: JSONObject())
            .put("schedule", pre.optJSONObject("schedule") ?: JSONObject())
            .put("scheduleText", pre.optString("scheduleText"))
            .put("name", pre.optString("name"))
            .put("guard", pre.optBoolean("guard"))
            .put("rawAsk", pre.optString("rawAsk"))
            .put("createdTs", System.currentTimeMillis())
        registry().put(d)
        NovaStore.saveNow()
        // vc88 Change 21: a draft card AWAITS his tap (Set /
        // Change in words) — it joins the one pending-card
        // registry (kind "job") until it arms or closes.
        NovaPendingCards.register(
            d.optString("cardId"), "job",
            d.optString("name").ifEmpty { "Job card" }
        )
        return d
    }

    private fun fieldObj(d: JSONObject, key: String): JSONObject? =
        d.optJSONObject("fields")?.optJSONObject(key)

    /**
     * Write one field. `when` never lands here (applyWhen owns
     * the schedule); `repeat` writes through composeSchedule so
     * WHEN and REPEAT can never disagree; `guard` flips the
     * draft's guard flag with its field; `missed` has the one
     * real value and accepts only it. Marks the field edited
     * and clears any stored Set error.
     */
    fun setField(cardId: String, key: String, value: String): Boolean {
        val d = draft(cardId) ?: return false
        if (d.optString("state") != "draft") return false
        when (key) {
            "when" -> return false
            "repeat" -> return applyRepeat(d, value)
            "guard" -> {
                val on = value.equals("On", ignoreCase = true)
                d.put("guard", on)
                fieldObj(d, "guard")?.put("value", if (on) "On" else "Off")
                    ?.put("edited", true)
            }
            "missed" -> {
                if (value != NovaJobCardParse.MISSED_VALUE) return false
                fieldObj(d, "missed")?.put("value", value)
            }
            "name" -> {
                d.put("name", value)
                fieldObj(d, "name")?.put("value", value)?.put("edited", true)
            }
            else -> {
                val f = fieldObj(d, key) ?: return false
                f.put("value", value)
                f.put("edited", true)
            }
        }
        d.remove("error")
        NovaStore.saveNow()
        return true
    }

    /** REPEAT chips (reminder): Once / Every day / Weekdays /
     *  Every week — composed from the current schedule's time
     *  of day so flipping REPEAT keeps hh:mm, and WHEN edits
     *  keep REPEAT (applyWhen re-derives the label). No Monthly
     *  chip exists: NovaCronMath has no MONTHLY frequency. */
    private fun applyRepeat(d: JSONObject, label: String): Boolean {
        val now = System.currentTimeMillis()
        val cur = d.optJSONObject("schedule") ?: return false
        var hh = 9; var mm = 0; var weekday = -1
        when (cur.optString("kind")) {
            "once" -> {
                val c = Calendar.getInstance()
                c.timeInMillis = cur.optLong("fireAt", now)
                hh = c.get(Calendar.HOUR_OF_DAY); mm = c.get(Calendar.MINUTE)
                weekday = c.get(Calendar.DAY_OF_WEEK)
            }
            "recur" -> {
                hh = cur.optInt("hh", 9); mm = cur.optInt("mm", 0)
                val c = Calendar.getInstance()
                c.timeInMillis = cur.optLong("anchorDay", now)
                weekday = c.get(Calendar.DAY_OF_WEEK)
            }
            else -> return false
        }
        val state = JSONObject().put("hh", hh).put("mm", mm).put("nowMs", now)
        when (label) {
            "Once" -> {
                state.put("kind", "once")
                val todayAt = Calendar.getInstance()
                todayAt.set(Calendar.HOUR_OF_DAY, hh); todayAt.set(Calendar.MINUTE, mm)
                todayAt.set(Calendar.SECOND, 0); todayAt.set(Calendar.MILLISECOND, 0)
                state.put("dayOffset", if (todayAt.timeInMillis > now) 0 else 1)
            }
            "Every day" -> state.put("kind", "daily")
            "Weekdays" -> state.put("kind", "weekdays")
            "Every week" -> {
                state.put("kind", "weekly")
                if (weekday > 0) state.put("weekday", weekday)
            }
            else -> return false
        }
        val composed = NovaJobCardParse.composeSchedule(state)
        if (!composed.optBoolean("ok")) return false
        return applyWhen(d, composed.getJSONObject("schedule"))
    }

    /** The WHEN editor's write path (also REPEAT's): the
     *  schedule object is replaced whole, its display text is
     *  regenerated by NovaCronMath.describe — scheduleText is
     *  never hand-edited — and a reminder's REPEAT label is
     *  re-derived from the new schedule. */
    fun applyWhen(cardId: String, schedule: JSONObject): Boolean {
        val d = draft(cardId) ?: return false
        if (d.optString("state") != "draft") return false
        return applyWhen(d, schedule)
    }

    private fun applyWhen(d: JSONObject, schedule: JSONObject): Boolean {
        d.put("schedule", schedule)
        d.put("scheduleText", NovaCronMath.describe(schedule))
        fieldObj(d, "when")?.put("value", NovaCronMath.describe(schedule))?.put("edited", true)
        if (d.optString("type") == "reminder") {
            fieldObj(d, "repeat")?.put("value", NovaJobCardParse.repeatLabel(schedule))
        }
        d.remove("error")
        NovaStore.saveNow()
        return true
    }

    /**
     * Set: validate, then ONE NovaCron.createJob call — the
     * cron door's own arming path (createJob stores, saves,
     * arms, journals; this piece adds no arming code of its
     * own) — then the guard hook per the pure decision
     * (create-only, §1.5). Returns the confirmation text on
     * success, or the refusal reason with NOTHING armed.
     * Idempotent: an already-armed draft refuses a second Set.
     */
    fun armDraft(ctx: Context, cardId: String): String {
        val d = draft(cardId) ?: run {
            // vc88 Change 21: a gone draft waits on no one.
            NovaPendingCards.clear(cardId)
            return "That card's draft is gone — ask me again in words."
        }
        if (d.optString("state") == "armed") {
            NovaPendingCards.clear(cardId)
            return "That card is already set — it won't arm twice."
        }
        if (d.optString("state") != "draft") {
            NovaPendingCards.clear(cardId)
            return "That card is closed — ask me again in words."
        }
        val problem = NovaJobCardParse.validateDraft(d, System.currentTimeMillis())
        if (problem != null) {
            d.put("error", problem)
            NovaStore.saveNow()
            return problem
        }
        val job = NovaCron.createJob(ctx,
            d.optString("name"), NovaJobCardParse.composeTask(d),
            NovaCronMath.describe(d.optJSONObject("schedule") ?: JSONObject()),
            d.optJSONObject("schedule") ?: JSONObject(),
            d.optString("chatId"))
        if (d.optBoolean("guard")) {
            val decision = NovaJobCardParse.decideGuardAction(NovaCron.hooks(), true)
            if (decision == "CREATE") {
                NovaCron.createHook(NovaJobCardParse.hookSpec(), "job card: " + d.optString("name"))
            }
        }
        d.put("state", "armed")
        // vc88 Change 21: an armed card is set — it no longer
        // waits on him, so it leaves the pending registry. (A
        // validation refusal above returns earlier and keeps
        // the draft registered: it still awaits his fix.)
        NovaPendingCards.clear(cardId)
        d.put("jobId", job.optString("id"))
        d.put("armedTs", System.currentTimeMillis())
        d.remove("error")
        NovaStore.saveNow()
        val name = job.optString("name")
        val next = job.optLong("nextRunTs", 0)
        val first = if (next > 0) " First run: ${NovaCronMath.formatTime(next)}." else ""
        return "Done — job set: “$name” (${job.optString("scheduleText")}).$first ${NovaCronDoor.armNote(job)} " +
            "Say “what jobs do you have” any time, or “pause $name”."
    }

    /** Change in words (§4.6): the draft closes and the chat
     *  gets exactly one card-door bypass, so his next
     *  create-shaped message reaches the cron door directly. */
    fun closeForWords(cardId: String): Boolean {
        val d = draft(cardId) ?: return false
        if (d.optString("state") != "draft") return false
        // vc88 Change 21: a words-closed card no longer waits.
        NovaPendingCards.clear(cardId)
        d.put("state", "words")
        d.put("bypassUsed", false)
        NovaStore.saveNow()
        return true
    }

    /** The §5.5 wiring's bypass check: consumes the chat's one
     *  live words bypass, if any (the flag also dies with the
     *  message that consumes it, create-shaped or not — §4.6). */
    fun consumeWordsBypass(chatId: String): Boolean {
        val used = NovaJobCardParse.consumeWordsBypassPure(registry(), chatId)
        if (used) NovaStore.saveNow()
        return used
    }
}
