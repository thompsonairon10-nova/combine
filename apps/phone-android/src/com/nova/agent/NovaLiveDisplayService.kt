package com.nova.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.nio.ByteBuffer

/**
 * vc235 (build 143) — §LIVE-DISPLAY: the frame slot.
 * Exactly ONE frame is ever held — the latest — and it
 * is never written to disk, never uploaded, never put
 * in a message: the card reads it to paint, a consented
 * screen capture (NovaLiveCapture's screen kind) may
 * copy it once, and [clear] drops it (session end,
 * card exit, service death). Bounded by construction:
 * publishing replaces and recycles the previous frame.
 */
object NovaLiveDisplayFrames {

    @Volatile
    private var latest: Bitmap? = null

    @Volatile
    private var latestAt: Long = 0

    fun publish(frame: Bitmap, ts: Long) {
        val old: Bitmap?
        synchronized(this) {
            old = latest
            latest = frame
            latestAt = ts
        }
        if (old != null && old !== frame) {
            try { old.recycle() } catch (e: Exception) { }
        }
    }

    /** The current frame, or null. The bitmap is OWNED
     *  by this slot — callers paint from it or copy it,
     *  never recycle it. */
    fun latest(): Bitmap? = latest

    fun latestAt(): Long = latestAt

    /** Copy while holding the slot lock; the caller owns the returned bitmap. */
    fun copyLatest(): Bitmap? = synchronized(this) {
        try { latest?.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
    }

    fun clear() {
        val old: Bitmap?
        synchronized(this) {
            old = latest
            latest = null
            latestAt = 0
        }
        if (old != null) {
            try { old.recycle() } catch (e: Exception) { }
        }
    }
}

/**
 * vc235 (build 143) — §LIVE-DISPLAY: the foreground
 * service that owns the MediaProjection session
 * (handoff: workshop-records/for-codex/
 * Nova-Live-Phone-Display.md).
 *
 * The service exists only inside a consented session:
 * it is started (startForegroundService) by
 * NovaMainActivity AFTER Android's own consent dialog
 * returns the owner's grant, carrying that grant's
 * resultCode + data. It never starts on boot, never
 * restarts itself (START_NOT_STICKY), and is
 * non-exported in the manifest. The projection's
 * Callback is registered before the virtual display is
 * created; Android's revoke lands in onStop and ends
 * the session through NovaLiveDisplay.onProjectionRevoked.
 *
 * Frames: an ImageReader on a capped surface (at most
 * 1080 px wide, and downscaled again to at most 720 px
 * for the held bitmap) feeds NovaLiveDisplayFrames —
 * one frame held, replaced per frame, dropped whole
 * on teardown. Secure windows read blank by Android's
 * own rule; nothing here bypasses that.
 */
class NovaLiveDisplayService : Service() {

    companion object {
        const val ACTION_START = "com.nova.agent.LIVE_DISPLAY_START"
        const val ACTION_STOP = "com.nova.agent.LIVE_DISPLAY_STOP"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_DATA = "consentData"
        private const val CHANNEL_ID = "nova_live_display"
        private const val NOTIFICATION_ID = 7413
        private const val MAX_CAPTURE_WIDTH = 1080
        private const val MAX_HELD_WIDTH = 720

        fun startIntent(ctx: Context, resultCode: Int, data: Intent): Intent =
            Intent(ctx, NovaLiveDisplayService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }

        fun stopIntent(ctx: Context): Intent =
            Intent(ctx, NovaLiveDisplayService::class.java).apply {
                action = ACTION_STOP
            }
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var readerHandler: Handler? = null
    @Volatile private var tornDown = false
    @Volatile private var boundSession: Long = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                NovaLiveDisplay.stopSharing()
                stopSelf()
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_DATA)
                }
                if (resultCode == Int.MIN_VALUE || data == null) {
                    NovaLiveDisplay.onServiceFailed("the sharing service started without Android's grant")
                    stopSelf()
                } else {
                    startSession(resultCode, data)
                }
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startSession(resultCode: Int, data: Intent) {
        boundSession = NovaLiveDisplay.machine.sessionId
        tornDown = false
        // The glue hooks the machine's stop doors read.
        NovaLiveDisplay.stopHook = { stopSelf() }
        NovaLiveDisplay.frameClearHook = { NovaLiveDisplayFrames.clear() }
        try {
            startForegroundWithNotification()
        } catch (e: Exception) {
            NovaLiveDisplay.onServiceFailed("the sharing service could not come to the foreground: ${e.message}")
            stopSelf()
            return
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm == null) {
            NovaLiveDisplay.onServiceFailed("this phone has no screen-capture service")
            stopSelf()
            return
        }
        val proj = try {
            mpm.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            NovaLiveDisplay.onServiceFailed("Android refused the granted capture: ${e.message}")
            stopSelf()
            return
        }
        projection = proj
        // The revoke callback is registered BEFORE the
        // virtual display exists (Android 14+ requires a
        // registered callback before createVirtualDisplay).
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                // Android stopped the projection (revoke,
                // the system's own stop, a policy kill).
                NovaLiveDisplay.onProjectionRevoked()
                stopSelf()
            }
        }, null)
        // Capture geometry: the real display's size,
        // capped — the held frame is a watch surface,
        // not a recording.
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        var width = metrics.widthPixels
        var height = metrics.heightPixels
        if (width > MAX_CAPTURE_WIDTH) {
            height = height * MAX_CAPTURE_WIDTH / width
            width = MAX_CAPTURE_WIDTH
        }
        val thread = HandlerThread("nova-live-display-frames")
        thread.start()
        readerThread = thread
        val handler = Handler(thread.looper)
        readerHandler = handler
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = r
        r.setOnImageAvailableListener({ ir -> onFrameAvailable(ir) }, handler)
        virtualDisplay = try {
            proj.createVirtualDisplay(
                "NovaLiveDisplay", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface, null, handler
            )
        } catch (e: Exception) {
            NovaLiveDisplay.onServiceFailed("the shared display could not be created: ${e.message}")
            stopSelf()
            null
        }
    }

    /** One frame: copy the latest image out, downscale
     *  to the held size, publish it as THE frame, and
     *  count it on the machine (the first frame is what
     *  turns the state to Live — a session with no
     *  frames never claims it). Runs on the reader
     *  thread; a slow copy drops frames (acquireLatest
     *  semantics), never queues them. */
    private fun onFrameAvailable(ir: ImageReader) {
        if (tornDown) return
        val image = try { ir.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            val plane = image.planes[0]
            val buffer: ByteBuffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            val raw = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(buffer)
            val cropped = if (rowPadding == 0) raw
                else Bitmap.createBitmap(raw, 0, 0, image.width, image.height)
            val held = if (cropped.width > MAX_HELD_WIDTH) {
                val h = cropped.height * MAX_HELD_WIDTH / cropped.width
                Bitmap.createScaledBitmap(cropped, MAX_HELD_WIDTH, h, true)
            } else cropped
            if (held !== cropped && cropped !== raw) {
                try { cropped.recycle() } catch (e: Exception) { }
            }
            if (raw !== held && raw !== cropped) {
                try { raw.recycle() } catch (e: Exception) { }
            }
            // A frame from a dead session (the owner
            // started a newer one) never lands.
            if (boundSession != NovaLiveDisplay.machine.sessionId) {
                try { held.recycle() } catch (e: Exception) { }
                return
            }
            NovaLiveDisplayFrames.publish(held, System.currentTimeMillis())
            NovaPhonePcShare.offer()
            NovaLiveDisplay.onFrame(System.currentTimeMillis())
        } catch (e: Exception) {
            // A bad frame is dropped, never fatal: the
            // next frame is a frame away.
        } finally {
            try { image.close() } catch (e: Exception) { }
        }
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "Nova live display", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Shown while Nova shares this phone's screen to her live display, only after you grant it."
            nm.createNotificationChannel(ch)
        }
        val stopPi = PendingIntent.getService(
            this, 0, stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, NovaMainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle("Nova is sharing this screen")
            .setContentText("The live display is on — only because you granted it. Stop ends it at once.")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentIntent(openPi)
            .addAction(
                @Suppress("DEPRECATION")
                Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop sharing", stopPi).build()
            )
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    /** Full teardown, idempotent: display, reader,
     *  projection, frames, notification — and the
     *  machine is told the service is down so no
     *  phantom Live can stand behind a dead service. */
    private fun teardown() {
        if (tornDown) return
        tornDown = true
        try { virtualDisplay?.release() } catch (e: Exception) { }
        virtualDisplay = null
        try { reader?.close() } catch (e: Exception) { }
        reader = null
        try { projection?.stop() } catch (e: Exception) { }
        projection = null
        try { readerThread?.quitSafely() } catch (e: Exception) { }
        readerThread = null
        NovaPhonePcShare.stop()
        NovaLiveDisplayFrames.clear()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
    }

    override fun onDestroy() {
        teardown()
        NovaLiveDisplay.onServiceDown()
        super.onDestroy()
    }
}
