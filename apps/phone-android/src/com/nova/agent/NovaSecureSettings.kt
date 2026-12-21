package com.nova.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.provider.Settings

/**
 * THE ROOTED PERMISSION — the direct-doors lane, narrowed by the
 * owner's own word (voice call 2026-11-23 07:09 EST: "I don't
 * want the app. I want the permission one that make a deeply
 * rooted... That's it. Nothing else with it.").
 *
 * THE PIECE, and only the piece: one permission —
 * WRITE_SECURE_SETTINGS — held by Nova's own package. It is the
 * deeply-rooted grant: with it, she writes the phone's settings
 * layer directly and flips the switches that layer carries, with
 * no screen moving, no tapping, nothing else running. The
 * manifest has declared it all along (AndroidManifest.xml:156);
 * a declaration grants nothing — the grant itself can only land
 * from a computer (pm grant), once, and after it the permission
 * is hers alone.
 *
 * What the settings layer carries (the honest table, judged per
 * kind by re-read, never assumed):
 *  - airplane mode — Settings.Global.AIRPLANE_MODE_ON + the
 *    change broadcast. CARRIED.
 *  - location — Settings.Secure.LOCATION_MODE. CARRIED.
 *  - bluetooth, wifi, mobile data, nfc, hotspot — NOT carried
 *    BY THE SETTINGS LAYER: their switches live in their
 *    services, and writing their state keys does not move them
 *    on modern Android. This permission does not change that,
 *    and this file never pretends otherwise. Bluetooth has its
 *    own direct road beside this piece — the adapter road
 *    (NovaBluetoothAdapter, the supplement of 2026-11-23,
 *    gated on the Bluetooth permission she asks for in-app);
 *    wifi, data, nfc and hotspot pass through to her shipped
 *    roads (her helper's shell identity, her hands) exactly
 *    as before.
 *
 * Shape, in the house style: [NovaSecureSettingsCore] is the
 * pure core (no android.* imports — the carried table, the
 * outcome forms, the walkthrough text, the Settings words;
 * host-fixture provable) and [NovaSecureSettings] is the glue
 * (the live grant read, the flips, each judged by re-read).
 *
 * Where it stands in the ask path, and why (DESIGN.md §1 — the
 * Bluetooth-silence diagnosis as it bears on this piece): in
 * NovaPhoneTools.phoneSettingsSet the piece is consulted after
 * the approvals gate and BEFORE any manner question, because the
 * manner park has no timeout and a settings-carried ask must
 * never die in it; in NovaChatDoors the toggle door's airplane /
 * location legs consult it before the shipped toggles, because
 * the door is the deterministic path and the piece must land
 * there too. Permission absent, a settings-carried ask ends in
 * the walkthrough offer — never silence, never a substitute
 * road for those kinds (a substitute road is exactly how the
 * permission would never land).
 */
object NovaSecureSettingsCore {

    /** The permission of record. */
    const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS"

    /** Her own package — the grant's only target (kept identical
     *  to NovaDirectApi.OWN_PACKAGE of record). */
    const val OWN_PACKAGE = "com.nova.agent"

    /** The starter act, verbatim — the one command the
     *  walkthrough shows him. Fixture-pinned character for
     *  character. */
    const val GRANT_COMMAND =
        "adb shell pm grant com.nova.agent android.permission.WRITE_SECURE_SETTINGS"

    /** The take-back, verbatim. */
    const val REVOKE_COMMAND =
        "adb shell pm revoke com.nova.agent android.permission.WRITE_SECURE_SETTINGS"

    /** The kinds the settings layer carries a live flip for. */
    val CARRIED_KINDS: List<String> = listOf("airplane", "location")

    /** True when the settings layer carries a live flip for
     *  [kind] under this permission. */
    fun carriedBySettingsLayer(kind: String): Boolean = kind in CARRIED_KINDS

    /** The kinds whose switches live in their services — named
     *  so the honesty is a table, not a hope. */
    fun notCarried(kind: String): Boolean =
        kind == "bluetooth" || kind == "wifi" || kind == "data" ||
            kind == "nfc" || kind == "hotspot"

    /** What the piece does with one ask: FLIP (held + carried),
     *  WALKTHROUGH (absent + carried — the offer is the outcome),
     *  NOT_THE_PIECE (everything else — the shipped roads stand
     *  exactly as they were). */
    enum class Piece { FLIP, WALKTHROUGH, NOT_THE_PIECE }

    fun pieceFor(kind: String, held: Boolean): Piece = when {
        !carriedBySettingsLayer(kind) -> Piece.NOT_THE_PIECE
        held -> Piece.FLIP
        else -> Piece.WALKTHROUGH
    }

    private fun display(kind: String): String =
        PhoneControlSpec.displayNameFor(kind) ?: kind

    /** The flip's outcome line. [readBack] is the state as
     *  re-read after the write (true = on, false = off, null =
     *  unreadable). A claim is made only when the re-read IS the
     *  target; anything else is the not-landed line, in words. */
    fun flipOutcome(kind: String, on: Boolean, readBack: Boolean?): String {
        val display = display(kind)
        val target = if (on) "on" else "off"
        return if (readBack != null && readBack == on) {
            "OK: $display is now $target — I changed it directly through the phone's settings with my rooted permission, and verified it by re-reading the state myself."
        } else {
            val seen = when (readBack) {
                null -> "unreadable"
                true -> "on"
                false -> "off"
            }
            "I wrote the $display setting through my rooted permission, but the state reads back $seen, not $target — the change did not take on this phone."
        }
    }

    /** The absent-permission outcome: the walkthrough offered,
     *  the ask ended, nothing changed, nothing silent. */
    fun walkthroughOffer(kind: String, on: Boolean): String {
        val display = display(kind)
        val target = if (on) "on" else "off"
        return "Not done yet: $display is one of the switches the phone's settings layer carries, and flipping it $target directly needs my rooted permission, which isn't granted yet. Say \"show me the grant\" and I'll walk you through the one-time grant — after it, I flip $display directly, with nothing else running. Nothing was changed."
    }

    /** The walkthrough she presents — on the Settings page and
     *  through the chat door, the same text. Plain words, the
     *  starter act exact, the boundaries named (Bluetooth's
     *  honesty included: this permission does not carry it). */
    val WALKTHROUGH_STEPS: List<String> = listOf(
        "What it is: one permission — WRITE_SECURE_SETTINGS — held by Nova herself. With it she writes the phone's settings layer directly: the deep switches, flipped with no screen moving and no tapping.",
        "What it unlocks: the switches the settings layer carries — today airplane mode and location — she flips directly and reads back. Bluetooth is not a settings-layer switch: its own direct road is the adapter, gated on the Bluetooth permission she asks for in the app — the card below this walkthrough names that road's state.",
        "The starter act, once, from a computer: connect the phone by USB (wireless debugging works too) and run the one command below. Android lets only a computer grant this permission — no app can grant it to herself, and Nova will never pretend otherwise.",
        GRANT_COMMAND,
        "After it: the permission is hers alone. Nothing else runs, nothing else is installed, and no other app gains anything. Her Settings page flips to HELD the moment it lands, and she checks it live every time she uses it.",
        "To take it back: the same connection — $REVOKE_COMMAND — and it is gone the same way it landed."
    )

    /** The walkthrough as one chat-presentable text. */
    fun walkthroughText(): String = WALKTHROUGH_STEPS.joinToString("\n\n")

    /** The Settings pill for the grant state. */
    fun settingsPill(held: Boolean): String = if (held) "HELD" else "NOT YET GRANTED"

    /** The Settings sentence for the grant state. */
    fun settingsSentence(held: Boolean): String =
        if (held) {
            "Her rooted permission is granted: she flips the settings-layer switches — airplane mode and location — directly through the phone's settings and reads them back. No screen moves, nothing taps, nothing else runs."
        } else {
            "Not granted yet: the settings-layer switches — airplane mode and location — wait on the one-time grant. The walkthrough below is the whole road; after it, the permission is hers alone."
        }
}

/**
 * The glue: the live grant read and the settings-layer flips.
 * Every flip is judged by a re-read of the true state (the
 * adapter-level truth, not the key just written); a flip that
 * does not read back returns null and is journalled, so the
 * caller falls through claiming nothing.
 */
object NovaSecureSettings {

    private fun ctx(): Context? = try {
        NovaChat.appCtx
    } catch (t: Throwable) {
        null
    }

    /** Whether the rooted permission stands granted to her own
     *  package right now — read live, every time (a declaration
     *  is not a grant; a past grant is not a present one). */
    fun held(): Boolean {
        val c = ctx() ?: return false
        return try {
            c.checkSelfPermission(NovaSecureSettingsCore.PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Flip [kind] through the settings layer. Returns the
     * verified OK line (NovaSecureSettingsCore.flipOutcome) when
     * the flip landed and read back; null when the kind is not
     * carried, the permission is not held, or the write did not
     * take — the caller then falls through to the shipped roads
     * with nothing claimed, and the attempt stands in the
     * journal either way.
     */
    fun flip(kind: String, on: Boolean): String? {
        if (!NovaSecureSettingsCore.carriedBySettingsLayer(kind)) return null
        if (!held()) return null
        val c = ctx() ?: return null
        return try {
            val readBack = when (kind) {
                "airplane" -> flipAirplane(c, on)
                "location" -> flipLocation(c, on)
                else -> null
            }
            val line = NovaSecureSettingsCore.flipOutcome(kind, on, readBack)
            try {
                NovaJournal.write(
                    "settings", "rooted flip",
                    "$kind -> ${if (on) "on" else "off"}: $line"
                )
            } catch (t: Throwable) {
                // The journal never breaks a flip.
            }
            if (readBack != null && readBack == on) line else null
        } catch (t: Throwable) {
            null
        }
    }

    /** Airplane mode: the Global write + the change broadcast,
     *  a settle, then the Global re-read (the same read
     *  phoneState judges airplane by). */
    private fun flipAirplane(c: Context, on: Boolean): Boolean? {
        val cr = c.contentResolver
        Settings.Global.putInt(cr, Settings.Global.AIRPLANE_MODE_ON, if (on) 1 else 0)
        try {
            val i = Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            i.putExtra("state", on)
            c.sendBroadcast(i)
        } catch (t: Throwable) {
            // The broadcast is part of the road; the re-read is
            // the judge either way.
        }
        try {
            Thread.sleep(600)
        } catch (t: InterruptedException) {
            return null
        }
        val now = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, -1)
        return if (now == -1) null else now == 1
    }

    /** Location: the Secure LOCATION_MODE write (3 = high
     *  accuracy on, 0 = off — the Settings.Secure.LOCATION_MODE_*
     *  values), a settle, then the true state re-read through
     *  the LocationManager, never the key just written. */
    private fun flipLocation(c: Context, on: Boolean): Boolean? {
        Settings.Secure.putInt(
            c.contentResolver, Settings.Secure.LOCATION_MODE, if (on) 3 else 0
        )
        try {
            Thread.sleep(400)
        } catch (t: InterruptedException) {
            return null
        }
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                lm.isLocationEnabled
            } else {
                val gps = try {
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                } catch (t: Throwable) {
                    false
                }
                val net = try {
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                } catch (t: Throwable) {
                    false
                }
                gps || net
            }
        } catch (t: Throwable) {
            null
        }
    }
}
