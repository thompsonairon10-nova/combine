package com.nova.agent

import android.content.Context
import org.json.JSONObject

/** Bounded, read-only snapshot of the phone's current ADB-visible screen. */
object NovaAdbSnapshot {
    fun read(ctx: Context): JSONObject {
        val out = JSONObject().put("capturedAt", System.currentTimeMillis())
        if (NovaLinux.currentState(ctx) != NovaLinuxCore.BuilderState.READY) {
            return out.put("status", "linux-unavailable")
        }
        val jobId = "presence-adb-" + System.currentTimeMillis()
        val adb = "adb -s \"\$target\""
        val command = "(\nexport PATH=\"\$APK_TOOLS_HOME/bin:\$PATH\"\n" +
            NovaAdbUi.selectPhone(true, false) + "\n" +
            "$adb get-state && $adb shell dumpsys activity activities | tail -n 25 && " +
            "$adb shell uiautomator dump /sdcard/window.xml >/dev/null && $adb shell cat /sdcard/window.xml\n)"
        if (NovaLinux.submitTermCommand(ctx, command, NovaLinux.homePath(ctx), jobId) <= 0) {
            return out.put("status", "start-failed")
        }
        val deadline = System.currentTimeMillis() + 25_000L
        var state = NovaLinuxCore.TermState.RUNNING
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(300L)
            state = NovaLinux.pollTerm(ctx, jobId).state
            if (state != NovaLinuxCore.TermState.RUNNING) break
        }
        out.put("status", state.toString())
        if (state == NovaLinuxCore.TermState.OK) {
            val screen = NovaLinux.readTermLogTail(ctx, jobId).takeLast(6000)
            out.put("screen", screen)
            NovaActivityLedger.record("screen", JSONObject().put("observedAt", System.currentTimeMillis())
                .put("text", screen))
        }
        return out
    }
}
