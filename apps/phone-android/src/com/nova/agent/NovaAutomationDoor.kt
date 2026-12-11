package com.nova.agent

import android.content.Context
import org.json.JSONObject
import java.util.Calendar

/**
 * AUTOMATION ENGINE (restored 2026-11-29): the chat door —
 * NovaCronDoor's counterpart for automations, and the ONE
 * PLACE the owner sees and stops them: "automations" lists
 * every automation with its trigger, its action, whether
 * it stands on, and when it last ran; "stop automation
 * <name>" stands it down in one sentence; creation is the
 * "automate <when>: <what>" grammar of NovaAutomationParse.
 *
 * Deterministic and model-free like the cron door. Called
 * from NovaChat beside the cron door (after it, so the
 * shipped job roads win any tie). Every outcome is a plain
 * sentence back into chat; a refusal is said, never silent.
 */
object NovaAutomationDoor {

    fun tryHandle(ctx: Context?, chatId: String, msg: String): String? {
        return when (val r = NovaAutomationParse.parse(msg)) {
            is NovaAutomationParse.Result.None -> null
            is NovaAutomationParse.Result.Bad -> r.why
            is NovaAutomationParse.Result.ListAsk -> listText()
            is NovaAutomationParse.Result.Named -> named(ctx, r.verb, r.fragment)
            is NovaAutomationParse.Result.Create -> create(ctx, r.spec)
        }
    }

    /** The one place: every automation, its shape, its
     *  state, its last run. Pure but for the store read. */
    fun listText(): String {
        val arr = NovaAutomation.automations()
        if (arr.length() == 0) {
            return "You don't have any automations yet. Say “automate every day at 7:00: notify me check the overnight jobs” and I'll set one."
        }
        val sb = StringBuilder()
        sb.append("Your automations (${arr.length()}):")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            sb.append("\n• “").append(o.optString("name")).append("” — ")
                .append(NovaAutomation.triggerWords(o)).append(" → ").append(NovaAutomation.actionWords(o))
                .append(if (o.optBoolean("enabled", true)) " — ON" else " — OFF")
            val last = o.optLong("lastRunTs", 0L)
            if (last > 0L) {
                sb.append(" — last ran ").append(NovaCronMath.formatTime(last))
                    .append(" (").append(o.optString("lastOutcome")).append(")")
            } else {
                sb.append(" — hasn't run yet")
            }
        }
        sb.append("\nSay “stop automation <name>” to stand one down, “start automation <name>” to bring it back, “delete automation <name>” to remove it. Every run is in the journal.")
        return sb.toString()
    }

    private fun named(ctx: Context?, verb: String, fragment: String): String {
        val spec = NovaAutomation.findByFragment(fragment)
            ?: return "I don't see an automation matching “$fragment”. Say “automations” for the list."
        val name = spec.optString("name")
        return when (verb) {
            "stop" -> {
                NovaAutomation.setEnabled(spec.optString("id"), false)
                if (ctx != null) NovaAutomation.armNext(ctx)
                "Stopped “$name” — it's off. Its runs stay in the journal, and “start automation $name” brings it back."
            }
            "start" -> {
                NovaAutomation.setEnabled(spec.optString("id"), true)
                if (ctx != null) NovaAutomation.armNext(ctx)
                "Started “$name” — it's on: ${NovaAutomation.triggerWords(spec)} → ${NovaAutomation.actionWords(spec)}."
            }
            else -> {
                NovaAutomation.deleteAutomation(spec.optString("id"))
                if (ctx != null) NovaAutomation.armNext(ctx)
                "Deleted “$name”. Its past runs stay in the journal."
            }
        }
    }

    private fun create(ctx: Context?, spec: JSONObject): String {
        // A once-at trigger leaves the parser with a minute
        // of day; the absolute instant is stamped here from
        // the calendar: today at that minute if it is still
        // ahead, tomorrow otherwise.
        val trigger = spec.optJSONObject("trigger")
        if (trigger != null && trigger.optString("kind") == NovaAutomation.T_TIME &&
            trigger.optString("mode") == NovaAutomation.M_AT && !trigger.optBoolean("daily")
        ) {
            val now = System.currentTimeMillis()
            val cal = Calendar.getInstance()
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            var atMs = cal.timeInMillis + trigger.optInt("minuteOfDay", 0) * 60_000L
            if (atMs <= now) atMs += 24L * 60L * 60L * 1000L
            trigger.put("atMs", atMs)
        }
        NovaAutomation.createAutomation(spec)?.let { return it }
        if (ctx != null) NovaAutomation.armNext(ctx)
        val name = spec.optString("name")
        return "Set: “$name” — ${NovaAutomation.triggerWords(spec)} → ${NovaAutomation.actionWords(spec)}. Say “automations” to see it, “stop automation $name” to stand it down."
    }
}
