package com.nova.agent

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/** Nova hands self-service enable/disable (owner order 2026-12-17:
 *  "add that" — let Nova control the phone like adb does from her side).
 *  Called only after the chat automation gate allows this explicit
 *  request. Uses the app's own WRITE_SECURE_SETTINGS grant to add or
 *  remove ONLY Nova's accessibility service in the enabled list,
 *  preserving every other enabled service, then reads it back.
 *  Never saves or logs any other setting value. */
object NovaHandsControl {
    const val SERVICE: String = "com.nova.agent/com.nova.agent.NovaAccessibilityService"
    private const val KEY_SERVICES = "enabled_accessibility_services"
    private const val KEY_ENABLED = "accessibility_enabled"

    private fun isOurs(flattened: String): Boolean {
        val t = flattened.trim()
        return t == SERVICE ||
            t.startsWith("com.nova.agent/") && t.endsWith(".NovaAccessibilityService")
    }

    private fun readServices(ctx: Context): MutableList<String> {
        val raw = try {
            Settings.Secure.getString(ctx.contentResolver, KEY_SERVICES) ?: ""
        } catch (_: Exception) { "" }
        return raw.split(":").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    }

    fun isOn(ctx: Context): Boolean {
        val enabled = try { Settings.Secure.getInt(ctx.contentResolver, KEY_ENABLED, 0) } catch (_: Exception) { 0 }
        return enabled == 1 && readServices(ctx).any { isOurs(it) }
    }

    @Synchronized
    fun setHands(ctx: Context, on: Boolean): String {
        if (ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) {
            return "Nova hands unchanged: Nova does not have Android's settings-write permission. The accessibility service was left as it was."
        }
        return try {
            val services = readServices(ctx)
            services.removeAll { isOurs(it) }
            if (on) services.add(SERVICE)
            val joined = services.joinToString(":")
            Settings.Secure.putString(ctx.contentResolver, KEY_SERVICES, joined)
            Settings.Secure.putInt(ctx.contentResolver, KEY_ENABLED, if (services.isNotEmpty()) 1 else 0)
            val after = readServices(ctx).any { isOurs(it) }
            val enabledAfter = try { Settings.Secure.getInt(ctx.contentResolver, KEY_ENABLED, 0) } catch (_: Exception) { 0 }
            val complete = after == on && (enabledAfter == 1 || !on)
            (if (complete) "OK: " else "Nova hands change incomplete: ") +
                "Nova hands " + (if (after) "on" else "off") +
                " (read back on this phone)" +
                if (services.isEmpty()) "." else "; ${services.size} accessibility service(s) enabled."
        } catch (e: SecurityException) {
            "Nova hands unchanged: Android requires its permission or confirmation — ${e.message ?: "security exception"}."
        } catch (e: Exception) {
            "Nova hands change incomplete: ${e.message ?: "could not verify setting"}."
        }
    }
}
