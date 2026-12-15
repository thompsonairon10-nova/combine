package com.nova.agent

import android.graphics.Bitmap
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit, session-scoped screen sharing to the existing paired computer. Frames are never saved. */
object NovaPhonePcShare {
    private data class Share(val session: Long, val base: String, val token: String)
    private val worker = Executors.newSingleThreadExecutor()
    private val sending = AtomicBoolean(false)
    @Volatile private var share: Share? = null
    @Volatile private var lastSent = 0L
    @Volatile var status = "Computer sharing is off."
        private set

    @Synchronized fun start(): Boolean {
        if (!NovaLiveDisplay.machine.capturing()) {
            status = "Start phone display sharing first."; return false
        }
        val host = NovaStore.settings().optString("linkHost", "").trim()
        val valid = (host.endsWith(".ts.net", true) && Regex("[A-Za-z0-9.-]+").matches(host)) ||
            Regex("^100\\.(?:6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\\.(?:[0-9]{1,3}\\.)[0-9]{1,3}$").matches(host)
        val secret = try { NovaVault.plainKey(NovaLink.VAULT_SLOT) } catch (_: Exception) { "" }
        if (!valid || secret.isEmpty()) { status = "A paired computer is required."; return false }
        share = Share(NovaLiveDisplay.machine.sessionId, "http://$host:17659", NovaLink.secretHashHex(secret))
        lastSent = 0
        status = "Sharing phone screen with the paired computer."
        return true
    }

    private fun post(s: Share, path: String, bytes: ByteArray? = null): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(s.base + path).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000; connection.readTimeout = 3000
            connection.requestMethod = "POST"
            connection.setRequestProperty("Authorization", "Bearer ${s.token}")
            if (bytes != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "image/jpeg")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            connection.responseCode in 200..299
        } catch (_: Exception) { false } finally { connection?.disconnect() }
    }

    /** Called from the capture service. At most one frame is in flight. */
    fun offer() {
        val s = share ?: return
        if (!NovaLiveDisplay.machine.capturing() || s.session != NovaLiveDisplay.machine.sessionId) {
            stop(); return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSent < 1200 || !sending.compareAndSet(false, true)) return
        lastSent = now
        val frame = NovaLiveDisplayFrames.copyLatest()
        if (frame == null) { sending.set(false); return }
        worker.execute {
            try {
                val out = java.io.ByteArrayOutputStream()
                frame.compress(Bitmap.CompressFormat.JPEG, 65, out)
                val bytes = out.toByteArray()
                if (share === s && NovaLiveDisplay.machine.capturing() &&
                    s.session == NovaLiveDisplay.machine.sessionId && bytes.size <= 600000) {
                    val sent = post(s, "/phone-frame", bytes)
                    if (share === s) status = if (sent) "Sharing phone screen with the paired computer."
                        else "Computer unavailable. Retrying while sharing remains on."
                }
            } finally { frame.recycle(); sending.set(false) }
        }
    }

    @Synchronized fun stop() {
        val s = share ?: return
        share = null
        status = "Computer sharing is off."
        // Run after any in-flight upload so the computer clears the last frame.
        worker.execute { post(s, "/phone-stop") }
    }
}
