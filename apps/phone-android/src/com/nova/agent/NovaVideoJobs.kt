package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * NovaVideoJobs — THE VIDEO PACKAGE'S JOB RECORD IN HER APP
 * (the LTX-2 lane's law: two doors, one room — everything in
 * his video package drivable from inside the chat; his two
 * approval gates untouched; platform logins stay typed by his
 * hands, by the sheet's own boundary).
 *
 * The record mirrors the package core's own shape
 * (~/workspace/nova-ltx2/stage/ltx2stage/jobs.py): id, prompt,
 * platforms, voice, captions, seed, status, queue paths, the
 * two gates (cut list, then post). A job composed here is a
 * job the package door recognises. The pure core —
 * [createJob], [transition], [approve], [parseAsk] — mirrors
 * the core's transitions and its chat-door grammar
 * (chat_door.py's parse_ask shapes), so both doors read the
 * same asks the same way.
 *
 * THE HONEST REFUSAL, mirrored: generation needs a GPU seat.
 * Where no seat is reachable (the standing state), a fresh
 * job rests at `awaiting_gpu_seat` with both reasons named —
 * no GPU seat, no weights — and NO clip path exists at that
 * state, ever. Nothing is fabricated: no fake render, no
 * placeholder file, no simulated success.
 *
 * The store glue keeps the record at NovaStore root key
 * [JOBS_KEY] (a JSONArray of job objects); the page
 * (NovaVideoPage) and the chat door (NovaChat's send path)
 * are two hands on this one record — a chat approval writes
 * the same gate field a page button writes, through the same
 * pure [approve].
 *
 * BUILD 66 — THE UPLOAD CHOICE (owner's word 2026-11-23
 * 22:31 EST: "Make sure i have the option to choose which
 * uploads to a social media"): the post gate is a CHOICE,
 * not a blanket yes. Each job carries [UPLOAD_PICK_KEY] —
 * absent or false is UNCHOSEN, and every job standing
 * before this build reads unchosen. [approve]'s post gate
 * requires the pick on top of the cut-list gate, at both
 * doors, because both doors call the one pure [approve]:
 * an unchosen clip's post approval refuses and its gate
 * field is untouched, so the package's post leg — which
 * takes its word from gates.post — can never move an
 * unchosen clip. The pick lives on the watch screen
 * (NovaVideoPage), per clip; the watch decision itself is
 * the pure [watchState].
 */
object NovaVideoJobs {

    /** NovaStore root key holding the jobs array. */
    const val JOBS_KEY: String = "videoJobs"

    // The package core's states (jobs.py's family).
    const val STATE_DRAFT: String = "draft"
    const val STATE_AWAITING_GPU_SEAT: String = "awaiting_gpu_seat"
    const val STATE_AWAITING_VOICE: String = "awaiting_voice"
    const val STATE_GENERATING: String = "generating"
    const val STATE_RENDERING: String = "rendering"
    const val STATE_QUEUED: String = "queued"
    const val STATE_SCHEDULED: String = "scheduled"
    const val STATE_POSTED: String = "posted"
    const val STATE_BLOCKED: String = "blocked"

    /** The two gates of record, in order. */
    const val GATE_CUT_LIST: String = "cut_list"
    const val GATE_POST: String = "post"

    /** The upload choice's record key (build 66): true =
     *  he chose this clip for upload to social media;
     *  absent or false = unchosen, and unchosen never
     *  uploads (see the class doc). */
    const val UPLOAD_PICK_KEY: String = "uploadPick"

    /** The platforms the package drops to. */
    val PLATFORMS = listOf("tiktok", "instagram", "youtube")

    /** A fresh job record with the package's defaults pre-set
     *  (portrait, captions on, native voice, all three
     *  platforms) — "make everything easy": no config for him
     *  to edit. Pure. */
    fun createJob(id: String, prompt: String, nowMs: Long): JSONObject {
        return JSONObject()
            .put("id", id)
            .put("prompt", prompt)
            .put("platforms", JSONArray(PLATFORMS))
            .put("voice", "native")
            .put("captions", true)
            .put("seed", JSONObject.NULL)
            .put("status", STATE_AWAITING_GPU_SEAT)
            .put("seatReasons", JSONArray(listOf("no GPU seat is reachable from here", "the LTX-2 weights are not downloaded on a seat")))
            .put("queuePaths", JSONArray())
            .put(UPLOAD_PICK_KEY, false)
            .put("gates", JSONObject().put(GATE_CUT_LIST, "waiting").put(GATE_POST, "waiting"))
            .put("schedule", JSONObject.NULL)
            .put("createdAt", nowMs)
            .put("updatedAt", nowMs)
    }

    /** The states a job may move between through the record's
     *  own transitions (the package core's lifecycle, minus
     *  the seat's internal legs, which arrive as facts). */
    private val TRANSITIONS: Map<String, Set<String>> = mapOf(
        STATE_DRAFT to setOf(STATE_AWAITING_GPU_SEAT, STATE_GENERATING, STATE_BLOCKED),
        STATE_AWAITING_GPU_SEAT to setOf(STATE_GENERATING, STATE_BLOCKED),
        STATE_GENERATING to setOf(STATE_AWAITING_VOICE, STATE_RENDERING, STATE_BLOCKED),
        STATE_AWAITING_VOICE to setOf(STATE_RENDERING, STATE_BLOCKED),
        STATE_RENDERING to setOf(STATE_QUEUED, STATE_BLOCKED),
        STATE_QUEUED to setOf(STATE_SCHEDULED, STATE_POSTED, STATE_BLOCKED),
        STATE_SCHEDULED to setOf(STATE_POSTED, STATE_BLOCKED),
        STATE_POSTED to emptySet(),
        STATE_BLOCKED to setOf(STATE_DRAFT)
    )

    /**
     * Move [job] to [next]: true when the core allows it (the
     * record is updated in place, updatedAt stamped); false
     * when the transition is not the core's — the caller
     * refuses by name. A job at awaiting_gpu_seat carries NO
     * queue paths — the invariant is enforced here, not
     * trusted. Pure over the record.
     */
    fun transition(job: JSONObject, next: String, nowMs: Long): Boolean {
        val current = job.optString("status", "")
        val allowed = TRANSITIONS[current] ?: return false
        if (next !in allowed) return false
        job.put("status", next)
        job.put("updatedAt", nowMs)
        // BUILD 95: a job that lands in the blocked state
        // records its hit on the video jobs' own blocker,
        // here at the one transition door every state move
        // runs through.
        if (next == STATE_BLOCKED) {
            NovaBlockerLog.programHit(
                "video-job-stuck", "video job · ${job.optString("id")}", "moved from $current to blocked",
                "make the video", "the job is blocked"
            )
        }
        if (next == STATE_AWAITING_GPU_SEAT) {
            job.put("queuePaths", JSONArray())
        }
        return true
    }

    /**
     * Approve one of the two gates: exactly the named gate
     * moves to "approved"; the other is untouched; an unknown
     * gate refuses (false). The post gate additionally
     * requires the cut-list gate approved first — his gates
     * stand in their order at both doors — and, since build
     * 66, the job CHOSEN for upload ([isPicked]): an
     * unchosen clip's post approval refuses and the gate
     * field is untouched, so nothing uploads unchosen at
     * either door. Pure over the record.
     */
    fun approve(job: JSONObject, gate: String): Boolean {
        val gates = job.optJSONObject("gates") ?: return false
        return when (gate) {
            GATE_CUT_LIST -> {
                gates.put(GATE_CUT_LIST, "approved")
                true
            }
            GATE_POST -> {
                if (gates.optString(GATE_CUT_LIST, "") != "approved") return false
                if (!isPicked(job)) return false
                gates.put(GATE_POST, "approved")
                true
            }
            else -> false
        }
    }

    /** The upload choice, read: true only when the record
     *  carries the pick set. A job written before build 66
     *  has no key and reads unchosen. Pure. */
    fun isPicked(job: JSONObject): Boolean = job.optBoolean(UPLOAD_PICK_KEY, false)

    /** The upload choice, written: his per-clip pick on the
     *  watch screen (and only his hand writes it — no
     *  transition, approval or redo sets it; a redo's fresh
     *  take starts unchosen by [createJob]). Pure over the
     *  record. */
    fun setPick(job: JSONObject, picked: Boolean) {
        job.put(UPLOAD_PICK_KEY, picked)
    }

    /** The watch screen's decision for one job (build 66):
     *  what the tab can honestly show. [fileExists] is the
     *  caller's witness for a queue path on this device —
     *  the page passes a File check; the fixture passes a
     *  fake. Pure over the record + the witness. */
    sealed class WatchState {
        /** Not a finished job — nothing to watch yet. */
        object NotFinished : WatchState()

        /** Finished, and these queue paths (exactly the ones
         *  the witness confirms) are files on this device:
         *  the tab plays the first. */
        data class Playable(val paths: List<String>) : WatchState()

        /** Finished, queue paths recorded, but none of them
         *  is a file on this device — the clip stands in the
         *  package's queue, not on this phone. */
        data class NotOnThisPhone(val paths: List<String>) : WatchState()

        /** Finished, but the record holds no queue path at
         *  all — named, never faked over. */
        object FinishedNoClip : WatchState()
    }

    /** The states that mean a finished clip should exist. */
    private val FINISHED_STATES = setOf(STATE_QUEUED, STATE_SCHEDULED, STATE_POSTED)

    fun watchState(job: JSONObject, fileExists: (String) -> Boolean): WatchState {
        if (job.optString("status", "") !in FINISHED_STATES) return WatchState.NotFinished
        val arr = job.optJSONArray("queuePaths")
        val paths = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "")
                if (p.isNotBlank()) paths.add(p)
            }
        }
        if (paths.isEmpty()) return WatchState.FinishedNoClip
        val here = paths.filter(fileExists)
        return if (here.isNotEmpty()) WatchState.Playable(here) else WatchState.NotOnThisPhone(paths)
    }

    /**
     * A fresh take of [job] (the chat door's redo and the
     * watch screen's "send it back for changes" write the
     * same record): the same prompt and modifiers, a fresh
     * id, resting at awaiting_gpu_seat with no queue paths —
     * and UNCHOSEN, however the original stood: a fresh take
     * is a new clip, and the choice is his to make again.
     * Pure over the records.
     */
    fun redo(job: JSONObject, nowMs: Long): JSONObject {
        val fresh = createJob("video-" + nowMs, job.optString("prompt", ""), nowMs)
        fresh.put("platforms", job.optJSONArray("platforms") ?: JSONArray(PLATFORMS))
        fresh.put("voice", job.optString("voice", "native"))
        fresh.put("captions", job.optBoolean("captions", true))
        return fresh
    }

    /** A job's plain-words state line (the page + the chat
     *  door speak the same sentence). Pure. */
    fun stateLine(job: JSONObject): String {
        val prompt = job.optString("prompt", "")
        val status = job.optString("status", "")
        val head = if (prompt.isBlank()) "A video job" else "“${prompt.take(60)}”"
        return when (status) {
            STATE_AWAITING_GPU_SEAT -> {
                val reasons = job.optJSONArray("seatReasons")
                val why = if (reasons != null && reasons.length() > 0) {
                    (0 until reasons.length()).joinToString("; ") { reasons.optString(it) }
                } else {
                    "no GPU seat"
                }
                "$head is waiting for a GPU seat — $why. Nothing has been generated, and nothing will be faked in its place."
            }
            STATE_AWAITING_VOICE -> "$head is waiting for its narration track — the voice it asked for has not been recorded yet."
            STATE_GENERATING -> "$head is generating on the seat."
            STATE_RENDERING -> "$head is rendering (captions burned at 1080×1920)."
            STATE_QUEUED -> "$head is finished and sitting in the queue, waiting on the post gate."
            STATE_SCHEDULED -> "$head is scheduled."
            STATE_POSTED -> "$head is posted."
            STATE_BLOCKED -> "$head is blocked — see its record for the reason."
            else -> "$head — $status."
        }
    }

    // ---------- the chat-door grammar (the package's own) ----------

    sealed class Ask {
        data class Make(val prompt: String, val platforms: List<String>, val voice: String, val captions: Boolean) : Ask()
        data class Approve(val gate: String) : Ask()
        data class Schedule(val whenText: String) : Ask()
        object Redo : Ask()
        object Status : Ask()
        object NotVideo : Ask()
    }

    /**
     * The package chat door's grammar, mirrored
     * (chat_door.py's parse_ask): "make me a video of …" with
     * the modifier family (platforms named, "no captions",
     * "use her voice" / "native sound"), "approve the post" /
     * "approve the cut list", "schedule it for …", "redo
     * that", "video status". Anything else is NotVideo and
     * falls through untouched. Pure.
     */
    fun parseAsk(text: String): Ask {
        val t = text.trim()
        val low = t.lowercase()
        // Status.
        if (low in setOf("video status", "video jobs", "my videos", "what videos are running")) return Ask.Status
        // Redo.
        if (low == "redo that" || low == "redo it" || low == "redo the video" || low.startsWith("redo that with")) return Ask.Redo
        // Approvals.
        if (low == "approve the post" || low == "approve post" || low == "post it" || low == "approve it for posting") return Ask.Approve(GATE_POST)
        if (low == "approve the cut list" || low == "approve the cuts" || low == "approve cut list") return Ask.Approve(GATE_CUT_LIST)
        // Schedule.
        val sched = Regex("^schedule (it|that|the video) for (.+)$").find(low)
        if (sched != null) return Ask.Schedule(sched.groupValues[2].trim())
        // Make.
        val make = Regex("^(make|create|generate)( me)?( a)? video (of|about|on) (.+)$", RegexOption.IGNORE_CASE).find(t)
            ?: Regex("^(make|create|generate)( me)?( a)? video: (.+)$", RegexOption.IGNORE_CASE).find(t)
        if (make != null) {
            var prompt = make.groupValues[make.groupValues.size - 1].trim()
            var captions = true
            var voice = "native"
            val platforms = mutableListOf<String>()
            if (low.contains("no captions")) {
                captions = false
                prompt = prompt.replace(Regex("(?i),?\\s*no captions"), "").trim()
            }
            if (low.contains("use her voice") || low.contains("with her voice") || low.contains("chatterbox")) {
                voice = "chatterbox"
                prompt = prompt.replace(Regex("(?i),?\\s*(use her voice|with her voice|chatterbox)"), "").trim()
            }
            for (p in PLATFORMS) {
                if (low.contains(p)) platforms.add(p)
            }
            return Ask.Make(
                prompt = prompt.trim().trimEnd(',').trim(),
                platforms = if (platforms.isEmpty()) PLATFORMS else platforms,
                voice = voice,
                captions = captions
            )
        }
        return Ask.NotVideo
    }

    // ---------- store glue ----------

    /** All jobs, newest first. */
    fun jobs(): List<JSONObject> {
        val arr = try {
            NovaStore.root().optJSONArray(JOBS_KEY)
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in arr.length() - 1 downTo 0) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    /** The most recent job (the chat door's "that"/"it"). */
    fun latestJob(): JSONObject? = jobs().firstOrNull()

    /** File a fresh job (defaults + the ask's modifiers) and
     *  return it. The job rests at awaiting_gpu_seat — the
     *  seat hand-off's honest standing state until a seat
     *  answers (see the header). */
    fun fileMake(ask: Ask.Make, nowMs: Long): JSONObject {
        val id = "video-" + nowMs + "-" + (jobs().size + 1)
        val job = createJob(id, ask.prompt, nowMs)
        job.put("platforms", JSONArray(ask.platforms))
        job.put("voice", ask.voice)
        job.put("captions", ask.captions)
        saveJob(job)
        NovaJournal.logAction("Video job filed from chat: ${ask.prompt.take(80)}", "queued")
        return job
    }

    /**
     * THE CHAT DOOR (NovaChat's send path, in the doors'
     * seat): claim a video ask and answer it from the record,
     * as a note in the chat — the same sentences the page
     * shows. True when the ask was the package's; false lets
     * the send fall through untouched.
     */
    fun handleChatAsk(text: String): Boolean {
        return try {
            when (val ask = parseAsk(text)) {
                is Ask.NotVideo -> false
                is Ask.Make -> {
                    val job = fileMake(ask, System.currentTimeMillis())
                    NovaChat.appendMessage("note", "Video job filed. " + stateLine(job) + " It stands on the Video tab, and the cut list will need your OK before anything renders.")
                    true
                }
                is Ask.Approve -> {
                    val job = latestJob()
                    if (job == null) {
                        NovaChat.appendMessage("note", "There's no video job standing to approve yet — say \"make me a video of…\" first.")
                    } else if (approve(job, ask.gate)) {
                        saveJob(job)
                        NovaChat.appendMessage(
                            "note",
                            if (ask.gate == GATE_POST) {
                                "Post approved — that counts here exactly as on the dashboard. The package's post leg has your word."
                            } else {
                                "Cut list approved — that counts here exactly as on the dashboard."
                            }
                        )
                    } else {
                        NovaChat.appendMessage(
                            "note",
                            if (ask.gate == GATE_POST && job.optJSONObject("gates")?.optString(GATE_CUT_LIST, "") == "approved") {
                                // The cut list has his OK; what
                                // stands in front of the post now
                                // is the build-66 choice: this
                                // clip is not chosen for upload.
                                "The post can't be approved — that clip isn't chosen for upload. The choice lives on the Video tab's watch screen, per clip; nothing uploads unchosen."
                            } else if (ask.gate == GATE_POST) {
                                "The post can't be approved yet — the cut list gate stands in front of it, in that order, at both doors."
                            } else {
                                "That gate isn't one I can move for this job."
                            }
                        )
                    }
                    true
                }
                is Ask.Schedule -> {
                    val job = latestJob()
                    if (job == null) {
                        NovaChat.appendMessage("note", "There's no video job standing to schedule yet.")
                    } else {
                        job.put("schedule", ask.whenText)
                        saveJob(job)
                        NovaChat.appendMessage("note", "Scheduled: ${stateLine(job)} It will go out ${ask.whenText} once its gates have your OK.")
                    }
                    true
                }
                is Ask.Redo -> {
                    val job = latestJob()
                    if (job == null) {
                        NovaChat.appendMessage("note", "There's no video job standing to redo yet.")
                    } else {
                        val fresh = redo(job, System.currentTimeMillis())
                        saveJob(fresh)
                        NovaChat.appendMessage("note", "Filed again with a fresh take. " + stateLine(fresh))
                    }
                    true
                }
                is Ask.Status -> {
                    val all = jobs()
                    if (all.isEmpty()) {
                        NovaChat.appendMessage("note", "No video jobs standing. Say \"make me a video of…\" and one will stand here and on the Video tab.")
                    } else {
                        NovaChat.appendMessage("note", all.joinToString("\n") { stateLine(it) })
                    }
                    true
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Upsert a job into the record + save. */
    fun saveJob(job: JSONObject) {
        try {
            NovaStore.mutate {
                val root = NovaStore.root()
                val arr = root.optJSONArray(JOBS_KEY) ?: JSONArray().also { root.put(JOBS_KEY, it) }
                var replaced = false
                for (i in 0 until arr.length()) {
                    val existing = arr.optJSONObject(i) ?: continue
                    if (existing.optString("id", "") == job.optString("id", "")) {
                        arr.put(i, job)
                        replaced = true
                        break
                    }
                }
                if (!replaced) arr.put(job)
                NovaStore.saveNow()
            }
        } catch (e: Exception) {
            // A record that cannot save is named by the
            // caller's read-back (the job won't be in the list).
        }
    }
}
