package com.nova.agent

import org.json.JSONObject

/**
 * NovaTaskSwitch — TASK-CONTEXT MANAGEMENT (owner instruction
 * 2026-12-05 17:24 EST, embedded verbatim in the lane charter:
 * "Nova, diagnose and fix your task-context management" —
 * 1. Always prioritize my latest instruction. 2. Do not
 * automatically resume previous tasks. 3. Use historical memory
 * as reference, not as an active command. 4. When I change
 * tasks, stop the previous task safely and switch to the new
 * one. 5. Prevent old queued commands from restarting completed
 * or cancelled tasks. 6. Inspect conversation history, task
 * scheduler, memory retrieval, worker queue and recovery for
 * stale instructions. 7. Preserve unfinished projects without
 * automatically resuming them. 8. Maintain one clearly
 * identified active task. 9. Only resume an old task when I
 * request it or have explicitly authorized background
 * continuation.)
 *
 * THE ROOT CAUSES THIS REPAIRS (found by inspection of the
 * shipped source, named with their evidence in the lane
 * report):
 *  - NovaChat's auto-resume settle hook re-entered a failed
 *    job ON ITS OWN — a fresh QUEUE_DRAIN turn carrying the
 *    job's ORIGINAL ask — up to 100 error tries, and without
 *    any bound at all on the wall road. No request of his and
 *    no background authorization stood behind any of it: an
 *    old instruction re-entered as a new command (against
 *    items 2, 3 and 9).
 *  - The stop roads (NovaChat.requestStop and the send sort's
 *    STOP arm) set stopRequested on RUNNING turns only. A
 *    PENDING context — an enqueued resume try waiting for a
 *    lane — was never stopped or revoked, and the scheduler
 *    drain claimed the next queued context checking only
 *    admission and leases: never whether its task still
 *    stood. A queued command could therefore restart a job
 *    he had cancelled (against item 5). The account-switch
 *    road already cancelled pending contexts where they
 *    stood; the stop road simply never used that seam.
 *  - The send sort's ORDER lane started a new job ALONGSIDE
 *    the running one and nothing anywhere named ONE active
 *    task: his new instruction neither superseded nor safely
 *    stopped the previous task (against items 1, 4 and 8).
 *  - Auto-resume chain records persist on the chat object
 *    with state "active"; nothing reconciled them at start
 *    (NovaJobs.reconcileOnStart does exactly this for durable
 *    jobs), so a chain the process died inside stood
 *    mislabelled "active" forever (against items 6, 7, 8).
 *
 * This file is the pure seam (no Android, no store — the
 * NovaTurnWall / NovaAutoResume pattern): the two owner-word
 * matchers, the startup chain reconcile, the active-task
 * record's JSON legs, and the plain-words composers. NovaChat
 * holds the wiring. Verified-good findings of the same
 * inspection stand in the lane report (history briefs already
 * ride framed reference-only; the turn registry is in-memory
 * and dies with the process; NovaWorkService stores no work of
 * its own; durable QUEUED jobs are never dispatched at start;
 * NovaRecovery replays no task) — they needed no repair and
 * got none.
 */
object NovaTaskSwitch {

    // ---------------- his explicit resume request (item 9, first door) ----------------

    /** Whole-message resume phrases: the message, normalised
     *  (lowercase, trimmed, trailing punctuation stripped, a
     *  leading or trailing "please" stripped), IS one of
     *  these — nothing longer, nothing embedded. A message
     *  that merely CONTAINS a resume word ("continue reading
     *  the article about resumes") is a new instruction about
     *  something else, never a pickup: the matcher is anchored
     *  to the whole message by construction, and it is only
     *  ever applied to a message HE just sent. */
    private val RESUME_WHOLE: Set<String> = setOf(
        "continue", "resume", "keep going", "carry on", "go on",
        "pick it up", "pick it back up", "resume it", "continue it",
        "finish it", "finish the job", "finish that job",
        "resume the job", "continue the job", "restart the job",
        "pick up the job", "continue my job", "resume my job",
        "continue where you left off", "resume where you left off",
        "continue where i left off", "go back to it",
        "go back to the job", "get back to it", "get back to the job"
    )

    /** The verb + object form: "continue the build",
     *  "resume that task", "finish my work" — a resume verb,
     *  one determiner, one task noun, and nothing after. */
    private val RESUME_VERBS: Set<String> = setOf("continue", "resume", "finish", "restart")
    private val RESUME_DETERMINERS: Set<String> = setOf("the", "that", "this", "my", "it")
    private val RESUME_NOUNS: Set<String> = setOf("job", "task", "work", "build", "one")

    private fun normaliseResumeText(text: String): String {
        var t = text.trim().lowercase()
            .replace(Regex("[.!?…]+$"), "").trim()
        if (t.startsWith("please ")) t = t.removePrefix("please ").trim()
        if (t.endsWith(" please")) t = t.removeSuffix(" please").trim()
        return t.replace(Regex("\\s+"), " ")
    }

    /** True only when [text] — a message the owner just sent —
     *  is, whole, an explicit request to pick a parked task
     *  back up. Conservative by design: a miss costs one
     *  clarifying exchange; a false hit would spend his turn
     *  on a task he did not ask to resume. */
    fun explicitResumeAsk(text: String): Boolean {
        val t = normaliseResumeText(text)
        if (t.isEmpty()) return false
        if (t in RESUME_WHOLE) return true
        val words = t.split(" ")
        if (words.size == 3 && words[0] in RESUME_VERBS &&
            words[1] in RESUME_DETERMINERS && words[2] in RESUME_NOUNS
        ) return true
        return false
    }

    // ---------------- his explicit background authorization (item 9, second door) ----------------

    /** The phrases that, standing in the ask a job STARTS
     *  with, are his explicit authorization for that job to
     *  continue in the background — the only road on which an
     *  auto-resume chain may still re-enter on its own
     *  (NovaAutoResume.shouldAutoResume reads the chain's
     *  recorded flag; this matcher is read once, at the
     *  chain's creation, from the ask itself). Substring over
     *  the normalised ask: an authorization is a clause of
     *  his instruction, not the whole message. */
    private val BACKGROUND_PHRASES: List<String> = listOf(
        "in the background",
        "keep going until",
        "keep working until",
        "don't stop until",
        "do not stop until",
        "until it's done",
        "until its done",
        "until it is done",
        "until it's finished",
        "until its finished",
        "until it is finished",
        "until the job is done",
        "until the job is finished",
        "work on it until",
        "keep at it until"
    )

    /** True when [ask] explicitly authorizes background
     *  continuation for the job it starts. */
    fun backgroundContinuationAuthorized(ask: String): Boolean {
        val t = ask.lowercase().replace(Regex("\\s+"), " ")
        return BACKGROUND_PHRASES.any { t.contains(it) }
    }

    // ---------------- the startup chain reconcile (items 6, 7, 8) ----------------

    /**
     * The restart sweep over one chat's chain map (the
     * NovaJobs.reconcileOnStart discipline, for chains): at a
     * start, NO chain is running — the turn registry is
     * in-memory and died with the process — so a chain still
     * labelled "active" is stale state. It closes as
     * PARKED-OWNER: preserved whole (its ask, its tries, its
     * completed steps — the unfinished project stands), never
     * re-enqueued, resumable only by his explicit word.
     * Returns the NEW map and how many chains the sweep
     * parked. Idempotent: a second sweep parks nothing.
     */
    fun reconcileChains(chains: JSONObject): Pair<JSONObject, Int> {
        val out = JSONObject(chains.toString())
        var parked = 0
        val keys = out.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val chain = out.optJSONObject(k) ?: continue
            if (NovaAutoResume.isActive(chain)) {
                out.put(k, NovaAutoResume.closeChain(chain, NovaAutoResume.OUTCOME_PARKED_OWNER))
                parked++
            }
        }
        return out to parked
    }

    // ---------------- the one active task (items 1, 8) ----------------

    /** The chat record's active-task keys. The record names
     *  the ONE work task his latest instruction set running
     *  on this chat: written when an owner work turn claims,
     *  cleared when that turn settles. Talk turns are not
     *  tasks and never write it; machine/cron turns are his
     *  armed automations, not his chat instruction, and never
     *  write it either. */
    const val ACTIVE_TASK_TURN = "activeTaskTurnId"
    const val ACTIVE_TASK_ASK = "activeTaskAsk"
    const val ACTIVE_TASK_SINCE = "activeTaskSince"

    /** Stamp [chat] with [turnId] as its active task (the
     *  chat-record leg: the caller holds the chat object
     *  under NovaStore.mutate, the shipped pattern). */
    fun activeTaskWrite(chat: JSONObject, turnId: String, ask: String, now: Long) {
        chat.put(ACTIVE_TASK_TURN, turnId)
        chat.put(ACTIVE_TASK_ASK, ask)
        chat.put(ACTIVE_TASK_SINCE, now)
    }

    /** Clear [chat]'s active-task stamp, but only when it
     *  names [turnId] — a settling task never clears a newer
     *  task's stamp (the latest instruction's claim already
     *  overwrote it). */
    fun activeTaskClear(chat: JSONObject, turnId: String) {
        if (chat.optString(ACTIVE_TASK_TURN, "") == turnId) {
            chat.remove(ACTIVE_TASK_TURN)
            chat.remove(ACTIVE_TASK_ASK)
            chat.remove(ACTIVE_TASK_SINCE)
        }
    }

    /** The chat's active task's turn id, or "" when no work
     *  task stands active on it. */
    fun activeTaskIdOf(chat: JSONObject): String =
        chat.optString(ACTIVE_TASK_TURN, "")

    // ---------------- plain words ----------------

    /** The ONE line that names a task switch in the chat:
     *  what was stopped, that it stands preserved and will
     *  not restart on its own, and that the new instruction
     *  is the task now. [oldAsk] is the stopped task's own
     *  first line, clipped. */
    fun switchLine(oldAsk: String): String {
        val first = oldAsk.lineSequence().firstOrNull()?.trim()?.replace(Regex("\\s+"), " ") ?: ""
        val clipped = if (first.length <= 60) first else first.substring(0, 60).trimEnd() + "…"
        val what = if (clipped.isEmpty()) "the job I was on" else "\"$clipped\""
        return "You changed tasks, so I stopped $what where it stood — it stands " +
            "unfinished in this chat and won't pick back up on its own. " +
            "This new one is the job I'm on now."
    }
}
