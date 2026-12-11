package com.nova.agent

import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.VideoView
import java.io.File

/**
 * NovaVideoPage — the Video tab: the in-app face of his video
 * package (AutoSocial Studio + the LTX-2 generate stage). Two
 * doors, one room: this page and the chat door (NovaVideoJobs
 * .parseAsk in NovaChat's send path) are two hands on the
 * SAME job record — a job started at either door is visible
 * and continuable at the other, and an approval given here
 * writes the same gate field a chat approval writes.
 *
 * BUILD 66 — THE TAB STANDS ON ITS OWN (owner's words
 * 2026-11-23: "Cuz I need that in there" / "So its going to
 * have a chat bar so I can tell it what I want" / "both
 * places right inside the tab and inside the chat
 * messages"): the page gains (a) its own chat bar — the bar
 * sends through NovaChat.sendUser, the composer's own door,
 * so a video ask typed here is claimed by the same doors'
 * seat as one typed in chat, and anything else runs her
 * ordinary turn machinery; (b) THE WATCH SCREEN, in the
 * approved preview's form (pipeline-preview.html tab 4,
 * "Watch before it sends"): a finished clip that is a file
 * on this phone PLAYS here, in the tab, with the gates
 * under the player; and (c) THE UPLOAD CHOICE (his word
 * 22:31 EST): per clip, his pick on the watch screen —
 * NovaVideoJobs' post gate requires it, so nothing uploads
 * unchosen, at either door.
 *
 * The page renders only what the record honestly holds.
 * A player is built ONLY for a queue path that exists as a
 * file on this device (NovaVideoJobs.watchState is the
 * decision); a finished clip that stands in the package's
 * queue but not on this phone is named as such — no watch,
 * no send from here — and nothing is generated, rendered
 * or posted FROM the page beyond the gates his taps move.
 */
object NovaVideoPage {

    fun videoPage(act: NovaMainActivity, box: LinearLayout) {
        // BUILD 67 (the clip delivery leg): before the page
        // reads the record, land any package clips standing
        // in Downloads with their delivery records — a
        // finished clip that arrived on this phone joins its
        // job here, so the watch screen below reads it
        // Playable from the standing record law.
        try { NovaVideoDelivery.scanDownloads(act, System.currentTimeMillis()) } catch (e: Exception) { }
        NovaScreens.bodyText(
            act, box,
            "Your video package, in here. Tell me what you want in the bar at the bottom, or in chat — " +
                "same jobs, same gates, either door. Generation runs on the package's GPU seat; a job with no seat waits at that state, named, " +
                "and nothing is ever faked in its place. A finished clip plays here first, and posting always waits on your word."
        )
        val jobs = NovaVideoJobs.jobs()
        if (jobs.isEmpty()) {
            NovaScreens.mutedText(
                act, box,
                "No video jobs yet. Tell me here or in chat — \"make me a video of…\" — and the job will stand here."
            )
            chatBar(act, box)
            return
        }
        NovaScreens.section(act, box, "Video jobs")
        var anyFinished = false
        for (job in jobs) {
            val prompt = job.optString("prompt", "")
            NovaScreens.bodyText(act, box, if (prompt.isBlank()) "Video job" else "“${prompt.take(80)}”")
            NovaScreens.mutedText(act, box, NovaVideoJobs.stateLine(job))
            val platforms = job.optJSONArray("platforms")
            if (platforms != null && platforms.length() > 0) {
                NovaScreens.mutedText(
                    act, box,
                    "For: " + (0 until platforms.length()).joinToString(", ") { platforms.optString(it) } +
                        " · Voice: " + job.optString("voice", "native") +
                        " · Captions: " + if (job.optBoolean("captions", true)) "on" else "off"
                )
            }
            val gates = job.optJSONObject("gates")
            if (gates != null &&
                gates.optString(NovaVideoJobs.GATE_CUT_LIST, "") == "waiting" &&
                job.optString("status", "") == NovaVideoJobs.STATE_QUEUED
            ) {
                NovaScreens.secondaryButton(act, box, "Approve the cut list") {
                    NovaVideoJobs.approve(job, NovaVideoJobs.GATE_CUT_LIST)
                    NovaVideoJobs.saveJob(job)
                    act.show("video")
                }
            }
            when (val watch = NovaVideoJobs.watchState(job) { File(it).isFile }) {
                is NovaVideoJobs.WatchState.Playable -> {
                    anyFinished = true
                    watchBlock(act, box, job, watch.paths)
                }
                is NovaVideoJobs.WatchState.NotOnThisPhone -> {
                    anyFinished = true
                    NovaScreens.mutedText(
                        act, box,
                        "The finished clip stands in the package's queue — " +
                            watch.paths.joinToString("; ") +
                            " — but it isn't on this phone to watch yet. No watch, no send: the post gate opens here once the clip is here to watch."
                    )
                    pickRow(act, box, job)
                }
                NovaVideoJobs.WatchState.FinishedNoClip -> {
                    anyFinished = true
                    NovaScreens.mutedText(
                        act, box,
                        "This job reads finished but its record holds no clip — nothing to watch, and nothing will be faked in its place."
                    )
                }
                NovaVideoJobs.WatchState.NotFinished -> {
                    // No watch block: the state line above says
                    // where the job stands.
                }
            }
        }
        if (!anyFinished) {
            NovaScreens.mutedText(
                act, box,
                "Nothing to watch yet — when a job finishes, its clip stands here to watch before anything sends."
            )
        }
        chatBar(act, box)
    }

    /**
     * The watch screen for one finished clip that is on this
     * phone: the player (the preview's 9:16 portrait form,
     * tap to play), the fact rows under it, then the gates —
     * the pick, and under the player the post approval in
     * the design's words, present only when the clip is
     * chosen and its cut list has his OK.
     */
    private fun watchBlock(act: NovaMainActivity, box: LinearLayout, job: org.json.JSONObject, paths: List<String>) {
        NovaScreens.section(act, box, "Watch before it sends")
        val path = paths.first()
        val file = File(path)
        val width = act.resources.displayMetrics.widthPixels - NovaUi.dp(act, 32)
        val player = VideoView(act)
        player.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, if (width > 0) width * 16 / 9 else NovaUi.dp(act, 420)
        )
        val controller = MediaController(act)
        player.setMediaController(controller)
        controller.setAnchorView(player)
        player.setVideoPath(path)
        box.addView(player)
        NovaScreens.mutedText(act, box, "File: ${file.name} · ${file.length()} bytes")
        NovaScreens.mutedText(
            act, box,
            "Captions: " + if (job.optBoolean("captions", true)) "on" else "off" +
                " · Voice: " + job.optString("voice", "native")
        )
        if (job.optString("status", "") == NovaVideoJobs.STATE_POSTED) {
            NovaScreens.mutedText(act, box, "Posted — this one is already out.")
            return
        }
        pickRow(act, box, job)
        val gates = job.optJSONObject("gates")
        val postState = gates?.optString(NovaVideoJobs.GATE_POST, "") ?: ""
        val cutApproved = gates?.optString(NovaVideoJobs.GATE_CUT_LIST, "") == "approved"
        if (postState == "approved") {
            NovaScreens.mutedText(act, box, "Chosen for upload — the post has your OK.")
        } else if (postState == "waiting" && cutApproved && NovaVideoJobs.isPicked(job) &&
            job.optString("status", "") == NovaVideoJobs.STATE_QUEUED
        ) {
            NovaScreens.secondaryButton(act, box, "I've watched it — post it") {
                NovaVideoJobs.approve(job, NovaVideoJobs.GATE_POST)
                NovaVideoJobs.saveJob(job)
                act.show("video")
            }
        } else if (postState == "waiting" && cutApproved && !NovaVideoJobs.isPicked(job)) {
            NovaScreens.mutedText(act, box, "Not chosen — it will not upload. Choose it above when you're ready.")
        }
        NovaScreens.secondaryButton(act, box, "Send it back for changes") {
            val fresh = NovaVideoJobs.redo(job, System.currentTimeMillis())
            NovaVideoJobs.saveJob(fresh)
            act.show("video")
        }
    }

    /**
     * The upload choice, per clip: his pick, written through
     * the record's own seam and saved. A chosen clip can be
     * taken back the same way — the choice is his until the
     * post gate moves, and the gate itself refuses an
     * unchosen clip at both doors.
     */
    private fun pickRow(act: NovaMainActivity, box: LinearLayout, job: org.json.JSONObject) {
        if (job.optString("status", "") == NovaVideoJobs.STATE_POSTED) return
        // Once the post gate has his OK the choice is spent —
        // the toggle retires with it (the gate line in the
        // watch block says the post has his OK).
        if (job.optJSONObject("gates")?.optString(NovaVideoJobs.GATE_POST, "") == "approved") return
        if (NovaVideoJobs.isPicked(job)) {
            NovaScreens.secondaryButton(act, box, "Chosen for upload — tap to take it back") {
                NovaVideoJobs.setPick(job, false)
                NovaVideoJobs.saveJob(job)
                act.show("video")
            }
        } else {
            NovaScreens.secondaryButton(act, box, "Choose this clip for upload") {
                NovaVideoJobs.setPick(job, true)
                NovaVideoJobs.saveJob(job)
                act.show("video")
            }
        }
    }

    /**
     * The tab's own chat bar: an input + Send at the foot of
     * the page. The send goes through NovaChat.sendUser —
     * the composer's own door — so a video ask typed here
     * lands in the same record as one typed in chat (the
     * doors' seat claims it inside the send), and anything
     * else runs her ordinary turn machinery. After a video
     * ask the tab refreshes so the job stands in front of
     * him; after any other tell, the chat opens, where her
     * answer lands — the tab never swallows a turn in
     * silence.
     */
    private fun chatBar(act: NovaMainActivity, box: LinearLayout) {
        NovaScreens.section(act, box, "Tell me here")
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        val input = NovaUi.input(act, "Tell me what you want…")
        val inputLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        inputLp.rightMargin = NovaUi.dp(act, NovaTheme.Spacing.SM)
        row.addView(input, inputLp)
        val send = Button(act)
        send.text = "Send"
        send.isAllCaps = false
        send.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        send.setTextColor(NovaTheme.secondaryText())
        send.background = NovaUi.flatSecondary(act, NovaTheme.Radius.MEDIUM)
        send.setOnClickListener {
            val text = input.text.toString().trim()
            if (text.isNotEmpty()) {
                NovaChat.sendUser(text)
                if (NovaVideoJobs.parseAsk(text) !is NovaVideoJobs.Ask.NotVideo) {
                    act.show("video")
                } else {
                    act.show("chat")
                }
            }
        }
        row.addView(send, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(row)
    }
}
