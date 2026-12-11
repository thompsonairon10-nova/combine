package com.nova.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * AUTOMATION ENGINE (restored by the owner's word,
 * 2026-11-29 — "give me all the engines"; the engine he took
 * out of the line on 2026-11-23 returns as the GENERAL form
 * over the roads that shipped in its place, not as the old
 * design resurrected blind).
 *
 * What shipped meanwhile, and what this engine stands on:
 *  - NovaPresence — the check-in rhythm and the one-alarm
 *    discipline (evaluate pure, arm through a receiver,
 *    every failure journalled, none silent).
 *  - NovaCron — scheduled jobs, their guard, their finish
 *    write-back (finishRun), and the LOG/ALERT hooks: an
 *    event→action sketch with exactly two actions.
 *  - NovaAutoReply — a message road with rules, an approval
 *    shape and a verbatim journal.
 *  - NovaAutoResume — the loop's own error-and-recovery.
 *
 * The engine generalises those: an AUTOMATION is a stored
 * {trigger, action} pair. Triggers: TIME (at a minute of
 * day, once or daily; or every interval), CHECK-IN (a
 * presence check-in lands), JOB (a scheduled job finishes
 * or fails, any job or one named job), MESSAGE (a message
 * from the owner lands in chat, optionally naming a word).
 * Actions are composed ONLY from her existing tools and
 * doors: NOTIFY (NovaCronReceiver.postAlert), CHAT_NOTE
 * (NovaChat.surfaceNote), RUN_JOB (the cron door's own
 * run-now road: guardCheck, then NovaWorkService), LOG
 * (the journal is the action), PROPOSE_MESSAGE (a person
 * is never messaged by an automation: the proposal lands
 * in chat, un-sent, and the send itself rides the owner's
 * normal word in chat — her standing approval door).
 *
 * The vocabulary is CLOSED: validation refuses any action
 * kind outside the set, and any spec whose fields name a
 * money-moving tool (NovaWatchdogGuard's own list) — money
 * stays locked by construction, not by a check at run time.
 *
 * Scheduling: the engine keeps NO scheduler of its own.
 * Its evaluator wakes on the roads that already wake —
 * presence fires, cron finishes, message landings, face
 * opens — plus ONE alarm of its own in the presence
 * receiver's exact discipline, whose only job is to wake
 * the evaluator at the next due time trigger. All running
 * still flows through the shipped doors above.
 *
 * Every run is journalled (kind "automation"), every
 * creation / stop / start / deletion is journalled, and a
 * run cascade is depth-capped ([MAX_CHAIN_DEPTH]): an
 * automation whose action re-triggers automations cannot
 * loop her forever — the held run is journalled, not silent.
 *
 * The core is pure (org.json + java.util only): [validate],
 * [nextDueMs], [matches], [execute] and the word renderings
 * are fixture-pinned; the glue below them (store, alarm,
 * doors) is guarded everywhere — an automation failure
 * never breaks a turn, a check-in, or a job.
 */
object NovaAutomation {

    const val KEY = "automations"
    const val MAX_CHAIN_DEPTH = 3

    const val T_TIME = "time"
    const val T_CHECKIN = "checkin"
    const val T_JOB = "job"
    const val T_MESSAGE = "message"

    const val M_AT = "at"
    const val M_EVERY = "every"

    const val A_NOTIFY = "notify"
    const val A_CHAT_NOTE = "chat-note"
    const val A_RUN_JOB = "run-job"
    const val A_LOG = "log"
    const val A_PROPOSE = "propose-message"

    val TRIGGER_KINDS: Set<String> = setOf(T_TIME, T_CHECKIN, T_JOB, T_MESSAGE)
    val ACTION_KINDS: Set<String> = setOf(A_NOTIFY, A_CHAT_NOTE, A_RUN_JOB, A_LOG, A_PROPOSE)

    private const val DAY_MS: Long = 24L * 60L * 60L * 1000L
    private const val MINUTE_MS: Long = 60_000L
    private const val MIN_EVERY_MS: Long = 60_000L
    private const val MAX_EVERY_MS: Long = 7L * DAY_MS
    private const val MAX_TEXT = 400

    /** A trigger event, as the wake roads hand it over. */
    data class Event(
        val kind: String,
        val label: String,
        val jobName: String = "",
        val jobOk: Boolean? = null,
        val messageText: String = ""
    )

    /** Where actions actually go. The production sink calls
     *  the shipped doors; each method returns the outcome
     *  line the journal carries. */
    interface Sink {
        fun notify(spec: JSONObject, text: String): String
        fun chatNote(spec: JSONObject, text: String): String
        fun runJob(spec: JSONObject, jobName: String): String
        fun propose(spec: JSONObject, person: String, text: String): String
    }

    data class RunRecord(val id: String, val name: String, val eventLabel: String, val outcome: String)

    // ---------- pure core ----------

    /** The creation gate. Returns the refusal line, or null
     *  when the spec may stand. The vocabulary is closed and
     *  money is refused by name — an automation can never be
     *  created that moves money, messages a person directly,
     *  or does anything outside her existing doors. */
    fun validate(spec: JSONObject): String? {
        val trigger = spec.optJSONObject("trigger") ?: return "the automation has no trigger"
        val action = spec.optJSONObject("action") ?: return "the automation has no action"
        val tKind = trigger.optString("kind")
        if (tKind !in TRIGGER_KINDS) return "unknown trigger kind “$tKind”"
        when (tKind) {
            T_TIME -> {
                when (trigger.optString("mode")) {
                    M_AT -> {
                        val m = trigger.optInt("minuteOfDay", -1)
                        if (m !in 0..1439) return "a time trigger needs a minute of day"
                    }
                    M_EVERY -> {
                        val every = trigger.optLong("everyMs", 0L)
                        if (every < MIN_EVERY_MS || every > MAX_EVERY_MS) {
                            return "an every-interval must be between a minute and a week"
                        }
                    }
                    else -> return "unknown time mode “${trigger.optString("mode")}”"
                }
            }
            T_JOB -> {
                val outcome = trigger.optString("outcome")
                if (outcome !in setOf("finished", "failed", "any")) return "a job trigger needs its outcome (finished / failed / any)"
            }
            T_MESSAGE -> {
                if (trigger.optString("contains").length > 80) return "a message trigger's word is too long"
            }
        }
        val aKind = action.optString("kind")
        if (aKind !in ACTION_KINDS) return "unknown action kind “$aKind” — an automation's actions are only: tell you, note in chat, run a job, log it, or propose a message"
        when (aKind) {
            A_NOTIFY, A_CHAT_NOTE, A_LOG -> {
                val text = action.optString("text")
                if (text.isEmpty()) return "that action needs its text"
                if (text.length > MAX_TEXT) return "that action's text is too long"
            }
            A_RUN_JOB -> if (action.optString("jobName").isEmpty()) return "a run-job action needs the job's name"
            A_PROPOSE -> {
                if (action.optString("person").isEmpty()) return "a message proposal needs the person"
                if (action.optString("text").isEmpty()) return "a message proposal needs its text"
            }
        }
        // Money stays locked: no field of the spec may name
        // a money-moving tool (the watchdog guard's own
        // list), in the action's text, its job, its person,
        // or the automation's name.
        val fields = listOf(
            spec.optString("name"),
            action.optString("text"),
            action.optString("jobName"),
            action.optString("person")
        ).joinToString(" ").lowercase(Locale.US)
        val moneyHit = NovaWatchdogGuard.MONEY_TOOL_NAMES.firstOrNull { fields.contains(it) }
        if (moneyHit != null) {
            return "refused — that names a money-moving tool (“$moneyHit”). Money stays locked; an automation cannot move it."
        }
        return null
    }

    /** The next instant this spec's TIME trigger fires,
     *  strictly after [afterMs] ([dayStartOfAfterMs] is the
     *  start of afterMs's day — pure epoch arithmetic in
     *  NovaPresence's style). 0 when it never fires again.
     *  Non-time triggers return 0: they are event-driven. */
    fun nextDueMs(spec: JSONObject, afterMs: Long, dayStartOfAfterMs: Long): Long {
        val trigger = spec.optJSONObject("trigger") ?: return 0L
        if (trigger.optString("kind") != T_TIME) return 0L
        return when (trigger.optString("mode")) {
            M_EVERY -> {
                val every = trigger.optLong("everyMs", 0L)
                if (every <= 0L) return 0L
                val anchor = trigger.optLong("anchorTs", 0L)
                if (afterMs < anchor) anchor + every
                else anchor + ((afterMs - anchor) / every + 1L) * every
            }
            M_AT -> {
                if (trigger.optBoolean("daily")) {
                    val candidate = dayStartOfAfterMs + trigger.optInt("minuteOfDay", 0) * MINUTE_MS
                    if (candidate > afterMs) candidate else candidate + DAY_MS
                } else {
                    val atMs = trigger.optLong("atMs", 0L)
                    if (atMs > afterMs) atMs else 0L
                }
            }
            else -> 0L
        }
    }

    /** Does this spec's trigger match [event]? Pure. */
    fun matches(spec: JSONObject, event: Event): Boolean {
        val trigger = spec.optJSONObject("trigger") ?: return false
        return when (trigger.optString("kind")) {
            T_JOB -> {
                if (event.kind != T_JOB) false
                else {
                    val outcomeOk = when (trigger.optString("outcome")) {
                        "finished" -> event.jobOk == true
                        "failed" -> event.jobOk == false
                        else -> event.jobOk != null
                    }
                    val wanted = trigger.optString("jobName")
                    outcomeOk && (wanted.isEmpty() || wanted.equals(event.jobName, ignoreCase = true))
                }
            }
            T_CHECKIN -> event.kind == T_CHECKIN
            T_MESSAGE -> {
                if (event.kind != T_MESSAGE) false
                else {
                    val word = trigger.optString("contains")
                    word.isEmpty() || event.messageText.contains(word, ignoreCase = true)
                }
            }
            else -> false
        }
    }

    /** Run one automation against [sink]: the action's
     *  outcome is captured (a throwing door is a failed run,
     *  never a crash), the spec's run bookkeeping is updated
     *  in place, and the record the journal will carry is
     *  returned. Pure but for the sink calls themselves. */
    fun execute(spec: JSONObject, event: Event, nowMs: Long, sink: Sink): RunRecord {
        val action = spec.optJSONObject("action") ?: JSONObject()
        val outcome = try {
            when (action.optString("kind")) {
                A_NOTIFY -> sink.notify(spec, action.optString("text"))
                A_CHAT_NOTE -> sink.chatNote(spec, action.optString("text"))
                A_RUN_JOB -> sink.runJob(spec, action.optString("jobName"))
                A_LOG -> "logged"
                A_PROPOSE -> sink.propose(spec, action.optString("person"), action.optString("text"))
                else -> "refused: unknown action"
            }
        } catch (e: Exception) {
            "failed: ${e.message ?: e.javaClass.simpleName}"
        }
        spec.put("lastRunTs", nowMs)
        spec.put("lastOutcome", outcome)
        spec.put("runCount", spec.optInt("runCount", 0) + 1)
        val trigger = spec.optJSONObject("trigger")
        if (trigger != null && trigger.optString("kind") == T_TIME) {
            spec.put("lastFiredTs", nowMs)
        }
        return RunRecord(spec.optString("id"), spec.optString("name"), event.label, outcome)
    }

    fun journalLine(spec: JSONObject, eventLabel: String, outcome: String): String =
        "Automation “${spec.optString("name")}” ran on $eventLabel — $outcome."

    fun clockLabel(minuteOfDay: Int): String {
        val h24 = (minuteOfDay / 60) % 24
        val m = minuteOfDay % 60
        val ampm = if (h24 < 12) "AM" else "PM"
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        return if (m == 0) "$h12 $ampm" else "$h12:${m.toString().padStart(2, '0')} $ampm"
    }

    /** The trigger in the owner's words (list + confirmations). */
    fun triggerWords(spec: JSONObject): String {
        val trigger = spec.optJSONObject("trigger") ?: return "no trigger"
        return when (trigger.optString("kind")) {
            T_TIME -> when (trigger.optString("mode")) {
                M_EVERY -> {
                    val every = trigger.optLong("everyMs", 0L)
                    when {
                        every % 3_600_000L == 0L -> "every ${every / 3_600_000L} hour(s)"
                        every % 60_000L == 0L -> "every ${every / 60_000L} minute(s)"
                        else -> "every ${every / 1000L} second(s)"
                    }
                }
                else -> if (trigger.optBoolean("daily")) {
                    "every day at ${clockLabel(trigger.optInt("minuteOfDay", 0))}"
                } else {
                    "once at ${clockLabel(trigger.optInt("minuteOfDay", 0))}"
                }
            }
            T_JOB -> {
                val name = trigger.optString("jobName")
                val what = if (name.isEmpty()) "a job" else "job “$name”"
                "when $what ${trigger.optString("outcome")}"
            }
            T_CHECKIN -> "when she checks in"
            T_MESSAGE -> {
                val word = trigger.optString("contains")
                if (word.isEmpty()) "when a message lands" else "when a message mentions “$word”"
            }
            else -> "unknown trigger"
        }
    }

    /** The action in the owner's words. */
    fun actionWords(spec: JSONObject): String {
        val action = spec.optJSONObject("action") ?: return "no action"
        return when (action.optString("kind")) {
            A_NOTIFY -> "notify: ${action.optString("text")}"
            A_CHAT_NOTE -> "note in chat: ${action.optString("text")}"
            A_RUN_JOB -> "run job “${action.optString("jobName")}”"
            A_LOG -> "log: ${action.optString("text")}"
            A_PROPOSE -> "propose messaging ${action.optString("person")}: ${action.optString("text")}"
            else -> "unknown action"
        }
    }

    fun derivedName(spec: JSONObject): String = "${triggerWords(spec)} → ${actionWords(spec)}".take(90)

    // ---------- store glue ----------

    fun automations(): JSONArray =
        NovaStore.store().optJSONArray(KEY) ?: JSONArray().also { NovaStore.store().put(KEY, it) }

    fun automationById(id: String): JSONObject? {
        val arr = automations()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == id) return o
        }
        return null
    }

    /** The door's fragment match, in NovaCronDoor.findJob's
     *  discipline: exact name first, then a contains match. */
    fun findByFragment(fragment: String): JSONObject? {
        val f = fragment.trim().lowercase(Locale.US)
        if (f.isEmpty()) return null
        val arr = automations()
        var contains: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").lowercase(Locale.US)
            if (name == f) return o
            if (contains == null && name.contains(f)) contains = o
        }
        return contains
    }

    /** Create through the gate: validate, stamp, store,
     *  journal. Returns the refusal line, or null standing. */
    fun createAutomation(spec: JSONObject): String? {
        validate(spec)?.let { return it }
        if (!spec.has("id")) spec.put("id", novaNewId())
        if (!spec.has("createdTs")) spec.put("createdTs", System.currentTimeMillis())
        val trig = spec.optJSONObject("trigger")
        if (trig != null && trig.optString("kind") == T_TIME &&
            trig.optString("mode") == M_EVERY && trig.optLong("anchorTs", 0L) == 0L
        ) {
            trig.put("anchorTs", spec.optLong("createdTs"))
        }
        if (spec.optString("name").isEmpty()) spec.put("name", derivedName(spec))
        if (!spec.has("enabled")) spec.put("enabled", true)
        automations().put(spec)
        NovaStore.saveNow()
        NovaJournal.write("automation", "created", "Automation set: “${spec.optString("name")}” (${triggerWords(spec)} → ${actionWords(spec)}).")
        NovaJournal.logAction("Automation set: ${spec.optString("name")}", "done")
        return null
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val spec = automationById(id) ?: return false
        spec.put("enabled", enabled)
        NovaStore.saveNow()
        NovaJournal.write(
            "automation", if (enabled) "started" else "stopped",
            "Automation “${spec.optString("name")}” ${if (enabled) "started" else "stopped"} by the owner's word."
        )
        return true
    }

    fun deleteAutomation(id: String): Boolean {
        val arr = automations()
        var name = ""
        for (i in arr.length() - 1 downTo 0) {
            if (arr.optJSONObject(i)?.optString("id") == id) {
                name = arr.optJSONObject(i)?.optString("name") ?: ""
                arr.remove(i)
            }
        }
        if (name.isEmpty()) return false
        NovaStore.saveNow()
        NovaJournal.write("automation", "deleted", "Automation deleted: “$name”.")
        NovaJournal.logAction("Automation deleted: $name", "done")
        return true
    }

    // ---------- run roads ----------

    private val chainDepth = ThreadLocal.withInitial { 0 }

    /** Run every enabled automation matching [event].
     *  Depth-capped: a run whose action lands a new event
     *  (a job finishing, a note landing) re-enters here, and
     *  past [MAX_CHAIN_DEPTH] the run is held and journalled
     *  instead of looping. Every run is journalled. */
    fun runEvent(event: Event, sink: Sink, nowMs: Long): List<RunRecord> {
        val out = mutableListOf<RunRecord>()
        try {
            if (!NovaStore.isLoaded()) return out
            val depth = chainDepth.get()
            val snapshot = mutableListOf<JSONObject>()
            val arr = automations()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("enabled", true) && matches(o, event)) snapshot.add(o)
            }
            if (snapshot.isEmpty()) return out
            if (depth >= MAX_CHAIN_DEPTH) {
                for (spec in snapshot) {
                    NovaJournal.write(
                        "automation", "chain-held",
                        "Automation “${spec.optString("name")}” was held on ${event.label} — the run chain reached its cap ($MAX_CHAIN_DEPTH), so it did not run again."
                    )
                }
                return out
            }
            chainDepth.set(depth + 1)
            try {
                for (spec in snapshot) {
                    val rec = execute(spec, event, nowMs, sink)
                    out.add(rec)
                    NovaJournal.write("automation", "run", journalLine(spec, event.label, rec.outcome))
                    NovaJournal.logAction(
                        "Automation ran: ${spec.optString("name")}",
                        if (rec.outcome.startsWith("failed")) "failed" else "done"
                    )
                }
            } finally {
                chainDepth.set(depth)
            }
            if (out.isNotEmpty()) NovaStore.saveNow()
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "run-failed", "Automation event road failed on ${event.label}: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
        return out
    }

    /** Run every enabled TIME automation whose due instant
     *  has arrived (missed intervals collapse to one run —
     *  the presence discipline). Every run is journalled. */
    fun runDue(nowMs: Long, sink: Sink): List<RunRecord> {
        val out = mutableListOf<RunRecord>()
        try {
            if (!NovaStore.isLoaded()) return out
            val snapshot = mutableListOf<JSONObject>()
            val arr = automations()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("enabled", true)) continue
                val trigger = o.optJSONObject("trigger") ?: continue
                if (trigger.optString("kind") != T_TIME) continue
                val lastFired = o.optLong("lastFiredTs", 0L)
                // Never fired: the baseline is the creation
                // instant, so a daily slot earlier today is
                // NOT retro-fired at the first wake — its
                // next due is tomorrow's, as created.
                val after = if (lastFired > 0L) lastFired else maxOf(0L, o.optLong("createdTs", 0L) - 1L)
                val nd = nextDueMs(o, after, dayStartOf(after))
                if (nd in 1..nowMs) snapshot.add(o)
            }
            for (spec in snapshot) {
                val rec = execute(spec, Event(T_TIME, "its time"), nowMs, sink)
                out.add(rec)
                NovaJournal.write("automation", "run", journalLine(spec, "its time", rec.outcome))
                NovaJournal.logAction(
                    "Automation ran: ${spec.optString("name")}",
                    if (rec.outcome.startsWith("failed")) "failed" else "done"
                )
            }
            if (out.isNotEmpty()) NovaStore.saveNow()
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "run-failed", "Automation time road failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
        return out
    }

    private fun dayStartOf(ms: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** The soonest next due instant across enabled TIME
     *  automations, or 0 when none stands. */
    fun nextArmMs(nowMs: Long): Long {
        var best = 0L
        try {
            if (!NovaStore.isLoaded()) return 0L
            val arr = automations()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("enabled", true)) continue
                val after = maxOf(o.optLong("lastFiredTs", 0L), nowMs)
                val nd = nextDueMs(o, after, dayStartOf(after))
                if (nd > 0L && (best == 0L || nd < best)) best = nd
            }
        } catch (e: Exception) {
        }
        return best
    }

    /** Arm (or cancel) the engine's one alarm at the next
     *  due time trigger — the presence receiver's discipline,
     *  no scheduler of the engine's own. */
    fun armNext(ctx: Context) {
        try {
            if (!NovaStore.isLoaded()) return
            val at = nextArmMs(System.currentTimeMillis())
            if (at > 0L) {
                val rc = NovaAutomationReceiver.schedule(ctx, at)
                if (rc == NovaAutomationReceiver.ARM_FAILED) {
                    NovaJournal.write("automation", "arm-failed", "The automation alarm could not be armed.")
                }
            } else {
                NovaAutomationReceiver.cancel(ctx)
            }
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "arm-failed", "Automation arm failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
    }

    /** The production sink: every action rides a shipped door. */
    class DoorSink(private val ctx: Context?) : Sink {
        override fun notify(spec: JSONObject, text: String): String {
            val c = ctx ?: return "not posted — no context to post from"
            val posted = try {
                NovaCronReceiver.postAlert(c, "Nova — ${spec.optString("name")}", text, "automation-" + spec.optString("id"))
            } catch (e: Exception) {
                false
            }
            return if (posted) "notified you" else "the notification did not post"
        }

        override fun chatNote(spec: JSONObject, text: String): String {
            NovaChat.surfaceNote(text)
            return "noted in chat"
        }

        override fun runJob(spec: JSONObject, jobName: String): String {
            val c = ctx ?: return "not run — no context to run from"
            var job: JSONObject? = null
            val jobs = NovaCron.jobs()
            for (i in 0 until jobs.length()) {
                val j = jobs.optJSONObject(i) ?: continue
                if (j.optString("name").equals(jobName, ignoreCase = true)) { job = j; break }
                if (job == null && j.optString("name").contains(jobName, ignoreCase = true)) job = j
            }
            val j = job ?: return "not run — no job matches “$jobName”"
            val jn = j.optString("name")
            val g = NovaCron.guardCheck(System.currentTimeMillis(), forDelivery = false)
            when (g.kind) {
                NovaCron.GuardKind.STOP -> return "not run — his hook “${g.hookName}” stops jobs at this hour"
                NovaCron.GuardKind.HOLD_UNTIL -> return "not run — held by his hook “${g.hookName}”"
                NovaCron.GuardKind.NEED_APPROVAL -> {
                    j.put("lastStatus", "awaiting-approval")
                    NovaStore.saveNow()
                    NovaCron.queuePending("✋ “$jn” is waiting for your OK — an automation asked to run it. Say “approve $jn” and I run it.")
                    return "waiting for his OK (his hook “${g.hookName}”)"
                }
                NovaCron.GuardKind.ALLOW -> { }
            }
            j.put("lastStatus", "running")
            NovaStore.saveNow()
            NovaCron.fireEvent(c, "job_started", jn, "Started by an automation at ${NovaCronMath.formatTime(System.currentTimeMillis())}.")
            val handed = NovaWorkService.startCronJob(c, j.optString("id"))
            if (!handed) {
                j.put("lastStatus", "start-refused")
                NovaStore.saveNow()
                return "not run — Android refused the background start"
            }
            return "ran job “$jn”"
        }

        override fun propose(spec: JSONObject, person: String, text: String): String {
            NovaChat.appendMessage(
                "note",
                "Automation “${spec.optString("name")}” wants to message $person: “$text” — I have NOT sent it. Tell me in chat and I'll send it the normal way."
            )
            return "proposed in chat — not sent"
        }
    }

    // ---------- wake roads (called from the shipped seams) ----------

    /** The alarm / face-open wake: run what time has made
     *  due, then re-arm at the next due instant. */
    fun onWake(ctx: Context, source: String) {
        try {
            if (!NovaStore.isLoaded() && !NovaCron.ensureColdInit(ctx)) return
            runDue(System.currentTimeMillis(), DoorSink(ctx))
            armNext(ctx)
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "wake-failed", "Automation wake ($source) failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
    }

    /** Called from NovaCron.finishRun, beside the hooks:
     *  a job's outcome is one of the engine's triggers. */
    fun onJobOutcome(ctx: Context?, jobName: String, ok: Boolean, detail: String) {
        try {
            if (!NovaStore.isLoaded()) return
            runEvent(
                Event(T_JOB, if (ok) "job “$jobName” finished" else "job “$jobName” failed", jobName = jobName, jobOk = ok),
                DoorSink(ctx), System.currentTimeMillis()
            )
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "run-failed", "Automation job-outcome road failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
    }

    /** Called from NovaPresence's fire: a landed check-in
     *  is one of the engine's triggers. */
    fun onCheckInFired(ctx: Context?) {
        try {
            if (!NovaStore.isLoaded()) return
            runEvent(Event(T_CHECKIN, "her check-in"), DoorSink(ctx), System.currentTimeMillis())
        } catch (e: Exception) {
            try {
                NovaJournal.write("automation", "run-failed", "Automation check-in road failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e2: Exception) {
            }
        }
    }

    /** Called from NovaChat.appendMessage: a landed owner
     *  message is one of the engine's triggers. Only the
     *  owner's own kind is observed, and a message the
     *  engine itself marked is never observed — an
     *  automation cannot trigger on its own output. */
    fun onMessageLanded(kind: String, text: String, extra: JSONObject?) {
        try {
            if (kind != "user") return
            if (extra != null && extra.has("automation")) return
            if (!NovaStore.isLoaded()) return
            var any = false
            val arr = automations()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("enabled", true) &&
                    o.optJSONObject("trigger")?.optString("kind") == T_MESSAGE
                ) { any = true; break }
            }
            if (!any) return
            val ctx = try { NovaChat.appCtx } catch (e: Exception) { null }
            runEvent(Event(T_MESSAGE, "a message landing", messageText = text), DoorSink(ctx), System.currentTimeMillis())
        } catch (e: Exception) {
        }
    }
}
