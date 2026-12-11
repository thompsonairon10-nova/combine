package com.nova.agent

import android.content.Context
import org.json.JSONObject

/**
 * vc76 (SCHEDULER build): the chat door for scheduled tasks and
 * hooks — plain words in, plain words out. Routes (all
 * deterministic, model-free, so they work on any brain):
 *
 *   "every morning at 7, check my email and tell me what matters"
 *   "every 30 minutes …", "cron 0 7 * * * …", "tomorrow at 9pm …"
 *   "what jobs do you have" / "list my scheduled jobs"
 *   "pause <job>" / "resume <job>" / "delete <job>" / "run <job> now"
 *   "approve <job>" / "don't approve <job>" (a held run)
 *   "if a job fails, tell me right away" (a hook)
 *   "never send anything after 10pm — hold it" (a guard hook)
 *   "what hooks do you have" / "delete hook <hook>"
 *
 * A reminder-shaped request WITHOUT work ("remind me to call mom
 * at 5") is NOT claimed here — it falls through to the reminder
 * route untouched (vc74's reminders are vc74's; a request naming
 * BOTH a schedule and work to do is a job, and says so). Parsing
 * is NovaCronParse's; when it cannot read a request it says why —
 * the door repeats that reason instead of guessing. Job creation
 * is journalled and logged by the core; this door only talks.
 */
object NovaCronDoor {

    /** Try to handle [msg] as a scheduler/hooks request. Returns
     *  the reply text, or null when this is not the door's business. */
    fun tryHandle(ctx: Context, chatId: String, msg: String): String? {
        val raw = msg.trim()
        if (raw.isEmpty()) return null
        val t = raw.lowercase()

        // --- approvals of held runs (most specific first) ---
        if (t.startsWith("approve ") || t.startsWith("run the job ")) {
            val name = raw.removePrefix("approve ").removePrefix("Approve ")
                .removePrefix("run the job ").removePrefix("Run the job ").trim()
            return approveNamed(ctx, chatId, name)
        }
        if (t.startsWith("don't approve ") || t.startsWith("dont approve ") || t.startsWith("reject ")) {
            val name = raw.removePrefix("don't approve ").removePrefix("dont approve ")
                .removePrefix("reject ").removePrefix("Don't approve ").trim()
            return rejectNamed(ctx, name)
        }

        // --- hook listing / deletion ---
        if (t.contains("hook") && (t.contains("what") || t.contains("list") || t.contains("show") || t.contains("do you have"))) {
            return listHooks()
        }
        if (t.startsWith("delete hook") || t.startsWith("remove hook")) {
            val name = raw.substringAfter("hook").trim()
            return deleteHookNamed(name)
        }

        // --- hook creation (before job creation: "if a job fails…"
        //     contains job words) ---
        if (looksLikeHook(t)) {
            val parsed = NovaCronParse.parseHookRequest(raw)
            if (parsed.optBoolean("ok")) {
                    return createHookFrom(raw, parsed)
            }
            // An event was read but no action: ask which, don't guess.
            if (parsed.has("event")) {
                return "I read the event — ${eventWords(parsed.optString("event"))} — but not what to do. Say “…tell me right away” and I'll alert you, or “…log it” and I'll write it to my journal."
            }
            return null
        }

        // --- job listing ---
        if (isJobListAsk(t)) return listJobs()

        // --- run a job now ---
        if (t.startsWith("run ") && (t.contains(" now") || t.startsWith("run job"))) {
            val name = raw.removePrefix("run ").removePrefix("Run ")
                .removeSuffix(" now").removeSuffix(" Now").trim()
            return runNamedNow(ctx, chatId, name)
        }

        // --- pause / resume / delete a job ---
        if (t.startsWith("pause ") || (t.startsWith("stop ") && t.contains("job"))) {
            val name = raw.removePrefix("pause ").removePrefix("Pause ")
                .removePrefix("stop ").removePrefix("Stop ").trim()
            return setEnabledNamed(ctx, name, false)
        }
        if (t.startsWith("resume ") || t.startsWith("unpause ") || t.startsWith("restart ")) {
            val name = raw.removePrefix("resume ").removePrefix("Resume ")
                .removePrefix("unpause ").removePrefix("restart ").trim()
            return setEnabledNamed(ctx, name, true)
        }
        if ((t.startsWith("delete ") || t.startsWith("remove ") || t.startsWith("cancel ")) &&
            (t.contains("job") || findJob(raw.substringAfter(" ").trim()) != null)) {
            val name = raw.substringAfter(" ").trim()
            return deleteNamed(ctx, name)
        }

        // --- job creation ---
        if (looksLikeJobCreate(t)) {
            val parsed = NovaCronParse.parseJobRequest(raw, System.currentTimeMillis())
            if (!parsed.optBoolean("ok")) {
                return "I couldn't set that job up: ${parsed.optString("reason", "I couldn't read it")}. Nothing was scheduled — try it with the time and the work spelled out, like “every day at 7am, check my email”."
            }
            return createJobFrom(ctx, chatId, parsed)
        }
        return null
    }

    // ---------- shapes ----------

    private fun looksLikeHook(t: String): Boolean {
        if (t.startsWith("if ") || t.startsWith("whenever ") || t.startsWith("when a job") ||
            t.startsWith("when any job") || t.startsWith("when an error")) return true
        if (t.contains("never") && (t.contains("after") || t.contains("before")) &&
            (t.contains("hold") || t.contains("stop") || t.contains("run") || t.contains("send"))) return true
        if (t.contains("tell me") && (t.contains("job fails") || t.contains("job finishes") ||
            t.contains("job starts") || t.contains("error"))) return true
        if ((t.contains("ask me") || t.contains("check with me")) && t.contains("before")) return true
        return false
    }

    private fun isJobListAsk(t: String): Boolean {
        if (!t.contains("job") && !t.contains("scheduled") && !t.contains("schedule")) return false
        return t.contains("what") || t.contains("list") || t.contains("show") ||
            t.contains("do you have") || t.contains("which") || t.contains("my jobs") ||
            t.contains("scheduled tasks") || t == "jobs"
    }

    private fun looksLikeJobCreate(t: String): Boolean {
        // The explicit cron form is unambiguous.
        if (t.startsWith("cron ")) return true
        if (t.startsWith("schedule ") || t.startsWith("set up a job") || t.startsWith("create a job") ||
            t.startsWith("add a job")) return true
        val recurring = t.startsWith("every ") || t.contains(" every day") || t.contains(" every morning") ||
            t.contains(" every evening") || t.contains(" every night") || t.contains(" every weekday") ||
            t.contains(" every monday") || t.contains(" every tuesday") || t.contains(" every wednesday") ||
            t.contains(" every thursday") || t.contains(" every friday") || t.contains(" every saturday") ||
            t.contains(" every sunday") || t.contains("daily") || t.contains("hourly")
        if (recurring) {
            // "every day, remind me to X" with no work verb is a
            // reminder — leave it to the reminder route.
            val workVerbs = listOf("check", "read", "tell", "send", "summar", "look", "fetch",
                "get", "find", "post", "backup", "report", "scan", "monitor", "review", "write", "make")
            return workVerbs.any { t.contains(it) }
        }
        if (t.startsWith("run ") && (t.contains(" tomorrow") || t.contains(" tonight") ||
            t.contains(" in ") || t.contains(" at "))) return true
        return false
    }

    // ---------- matching ----------

    /** Find a job by a name fragment in the owner's words. */
    private fun findJob(fragment: String): JSONObject? {
        var q = fragment.trim()
        if (q.isBlank()) return null
        q = q.removePrefix("the job ").removePrefix("The job ")
            .removePrefix("the ").removePrefix("The ")
            .removePrefix("job ").removePrefix("Job ").trim()
        if (q.isBlank()) return null
        val idx = NovaCronParse.findJobIndex(q, NovaCron.jobNames())
        if (idx < 0) return null
        return NovaCron.jobs().optJSONObject(idx)
    }

    // ---------- actions ----------

    /**
     * vc87 piece 12 (§4.5): the arm-honesty sentence for a
     * freshly created job — the three-way exact / inexact /
     * failed wording, extracted from createJobFrom so the
     * words path and the job-card path can never diverge in
     * what they promise. Wording unchanged.
     */
    fun armNote(job: JSONObject): String = when (job.optString("alarm")) {
        "exact" -> "It will fire on time (exact alarm set)."
        "inexact" -> "It is armed, but Android may land it a few minutes late in Doze — if it ever can't run, I'll say so, not fake it."
        "failed" -> "⚠ Android refused the alarm registration, so it is NOT armed — it is on the list, and I'll retry the arm when you open me, but I won't claim it will fire until it is armed."
        else -> "It has no future run to arm."
    }

    private fun createJobFrom(ctx: Context, chatId: String, parsed: JSONObject): String {
        // LD-3: snapshot-in-the-call at the door (scheduled
        // state never passes tool dispatch).
        val ld3 = NovaAudit.guardDoor(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, "cron-job-create")
        if (ld3 is NovaAudit.GuardOutcome.Refused) return ld3.resultText
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        val job = NovaCron.createJob(ctx,
            parsed.optString("name"), parsed.optString("task"),
            parsed.optString("scheduleText"), parsed.optJSONObject("schedule") ?: JSONObject(), chatId)
        if (ld3Run != null) NovaAudit.settleDoor(ld3Run, "cron-job-create", "delete the created job and cancel its alarm")
        val name = job.optString("name")
        val armText = armNote(job)
        val next = job.optLong("nextRunTs", 0)
        val nextNote = if (next > 0) " First run: ${NovaCronMath.formatTime(next)}." else ""
        return "Done — job set: “$name” (${job.optString("scheduleText")}). The work: ${job.optString("task")}.$nextNote $armText\nSay “what jobs do you have” any time to see the list, or “pause $name” / “delete $name”."
    }

    private fun createHookFrom(raw: String, parsed: JSONObject): String {
        val ld3 = NovaAudit.guardDoor(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, "cron-hook-create")
        if (ld3 is NovaAudit.GuardOutcome.Refused) return ld3.resultText
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        val hook = NovaCron.createHook(parsed, raw)
        if (ld3Run != null) NovaAudit.settleDoor(ld3Run, "cron-hook-create", "delete the created hook")
        val name = hook.optString("name")
        val effect = when (hook.optString("action")) {
            "ALERT" -> "I'll tell you right away when it happens."
            "LOG" -> "I'll write it to my journal when it happens."
            "GUARD_HOLD" -> "Anything due in that window waits until the window ends — nothing runs or sends in it."
            "GUARD_STOP" -> "Anything due in that window does not run at all — it is stopped and reported."
            "GUARD_APPROVE" -> "Jobs wait for your OK before they run."
            else -> ""
        }
        return "Hook set: “$name”. $effect Your approval settings still come first — a hook can only add a hold or a stop, never loosen them.\nSay “what hooks do you have” to see them, or “delete hook $name”."
    }

    private fun eventWords(event: String): String = when (event) {
        "job_failed" -> "a job fails"
        "job_finished" -> "a job finishes"
        "job_started" -> "a job starts"
        // vc88 audit fix (Change 4a): the old wording "an
        // error happens" overpromised — any_error hooks fire
        // on JOB failures only (NovaCronGuard.hooksFor aliases
        // them to job_failed); a non-job error never fires
        // one. The copy now says what the hook actually does.
        "any_error" -> "a job fails"
        else -> event
    }

    private fun listJobs(): String {
        val arr = NovaCron.jobs()
        val sb = StringBuilder()
        if (arr.length() == 0) {
            sb.append("You have no scheduled jobs right now. Tell me one in plain words — “every morning at 7, check my email and tell me what matters” — and I'll run it on schedule.")
        } else {
            sb.append("Your scheduled jobs:\n")
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val on = j.optBoolean("enabled", true)
                val status = j.optString("lastStatus", "scheduled")
                val next = j.optLong("nextRunTs", 0)
                sb.append("• “${j.optString("name")}” — ${j.optString("scheduleText")}")
                sb.append(if (on) "" else " (paused)")
                if (on && next > 0) sb.append(" · next ${NovaCronMath.formatTime(next)}")
                if (status != "scheduled" && status != "done") sb.append(" · last: $status")
                val missed = j.optInt("missedCount", 0)
                if (missed > 0) sb.append(" · missed $missed")
                val alarm = j.optString("alarm", "")
                if (alarm == "failed") sb.append(" · ⚠ alarm not armed")
                sb.append("\n  Work: ${j.optString("task")}\n")
            }
            sb.append("Say “pause <name>”, “resume <name>”, “run <name> now” or “delete <name>” to change one.")
        }
        // vc88 audit completion (Change 4a §5 + the owner's
        // 2026-11-18 13:53 EST order): cron is the scheduling
        // record he asked this list to read — but two other
        // clock-bound records exist in the app (armed skill
        // blueprints and open reminders), and an answer that
        // hid them would not be the whole truth about what is
        // set. They are listed as their own sections, named as
        // what they are — never folded into the job list.
        val extras = StringBuilder()
        // vc92 Lane K (audit E-5; owner Fix 10, 2026-11-19
        // 00:18 EST — every failure told exactly): the two
        // store reads below used to swallow their exceptions
        // in an empty catch, so a failed read made
        // armed blueprints / open reminders silently vanish
        // and the partial list was presented as complete.
        // Now each failure is journalled (kind/stage naming
        // the read + the error itself) and collected, and the
        // answer states plainly that it could not be fully
        // read and why — a partial list is never dressed as
        // the whole truth.
        val readFailures = mutableListOf<String>()
        try {
            val bps = NovaStore.store().optJSONArray("blueprints")
            if (bps != null) {
                for (i in 0 until bps.length()) {
                    val bp = bps.optJSONObject(i) ?: continue
                    if (bp.optString("state") != "armed") continue
                    val next = bp.optLong("nextRun", 0)
                    extras.append("\n• Blueprint “${bp.optString("id")}” — ${bp.optString("schedule")}")
                    if (next > 0) extras.append(" · next ${NovaCronMath.formatTime(next)}")
                }
            }
        } catch (e: Exception) {
            val failure = clockReadFailureText("armed blueprints", e)
            NovaJournal.write(
                "cron", "clock-blueprints-read",
                "What's-on-the-clock list: $failure — that section is missing from the answer, and the answer says so."
            )
            readFailures.add(failure)
        }
        try {
            val rems = NovaStore.store().optJSONArray("reminders")
            if (rems != null) {
                for (i in 0 until rems.length()) {
                    val r = rems.optJSONObject(i) ?: continue
                    // vc88 Change 6: calendar ping records live
                    // in reminders[] since the merge — they were
                    // never part of this list before it, and
                    // stay out of it (their own door tells him).
                    if (r.optString("id").startsWith("cal-")) continue
                    val st = r.optString("status", "")
                    if (st == "cancelled" || st == "done" || st == "fired" || st == "delivered") continue
                    val fireAt = r.optLong("fireAt", 0)
                    extras.append("\n• Reminder: ${r.optString("text")}")
                    if (fireAt > 0) extras.append(" — ${NovaCronMath.formatTime(fireAt)}")
                }
            }
        } catch (e: Exception) {
            val failure = clockReadFailureText("open reminders", e)
            NovaJournal.write(
                "cron", "clock-reminders-read",
                "What's-on-the-clock list: $failure — that section is missing from the answer, and the answer says so."
            )
            readFailures.add(failure)
        }
        if (extras.isNotEmpty()) {
            sb.append("\n\nAlso on the clock (not cron jobs):").append(extras)
            sb.append("\nSay “my reminders” for reminders, and ask about the skill shelf for blueprints.")
        }
        if (readFailures.isNotEmpty()) {
            sb.append("\n\nI could not read everything on the clock: ${readFailures.joinToString("; ")}. The list above is only what I could read — entries from the section(s) named may be missing from it, so it is not the whole picture.")
        }
        return sb.toString().trim()
    }

    /**
     * vc92 Lane K (audit E-5): one clock-section read failure,
     * told exactly — the section that failed and the error
     * itself (class + message, never a bare "null" for a
     * messageless throw). Pure, so the host fixture proves
     * the wording without a store. The same text is
     * journalled at the catch site and carried in the answer.
     */
    fun clockReadFailureText(section: String, e: Throwable): String {
        val msg = e.message?.takeIf { it.isNotBlank() }
        val named = if (msg != null) "${e.javaClass.simpleName}: $msg" else e.javaClass.simpleName
        return "the $section read failed ($named)"
    }

    private fun listHooks(): String {
        val arr = NovaCron.hooks()
        if (arr.length() == 0) return "You have no hooks set. A hook is a tripwire: “if a job fails, tell me right away”, or “never run anything after 10pm — hold it for me”."
        val sb = StringBuilder("Your hooks:\n")
        for (i in 0 until arr.length()) {
            val h = arr.optJSONObject(i) ?: continue
            sb.append("• “${h.optString("name")}”")
            if (!h.optBoolean("enabled", true)) sb.append(" (off)")
            val raw = h.optString("raw", "")
            if (raw.isNotBlank()) sb.append(" — you set it as: “$raw”")
            sb.append("\n")
        }
        sb.append("Say “delete hook <name>” to remove one.")
        return sb.toString().trim()
    }

    private fun setEnabledNamed(ctx: Context, name: String, enabled: Boolean): String {
        val job = findJob(name) ?: return "I don't see a job matching “$name”. Say “what jobs do you have” for the list."
        val jn = job.optString("name")
        val ld3 = NovaAudit.guardDoor(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, if (enabled) "cron-job-resume" else "cron-job-pause")
        if (ld3 is NovaAudit.GuardOutcome.Refused) return ld3.resultText
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        NovaCron.setJobEnabled(ctx, job, enabled)
        if (ld3Run != null) NovaAudit.settleDoor(ld3Run, if (enabled) "cron-job-resume" else "cron-job-pause", "restore the prior enabled state and next-run time from the snapshot's store copy")
        return if (enabled) {
            val next = job.optLong("nextRunTs", 0)
            // vc88 audit fix (Change 4a): a resume re-arms —
            // the reply carries the arm state like create
            // does, so a failed re-arm is never silent in chat.
            "“$jn” is running again${if (next > 0) " — next run ${NovaCronMath.formatTime(next)}" else ""}. ${armNote(job)}"
        } else "“$jn” is paused. It won't run until you say “resume $jn”."
    }

    private fun deleteNamed(ctx: Context, name: String): String {
        val job = findJob(name) ?: return "I don't see a job matching “$name”. Say “what jobs do you have” for the list."
        val jn = job.optString("name")
        val ld3 = NovaAudit.guardDoor(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, "cron-job-delete")
        if (ld3 is NovaAudit.GuardOutcome.Refused) return ld3.resultText
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        NovaCron.deleteJob(ctx, job)
        if (ld3Run != null) NovaAudit.settleDoor(ld3Run, "cron-job-delete", "restore the deleted job's prior body from the snapshot's store copy and re-arm it")
        return "Deleted “$jn” — its alarm is cancelled and it is off the list."
    }

    private fun deleteHookNamed(name: String): String {
        if (name.isBlank()) return "Which hook? Say “what hooks do you have” for the list."
        val arr = NovaCron.hooks()
        val names = Array(arr.length()) { arr.optJSONObject(it)?.optString("name") ?: "" }
        val idx = NovaCronParse.findJobIndex(name, names)
        if (idx < 0) return "I don't see a hook matching “$name”. Say “what hooks do you have” for the list."
        val hook = arr.optJSONObject(idx) ?: return "I don't see a hook matching “$name”."
        val hn = hook.optString("name")
        val ld3 = NovaAudit.guardDoor(try { NovaStore.currentFile()?.parentFile } catch (e: Exception) { null }, "cron-hook-delete")
        if (ld3 is NovaAudit.GuardOutcome.Refused) return ld3.resultText
        val ld3Run = (ld3 as? NovaAudit.GuardOutcome.Guarded)?.run
        NovaCron.deleteHook(hook)
        if (ld3Run != null) NovaAudit.settleDoor(ld3Run, "cron-hook-delete", "restore the deleted hook's prior body from the snapshot's store copy")
        return "Deleted the hook “$hn”."
    }

    private fun runNamedNow(ctx: Context, chatId: String, name: String): String {
        val job = findJob(name) ?: return "I don't see a job matching “$name”. Say “what jobs do you have” for the list."
        val jn = job.optString("name")
        val now = System.currentTimeMillis()
        val g = NovaCron.guardCheck(now, forDelivery = false)
        when (g.kind) {
            NovaCron.GuardKind.STOP -> return "“$jn” can't run now — your hook “${g.hookName}” stops jobs at this hour. It stays on its schedule."
            NovaCron.GuardKind.HOLD_UNTIL -> return "“$jn” is held by your hook “${g.hookName}” until ${NovaCronMath.formatTime(g.untilMs)} — I won't run it inside the window you set."
            NovaCron.GuardKind.NEED_APPROVAL -> {
                job.put("lastStatus", "awaiting-approval")
                NovaStore.saveNow()
                NovaCron.queuePending("✋ “$jn” is waiting for your OK — say “approve $jn” and I run it.")
                return "“$jn” needs your OK first (your hook “${g.hookName}”). Say “approve $jn” and I run it."
            }
            NovaCron.GuardKind.ALLOW -> { }
        }
        job.put("lastStatus", "running")
        job.put("deliverChatId", chatId)
        NovaStore.saveNow()
        NovaCron.fireEvent(ctx, "job_started", jn, "Started by hand at ${NovaCronMath.formatTime(now)}.")
        val handed = NovaWorkService.startCronJob(ctx, job.optString("id"))
        if (!handed) {
            job.put("lastStatus", "start-refused")
            NovaStore.saveNow()
            return "Android refused the background start, so “$jn” did not run. That's on the record as start-refused — not hidden."
        }
        return "Running “$jn” now — the result lands here when it's done."
    }

    private fun approveNamed(ctx: Context, chatId: String, name: String): String {
        val job = findJob(name)
            ?: return "I don't see a job matching “$name” waiting. Say “what jobs do you have” for the list."
        val jn = job.optString("name")
        if (job.optString("lastStatus") != "awaiting-approval") {
            return "“$jn” isn't waiting for approval right now (last status: ${job.optString("lastStatus", "scheduled")})."
        }
        // His word IS the approval — but his own stop-window still wins.
        val now = System.currentTimeMillis()
        val g = NovaCron.guardCheck(now, forDelivery = false)
        if (g.kind == NovaCron.GuardKind.STOP) {
            return "Even approved, “$jn” can't run now — your hook “${g.hookName}” stops jobs at this hour. It stays waiting."
        }
        // vc88 audit fix (Change 4a): the HOLD verdict was
        // checked by runNamedNow but NOT here — an approval
        // given inside a quiet-hours hold window ran the job
        // inside the very window the hook exists to protect.
        // The hold wins here too, exactly as it does there;
        // the job stays awaiting-approval and his approval
        // can be given again once the window lifts.
        if (g.kind == NovaCron.GuardKind.HOLD_UNTIL) {
            return "Approved — but your hook “${g.hookName}” holds jobs until ${NovaCronMath.formatTime(g.untilMs)}, so “$jn” still won't run inside that window. It stays waiting; say “approve $jn” again after ${NovaCronMath.formatTime(g.untilMs)} and it runs."
        }
        job.put("lastStatus", "running")
        job.put("deliverChatId", chatId)
        NovaStore.saveNow()
        NovaCron.fireEvent(ctx, "job_started", jn, "Approved and started at ${NovaCronMath.formatTime(now)}.")
        val handed = NovaWorkService.startCronJob(ctx, job.optString("id"))
        if (!handed) {
            job.put("lastStatus", "start-refused")
            NovaStore.saveNow()
            return "Android refused the background start, so “$jn” did not run even approved. Recorded as start-refused."
        }
        return "Approved — running “$jn” now. The result lands here."
    }

    private fun rejectNamed(ctx: Context, name: String): String {
        val job = findJob(name) ?: return "I don't see a job matching “$name”."
        val jn = job.optString("name")
        val next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), System.currentTimeMillis())
        job.put("lastStatus", "skipped-by-owner")
        job.put("nextRunTs", next)
        NovaStore.saveNow()
        if (next > 0) NovaCron.armJob(ctx, job)
        // vc88 audit fix (Change 4a): same arm-honesty as
        // resume — the re-arm's state is spoken, not silent.
        return "OK — “$jn” won't run this time. Its next scheduled run stands${if (next > 0) " (${NovaCronMath.formatTime(next)})" else ""}.${if (next > 0) " ${armNote(job)}" else ""}"
    }
}
