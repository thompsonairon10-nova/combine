package com.nova.agent

import java.io.File

/**
 * NovaForegroundMarker — the cross-process "he is in the
 * app" signal (vc83 item 1, owner law 2026-11-18: Nova's
 * notifications show ONLY when he is NOT in the app).
 *
 * WHY A FILE: NovaReminderReceiver runs in its own process
 * and cannot see the face's in-memory state. The marker is
 * a plain file beside the account pointer —
 * files/nova_store/app_foreground.txt — following the
 * NovaReseal pointer precedent exactly (an id-free line,
 * no data, no secret). The literal is duplicated in
 * NovaReminderReceiver with a keep-in-sync comment, the
 * same discipline as the active_account.txt literals.
 *
 * CONTENT: one line, "<epochMillis> <screenName>". The
 * screen name is for the log line, not the decision — any
 * screen counts as in-the-app.
 *
 * FRESHNESS IS THE AUTHORITY (NovaNotify.isAppForeground):
 * a marker is believed only while it is at most
 * NovaNotify.FOREGROUND_MARKER_TTL_MS old. Deletion on
 * pause is the fast path; the timestamp + TTL cover the
 * process-kill case where onPause never runs.
 *
 * WRITER: NovaMainActivity only — on resume, on screen
 * change while resumed, and on a throttled heartbeat
 * while resumed. Writes are write-temp-then-rename (the
 * NovaStore atomic-write discipline) so a reader never
 * sees a torn line.
 */
object NovaForegroundMarker {

    /** Keep in sync with NovaReminderReceiver's literals. */
    const val DIR: String = "nova_store"
    const val FILE: String = "app_foreground.txt"

    fun markerFile(filesDir: File): File = File(File(filesDir, DIR), FILE)

    fun write(filesDir: File, screen: String) {
        try {
            val dir = File(filesDir, DIR)
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText("${System.currentTimeMillis()} $screen")
            tmp.renameTo(markerFile(filesDir))
        } catch (e: Exception) {
            // A marker that cannot be written fails toward
            // reminding (the receiver posts) — never toward
            // swallowing a reminder.
        }
    }

    fun delete(filesDir: File) {
        try {
            markerFile(filesDir).delete()
        } catch (e: Exception) {
        }
    }
}
