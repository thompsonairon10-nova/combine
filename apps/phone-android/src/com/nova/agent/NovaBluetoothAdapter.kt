package com.nova.agent

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * BLUETOOTH'S ADAPTER ROAD — the direct-doors supplement
 * (2026-11-23), built on the owner's correction the same
 * morning (voice call 07:31 EST): he insisted Bluetooth CAN
 * flip headless from an app — he built a test app and watched
 * it work on his phone — and ordered a re-check. The re-check
 * (frozen 148 source + Google's API reference, against his
 * platform: Android 17 / One UI 9.0 / SM-A166U) proved him
 * right, and it does not contradict the piece's finding:
 *
 *  - The SETTINGS layer carries no Bluetooth flip — that
 *    stands (NovaSecureSettings' table is unchanged).
 *  - The ADAPTER road is a different door:
 *    BluetoothAdapter.enable() / disable(). Google's
 *    reference gates it by TARGET sdk: "Starting with
 *    TIRAMISU, applications are not allowed to enable/disable
 *    Bluetooth... for applications targeting TIRAMISU or
 *    above, this API will always fail and return false. If
 *    apps are targeting an older SDK (S or below), they can
 *    continue to use this API." Nova targets 28 — squarely
 *    inside "can continue to use"; the gate keys on her
 *    target, not the device's Android version, so Android 17
 *    does not close it. His test app used this same road.
 *  - Her code simply never called the adapter before this
 *    supplement: her only direct Bluetooth route was the
 *    privileged helper's `svc bluetooth`, and the helper was
 *    never started on his phone.
 *
 * THE ROAD, as built: adapter-direct FIRST for a Bluetooth
 * set on the QUIET manner — quiet, no screen movement. Its
 * gate is the BLUETOOTH_CONNECT runtime grant (the manifest
 * has declared it all along, AndroidManifest.xml:130; on
 * Android 12+ it is a runtime grant, below that the plain
 * BLUETOOTH declaration is install-granted). Grant missing:
 * she asks for it in-app — her own ask, his one tap — and no
 * flip is attempted. Every attempt is journaled, landed or
 * not; a refused or unverified attempt falls through to the
 * shipped roads with its evidence in the journal, claiming
 * nothing. Success is judged ONLY by the state re-read — the
 * same adapter read NovaBridge.stateOf judges Bluetooth by
 * (BluetoothAdapter.isEnabled) — never by the call's return.
 *
 * Checked and set aside (of record, not built): the Knox
 * road — RestrictionPolicy.allowBluetooth exists at his Knox
 * API level but demands the signature-level
 * KNOX_RESTRICTION_MGMT permission, an active device admin
 * and an activated Knox Platform for Enterprise license (an
 * MDM enrollment road), and it is asymmetric: it can turn
 * Bluetooth off, but restoring it does not turn it back on.
 * A lockdown tool, not a toggle. The shell road (`svc
 * bluetooth`) stands as shipped — shell identity only.
 *
 * Shape, in the piece's house style: [NovaBluetoothAdapterCore]
 * is the pure core (the road table, the route decision, the
 * outcome forms, the Settings words — host-fixture provable)
 * and [NovaBluetoothAdapter] is the glue (the live grant read,
 * the in-app ask, the adapter flip judged by re-read).
 */
object NovaBluetoothAdapterCore {

    /** The road's gate on Android 12+ — a runtime grant. The
     *  manifest declares it (AndroidManifest.xml:130); below
     *  API 31 the plain BLUETOOTH permission (line 131,
     *  maxSdkVersion 30) is install-granted and no runtime
     *  ask exists. */
    const val PERMISSION = "android.permission.BLUETOOTH_CONNECT"

    /** The first API level where BLUETOOTH_CONNECT is the
     *  runtime gate (Android 12, API 31). */
    const val RUNTIME_GATE_SINCE = 31

    /** The kinds this road carries — the adapter road's own
     *  table, beside the settings layer's (airplane, location)
     *  in NovaSecureSettingsCore. */
    val ADAPTER_KINDS: List<String> = listOf("bluetooth")

    fun carriedByAdapter(kind: String): Boolean = kind in ADAPTER_KINDS

    /** Whether the runtime grant gates the road at [sdkInt]. */
    fun runtimeGateApplies(sdkInt: Int): Boolean = sdkInt >= RUNTIME_GATE_SINCE

    /** The road's state: READY (the flip may be attempted) or
     *  GRANT_NEEDED (the runtime grant is missing — she asks,
     *  no flip is attempted). Below the runtime gate the
     *  declared permission is install-granted: READY. */
    enum class Road { READY, GRANT_NEEDED }

    fun roadFor(sdkInt: Int, connectGranted: Boolean): Road =
        if (runtimeGateApplies(sdkInt) && !connectGranted) Road.GRANT_NEEDED else Road.READY

    /** What a Bluetooth set does at the adapter door:
     *  ADAPTER (quiet + ready — attempt the flip), ASK_GRANT
     *  (quiet + grant missing — her ask is the outcome, no
     *  flip attempted), NOT_THIS_ROAD (the LIVE manner — the
     *  hands road answers; the adapter never silently serves
     *  a loud ask, and a loud failure never swaps to it). */
    enum class Attempt { ADAPTER, ASK_GRANT, NOT_THIS_ROAD }

    fun attemptFor(live: Boolean, road: Road): Attempt = when {
        live -> Attempt.NOT_THIS_ROAD
        road == Road.GRANT_NEEDED -> Attempt.ASK_GRANT
        else -> Attempt.ADAPTER
    }

    private fun target(on: Boolean): String = if (on) "on" else "off"

    /** The landed flip's outcome line. [readBack] is the
     *  adapter state as re-read after the call — the claim is
     *  made only because the caller verified readBack == on
     *  before using this form. */
    fun adapterOutcome(on: Boolean, readBack: Boolean): String =
        "OK: Bluetooth is now ${target(on)} — I changed it directly through the Bluetooth adapter and verified it by re-reading the state myself."

    /** The already-there form: the pre-read IS the target, so
     *  no call is made and the line says exactly that. */
    fun alreadyOutcome(on: Boolean): String =
        "OK: Bluetooth is already ${target(on)} — verified by my own re-read of the state."

    /** The grant-missing outcome: her ask fired (or the
     *  no-activity form), nothing was changed, nothing silent.
     *  [askFired] is whether the system prompt was actually
     *  dispatched — the line never claims a prompt that did
     *  not appear. */
    fun grantAskLine(on: Boolean, askFired: Boolean): String =
        if (askFired) {
            "Not done yet: I just asked Android for the Bluetooth permission — that's the one grant my direct Bluetooth road needs. Allow it, then ask me again and I'll turn Bluetooth ${target(on)} directly, with nothing on screen. Nothing was changed."
        } else {
            "Not done yet: my direct Bluetooth road needs the Bluetooth permission, which isn't granted yet, and my app face isn't up to show the ask. Say \"show me the grant\" — the walkthrough there names this road's state and carries the ask. Nothing was changed."
        }

    /** The Settings card's line for this road's state — read
     *  live at render, beside the rooted permission's state. */
    fun settingsRoadLine(road: Road): String = when (road) {
        Road.READY ->
            "Bluetooth's direct road is the adapter, and it stands ready: she flips Bluetooth itself, quietly, and reads the state back — no screen moves."
        Road.GRANT_NEEDED ->
            "Bluetooth's direct road is the adapter, and it needs the Bluetooth permission first: she asks for it in the app — one tap — and the ask below carries it. Until it lands, Bluetooth sets travel her shipped roads."
    }

    /** The Settings ask button's label when the grant is
     *  missing. */
    const val SETTINGS_ASK_LABEL = "Ask for the Bluetooth permission"
}

/**
 * The glue: the live grant read, the in-app ask, and the
 * adapter flip — judged only by the re-read, journaled
 * either way, falling through claiming nothing when the
 * adapter refuses or the state does not move.
 */
object NovaBluetoothAdapter {

    /** The flip's verdict, for the two wiring points.
     *  LANDED carries the verified line; GRANT_MISSING
     *  carries the ask line (the ask already fired); the
     *  rest carry nothing and mean: fall through. */
    enum class FlipKind { LANDED, GRANT_MISSING, NOT_LANDED }

    data class FlipResult(val kind: FlipKind, val line: String?)

    private fun ctx(): Context? = try {
        NovaChat.appCtx
    } catch (t: Throwable) {
        null
    }

    /** The runtime grant, read live (below API 31 the
     *  declared permission is install-granted — held by
     *  construction). */
    fun connectGranted(): Boolean {
        if (!NovaBluetoothAdapterCore.runtimeGateApplies(Build.VERSION.SDK_INT)) return true
        val c = ctx() ?: return false
        return try {
            c.checkSelfPermission(NovaBluetoothAdapterCore.PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
    }

    /** The road's state, read live. */
    fun road(): NovaBluetoothAdapterCore.Road =
        NovaBluetoothAdapterCore.roadFor(Build.VERSION.SDK_INT, connectGranted())

    /** Her own ask for the grant — the shipped per-feature
     *  request door (the live activity's requestPermissions,
     *  as NovaReach and NovaPhoneTools ask). Returns whether
     *  the prompt was dispatched; never claims it appeared. */
    fun askGrant(): Boolean = try {
        val act = NovaMainActivity.current
        if (act == null) {
            false
        } else {
            act.requestPermissions(arrayOf(NovaBluetoothAdapterCore.PERMISSION), 7792)
            true
        }
    } catch (t: Throwable) {
        false
    }

    /** The adapter's state, re-read — the same read
     *  NovaBridge.stateOf judges Bluetooth by. Null when the
     *  device has no adapter or the read is refused. */
    private fun readState(adapter: BluetoothAdapter): Boolean? = try {
        adapter.isEnabled
    } catch (t: Throwable) {
        null
    }

    private fun journal(text: String) {
        try {
            NovaJournal.write("settings", "adapter flip", text)
        } catch (t: Throwable) {
            // The journal never breaks a flip.
        }
    }

    /**
     * Attempt the adapter flip for a Bluetooth set. The
     * caller has already decided the manner is QUIET (the
     * core's attemptFor is the decision of record; this glue
     * re-checks the road so no caller can flip past a missing
     * grant). LANDED: the re-read reached the target and the
     * line is verified. GRANT_MISSING: the ask fired and the
     * line names it — no flip was attempted. NOT_LANDED: the
     * adapter refused, is absent, or the state did not move —
     * the caller falls through to the shipped roads claiming
     * nothing, and the attempt stands in the journal with its
     * evidence.
     */
    fun flip(on: Boolean): FlipResult {
        if (road() == NovaBluetoothAdapterCore.Road.GRANT_NEEDED) {
            val fired = askGrant()
            journal("bluetooth -> ${if (on) "on" else "off"}: grant missing — in-app ask ${if (fired) "fired" else "not dispatched (no live activity)"}; no flip attempted")
            return FlipResult(
                FlipKind.GRANT_MISSING,
                NovaBluetoothAdapterCore.grantAskLine(on, fired)
            )
        }
        val adapter = try {
            BluetoothAdapter.getDefaultAdapter()
        } catch (t: Throwable) {
            null
        }
        if (adapter == null) {
            journal("bluetooth -> ${if (on) "on" else "off"}: no Bluetooth adapter on this device — fell through")
            return FlipResult(FlipKind.NOT_LANDED, null)
        }
        val before = readState(adapter)
        if (before != null && before == on) {
            journal("bluetooth -> ${if (on) "on" else "off"}: already there on the pre-read — no call made")
            return FlipResult(FlipKind.LANDED, NovaBluetoothAdapterCore.alreadyOutcome(on))
        }
        val accepted = try {
            if (on) adapter.enable() else adapter.disable()
        } catch (t: Throwable) {
            journal("bluetooth -> ${if (on) "on" else "off"}: the adapter call threw (${t.javaClass.simpleName}) — fell through")
            return FlipResult(FlipKind.NOT_LANDED, null)
        }
        // The adapter moves asynchronously: poll the re-read
        // on a bounded settle, and let ONLY the re-read judge.
        var now: Boolean? = null
        var waited = 0
        while (waited <= 4000) {
            now = readState(adapter)
            if (now != null && now == on) break
            try {
                Thread.sleep(300)
            } catch (e: InterruptedException) {
                journal("bluetooth -> ${if (on) "on" else "off"}: interrupted while waiting for the re-read — fell through")
                return FlipResult(FlipKind.NOT_LANDED, null)
            }
            waited += 300
        }
        return if (now != null && now == on) {
            val line = NovaBluetoothAdapterCore.adapterOutcome(on, now)
            journal("bluetooth -> ${if (on) "on" else "off"}: landed — adapter call returned $accepted, re-read verified")
            FlipResult(FlipKind.LANDED, line)
        } else {
            journal("bluetooth -> ${if (on) "on" else "off"}: adapter call returned $accepted but the state reads back ${now ?: "unreadable"}, not ${if (on) "on" else "off"} — fell through claiming nothing")
            FlipResult(FlipKind.NOT_LANDED, null)
        }
    }
}
