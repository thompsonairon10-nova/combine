package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * vc76 (SCHEDULER build): Nova's scheduled-task + hooks core.
 *
 * Jobs live in the store root under "cronJobs", hooks under
 * "cronHooks" — her knowledge, shown in chat when asked (no tab;
 * the calendar precedent). A job: {id, name, task, scheduleText,
 * schedule (NovaCronMath's model), deliverChatId, enabled,
 * createdTs, nextRunTs, lastRunTs, lastStatus, lastResult,
 * missedCount}. A hook: {id, name, event, action, afterHour,
 * beforeHour, enabled, createdTs} — events job_started /
 * job_finished / job_failed / any_error / pre_action; actions
 * LOG / ALERT / GUARD_HOLD / GUARD_APPROVE / GUARD_STOP.
 *
 * Arming is NovaCronReceiver's native leg (AlarmManager, exact
 * when the grant allows, inexact-and-said-so when it does not);
 * this object owns the store truth and the guard decisions. The
 * schedule mathematics is NovaCronMath's alone — this file never
 * computes a run time itself.
 *
 * GUARD LAW: a hook may only ever ADD a hold or a stop. It can
 * never loosen anything: NovaGate's per-capability modes are
 * consulted by the turn a job runs, exactly as for any other
 * turn, and nothing here touches them. His approval rules win
 * over any hook, always.
 */
object NovaCron {

    const val JOBS_KEY = "cronJobs"
    const val HOOKS_KEY = "cronHooks"
    const val MISSED_KEY = "cronMissed"
    const val PENDING_KEY = "cronPending"
    /** LD-5: the STALE-BLOCKED outcome's queue, beside MISSED —
     *  records (JSON lines built by NovaFreshness) of due
     *  actions that did not fire because the data they were
     *  decided from was stale. */
    const val STALE_BLOCKED_KEY = "cronStaleBlocked"

    /** A fire that lands within this of its scheduled time counts
     *  as on time; later than this, the run is reported as late /
     *  missed rather than silently absorbed. */
    const val GRACE_MS = 10 * 60_000L

    /** True while the work service is running a job's own turn:
     *  that turn must not drain the owner's notice queue into the
     *  job's chat (the notices are his, delivered on HIS turns). */
    @Volatile var suppressNoticeDrain: Boolean = false

    // ---------- store access ----------

    fun jobs(): JSONArray = NovaStore.store().optJSONArray(JOBS_KEY) ?: JSONArray().also { NovaStore.store().put(JOBS_KEY, it) }

    fun hooks(): JSONArray = NovaStore.store().optJSONArray(HOOKS_KEY) ?: JSONArray().also { NovaStore.store().put(HOOKS_KEY, it) }

    fun jobById(id: String): JSONObject? {
        val arr = jobs()
        for (i in 0 until arr.length()) {
            val j = arr.optJSONObject(i) ?: continue
            if (j.optString("id") == id) return j
        }
        return null
    }


    fun jobNames(): Array<String> {
        val arr = jobs()
        return Array(arr.length()) { arr.optJSONObject(it)?.optString("name") ?: "" }
    }

    // ---------- jobs ----------

    /**
     * Create + arm a job. Returns the stored job; its "alarm"
     * field carries the native registration result verbatim
     * ("exact" / "inexact" / "failed") — the door says exactly
     * that much and no more.
     */
    fun createJob(ctx: Context, name: String, task: String, scheduleText: String, schedule: JSONObject, deliverChatId: String): JSONObject {
        val now = System.currentTimeMillis()
        val job = JSONObject()
            .put("id", novaNewId())
            .put("name", name)
            .put("task", task)
            .put("scheduleText", scheduleText)
            .put("schedule", schedule)
            .put("deliverChatId", deliverChatId)
            .put("enabled", true)
            .put("createdTs", now)
            .put("nextRunTs", NovaCronMath.nextRunAfter(schedule, now))
            .put("lastRunTs", 0L)
            .put("lastResult", "")
            .put("missedCount", 0)
            // vc88 (owner order 2026-11-18 14:01 EST — the
            // watch-and-report-only-on-change case): a job
            // whose own words ask to be told only on a change
            // is marked at creation; its runs carry the last
            // report in the run text and an unchanged answer
            // posts no shade alert (the run still lands in
            // chat — the record is never suppressed).
            .put("watch", isWatchTask(task))
        jobs().put(job)
        NovaStore.saveNow()
        armJob(ctx, job)
        NovaJournal.write("cron", "job-created", "Scheduled job created: “${job.optString("name")}” — $scheduleText. Task: $task")
        NovaJournal.logAction("Scheduled job created: ${job.optString("name")} ($scheduleText)", "done")
        return job
    }

    /** (Re)register the job's next alarm from its stored nextRunTs. */
    fun armJob(ctx: Context, job: JSONObject): Boolean {
        if (!job.optBoolean("enabled", true)) return false
        var next = job.optLong("nextRunTs", 0)
        if (next <= System.currentTimeMillis()) {
            next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), System.currentTimeMillis())
            job.put("nextRunTs", next)
        }
        if (next <= 0) {
            job.put("alarm", "none — no future run")
            NovaStore.saveSoon()
            return false
        }
        val r = NovaCronReceiver.scheduleJob(ctx, job.optString("id"), next)
        job.put("alarm", when (r) {
            NovaCronReceiver.ARM_EXACT -> "exact"
            NovaCronReceiver.ARM_INEXACT -> "inexact"
            else -> "failed"
        })
        // BUILD 95: a job whose alarm could not be armed
        // records its hit on the scheduled jobs' own blocker.
        if (r == NovaCronReceiver.ARM_FAILED) {
            NovaBlockerLog.programHit(
                "job-not-run", "cron · arm", "job “${job.optString("name")}”",
                "arm the job's alarm", "the alarm was not armed"
            )
        }
        NovaStore.saveSoon()
        return r != NovaCronReceiver.ARM_FAILED
    }

    fun disarmJob(ctx: Context, job: JSONObject) {
        NovaCronReceiver.cancelJob(ctx, job.optString("id"))
    }

    fun setJobEnabled(ctx: Context, job: JSONObject, enabled: Boolean) {
        job.put("enabled", enabled)
        if (enabled) {
            job.put("nextRunTs", NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), System.currentTimeMillis()))
            job.put("lastStatus", "scheduled")
            NovaStore.saveNow()
            armJob(ctx, job)
        } else {
            job.put("lastStatus", "paused")
            disarmJob(ctx, job)
            NovaStore.saveNow()
        }
        NovaJournal.write("cron", if (enabled) "job-resumed" else "job-paused", "Job “${job.optString("name")}” ${if (enabled) "resumed" else "paused"}.")
    }

    fun deleteJob(ctx: Context, job: JSONObject) {
        disarmJob(ctx, job)
        val arr = jobs()
        for (i in arr.length() - 1 downTo 0) {
            if (arr.optJSONObject(i)?.optString("id") == job.optString("id")) arr.remove(i)
        }
        NovaStore.saveNow()
        NovaJournal.write("cron", "job-deleted", "Scheduled job deleted: “${job.optString("name")}”.")
        NovaJournal.logAction("Scheduled job deleted: ${job.optString("name")}", "done")
    }

    /** Confirm a job (the schedule card's Confirm tap): the
     *  acknowledgement lands ON the stored job — confirmed +
     *  confirmedTs, persisted — so the card re-renders
     *  confirmed and the tap is never a note-only claim. The
     *  job itself is untouched: same schedule, same alarm,
     *  same enabled state. A missing job confirms nothing
     *  and returns false; confirming twice is the same
     *  write. */
    fun confirmJob(id: String): Boolean {
        if (id.isEmpty()) return false
        val job = jobById(id) ?: return false
        job.put("confirmed", true)
        job.put("confirmedTs", System.currentTimeMillis())
        NovaStore.saveNow()
        NovaJournal.write("cron", "job-confirmed", "Scheduled job confirmed: “${job.optString("name")}”.")
        NovaJournal.logAction("Scheduled job confirmed: ${job.optString("name")}", "done")
        return true
    }

    // ---------- hooks ----------

    fun createHook(parsed: JSONObject, rawText: String): JSONObject {
        val hook = JSONObject()
            .put("id", novaNewId())
            .put("name", parsed.optString("name"))
            .put("event", parsed.optString("event"))
            .put("action", parsed.optString("action"))
            .put("raw", rawText)
            .put("enabled", true)
            .put("createdTs", System.currentTimeMillis())
        if (parsed.has("afterHour")) hook.put("afterHour", parsed.optInt("afterHour"))
        if (parsed.has("beforeHour")) hook.put("beforeHour", parsed.optInt("beforeHour"))
        hooks().put(hook)
        NovaStore.saveNow()
        NovaJournal.write("cron", "hook-created", "Hook set: ${hook.optString("name")} (${hook.optString("event")} → ${hook.optString("action")}).")
        NovaJournal.logAction("Hook set: ${hook.optString("name")}", "done")
        return hook
    }

    fun deleteHook(hook: JSONObject) {
        val arr = hooks()
        for (i in arr.length() - 1 downTo 0) {
            if (arr.optJSONObject(i)?.optString("id") == hook.optString("id")) arr.remove(i)
        }
        NovaStore.saveNow()
        NovaJournal.write("cron", "hook-deleted", "Hook removed: ${hook.optString("name")}.")
    }

    fun hooksFor(event: String): List<JSONObject> = NovaCronGuard.hooksFor(hooks(), event)

    // ---------- guard decisions ----------

    enum class GuardKind { ALLOW, HOLD_UNTIL, NEED_APPROVAL, STOP }

    data class GuardDecision(val kind: GuardKind, val untilMs: Long = 0, val hookName: String = "")

    /**
     * The pre-action guard: should this job run / this result be
     * delivered right now? The evaluation itself is NovaCronGuard's
     * (one implementation, shared with the cold native receiver);
     * this only adapts its verdict. Consulted before a run and by
     * the work-service runner before a shade delivery.
     * GUARD_APPROVE applies to runs, not deliveries (a finished
     * job's news is never held for approval).
     */
    fun guardCheck(nowMs: Long, forDelivery: Boolean): GuardDecision {
        val d = NovaCronGuard.evaluate(hooks(), nowMs, forDelivery)
        return when (d.kind) {
            NovaCronGuard.HOLD_UNTIL -> GuardDecision(GuardKind.HOLD_UNTIL, untilMs = d.untilMs, hookName = d.hookName)
            NovaCronGuard.NEED_APPROVAL -> GuardDecision(GuardKind.NEED_APPROVAL, hookName = d.hookName)
            NovaCronGuard.STOP -> GuardDecision(GuardKind.STOP, hookName = d.hookName)
            else -> GuardDecision(GuardKind.ALLOW)
        }
    }

    // ---------- hook event firing ----------

    /**
     * Fire a lifecycle event's hooks. LOG writes the journal;
     * ALERT posts a shade notification through the native leg
     * (which applies the not-in-app visibility rule). Called from
     * in-process paths (door, work-service runner); the native
     * receiver fires the same events at file level when the
     * process is cold.
     */
    fun fireEvent(ctx: Context?, event: String, jobName: String, detail: String) {
        for (h in hooksFor(event)) {
            when (h.optString("action")) {
                "LOG" -> NovaJournal.write("hook", event, "Hook “${h.optString("name")}”: $jobName — $detail")
                "ALERT" -> {
                    NovaJournal.write("hook", event, "Hook “${h.optString("name")}” alerted: $jobName — $detail")
                    if (ctx != null) {
                        NovaCronReceiver.postAlert(ctx, "Nova — $jobName", detail, "hook-" + h.optString("id"))
                    }
                }
            }
        }
    }

    // ---------- vc88: watch jobs (report only on change) ----------

    /**
     * Pure seam (fixture-pinned): does this job's own task text
     * ask to be told only when something changes? The phrases
     * are the owner's natural wordings for the case; anything
     * else is an ordinary always-report job.
     */
    fun isWatchTask(task: String): Boolean {
        val t = task.lowercase()
        return t.contains("only if it changes") || t.contains("only when it changes") ||
            t.contains("only if something changes") || t.contains("only when something changes") ||
            t.contains("only tell me if") || t.contains("only report if") ||
            t.contains("only on change") || t.startsWith("watch ")
    }

    /**
     * Pure seam (fixture-pinned): is this run's answer an
     * UNCHANGED report against the job's previous one? True
     * when the answer repeats the previous report verbatim, or
     * opens with the run text's agreed "No change" line. The
     * comparison text is the stored lastResult (capped at 400
     * chars by finishRun), so a longer report that merely
     * repeats is never suppressed — over-reporting is the safe
     * direction, named in the vc88 fence.
     */
    fun isUnchangedAnswer(lastResult: String, answer: String): Boolean {
        val a = answer.trim()
        if (a.isEmpty()) return false
        if (a.startsWith("No change", ignoreCase = true)) return true
        val prev = lastResult.trim()
        return prev.isNotEmpty() && a == prev
    }

    // ---------- missed / pending honesty ----------

    fun queueMissed(text: String) {
        val root = NovaStore.store()
        val arr = root.optJSONArray(MISSED_KEY) ?: JSONArray().also { root.put(MISSED_KEY, it) }
        arr.put(text)
        NovaStore.saveSoon()
    }

    fun queuePending(text: String) {
        val root = NovaStore.store()
        val arr = root.optJSONArray(PENDING_KEY) ?: JSONArray().also { root.put(PENDING_KEY, it) }
        arr.put(text)
        NovaStore.saveSoon()
    }

    /**
     * LD-5 — record one STALE-BLOCKED outcome: the action due
     * did not fire because the data it was decided from was
     * stale (NovaFreshness judged it). The record (the
     * envelope NovaFreshness builds: outcome, action, source,
     * age, limit) is appended under [STALE_BLOCKED_KEY] — it
     * stands in her knowledge beside the missed records — the
     * owner is told at the next opportunity through the
     * pending queue (age and source named), and one journal
     * line is written. Never a silent skip.
     */
    fun recordStaleBlocked(jobName: String, fact: JSONObject, nowMs: Long) {
        val root = NovaStore.store()
        val arr = root.optJSONArray(STALE_BLOCKED_KEY) ?: JSONArray().also { root.put(STALE_BLOCKED_KEY, it) }
        arr.put(NovaFreshness.staleBlockedRecord(jobName, fact, nowMs).toString())
        NovaStore.saveSoon()
        queuePending(NovaFreshness.staleBlockedNotice(jobName, fact, nowMs))
        NovaJournal.write("cron", "job-stale-blocked", "Job “$jobName” did not run: ${NovaFreshness.conversationLabel(fact, nowMs)}.")
    }

    /** LD-5 — the facts a job's action was decided from, when
     *  the job carries any (recorded under `dataFacts` when a
     *  data-driven job is created; ordinary jobs carry none). */
    fun dataFactsOf(job: JSONObject): List<JSONObject> {
        val arr = job.optJSONArray("dataFacts") ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    /** Drain queued missed-run / pending notes (door flushes them
     *  into the thread once, at the head of a turn). */
    fun drainNotices(): List<String> {
        val root = NovaStore.store()
        val out = mutableListOf<String>()
        for (key in listOf(MISSED_KEY, PENDING_KEY)) {
            val arr = root.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) out.add(arr.optString(i))
            root.put(key, JSONArray())
        }
        if (out.isNotEmpty()) NovaStore.saveSoon()
        return out
    }

    /**
     * App-open reconcile (in-process, store loaded): for each
     * enabled job, if its armed time is well past and Android no
     * longer holds the alarm, the run was missed — say so, count
     * it, and re-arm the next real occurrence. A one-shot whose
     * time passed unrun is marked missed and disabled, never
     * silently dropped.
     */
    fun reconcileOnOpen(ctx: Context) {
        try {
            val now = System.currentTimeMillis()
            val arr = jobs()
            for (i in 0 until arr.length()) {
                val job = arr.optJSONObject(i) ?: continue
                if (!job.optBoolean("enabled", true)) continue
                val next = job.optLong("nextRunTs", 0)
                if (next <= 0) continue
                val armed = NovaCronReceiver.isJobScheduled(ctx, job.optString("id"))
                if (next < now - GRACE_MS && !armed) {
                    val name = job.optString("name")
                    val missedAt = NovaCronMath.formatTime(next)
                    job.put("missedCount", job.optInt("missedCount", 0) + 1)
                    job.put("lastStatus", "missed")
                    queueMissed("⏰ Missed run: “$name” was due $missedAt and did not run (the phone was off, or Android stopped Nova). It was not run late in secret — this is the report.")
                    NovaJournal.write("cron", "job-missed", "Job “$name” missed its $missedAt run; reported, not faked.")
                    // BUILD 95: the missed run records its hit
                    // on the scheduled jobs' own blocker.
                    NovaBlockerLog.programHit(
                        "job-not-run", "cron · missed", "job “$name” was due $missedAt",
                        "run the scheduled job", "the run was missed"
                    )
                    fireEvent(ctx, "job_failed", name, "Missed its $missedAt run — the phone was off or Android stopped Nova.")
                    val following = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now)
                    if (following <= 0) {
                        job.put("enabled", false)
                        job.put("nextRunTs", 0)
                    } else {
                        job.put("nextRunTs", following)
                        armJob(ctx, job)
                    }
                } else if (!armed) {
                    armJob(ctx, job)
                }
            }
            NovaStore.saveSoon()
        } catch (e: Exception) {
            // Reconcile must never take the face down.
        }
    }

    // ---------- alarm fire (warm, in-process path) ----------

    /**
     * An alarm fired while the store is loaded in this process:
     * this object is authoritative. (The cold path — store not
     * loaded — is NovaCronReceiver's file-level twin; both apply
     * the same guard evaluation and the same honesty rules.)
     * Order: guard first (a held/stopped/approval-waiting job
     * never runs), then mark running, re-arm the NEXT occurrence
     * before the handoff (recurrence survives even a refused
     * start), fire job_started, hand off to the work service.
     */
    fun onAlarmFired(ctx: Context, jobId: String) {
        try {
            // vc206 (Section A1/A7): every alarm is also a
            // daemon leg — the body is (re)started if it fell
            // (ensureDaemon checks the seal itself; sealed →
            // nothing runs, A8) and the daemon tick drives
            // the standing wards. Neither leg can stop the
            // job's own run below.
            try { NovaWorkService.ensureDaemon(ctx) } catch (e: Exception) { }
            try { NovaDaemon.tick(ctx, "cron-alarm") } catch (e: Exception) { }
            val job = jobById(jobId) ?: return
            if (!job.optBoolean("enabled", true)) return
            val now = System.currentTimeMillis()
            val name = job.optString("name")
            val dueAt = job.optLong("nextRunTs", 0)
            if (dueAt > 0 && dueAt < now - GRACE_MS && !job.optBoolean("heldRetry", false)) {
                NovaJournal.write("cron", "job-late", "Job “$name” fired late (due ${NovaCronMath.formatTime(dueAt)}): Android delivered the alarm after its time. The run proceeds and the lateness is on the record.")
            }
            val g = guardCheck(now, forDelivery = false)
            when (g.kind) {
                GuardKind.STOP -> {
                    job.put("lastStatus", "stopped-by-hook")
                    NovaJournal.write("cron", "job-stopped", "Job “$name” was stopped by the hook “${g.hookName}” — it did not run.")
                    queuePending("⏸ “$name” was stopped by your hook “${g.hookName}” and did not run.")
                    val next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now)
                    job.put("nextRunTs", next)
                    NovaStore.saveNow()
                    if (next > 0) armJob(ctx, job)
                    return
                }
                GuardKind.HOLD_UNTIL -> {
                    job.put("lastStatus", "held")
                    job.put("heldRetry", true)
                    job.put("nextRunTs", g.untilMs)
                    NovaStore.saveNow()
                    NovaCronReceiver.scheduleJob(ctx, jobId, g.untilMs)
                    NovaJournal.write("cron", "job-held", "Job “$name” held by the hook “${g.hookName}” until ${NovaCronMath.formatTime(g.untilMs)}.")
                    queuePending("⏸ “$name” is held by your hook “${g.hookName}” — it runs at ${NovaCronMath.formatTime(g.untilMs)} instead.")
                    return
                }
                GuardKind.NEED_APPROVAL -> {
                    job.put("lastStatus", "awaiting-approval")
                    NovaStore.saveNow()
                    NovaJournal.write("cron", "job-awaiting-approval", "Job “$name” is waiting for the owner's OK (hook “${g.hookName}”).")
                    queuePending("✋ “$name” is due and waiting for your OK — say “approve $name” and I run it.")
                    NovaCronReceiver.postAlert(ctx, "Nova — $name", "This job is due and waiting for your OK.", "approve-$jobId")
                    return
                }
                GuardKind.ALLOW -> { }
            }
            // LD-5 — THE STALE BAR at the firing seam: if this
            // job's action was decided from externally-sourced
            // facts (its `dataFacts`), every one of them must
            // still be fresh at fire time. No live re-check is
            // attempted here — the scheduler holds no re-read
            // callable, and a job's run IS its re-read; a run
            // started on stale grounds is what the bar forbids.
            // A blocked run records STALE-BLOCKED (beside
            // MISSED), keeps its recurrence, and does not run.
            // (On the 156 base no job creator writes dataFacts
            // yet — the bar stands armed at the seam; ordinary
            // jobs carry no facts and are untouched.)
            val facts = dataFactsOf(job)
            if (facts.isNotEmpty()) {
                val block = NovaFreshness.firstBlock(facts, now)
                if (block != null) {
                    job.put("lastStatus", "stale-blocked")
                    job.put("heldRetry", false)
                    val next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now)
                    job.put("nextRunTs", next)
                    NovaStore.saveNow()
                    if (next > 0) armJob(ctx, job)
                    recordStaleBlocked(name, block.first, now)
                    return
                }
            }
            job.put("heldRetry", false)
            job.put("lastRunTs", now)
            job.put("lastStatus", "running")
            val next = NovaCronMath.nextRunAfter(job.optJSONObject("schedule"), now)
            job.put("nextRunTs", next)
            NovaStore.saveNow()
            if (next > 0) armJob(ctx, job)
            fireEvent(ctx, "job_started", name, "Started at ${NovaCronMath.formatTime(now)}.")
            val handed = NovaWorkService.startCronJob(ctx, jobId)
            if (!handed) {
                job.put("lastStatus", "start-refused")
                NovaStore.saveNow()
                NovaJournal.write("cron", "job-start-refused", "Job “$name”: Android refused the background start; the run did not happen.")
                // BUILD 95: the refused start records its hit
                // on the scheduled jobs' own blocker.
                NovaBlockerLog.programHit(
                    "job-not-run", "cron · start", "job “$name”",
                    "start the scheduled job", "Android refused the background start"
                )
                queuePending("⚠ “$name” was due but Android refused to start Nova in the background, so it did not run. It stays on the record as start-refused, not run.")
                fireEvent(ctx, "job_failed", name, "Android refused the background start; the run did not happen.")
            }
        } catch (e: Exception) {
            // A fire path must never crash the process.
            // BUILD 95: and it no longer dies silent either —
            // the failure is journalled and records its hit
            // on the scheduled jobs' own blocker.
            try {
                NovaJournal.write("cron", "job-fire-failed", "A scheduled job's fire path failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
            NovaBlockerLog.programHit(
                "job-not-run", "cron · fire", e.message ?: e.javaClass.simpleName,
                "run the scheduled job", "the fire path failed"
            )
        }
    }

    /** The work-service runner's completion write-back. */
    fun finishRun(ctx: Context, jobId: String, ok: Boolean, resultText: String) {
        try {
            val job = jobById(jobId) ?: return
            val name = job.optString("name")
            job.put("lastStatus", if (ok) "done" else "failed")
            job.put("lastResult", resultText.take(400))
            val sched = job.optJSONObject("schedule")
            if (sched != null && sched.optString("kind") == "once") {
                job.put("enabled", false)
                job.put("nextRunTs", 0)
            }
            NovaStore.saveNow()
            NovaJournal.logAction("Scheduled job ${if (ok) "ran" else "failed"}: $name", if (ok) "done" else "failed")
            fireEvent(ctx, if (ok) "job_finished" else "job_failed", name,
                if (ok) "Finished. ${resultText.take(160)}" else "Failed: ${resultText.take(160)}")
            // AUTOMATION ENGINE (restored 2026-11-29): a
            // job's outcome is one of the engine's trigger
            // kinds, read through its own door beside the
            // hooks. The engine guards and journals itself;
            // a failure there never reaches this road.
            NovaAutomation.onJobOutcome(ctx, name, ok, resultText)
        } catch (e: Exception) {
        }
    }

    // ---------- cold-process init (background runs) ----------

    /**
     * The cold-init recipe for a background cron run (mirrors
     * NovaNotify.deliverReply's seal): accounts init → gate must
     * be UNLOCKED with a live session → store loaded for that
     * session. Legacy installs (no accounts yet) load the legacy
     * store, exactly as the reminder receiver resolves it.
     * Returns false when sealed — the caller runs nothing.
     */
    fun ensureColdInit(ctx: Context): Boolean {
        return try {
            val appCtx = ctx.applicationContext ?: ctx
            NovaAccounts.init(appCtx)
            val hasAccounts = try { NovaAccounts.accounts().isNotEmpty() } catch (e: Exception) { false }
            if (!hasAccounts) {
                if (!NovaStore.isLoaded()) NovaStore.init(appCtx)
                return NovaStore.isLoaded()
            }
            if (NovaAccounts.gate() != NovaLoginLogic.Gate.UNLOCKED) return false
            val session = NovaAccounts.sessionId()
            if (session.isEmpty()) return false
            NovaChat.appCtx = appCtx
            if (!NovaStore.isLoaded()) NovaStore.initForAccount(appCtx.filesDir, session)
            NovaStore.isLoaded() && NovaStore.accountScope == session
        } catch (e: Exception) {
            false
        }
    }
}
