package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaAutoResume — AUTO-RESUME (owner order 2026-11-25
 * 15:52 EST: "Saybi get a error message and it stops her —
 * can make that shes just pick up on her own without me
 * keep on messaging her just to stop back up to finished
 * whst she was doing"; amendment 15:53 EST: the job's
 * report to him carries the detail; bound set by his word
 * 15:54 EST: 100 tries).
 *
 * The shipped road this builds on (all of it read from
 * source at the lane's Inspect step): a work turn that
 * hits an error settles TERMINAL at one of the classified
 * failure exits in NovaChat.runTurnBody — the catch-all
 * exception, the 300 s deadline, the 8-round cap, the
 * loop guard's no-progress stop, the loop harness's park,
 * the blank terminal's named line — each appending ONE
 * plain line and ending the job. Nothing re-entered it;
 * the deadline line itself said "ask me to continue and I
 * will." The job's record (its NovaSteps ledger, its tool
 * record) survives the settle, so the job can be picked
 * back up from its own record.
 *
 * This file is the pure seam (no Android, no store — the
 * NovaTurnWall pattern): the chain record as JSON, the
 * attempt accounting, the resume verdict, and the plain-
 * words composers (the resume note the next try carries,
 * the park line, the detailed report). NovaChat holds the
 * wiring: the failure-exit marks, the ONE settle hook,
 * the chain's store legs on the chat object (the wallPark
 * pattern), the watchdog writes, and the resume context's
 * creation through NovaTurnRegistry — the same creation
 * road every job takes, so the scheduler's caps and the
 * funnel's gates stand exactly as shipped on a resumed
 * try. Nothing here clears a gate or replays a call: a
 * resumed try is an ordinary turn, and its completed
 * steps ride the note as already-done — named, never
 * re-done blindly. (The one lift, since the 2026-11-25
 * amendment below: the settle hook clears the chat's
 * standing wall park when it enqueues a WALL resume, so
 * that try's probes run — the park no longer ends a job.
 * The funnel's park refusal still stands for every call
 * outside a chain's re-entry.)
 *
 * THE BOUND: [MAX_ATTEMPTS] total tries (the original try
 * plus its resumes). The number is the OWNER's, set by his
 * word on 2026-11-25 — it replaces the source's own retry
 * conventions for this road (the blank terminal's ONE
 * in-turn retry, NovaLoop.MAX_BLANK_RETRIES; the loop
 * guard's TWO rewinds, NovaLoop.MAX_REWINDS), which stand
 * untouched inside their own turns.
 *
 * NOT RESUMABLE, by standing discipline (named at the
 * lane's Inspect step): an owner STOP — his stop is
 * final; a switch drop — the account seal. The
 * brain-failure road (NovaChat.fallbackPath) is its own
 * recovery of record — local answer, queue-for-full-brain,
 * the unavailable line — and never starts a chain; a chain
 * try ending there closes the chain as brain-ended, never
 * "finished".
 *
 * AMENDMENT (owner order 2026-11-25 17:11 EST: "take
 * that out"): the PARK is out. As first built, a WALL
 * settle (NovaTurnWall's report / WallPark's park line)
 * was chain-ending — BUILD 67 parked the probe under the
 * chat until HIS word cleared it, and a chain try hitting
 * a wall closed parked-by-wall. He reversed it: a wall
 * no longer ends the job. A wall settle is now a
 * RESUMABLE failure kind — the chain re-enters and
 * probes again on its own rhythm, with the detailed
 * report naming the wall tries like every other try.
 * SO-168-2 (vc168 freeze, owner order 2026-11-25
 * 18:12 EST): the park is now deleted ENTIRE — the
 * parking write, the funnel's parked-probe refusal,
 * his-word clearing and the park line itself are gone
 * from NovaTurnWall/NovaChat, for ordinary turns too.
 * No lift is needed and none stands in the hook: a
 * wall resume's probes simply run.
 * RULING (owner, 2026-11-25 17:14 EST, by card tap):
 * NO LIMIT on the wall road — a wall try never counts
 * toward the error road's 100, and the wall road itself
 * has no bound: she keeps probing until the blocker
 * clears and the job finishes, or his stop ends the job
 * (his stop stays final). The job parks only when the
 * ERROR road's 100 runs out (job-parked), or at the
 * standing non-resumable endings (his stop, the brain
 * road). What the amendment does NOT touch: the in-try
 * wall discipline from 67 (one plain telling per wall
 * inside a try, no repeated wall narration, no raw wall
 * text in answers), the watchdog guard's cold stops (a
 * forbidden action's refusal is not a wall, never takes
 * a failure mark, and never enters a chain), the
 * permission gates, his stop, and the brain road's own
 * ending.
 *
 * TASK-CONTEXT AMENDMENT (owner instruction 2026-12-05
 * 17:24 EST) and SUPERSEDING OWNER INSTRUCTION
 * (2026-12-17): for a failure INSIDE the current job, she
 * parks the checkpoint (the noted attempt stands in the
 * chain record) and then picks the SAME job back up on her
 * own with a workaround — she does not wait for "continue"
 * and does not repeat the exact failing route unchanged.
 * [shouldAutoResume] therefore follows [shouldResume] for
 * same-job failures. The safeguards that still stop her on
 * their own stand untouched, ahead of this road in
 * NovaChat's settle hook: his explicit stop (final), a task
 * switch (the old task parks preserved and never resumes
 * over the new one), the brain road, and the error bound.
 * A later task never inherits an older parked job.
 */
object NovaAutoResume {

    /** The attempt bound — the owner's number (2026-11-25
     *  15:54 EST: "100 tries"), total tries per job chain. */
    const val MAX_ATTEMPTS: Int = 100

    // ---- the classified failure exits (NovaChat's marks) ----

    const val KIND_EXCEPTION: String = "exception"
    const val KIND_TIMEOUT: String = "timeout"
    const val KIND_CAP: String = "cap"
    const val KIND_BLANK: String = "blank"
    const val KIND_NO_PROGRESS: String = "no-progress"
    const val KIND_HARNESS_PARK: String = "harness-park"

    /** A wall settle (NovaTurnWall's report, or the park
     *  line for an already-parked probe). RESUMABLE since
     *  the 2026-11-25 amendment — the park no longer ends
     *  the job — and UNBOUNDED since the owner's ruling
     *  the same day (17:14 EST): wall tries never count
     *  toward the error road's 100, and the wall road
     *  itself has no try limit. */
    const val KIND_WALL: String = "wall"

    /** The chain-ending mark: never resumed, and a chain
     *  try carrying it closes the chain at its settle.
     *  The brain road's settle is its own recovery of
     *  record, not an error stop. */
    const val KIND_BRAIN: String = "brain"

    /** The exits a fresh try may pick the job up from. */
    val RESUMABLE_KINDS: Set<String> = setOf(
        KIND_EXCEPTION, KIND_TIMEOUT, KIND_CAP,
        KIND_BLANK, KIND_NO_PROGRESS, KIND_HARNESS_PARK,
        KIND_WALL
    )

    // ---- the chain's endings ----

    const val OUTCOME_FINISHED: String = "finished"
    const val OUTCOME_PARKED_BOUND: String = "parked-bound"
    const val OUTCOME_BRAIN: String = "brain-ended"
    const val OUTCOME_STOPPED: String = "stopped"

    /** TASK-CONTEXT REPAIR (owner instruction 2026-12-05
     *  17:24 EST, items 2, 7 and 9): the chain-ending for a
     *  job whose owner never authorized background
     *  continuation — it stops on its error and PARKS,
     *  preserved whole on the chat (its ask, its tries, its
     *  completed steps), and never re-enters on its own. It
     *  picks back up only when he asks in words (the pickup
     *  reopens it through [reopen]) or when a fresh chain is
     *  started under an explicit background authorization.
     *  A parked chain STAYS in the chat's chain map — unlike
     *  the other endings, which remove it — because the
     *  parked record is the preserved project itself. */
    const val OUTCOME_PARKED_OWNER: String = "parked-owner"

    /** Steps named per try in the note and the report —
     *  the first few by name, the rest as a count, so a
     *  long job's record stays one readable line per try. */
    const val STEPS_NAMED_PER_TRY: Int = 4

    // ---------------- plain words ----------------

    /** The failure in plain words (BUILD 67 discipline:
     *  the failure is named by its class, in her words —
     *  no raw error text ever rides these composers; the
     *  exact settle line lives in the watchdog record). */
    fun plainFailureFor(kind: String): String = when (kind) {
        KIND_EXCEPTION -> "something on this phone went wrong mid-step"
        KIND_TIMEOUT -> "I ran out of time"
        KIND_CAP -> "I went back and forth too many times without getting it done"
        KIND_BLANK -> "I got an empty reply"
        KIND_NO_PROGRESS -> "the results stopped changing"
        KIND_HARNESS_PARK -> "the same step failed again"
        KIND_WALL -> "I couldn’t get past that step"
        KIND_BRAIN -> "neither model replied"
        else -> "the try stopped on an error"
    }

    /** One try's completed steps as a short spoken list:
     *  the first [STEPS_NAMED_PER_TRY] by name, the rest as
     *  a count; "no steps finished" when the try got none
     *  done. Step labels are clipped to one short phrase. */
    fun stepsPhrase(doneSteps: List<String>): String {
        val clean = doneSteps.map { clipStep(it) }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return "no steps finished"
        val named = clean.take(STEPS_NAMED_PER_TRY).joinToString(", ")
        val rest = clean.size - STEPS_NAMED_PER_TRY
        return if (rest > 0) "$named, and $rest more" else named
    }

    /** A step label clipped for the note/report: first
     *  segment only (the settle capture joins title —
     *  detail — target with " — "), whitespace collapsed,
     *  capped. */
    fun clipStep(label: String): String {
        val first = label.substringBefore(" — ").trim().replace(Regex("\\s+"), " ")
        return if (first.length <= 60) first else first.substring(0, 60).trimEnd() + "…"
    }

    // ---------------- the chain record ----------------
    // Shape: {chainId, chatId, ask, createdAt, state,
    //         attempts: [{n, kind, step, doneSteps: [..],
    //                     settleLine, ts}]}
    // state is "active" until a close names the outcome.
    // Only FAILED tries stand in attempts — a finishing
    // try appends no entry, so total tries at a finish =
    // attempts + 1, and at the bound = attempts exactly.

    fun newChain(
        chainId: String,
        chatId: String,
        ask: String,
        now: Long,
        backgroundAuthorized: Boolean = false
    ): JSONObject =
        JSONObject()
            .put("chainId", chainId)
            .put("chatId", chatId)
            .put("ask", ask)
            .put("createdAt", now)
            .put("state", "active")
            .put("backgroundAuthorized", backgroundAuthorized)
            .put("attempts", JSONArray())

    /** True when the ask this chain was started under
     *  carried his explicit authorization for background
     *  continuation (TASK-CONTEXT REPAIR, item 9's second
     *  door — the flag is recorded once at creation by the
     *  settle hook, from the ask itself, through
     *  NovaTaskSwitch.backgroundContinuationAuthorized). */
    fun backgroundAuthorized(chain: JSONObject): Boolean =
        chain.optBoolean("backgroundAuthorized", false)

    /** True when the chain stands PARKED under
     *  [OUTCOME_PARKED_OWNER] — preserved, awaiting his word. */
    fun isParked(chain: JSONObject): Boolean =
        chain.optString("state", "") == OUTCOME_PARKED_OWNER

    /** Reopen a parked chain for his explicit pickup
     *  (item 9's first door): parked-owner → active, so the
     *  picked-up turn's settle continues the same chain.
     *  Returns a NEW chain object; a chain that is not
     *  parked is returned unchanged. */
    fun reopen(chain: JSONObject): JSONObject {
        if (!isParked(chain)) return JSONObject(chain.toString())
        val out = JSONObject(chain.toString())
        out.put("state", "active")
        out.put("backgroundAuthorized", true)
        return out
    }

    fun attemptsOf(chain: JSONObject): JSONArray =
        chain.optJSONArray("attempts") ?: JSONArray()

    fun attemptsUsed(chain: JSONObject): Int = attemptsOf(chain).length()

    fun isActive(chain: JSONObject): Boolean =
        chain.optString("state", "") == "active"

    fun lastAttempt(chain: JSONObject): JSONObject? {
        val arr = attemptsOf(chain)
        return if (arr.length() == 0) null else arr.optJSONObject(arr.length() - 1)
    }

    /** Note one failed try. Returns a NEW chain object
     *  (the chat-record idiom — the seam never mutates
     *  the record it was handed). [settleLine] is the exact
     *  line the try settled with — a RECORD surface value
     *  (it rides the watchdog entry); no chat composer in
     *  this file ever quotes it. */
    fun noteAttempt(
        chain: JSONObject,
        kind: String,
        step: String,
        doneSteps: List<String>,
        settleLine: String,
        now: Long
    ): JSONObject {
        val out = JSONObject(chain.toString())
        val steps = JSONArray()
        for (s in doneSteps) {
            val c = clipStep(s)
            if (c.isNotEmpty()) steps.put(c)
        }
        attemptsOf(out).put(
            JSONObject()
                .put("n", attemptsUsed(out) + 1)
                .put("kind", kind)
                .put("step", clipStep(step))
                .put("doneSteps", steps)
                .put("settleLine", settleLine)
                .put("ts", now)
        )
        return out
    }

    /** Close the chain under [outcome]; returns a NEW
     *  chain object. A closed chain never resumes. */
    fun closeChain(chain: JSONObject, outcome: String): JSONObject {
        val out = JSONObject(chain.toString())
        out.put("state", outcome)
        return out
    }

    /** The ERROR attempts on the chain — every noted try
     *  whose kind is not the wall. The owner's 100 bound
     *  counts these and only these (ruling 2026-11-25
     *  17:14 EST: the wall road has no limit, so a wall
     *  try never spends the error bound, and error tries
     *  never end the wall road). */
    fun errorAttemptsUsed(chain: JSONObject): Int {
        val arr = attemptsOf(chain)
        var n = 0
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("kind", "") != KIND_WALL) n++
        }
        return n
    }

    /** The resume verdict: the chain stands active and
     *  its last failure is a resumable kind. On the WALL
     *  road there is no bound (owner ruling 2026-11-25
     *  17:14 EST) — a wall try always resumes; she keeps
     *  probing until the blocker clears or his stop ends
     *  the job. On the error road the owner's 100 bound
     *  stands exactly as set: the 100th failed ERROR try
     *  never resumes. */
    fun shouldResume(chain: JSONObject): Boolean {
        if (!isActive(chain)) return false
        val last = lastAttempt(chain) ?: return false
        val kind = last.optString("kind", "")
        if (kind !in RESUMABLE_KINDS) return false
        if (kind == KIND_WALL) return true
        return errorAttemptsUsed(chain) < MAX_ATTEMPTS
    }

    /** THE AUTO-RE-ENTRY VERDICT (superseding owner
     *  instruction 2026-12-17): a same-job resumable failure
     *  re-enters on its own — park the checkpoint, pick the
     *  job back up, and work around the failure. The
     *  2026-12-05 explicit-phrase gate no longer holds a
     *  same-job failure parked: [backgroundAuthorized] is
     *  still recorded on the chain for history, but the
     *  verdict is [shouldResume]. His stop, a task switch,
     *  the brain road and the spent bound are decided
     *  BEFORE this verdict in NovaChat's settle hook and
     *  remain final. */
    fun shouldAutoResume(chain: JSONObject): Boolean = shouldResume(chain)

    /** Every step the chain has completed across all its
     *  tries, in order, duplicates standing once — the
     *  already-done the resume note names. */
    fun completedSteps(chain: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = attemptsOf(chain)
        for (i in 0 until arr.length()) {
            val steps = arr.optJSONObject(i)?.optJSONArray("doneSteps") ?: continue
            for (j in 0 until steps.length()) {
                val s = steps.optString(j, "")
                if (s.isNotEmpty() && s !in out) out.add(s)
            }
        }
        return out
    }

    // ---------------- the composers ----------------

    /** The code-attached note a resumed try carries (the
     *  steer mould's bracket form — code's words, never
     *  stored as his message, never read as his word: it
     *  names no wall subject and asks for nothing, so it
     *  cannot pass a gate. A wall resume's park lift is
     *  not the note's doing — it is the settle hook's own
     *  code act when it enqueues the try, per the
     *  2026-11-25 amendment). */
    fun diagnosticPlan(index: Int): String = when (index) {
        0 -> "Read the first diagnostic and check the exact prerequisite with a read-only probe."
        1 -> "Use a different authorized interface. For a shell failure, try the source reader or a registered diagnostic."
        2 -> "Isolate the smallest failing input and compare its expected and actual state."
        else -> "Complete independent checks while waiting for the prerequisite. Recheck it before resuming."
    }

    fun resumeNote(chain: JSONObject, nextAttempt: Int): String {
        val last = lastAttempt(chain)
        val step = last?.optString("step", "") ?: ""
        val kind = last?.optString("kind", "") ?: ""
        val done = completedSteps(chain)
        val doneText = if (done.isEmpty()) {
            "Nothing was completed yet."
        } else {
            "Already done — do not redo these: ${stepsPhrase(done)}."
        }
        val stoppedText = if (step.isNotEmpty()) {
            "What stopped the last try: $step — ${plainFailureFor(kind)}."
        } else {
            "What stopped the last try: ${plainFailureFor(kind)}."
        }
        return "[RESUME — internal context only. Continue the original request from attempt $nextAttempt. " +
            "Do not quote this note or announce a restart. $doneText $stoppedText " +
            diagnosticPlan(chain.optInt("diagnosticIndex", 0)) + " Keep all permission and verification checks. " +
            "Workaround duty: do not repeat the exact failing command or route " +
            "unchanged. First verify where you are and what state the road is " +
            "in (pwd, path/tool availability, the standing probe), inspect the " +
            "failure, split the step into a smaller check, and choose a " +
            "different route, tool, or path that can actually run. For " +
            "terminal or source work, confirm you are in her phone Linux home " +
            "and use ../source (files/linux/source) — never the paired PC " +
            "terminal's working directory. Pick up from there and finish the " +
            "job; if a step needs his approval, ask the way you always do.]"
    }

    fun parkLine(chain: JSONObject): String =
        "I've stopped retrying after ${errorAttemptsUsed(chain)} unsuccessful attempts. I couldn't finish the task."

    fun parkedLine(chain: JSONObject): String =
        if (completedSteps(chain).isEmpty()) "I can pick this up here when you're ready."
        else "I saved where I left off. I can pick it up here when you're ready."

    /** One try's line in the detailed report: what she
     *  did on it, where it stopped, in plain words. */
    fun attemptLine(chain: JSONObject, index: Int): String {
        val a = attemptsOf(chain).optJSONObject(index) ?: return ""
        val n = a.optInt("n", index + 1)
        val step = a.optString("step", "")
        val kind = a.optString("kind", "")
        val steps = mutableListOf<String>()
        val arr = a.optJSONArray("doneSteps")
        if (arr != null) {
            for (j in 0 until arr.length()) steps.add(arr.optString(j, ""))
        }
        val did = stepsPhrase(steps)
        return if (step.isNotEmpty()) {
            "Try $n: I got through $did — then $step stopped it: ${plainFailureFor(kind)}."
        } else {
            "Try $n: I got through $did — then the try stopped: ${plainFailureFor(kind)}."
        }
    }

    // The attempt history stays available in the record, not as a second chat transcript.
    fun reportFor(chain: JSONObject, outcome: String): String = when (outcome) {
        OUTCOME_PARKED_OWNER -> parkedLine(chain)
        OUTCOME_PARKED_BOUND -> parkLine(chain)
        OUTCOME_BRAIN -> "I couldn't get a reply from either model."
        OUTCOME_STOPPED -> "I've stopped."
        OUTCOME_FINISHED -> "I finished it."
        else -> "I couldn't confirm whether it finished."
    }
}

// Keep diagnostics out of chat. Only fixed descriptions and numeric exit codes
// cross this boundary, never commands, paths, credentials or raw tool output.
internal object NovaFailureVoice {
    const val ownVoice = "\\nVOICE AND WORDING: Speak in your own natural voice in every user-facing reply, including ordinary conversation, progress, tool results, errors, recovery, and completion. Decide how to phrase each message from the actual context and evidence. Do not reuse canned templates, fixed opening lines, status labels, or repeated apologies. Preserve the exact facts, uncertainty, and any action the user needs to take, but explain them conversationally and briefly. Do not announce internal recovery steps or budgets unless asked. Vary wording naturally without adding invented details or claiming an action you did not take."\n    const val guidance = "\nWhen something goes wrong, talk to me like a person. Explain what you were doing and what actually happened in one or two short sentences. Use the task's own words. If the cause is unknown, say so. Mention another approach only when you actually tried it or started it. Ask me only for something you really need. Skip status headings, internal budgets, log references, metaphors and recaps unless I ask for diagnostics. When resuming, continue the work directly without announcing a restart.\n"

    fun activity(tool: String, ask: String): String {
        val goal = ask.substringBefore("[RESUME").take(500).lowercase()
        return when (tool.lowercase()) {
            "read_file", "read_window" -> "reading the file"
            "search_files", "grep", "glob" -> "looking for the source code"
            "build_project", "compile_all", "build" -> "building the app"
            "verify", "sandbox_test", "verify_syntax" -> "checking the changes"
            "download", "download_file" -> "downloading the file"
            "shell", "run_command", "debug_run", "linux_exec" -> when {
                listOf("hash","sha256","sha-256","integrity").any { it in goal } -> "checking the file hashes"
                "build" in goal || "apk" in goal -> "working on the build"
                "test" in goal -> "running the tests"
                else -> "running the command"
            }
            else -> "working on this"
        }
    }

    fun explain(tool: String, result: String, ask: String, timeout: Boolean = false, repeated: Boolean = true): String {
        val doing = activity(tool, ask)
        val state = NovaToolStatus.read(result)
        val deadline = if (timeout) "I ran out of time while $doing." else ""
        when (state?.state) {
            NovaToolStatus.State.RUNNING -> return "The command was still running when I last checked. I don't know how it ended yet."
            NovaToolStatus.State.CANCELLED -> return "The command was canceled before I could check the result."
            NovaToolStatus.State.TIMEOUT -> return "The command timed out while I was $doing."
            NovaToolStatus.State.SUCCESS -> return if (timeout) "The last command worked, but I ran out of time before I could finish." else
                "The command worked, but I kept getting the same result while $doing."
            NovaToolStatus.State.UNKNOWN -> return "I couldn't tell whether the command finished while I was $doing."
            else -> Unit
        }
        val detail = if (state == null) result.trim().take(500).lowercase() else
            runCatching { org.json.JSONObject(result).optString("error", "").take(500).lowercase() }.getOrDefault("")
        val problem = when {
            "approval required" in detail || "needsapproval" in detail -> "I need your approval before I can go any further."
            "no build entry" in detail -> "I couldn't find a build script for this project, so the build didn't start."
            "permission denied" in detail || "access denied" in detail -> when (doing) {
                "checking the file hashes" -> "I tried to check the file hashes, but I didn't have permission to run the command."
                "running the command" -> "I didn't have permission to run that command."
                "reading the file" -> "I couldn't read the file because I didn't have permission."
                else -> "I ran into a permissions problem while $doing."
            }
            "no space left" in detail -> "I ran out of storage space while $doing."
            "no such file or directory" in detail -> "I couldn't find a file or folder I needed while $doing."
            "command not found" in detail -> "I couldn't find the command I needed while $doing."
            "device offline" in detail -> "I lost contact with the device while $doing."
            "timed out" in detail || "timeout" == detail -> "I didn't get a response in time while $doing."
            "shell command failed" in detail || state?.state == NovaToolStatus.State.FAILED -> {
                val code = state?.exitCode?.let { " (exit code $it)" }.orEmpty()
                if (doing == "running the command") "The command failed$code. I couldn't tell why."
                else "I was $doing when the command failed$code. I couldn't tell why."
            }
            timeout -> return deadline
            !repeated || detail.startsWith("error") || detail.startsWith("failed") ->
                "Something went wrong while I was $doing. I couldn't tell what caused it."
            else -> return "I kept getting the same result while $doing, so I stopped repeating that step."
        }
        return if (timeout) "$problem I ran out of time before I could finish." else problem
    }
}
