package com.nova.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import org.json.JSONObject

/**
 * vc225 (build 34) — LEG 2 WEBRTC VOICE (bundle
 * nova-setup/RUNTIME.md §Android + §Live voice).
 *
 * NovaLiveService: the user-started microphone foreground
 * service for a live voice session. It starts ONLY from
 * the owner's tap (the phone icon in the left panel) and
 * stops the moment the session ends — never on boot,
 * never silently, never without RECORD_AUDIO granted.
 * The persistent notification names the live session and
 * carries the stop action (the bundle's contract).
 *
 * What the service owns:
 *  - the foreground service + notification (microphone
 *    FGS type, own channel "nova_live");
 *  - audio mode for the session (MODE_IN_COMMUNICATION
 *    while live, restored on stop) — scoped to the
 *    session only; the speaker road's plain-media usage
 *    is untouched;
 *  - the NovaVoice stopper/speaking probe registration
 *    for the session (barge-in stops real playback: the
 *    stopper pairs NovaVoice.stopSpeaking() with
 *    NovaVoiceStack.stopPlayback(), the standing pair);
 *  - the transcript landing: every final spoken line from
 *    both sides lands in the ORIGINAL chat thread via
 *    NovaChat.appendMessage, in order, in full (the
 *    transcript rule) — interim lines update the same
 *    message in place, so a dropped session still leaves
 *    the words that arrived.
 *
 * ENGINE RULE (named plainly): the session runs on the
 * engine [EngineProvider] supplies. Today that is the
 * loopback engine, and ONLY in the explicit self-test
 * mode (settings `liveLoopbackTest`, default off) — a
 * labelled same-device self-test of the whole pipeline
 * (states, pill, transcript). A provider session needs
 * the native WebRTC engine, which is not vendored in
 * this build (the artifact is not fetchable from this
 * workshop; see NovaRealtimeClient). Without an engine
 * the service refuses to start and names the missing
 * piece — it never opens a pill that poses as live.
 * Hang-up ends the session and releases the microphone;
 * mute toggles the owner's microphone on the session.
 */
class NovaLiveService : Service() {

    companion object {
        const val CHANNEL_ID = "nova_live"
        const val NOTIFICATION_ID = 9101
        const val ACTION_START = "com.nova.agent.LIVE_START"
        const val ACTION_STOP = "com.nova.agent.LIVE_STOP"
        const val ACTION_MUTE_TOGGLE = "com.nova.agent.LIVE_MUTE_TOGGLE"

        /** Settings key for the explicit loopback self-test.
         *  Off by default; on means the phone-icon tap runs
         *  the loopback engine so the owner can see the pill
         *  + transcript flow on his phone without a provider. */
        const val LOOPBACK_TEST_KEY = "liveLoopbackTest"

        @Volatile
        var instance: NovaLiveService? = null
            private set

        fun isLive(): Boolean {
            val s = NovaRealtimeClient.state
            return s != NovaRealtimeClient.State.IDLE && s != NovaRealtimeClient.State.ERROR
        }

        fun isMuted(): Boolean = NovaRealtimeClient.muted

        /** Start a live session from the owner's tap. */
        fun start(ctx: Context) {
            val i = Intent(ctx, NovaLiveService::class.java).setAction(ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                Log.e("NovaLive", "live service start failed", e)
            }
        }

        /** Hang up: end the session + stop the service. */
        fun stop(ctx: Context) {
            val inst = instance
            if (inst != null) {
                inst.stopSession()
            } else {
                // No service instance (host-side harness, or
                // the service died): the session still ends
                // on the real client — never left live.
                NovaRealtimeClient.stop()
            }
            try {
                ctx.stopService(Intent(ctx, NovaLiveService::class.java))
            } catch (e: Exception) { }
        }

        /** Mute/unmute the owner's microphone on the live
         *  session. Returns false with no session running. */
        fun toggleMute(): Boolean {
            val inst = instance
            if (inst != null) return inst.toggleMute()
            // No service instance (host-side harness, or the
            // service died): the mute still acts on the real
            // session through the client directly; only the
            // notification update is skipped with it.
            return NovaRealtimeClient.setMuted(!NovaRealtimeClient.muted)
        }

        fun loopbackTestOn(ctx: Context): Boolean = try {
            NovaStore.settings().optBoolean(LOOPBACK_TEST_KEY, false)
        } catch (e: Exception) {
            false
        }
    }

    private var audioManager: AudioManager? = null
    private var prevAudioMode: Int = AudioManager.MODE_NORMAL
    private var prevMicMute: Boolean = false
    private var sessionConversationId: String = ""
    private var pendingUserMsg: JSONObject? = null
    private var pendingNovaMsg: JSONObject? = null
    private var lastStateText: String = "Live"

    private val clientListener = object : NovaRealtimeClient.Listener {
        override fun onState(state: NovaRealtimeClient.State, reason: String) {
            lastStateText = when (state) {
                NovaRealtimeClient.State.LISTENING -> if (NovaRealtimeClient.muted) "Live — muted" else "Live — listening"
                NovaRealtimeClient.State.RESPONDING -> "Live — Nova speaking"
                NovaRealtimeClient.State.INTERRUPTED -> "Live — interrupted"
                NovaRealtimeClient.State.RECONNECTING -> "Live — reconnecting"
                NovaRealtimeClient.State.ERROR -> "Live — error: ${NovaRealtimeClient.lastError() ?: reason}"
                NovaRealtimeClient.State.CONNECTING -> "Live — connecting"
                NovaRealtimeClient.State.IDLE -> "Live"
            }
            updateNotification()
        }

        override fun onTranscript(role: String, text: String, isFinal: Boolean) {
            landLiveLine(role, text, isFinal)
        }

        override fun onError(message: String) {
            try {
                NovaJournal.logAction("Live session error: $message", "failed")
            } catch (e: Exception) { }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        NovaRealtimeClient.listener = clientListener
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_MUTE_TOGGLE -> {
                toggleMute()
                return START_STICKY
            }
            else -> {
                startSession()
                return START_STICKY
            }
        }
    }

    /** Start the session. Refuses (and stops the service)
     *  when RECORD_AUDIO is not granted, when no engine is
     *  available, or when the client refuses the start —
     *  each refusal is named in the journal, never silent. */
    private fun startSession() {
        val granted = try {
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
        if (!granted) {
            NovaJournal.logAction(
                "Live session refused: the microphone permission is not granted — grant it first.",
                "failed"
            )
            stopSelf()
            return
        }
        ensureChannel()
        // The 3-arg startForeground (with the microphone
        // type) needs API 29+; below that the 2-arg form
        // runs and the manifest's microphone type applies.
        // The owner's phone is Android 16 — this is the
        // old-device road, kept honest, not a second path.
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("Live — connecting"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, buildNotification("Live — connecting"))
        }
        // Audio mode for the session only; restored on stop.
        try {
            val am = audioManager
            if (am != null) {
                prevAudioMode = am.mode
                prevMicMute = am.isMicrophoneMute
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                am.isMicrophoneMute = false
            }
        } catch (e: Exception) { }
        // Barge-in stops real playback: register the standing
        // pair (NovaVoice probe + NovaVoiceStack stop) for the
        // session, and clear it when the session ends.
        NovaVoice.stopper = { try { NovaVoiceStack.stopPlayback(); true } catch (e: Exception) { false } }
        NovaVoice.speakingProbe = { NovaRealtimeClient.state == NovaRealtimeClient.State.RESPONDING }
        sessionConversationId = try {
            NovaChat.activeChat().optString("id", "")
        } catch (e: Exception) {
            ""
        }
        val loopback = loopbackTestOn(this)
        val started = if (loopback) {
            NovaRealtimeClient.startLoopback(sessionConversationId) != null
        } else {
            val engine = EngineProvider.nativeEngine()
            if (engine == null) {
                NovaJournal.logAction(
                    "Live session refused: no WebRTC engine is bundled in this build — the native engine " +
                        "vendoring step + your provider realtime enablement are still to come. " +
                        "Turn on the loopback self-test in call settings to see the pill + transcript flow.",
                    "failed"
                )
                restoreAudio()
                stopSelf()
                return
            }
            val backendUrl = NovaLiveStream.backendUrl()
            val deviceToken = NovaCallSession.deviceToken(this)
            NovaRealtimeClient.start(
                NovaRealtimeClient.LiveConfig(
                    backendUrl = backendUrl,
                    deviceToken = deviceToken,
                    conversationId = sessionConversationId
                ),
                engine
            )
        }
        if (!started) {
            NovaJournal.logAction(
                "Live session would not start: ${NovaRealtimeClient.lastError() ?: "unknown reason"}",
                "failed"
            )
            clearVoiceProbes()
            restoreAudio()
            stopSelf()
            return
        }
        lastStateText = if (loopback) "Live self-test (loopback) — listening" else "Live — listening"
        updateNotification()
        NovaJournal.logAction(
            if (loopback) "Live self-test session started (loopback engine — no provider call)."
            else "Live session started.",
            "done"
        )
    }

    /** Hang up: end the client session, release the mic,
     *  restore audio, clear the probes, stop the service. */
    fun stopSession() {
        NovaRealtimeClient.stop()
        clearVoiceProbes()
        restoreAudio()
        pendingUserMsg = null
        pendingNovaMsg = null
        try {
            stopForeground(true)
        } catch (e: Exception) { }
    }

    fun toggleMute(): Boolean {
        val ok = NovaRealtimeClient.setMuted(!NovaRealtimeClient.muted)
        if (ok) {
            lastStateText = if (NovaRealtimeClient.muted) "Live — muted" else "Live — listening"
            updateNotification()
        }
        return ok
    }

    /** Land one spoken line in the ORIGINAL thread, in
     *  order, in full. Interim text updates the same
     *  message in place; the final text settles it. A
     *  dropped session leaves the interim words standing
     *  — nothing spoken is held only in audio. */
    private fun landLiveLine(role: String, text: String, isFinal: Boolean) {
        if (text.isEmpty()) return
        val kind = if (role == "user") "user" else "nova"
        try {
            if (isFinal) {
                val pending = if (kind == "user") pendingUserMsg else pendingNovaMsg
                if (pending != null) {
                    NovaStore.mutate { pending.put("text", text) }
                    NovaStore.saveSoon()
                    NovaChat.onTranscriptChanged?.invoke()
                } else {
                    NovaChat.appendMessage(kind, text, JSONObject().put("live", true), sessionConversationId.ifEmpty { null })
                }
                if (kind == "user") pendingUserMsg = null else pendingNovaMsg = null
            } else {
                val pending = if (kind == "user") pendingUserMsg else pendingNovaMsg
                if (pending != null) {
                    NovaStore.mutate { pending.put("text", text) }
                    NovaStore.saveSoon()
                    NovaChat.onTranscriptChanged?.invoke()
                } else {
                    val msg = NovaChat.appendMessage(kind, text, JSONObject().put("live", true), sessionConversationId.ifEmpty { null })
                    if (kind == "user") pendingUserMsg = msg else pendingNovaMsg = msg
                }
            }
        } catch (e: Exception) {
            try {
                NovaJournal.logAction("Live transcript line could not land: ${e.message}", "failed")
            } catch (ignored: Exception) { }
        }
    }

    private fun clearVoiceProbes() {
        NovaVoice.stopper = null
        NovaVoice.speakingProbe = null
    }

    private fun restoreAudio() {
        try {
            val am = audioManager
            if (am != null) {
                am.isMicrophoneMute = prevMicMute
                am.mode = prevAudioMode
            }
        } catch (e: Exception) { }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(CHANNEL_ID, "Nova live voice", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Shown while a live voice session is running"
            nm.createNotificationChannel(ch)
        } catch (e: Exception) { }
    }

    private fun buildNotification(stateText: String): Notification {
        val open = Intent(Intent.ACTION_MAIN)
        open.setClassName(packageName, "com.nova.agent.NovaMainActivity")
        open.addCategory(Intent.CATEGORY_LAUNCHER)
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 23) flags = flags or PendingIntent.FLAG_IMMUTABLE
        val content = PendingIntent.getActivity(this, 0, open, flags)
        val stopIntent = Intent(this, NovaLiveService::class.java).setAction(ACTION_STOP)
        val stop = PendingIntent.getService(this, 1, stopIntent, flags)
        val b = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return b
            .setContentTitle("Nova — live voice")
            .setContentText(stateText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(content)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(lastStateText))
        } catch (e: Exception) { }
    }

    override fun onDestroy() {
        stopSession()
        instance = null
        NovaRealtimeClient.listener = null
        super.onDestroy()
    }

    /**
     * The native-engine provider. Today there is no native
     * WebRTC engine bundled (see NovaRealtimeClient's engine
     * seam note): this returns null, and the service refuses
     * a provider session plainly. When the org.webrtc AAR is
     * vendored, this is the ONE place that gains the engine
     * — nothing else in the live road changes.
     */
    object EngineProvider {
        fun nativeEngine(): NovaRealtimeClient.Engine? = null
    }
}
