package com.nova.agent

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * vc235 (build 143) — §LIVE-DISPLAY: the live phone
 * display as an IN-CHAT CARD (owner's placement
 * direction, 2026-12-06 12:13 EST: the display pops
 * open into the chat as one of her cards; the handoff
 * of record is workshop-records/for-codex/
 * Nova-Live-Phone-Display.md).
 *
 * The card is the control surface while sharing runs:
 *  - the live frames area (the actual current screen
 *    from the consented MediaProjection session —
 *    real frames only; with no frame it says so, it
 *    never paints a still and calls it live);
 *  - the capture state, always visible, in the
 *    machine's exact words (Live / Paused — you have
 *    control / Permission denied / …);
 *  - a SIZE control (Small / Medium / Large) for the
 *    frames area;
 *  - TAKE OVER and RETURN TO NOVA;
 *  - STOP SHARING — the control that ends the session;
 *  - EXIT (✕) — closes THIS card only. Exit drops the
 *    frames the view held and the card renders closed
 *    from then on; it does NOT end sharing (the
 *    session stands in the system notification and on
 *    the live view until Stop sharing, a revoke, or
 *    Nova's Stop ends it). The card can be reopened
 *    from the live view or by asking in words.
 *
 * Reachability (the handoff): posted into the chat
 * from the live-view door while a phone task runs,
 * and from the live view page's own button. The card
 * carries no state of its own — it renders
 * NovaLiveDisplay's machine and NovaLiveDisplayFrames'
 * one held frame, refreshed on a poll while attached;
 * on detach the poll stops and the view's frame
 * reference is dropped.
 */
object NovaLiveDisplayCard {

    const val RIDER_KEY = "liveDisplayCard"
    private const val CLOSED_KEY = "liveDisplayClosedCards"

    /** Post the card into the active chat as a note
     *  rider (the NovaConnectorCard.postCard road). */
    fun postCard() {
        NovaLiveDisplay.openCard()
        NovaChat.appendMessage(
            "note",
            "Live display — the phone I'm working on shows on this card while I work. " +
                "Start sharing asks Android's permission first; Take over pauses my hands the moment you tap it.",
            JSONObject().put(
                RIDER_KEY,
                JSONObject().put("cardId", novaNewId())
            )
        )
    }

    private fun closedIds(): MutableSet<String> {
        val out = mutableSetOf<String>()
        try {
            val arr = NovaStore.settings().optJSONArray(CLOSED_KEY) ?: JSONArray()
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        } catch (e: Exception) { }
        return out
    }

    private fun markClosed(cardId: String) {
        if (cardId.isEmpty()) return
        try {
            val ids = closedIds()
            ids.add(cardId)
            val arr = JSONArray()
            for (id in ids) arr.put(id)
            NovaStore.mutate { NovaStore.settings().put(CLOSED_KEY, arr) }
            NovaStore.saveNow()
        } catch (e: Exception) { }
    }

    fun isClosed(cardId: String): Boolean = cardId.isNotEmpty() && closedIds().contains(cardId)

    fun view(act: NovaMainActivity, rider: JSONObject): View {
        val t = act.theme
        val cardId = rider.optString("cardId")
        if (isClosed(cardId)) {
            val closed = NovaUi.text(act, "Live display — closed. Ask me to open it again and it comes back.", 12.5f, t.muted)
            closed.setPadding(NovaUi.dp(act, 4), NovaUi.dp(act, 4), NovaUi.dp(act, 4), NovaUi.dp(act, 4))
            return closed
        }
        NovaLiveDisplay.openCard()
        val m = NovaLiveDisplay.machine

        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

        // Header: title, size control, exit.
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val title = NovaUi.text(act, "Live phone display", 14f, NovaTheme.chatInk(), bold = true)
        val titleLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        header.addView(title, titleLp)
        val sizeBtn = NovaScreens.styledButton(act)
        sizeBtn.text = "Size: ${m.sizeLabel()}"
        header.addView(sizeBtn)
        val exitBtn = NovaScreens.styledButton(act)
        exitBtn.text = "✕"
        val exitLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        exitLp.leftMargin = NovaUi.dp(act, 8)
        header.addView(exitBtn, exitLp)
        wrap.addView(header)

        // Capture state — always visible, exact words.
        val stateLine = NovaUi.text(act, "", 13f, NovaTheme.chatInk(), bold = true)
        val stateLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        stateLp.topMargin = NovaUi.dp(act, 6)
        wrap.addView(stateLine, stateLp)
        val runLine = NovaUi.text(act, "", 12f, t.muted)
        wrap.addView(runLine)

        // The frames area.
        val frameView = ImageView(act)
        frameView.setBackgroundColor(Color.BLACK)
        frameView.scaleType = ImageView.ScaleType.FIT_CENTER
        val frameLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, m.frameHeightDp()))
        frameLp.topMargin = NovaUi.dp(act, 8)
        wrap.addView(frameView, frameLp)
        val noFrameLine = NovaUi.text(
            act,
            "No frame yet — when sharing is live, the phone's screen shows here as it changes.",
            12f, t.muted
        )
        wrap.addView(noFrameLine)

        // Controls.
        val controls = LinearLayout(act)
        controls.orientation = LinearLayout.VERTICAL
        val controlsLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        controlsLp.topMargin = NovaUi.dp(act, 8)
        wrap.addView(controls, controlsLp)
        val startBtn = NovaScreens.styledButton(act)
        startBtn.text = "Start sharing"
        val takeBtn = NovaScreens.styledButton(act)
        takeBtn.text = "Take over"
        val returnBtn = NovaScreens.styledButton(act)
        returnBtn.text = "Return to Nova"
        val stopBtn = NovaScreens.styledButton(act)
        stopBtn.text = "Stop sharing"
        for (b in listOf(startBtn, takeBtn, returnBtn, stopBtn)) {
            controls.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        startBtn.setOnClickListener { act.startLiveDisplayConsent() }
        takeBtn.setOnClickListener { NovaLiveDisplay.takeOver() }
        returnBtn.setOnClickListener { NovaLiveDisplay.returnToNova() }
        stopBtn.setOnClickListener { NovaLiveDisplay.stopSharing() }
        sizeBtn.setOnClickListener {
            NovaLiveDisplay.resize()
            sizeBtn.text = "Size: ${NovaLiveDisplay.machine.sizeLabel()}"
            val p = frameView.layoutParams
            p.height = NovaUi.dp(act, NovaLiveDisplay.machine.frameHeightDp())
            frameView.layoutParams = p
        }
        exitBtn.setOnClickListener {
            markClosed(cardId)
            NovaLiveDisplay.exitCard()
            wrap.removeAllViews()
            wrap.addView(NovaUi.text(act, "Live display — closed. Ask me to open it again and it comes back.", 12.5f, t.muted))
        }

        val pcShareState = NovaUi.text(act, NovaPhonePcShare.status, 12f, t.muted)
        wrap.addView(pcShareState)
        val pcShareStart = NovaScreens.styledButton(act)
        pcShareStart.text = "Share screen with paired computer"
        val pcShareStop = NovaScreens.styledButton(act)
        pcShareStop.text = "Stop sharing with computer"
        wrap.addView(pcShareStart); wrap.addView(pcShareStop)
        pcShareStart.setOnClickListener {
            NovaPhonePcShare.start()
            pcShareState.text = NovaPhonePcShare.status
        }
        pcShareStop.setOnClickListener {
            NovaPhonePcShare.stop()
            pcShareState.text = NovaPhonePcShare.status
        }

        // Camera preview is independent of screen sharing and requires an explicit start.
        val cameraTitle = NovaUi.text(act, "Camera preview", 13f, NovaTheme.chatInk(), bold = true)
        wrap.addView(cameraTitle)
        val cameraState = NovaUi.text(act, "Camera off. No frames are shared automatically.", 12f, t.muted)
        wrap.addView(cameraState)
        val camera = NovaLiveCameraView(act) { cameraState.text = it }
        camera.visibility = View.GONE
        wrap.addView(camera, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NovaUi.dp(act, 200)))
        val cameraStart = NovaScreens.styledButton(act)
        cameraStart.text = "Start camera preview"
        val cameraStop = NovaScreens.styledButton(act)
        cameraStop.text = "Stop camera preview"
        val cameraFrame = NovaScreens.styledButton(act)
        cameraFrame.text = "Use camera frame"
        wrap.addView(cameraStart); wrap.addView(cameraStop); wrap.addView(cameraFrame)
        cameraStart.setOnClickListener { camera.visibility = View.VISIBLE; camera.start() }
        cameraStop.setOnClickListener {
            camera.stop(); camera.visibility = View.GONE
            cameraState.text = "Camera off. No frames are shared automatically."
        }
        cameraFrame.setOnClickListener {
            val frame = camera.frame()
            if (frame != null) {
                act.stageLiveCameraFrame(frame)
                cameraState.text = "Frame attached to the composer. Tap Send to include it."
            } else cameraState.text = "Start the camera preview and wait for a frame first."
        }

        // Live refresh while the card stands in the
        // thread: state words, the run line, the held
        // frame, and which controls stand. Detach stops
        // the poll and drops the view's frame reference
        // (the slot owns the bitmap; the view never
        // recycles it).
        val handler = Handler(Looper.getMainLooper())
        var shownFrame: android.graphics.Bitmap? = null
        var shownSize = -1
        val refresh = object : Runnable {
            override fun run() {
                val mm = NovaLiveDisplay.machine
                stateLine.text = mm.stateLabel()
                pcShareState.text = NovaPhonePcShare.status
                val lv = try { NovaAutoRun.liveViewJson() } catch (e: Exception) { null }
                runLine.text = when {
                    lv != null && lv.optBoolean("active") ->
                        "Working: ${lv.optString("title")} · ${lv.optString("state")}"
                    mm.capturing() -> "No phone task is running right now — the screen still shows, live."
                    else -> "No phone task is running right now."
                }
                val frame = NovaLiveDisplayFrames.latest()
                if (frame !== shownFrame) {
                    shownFrame = frame
                    frameView.setImageBitmap(frame)
                }
                noFrameLine.visibility = if (frame == null) View.VISIBLE else View.GONE
                if (shownSize != mm.sizeStep) {
                    shownSize = mm.sizeStep
                    sizeBtn.text = "Size: ${mm.sizeLabel()}"
                    val p = frameView.layoutParams
                    p.height = NovaUi.dp(act, mm.frameHeightDp())
                    frameView.layoutParams = p
                }
                startBtn.visibility = if (!mm.capturing() && mm.state != NovaLiveDisplayMachine.State.AWAITING_CONSENT) View.VISIBLE else View.GONE
                takeBtn.visibility = if (mm.state == NovaLiveDisplayMachine.State.LIVE) View.VISIBLE else View.GONE
                returnBtn.visibility = if (mm.state == NovaLiveDisplayMachine.State.TAKEN_OVER) View.VISIBLE else View.GONE
                stopBtn.visibility = if (mm.capturing()) View.VISIBLE else View.GONE
                handler.postDelayed(this, 500)
            }
        }
        wrap.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                handler.removeCallbacks(refresh)
                handler.post(refresh)
            }

            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacks(refresh)
                shownFrame = null
                try { frameView.setImageBitmap(null) } catch (e: Exception) { }
            }
        })
        return wrap
    }
}
