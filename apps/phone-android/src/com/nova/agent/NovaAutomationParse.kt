package com.nova.agent

import org.json.JSONObject
import java.util.Locale

/**
 * AUTOMATION ENGINE (restored 2026-11-29): the pure parser
 * for the automation chat door — NovaCronParse's counterpart
 * for automations. Grammar, deliberately small and honest:
 *
 *   automate <when>: <what>
 *   automate <when> then <what>
 *
 * <when>:  every <N> minutes | every <N> hours |
 *          every day at <time> | daily at <time> |
 *          at <time> (once) |
 *          when a job fails | when a job finishes |
 *          when job <name> fails | when job <name> finishes |
 *          when she checks in | when you check in |
 *          when a message mentions <word> | when I say <word>
 * <what>:  notify me <text> | notify <text> |
 *          note <text> | put in chat <text> | say in chat <text> |
 *          run job <name> | run the job <name> |
 *          log <text> |
 *          message <person>: <text>   (a PROPOSAL — never a send)
 *
 * Plus the management forms: the list asks, and
 * stop/start/delete automation <name>. Anything else is
 * None (the door does not claim the message); a claimed
 * "automate …" that does not parse is Bad with the reason,
 * so the owner hears why instead of silence.
 *
 * Pure: org.json + java.util only, fixture-pinned. The one
 * thing the parser cannot compute is a once-at absolute
 * instant — it returns the minute of day and the door glue
 * stamps atMs from the calendar.
 */
object NovaAutomationParse {

    sealed class Result {
        data class Create(val spec: JSONObject) : Result()
        data class Named(val verb: String, val fragment: String) : Result()
        object ListAsk : Result()
        data class Bad(val why: String) : Result()
        object None : Result()
    }

    private fun lower(s: String): String = s.trim().lowercase(Locale.US)

    /** "7", "7:00", "7am", "7:30 pm", "19:00" → minute of
     *  day, or -1 when the text is not a clock. */
    fun parseClock(text: String): Int {
        val t = text.trim().lowercase(Locale.US).replace(" ", "")
        val m = Regex("^(\\d{1,2})(?::(\\d{2}))?(am|pm)?$").matchEntire(t) ?: return -1
        var h = m.groupValues[1].toInt()
        val min = if (m.groupValues[2].isEmpty()) 0 else m.groupValues[2].toInt()
        val ap = m.groupValues[3]
        if (min !in 0..59) return -1
        if (ap.isNotEmpty()) {
            if (h !in 1..12) return -1
            if (ap == "pm" && h != 12) h += 12
            if (ap == "am" && h == 12) h = 0
        } else if (h !in 0..23) {
            return -1
        }
        return h * 60 + min
    }

    fun parse(raw: String): Result {
        val t = raw.trim()
        val l = lower(t)
        if (l.isEmpty()) return Result.None

        // ---- the list (the one place he sees them all) ----
        if (l == "automations" || l == "my automations" || l == "list automations" ||
            l == "show automations" || l == "show my automations" ||
            l == "what automations do you have" || l == "what automations are on" ||
            l.startsWith("what automations")
        ) {
            return Result.ListAsk
        }

        // ---- stop / start / delete by name fragment ----
        val named = Regex("^(stop|pause|start|resume|delete|remove|turn off|turn on) (?:the )?automation (.+)$").matchEntire(l)
        if (named != null) {
            val verb = when (named.groupValues[1]) {
                "stop", "pause", "turn off" -> "stop"
                "start", "resume", "turn on" -> "start"
                else -> "delete"
            }
            // The fragment is matched against names, which
            // carry the owner's own casing — match on the
            // lowercased name (findByFragment lowercases too).
            return Result.Named(verb, named.groupValues[2].trim())
        }

        // ---- creation ----
        if (!l.startsWith("automate ")) return Result.None
        val rest = t.substring("automate ".length).trim()
        val restLower = lower(rest)
        // The split colon is ": " — a bare ':' also lives
        // inside clock times ("7:00"), and that colon is
        // always followed by a digit, never a space.
        val colon = rest.indexOf(": ")
        val thenAt = restLower.indexOf(" then ")
        val splitAt: Int
        val splitLen: Int
        when {
            thenAt >= 0 && (colon < 0 || thenAt < colon) -> { splitAt = thenAt; splitLen = " then ".length }
            colon >= 0 -> { splitAt = colon; splitLen = 2 }
            else -> return Result.Bad(
                "I need it as: automate <when>: <what> — for example “automate every day at 7:00: notify me check the overnight jobs”."
            )
        }
        val whenPart = rest.substring(0, splitAt).trim()
        val whatPart = rest.substring(splitAt + splitLen).trim()
        if (whenPart.isEmpty() || whatPart.isEmpty()) {
            return Result.Bad("An automation needs both halves: automate <when>: <what>.")
        }

        val trigger = parseTrigger(whenPart)
            ?: return Result.Bad(
                "I don't know that trigger yet — a time (every 30 minutes / every day at 7:00 / at 7:00), a job finishing or failing, her check-in, or a message mentioning a word."
            )
        val action = parseAction(whatPart)
            ?: return Result.Bad(
                "I don't know that action yet — “notify me …”, “note …”, “run job …”, “log …”, or “message <person>: …” (that last one is a proposal: I never send it myself)."
            )
        val spec = JSONObject()
            .put("trigger", trigger)
            .put("action", action)
            .put("enabled", true)
        spec.put("name", NovaAutomation.derivedName(spec))
        NovaAutomation.validate(spec)?.let { return Result.Bad(it) }
        return Result.Create(spec)
    }

    private fun parseTrigger(whenPart: String): JSONObject? {
        val w = lower(whenPart)
        val trig = JSONObject()

        // every <N> minutes / hours
        Regex("^every (\\d+) (minutes?|hours?)$").matchEntire(w)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            val ms = if (m.groupValues[2].startsWith("hour")) n * 3_600_000L else n * 60_000L
            return trig.put("kind", NovaAutomation.T_TIME)
                .put("mode", NovaAutomation.M_EVERY)
                .put("everyMs", ms)
        }
        // every day at <time> / daily at <time>
        for (prefix in listOf("every day at ", "daily at ", "every morning at ")) {
            if (w.startsWith(prefix)) {
                val minute = parseClock(whenPart.substring(prefix.length))
                if (minute < 0) return null
                return trig.put("kind", NovaAutomation.T_TIME)
                    .put("mode", NovaAutomation.M_AT)
                    .put("minuteOfDay", minute)
                    .put("daily", true)
            }
        }
        // at <time> — once
        if (w.startsWith("at ")) {
            val minute = parseClock(whenPart.substring(3))
            if (minute < 0) return null
            return trig.put("kind", NovaAutomation.T_TIME)
                .put("mode", NovaAutomation.M_AT)
                .put("minuteOfDay", minute)
                .put("daily", false)
        }
        // job outcomes
        if (w.contains("job")) {
            val outcome = when {
                w.contains("fail") -> "failed"
                w.contains("finish") || w.contains("done") || w.contains("succeed") -> "finished"
                else -> return null
            }
            var name = ""
            val wJob = if (w.startsWith("when ")) w.substring(5) else w
            val namedJob = Regex("job (.+?) (fails?|failed|finishes?|finished|done|succeeds?)$").matchEntire(wJob)
            if (namedJob != null) {
                val candidate = namedJob.groupValues[1].trim()
                if (candidate.isNotEmpty() && candidate != "a" && candidate != "any" && candidate != "the") {
                    name = candidate
                }
            }
            return trig.put("kind", NovaAutomation.T_JOB)
                .put("outcome", outcome)
                .put("jobName", name)
        }
        // check-in
        if (w.contains("check") && w.contains("in")) {
            return trig.put("kind", NovaAutomation.T_CHECKIN)
        }
        // message mentioning a word
        for (prefix in listOf("when a message mentions ", "when a message says ", "when i say ", "when a message mentions", "when i say")) {
            if (w.startsWith(prefix.trim())) {
                val word = whenPart.substring(prefix.trim().length).trim().trim('"', '“', '”')
                if (word.isEmpty()) return null
                return trig.put("kind", NovaAutomation.T_MESSAGE)
                    .put("contains", word)
            }
        }
        if (w == "when a message lands" || w == "when a message arrives") {
            return trig.put("kind", NovaAutomation.T_MESSAGE).put("contains", "")
        }
        return null
    }

    private fun parseAction(whatPart: String): JSONObject? {
        val w = lower(whatPart)
        val act = JSONObject()
        fun restAfter(prefixLen: Int): String = whatPart.substring(prefixLen).trim()

        if (w.startsWith("notify me ")) return act.put("kind", NovaAutomation.A_NOTIFY).put("text", restAfter("notify me ".length))
        if (w.startsWith("notify ")) return act.put("kind", NovaAutomation.A_NOTIFY).put("text", restAfter("notify ".length))
        if (w.startsWith("put in chat ")) return act.put("kind", NovaAutomation.A_CHAT_NOTE).put("text", restAfter("put in chat ".length))
        if (w.startsWith("say in chat ")) return act.put("kind", NovaAutomation.A_CHAT_NOTE).put("text", restAfter("say in chat ".length))
        if (w.startsWith("note in chat ")) return act.put("kind", NovaAutomation.A_CHAT_NOTE).put("text", restAfter("note in chat ".length))
        if (w.startsWith("note ")) return act.put("kind", NovaAutomation.A_CHAT_NOTE).put("text", restAfter("note ".length))
        if (w.startsWith("run the job ")) return act.put("kind", NovaAutomation.A_RUN_JOB).put("jobName", restAfter("run the job ".length))
        if (w.startsWith("run job ")) return act.put("kind", NovaAutomation.A_RUN_JOB).put("jobName", restAfter("run job ".length))
        if (w.startsWith("log ")) return act.put("kind", NovaAutomation.A_LOG).put("text", restAfter("log ".length))
        if (w.startsWith("message ")) {
            val body = whatPart.substring("message ".length).trim()
            val colon = body.indexOf(':')
            if (colon <= 0) return null
            val person = body.substring(0, colon).trim()
            val text = body.substring(colon + 1).trim()
            if (person.isEmpty() || text.isEmpty()) return null
            return act.put("kind", NovaAutomation.A_PROPOSE).put("person", person).put("text", text)
        }
        return null
    }
}
