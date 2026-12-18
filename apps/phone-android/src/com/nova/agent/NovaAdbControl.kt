package com.nova.agent

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/** Called only after the chat automation gate allows this explicit request.
 * Changes debugging switches only; never edits authorized hosts or pairing keys.
 * Runs inside the phone app so disabling ADB does not terminate this operation.
 */
object NovaAdbControl {
    @Synchronized
    fun setBoth(ctx: Context, on: Boolean): String {
        if (ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) {
            return "ADB unchanged: Nova does not have Android's settings-write permission. Both debugging switches were left as they were."
        }
        val target = if (on) 1 else 0
        val results = listOf("USB" to "adb_enabled", "Wireless" to "adb_wifi_enabled").map { (label, key) ->
            try {
                val before = Settings.Global.getInt(ctx.contentResolver, key, -1)
                if (before == -1) {
                    label to "unavailable on this phone"
                } else {
                    if (before != target) Settings.Global.putInt(ctx.contentResolver, key, target)
                    val after = Settings.Global.getInt(ctx.contentResolver, key, -1)
                    label to if (after == target) (if (on) "on" else "off") else "change not confirmed"
                }
            } catch (_: SecurityException) {
                label to "Android permission or confirmation required"
            } catch (_: Exception) {
                label to "could not verify setting"
            }
        }
        val wanted = if (on) "on" else "off"
        val complete = results.all { it.second == wanted }
        return (if (complete) "OK: " else "ADB change incomplete: ") +
            results.joinToString("; ") { "${it.first} debugging ${it.second}" } +
            ". Settings read back on this phone; ADB transport connectivity has not been tested."
    }
}
