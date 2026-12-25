package com.nova.agent

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Camera preview on the Live view page. Phone screen sharing
 * is not offered here.
 */
object NovaLiveDisplayPanel {

    fun view(act: NovaMainActivity): View {
        val t = act.theme
        val wrap = LinearLayout(act)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(NovaUi.dp(act, 12), NovaUi.dp(act, 10), NovaUi.dp(act, 12), NovaUi.dp(act, 12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = NovaUi.dp(act, 6)
        wrap.layoutParams = lp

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
        wrap.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { }
            override fun onViewDetachedFromWindow(v: View) {
                camera.stop()
                camera.visibility = View.GONE
            }
        })
        return wrap
    }
}
