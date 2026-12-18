package com.nova.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * NovaLocation — Nova's own location read (vc66 F10, owner order
 * 2026-11-17 03:33 EST: "Nova should know her location"; expanded
 * 2026-11-17 03:35 EST: location is AMBIENT, not a lookup — with
 * permission on she just knows, the way a person standing next to
 * him would, and every location-touching request — restaurants
 * "near me", weather, directions, local time — resolves against
 * the fix she already holds, with no lookup step and no place
 * supplied by the owner).
 *
 * Structure: a PURE core (classify /
 * answerLine / contextLine / ambientGrounding / profileJson over
 * plain values — no Android types in any signature, host-fixture
 * executable) plus a thin Android reader (framework
 * LocationManager ONLY — no Google Play services dependency;
 * permission checked before any read; age always computed from
 * the fix's own timestamp; every failure path returns the honest
 * state, never an exception swallowed into a fake fix).
 *
 * Honesty law (owner, verbatim force): a fix is always stated
 * with its accuracy + age; coarse and stale are labelled as such;
 * no fix or no permission is a plain DOWN — never a guessed
 * place, never a fabricated coordinate, never a default city.
 * The permission grant is the owner's tap: when permission is
 * missing and location is asked for, she asks for it in plain
 * words (requestPermission below, the codebase's on-demand
 * pattern — cf. NovaBridge.ask / NovaConnectors' per-feature
 * requestPermissions) and answers DOWN until it is granted.
 *
 * Thresholds (chosen here, pinned by LocationFixture):
 *  - STALE_MS = 15 minutes. A last-known fix older than this is
 *    STALE: reported in a direct answer WITH its age, but never
 *    used as if live. 15 min is the point past which "the phone
 *    was here" stops being evidence about where the owner is
 *    now — he can cross a neighbourhood in 15 minutes — while
 *    still being tight enough that a just-put-down phone reads
 *    FRESH through an ordinary pause.
 *  - COARSE_ACCURACY_M = 100 m. A fix whose reported accuracy
 *    radius exceeds 100 m — or that carries no accuracy at all —
 *    is COARSE: fine for area-level grounding, never an exact
 *    spot. 100 m is the city-block scale: GPS fixes land well
 *    under it (typically 5–50 m); network fixes land well over
 *    it (typically 100 m–2 km).
 *  - Precedence: STALE outranks COARSE (age is the
 *    honesty-critical label; the accuracy is still stated in
 *    the line, so nothing is hidden), COARSE outranks FRESH.
 *
 * Direct answer vs ambient grounding usability (the expansion's
 * distinction, stated as built):
 *  - DIRECT ANSWER: any held fix may be REPORTED — FRESH,
 *    COARSE and STALE alike — always with its labels, accuracy
 *    and age. A stale fix is an honest answer to "where was the
 *    phone last seen", so the direct path never refuses it.
 *  - AMBIENT GROUNDING: only FRESH and COARSE fixes may ground
 *    a near-me / weather / directions request. A COARSE fix
 *    grounds area-level requests (its line still labels it
 *    coarse and forbids stating an exact spot). A STALE fix may
 *    NOT silently ground anything: ambientGrounding returns the
 *    honest handling (ask / DOWN for the location part), and
 *    the handling line carries NO coordinates, so a stale fix
 *    cannot leak into a grounded answer as if live.
 */
object NovaLocation {

    /** Age past which a fix is STALE (see header). */
    const val STALE_MS: Long = 15L * 60 * 1000

    /** Accuracy radius past which (or absent) a fix is COARSE. */
    const val COARSE_ACCURACY_M: Float = 100f

    /** Bound on the on-demand current-fix request. */
    const val CURRENT_FIX_TIMEOUT_MS: Long = 8_000L

    /** On-demand permission request code (cf. 42 bridge ask,
     *  1001 ask-once, 1002 notifications, 7700 connectors). */
    const val PERMISSION_REQUEST_CODE: Int = 7710

    enum class State { FRESH, COARSE, STALE, NO_FIX, NO_PERMISSION }

    /** One position fix as plain values (the pure core's input). */
    data class Fix(
        val lat: Double,
        val lng: Double,
        val accuracyM: Float?,
        val fixTimeMs: Long,
        val provider: String
    )

    /** The classified held state. [fix] is non-null exactly for
     *  FRESH / COARSE / STALE; [ageMs] is -1 when there is no fix
     *  or the fix carries no usable timestamp. */
    data class Reading(val state: State, val fix: Fix?, val ageMs: Long)

    // ---------- pure core: classification ----------

    /**
     * Classify the held state from (permission, fix, now).
     * No permission wins over everything — and the returned
     * reading carries NO fix, so a fix object passed in without
     * permission can never surface downstream. A fix with no
     * usable timestamp (fixTimeMs <= 0) is STALE with unknown
     * age: freshness that cannot be proven is never claimed.
     * A future timestamp (clock skew) clamps to age 0.
     */
    fun classify(hasPermission: Boolean, fix: Fix?, nowMs: Long): Reading {
        if (!hasPermission) return Reading(State.NO_PERMISSION, null, -1L)
        if (fix == null) return Reading(State.NO_FIX, null, -1L)
        if (fix.fixTimeMs <= 0L) return Reading(State.STALE, fix, -1L)
        val age = maxOf(0L, nowMs - fix.fixTimeMs)
        if (age > STALE_MS) return Reading(State.STALE, fix, age)
        val acc = fix.accuracyM
        if (acc == null || acc <= 0f || acc > COARSE_ACCURACY_M) return Reading(State.COARSE, fix, age)
        return Reading(State.FRESH, fix, age)
    }

    /** True when this reading may silently ground a location-
     *  touching request (see header: FRESH + COARSE only). */
    fun isAmbientUsable(r: Reading): Boolean =
        r.state == State.FRESH || r.state == State.COARSE

    // ---------- pure core: phrasing ----------

    /** How long ago, in her words; "age unknown" when the fix
     *  carried no usable timestamp — never an invented time. */
    fun agePhrase(ageMs: Long): String {
        if (ageMs < 0L) return "age unknown"
        return when {
            ageMs < 60_000L -> "just now"
            ageMs < 3_600_000L -> {
                val m = ageMs / 60_000L
                "$m minute${if (m == 1L) "" else "s"} ago"
            }
            ageMs < 86_400_000L -> {
                val h = ageMs / 3_600_000L
                "$h hour${if (h == 1L) "" else "s"} ago"
            }
            else -> {
                val d = ageMs / 86_400_000L
                "$d day${if (d == 1L) "" else "s"} ago"
            }
        }
    }

    /** The accuracy clause; an absent accuracy is named absent. */
    fun accuracyPhrase(fix: Fix): String {
        val acc = fix.accuracyM
        return if (acc == null || acc <= 0f) "accuracy unknown"
        else "accurate to about ${Math.round(acc)} m"
    }

    /** Area-level phrase for STANDING context (panel cure,
     *  G4-B2/G6-B2): coordinates rounded to ~1 km. The exact fix
     *  never rides a prompt — near-me grounding needs the area,
     *  not the spot; full precision appears only in a direct
     *  answer the owner asked for, composed on-device. */
    private fun areaPhrase(fix: Fix): String =
        "latitude ${String.format(Locale.US, "%.2f", fix.lat)}, longitude ${String.format(Locale.US, "%.2f", fix.lng)} (rounded to the area, about a kilometre — the exact fix stays on this phone)"

    private fun coordsPhrase(fix: Fix): String =
        "latitude ${String.format(Locale.US, "%.6f", fix.lat)}, longitude ${String.format(Locale.US, "%.6f", fix.lng)}"

    private fun fixClause(r: Reading): String {
        val fix = r.fix ?: return ""
        val prov = fix.provider.ifEmpty { "unknown" }
        return "($prov fix, ${accuracyPhrase(fix)}, from ${agePhrase(r.ageMs)})"
    }

    // ---------- pure core: the direct answer ----------

    /**
     * The straight answer to "where am I / where are you" from
     * the held state. A held fix is stated with accuracy + age,
     * coarse/stale labelled in the sentence itself. NO_FIX and
     * NO_PERMISSION produce the plain DOWN lines: they state the
     * state, offer the next step, and contain no place name and
     * no coordinate — pinned word-for-word in discipline by
     * LocationFixture.
     */
    fun answerLine(r: Reading): String = when (r.state) {
        State.FRESH ->
            "Your phone's location: ${coordsPhrase(r.fix!!)} ${fixClause(r)}."
        State.COARSE ->
            "Your phone's location is rough (coarse fix): ${coordsPhrase(r.fix!!)} ${fixClause(r)}. Treat it as the general area, not an exact spot."
        State.STALE ->
            "Your phone's last known location (stale fix): ${coordsPhrase(r.fix!!)} ${fixClause(r)}. It may have moved since then."
        State.NO_FIX ->
            "I can't read this phone's location yet — it has permission, but it hasn't reported a position fix. Turn on Location, give it a moment to lock on, then ask me again and I'll read it fresh."
        State.NO_PERMISSION ->
            "I can't read where this phone is — I don't have location permission yet. Grant Nova location permission when Android asks — or in Settings, Apps, Nova, Permissions, Location — then ask me again."
    }

    // ---------- pure core: standing context + ambient use ----------

    /**
     * The one-line device-context form of the held state — the
     * line that belongs in the device facts Nova reasons with
     * (NovaContext; applied by the coordinator, see the track
     * file), so ANY request resolves against it without a lookup
     * step. For a held fix it defers to ambientGrounding (the
     * grounding instruction); for DOWN states it states the
     * state and the standing instruction never to guess.
     */
    fun contextLine(r: Reading): String = ambientGrounding(r).line

    /** The ambient-use result: [usable] says whether [line]
     *  grounds location-touching requests; when it does not,
     *  [line] is the honest handling and carries no fix. */
    data class Ambient(val usable: Boolean, val line: String)

    /**
     * Ambient grounding (owner expansion, 2026-11-17 03:35 EST):
     * given the held state, the localized context a location-
     * touching request ("best restaurants", weather, directions,
     * "near me" anything, local time) resolves against — produced
     * from the fix she already holds, with NO place supplied by
     * the owner. FRESH grounds plainly; COARSE grounds at area
     * level, labelled coarse, with an exact-spot prohibition.
     * STALE / NO_FIX / NO_PERMISSION produce the honest handling —
     * ask, or DOWN for the location part — and their lines carry
     * NO coordinates and NO place name: a stale fix never
     * silently grounds an answer as if live, and no default
     * place is ever assumed.
     */
    fun ambientGrounding(r: Reading): Ambient = when (r.state) {
        State.FRESH -> Ambient(
            true,
            "Location (held fix — the user did not supply it): the user is in the area of ${areaPhrase(r.fix!!)} ${fixClause(r)}. Resolve near-me, weather, directions and local-time requests against this location without asking where the user is."
        )
        State.COARSE -> Ambient(
            true,
            "Location (held fix — the user did not supply it): the user is in the area of ${areaPhrase(r.fix!!)} ${fixClause(r)} — a COARSE fix. Ground area-level requests (restaurants near me, weather, directions) against it, but never state an exact spot."
        )
        State.STALE -> Ambient(
            false,
            "Location grounding is DOWN: the only held fix is stale (from ${agePhrase(r.ageMs)}), so it must not ground near-me, weather or directions answers as if live. Ask the user where they are, or read a fresh fix first — never assume a place."
        )
        State.NO_FIX -> Ambient(
            false,
            "Location grounding is DOWN: no position fix is held. Ask the user for their area, or answer the location part DOWN — never assume a default place."
        )
        State.NO_PERMISSION -> Ambient(
            false,
            "Location grounding is DOWN: Nova doesn't have location permission on this phone. Ask for the grant in plain words, or ask the user for their area — never assume a default place."
        )
    }

    /** The direct-answer door's phrase set ("where am I" shipped;
     *  "where are you" and kin join it under F10). Exact-match,
     *  like every other chat door. */
    fun isLocationQuestion(low: String): Boolean = low in LOCATION_QUESTIONS

    val LOCATION_QUESTIONS: Set<String> = setOf(
        "where am i", "where am i?",
        "where are you", "where are you?",
        "my location", "your location",
        "what is my location", "what's my location",
        "where is my phone", "where is this phone"
    )

    /**
     * Advisory seam: does this (lowercased) request touch
     * location at all? The standing context carries the
     * grounding either way — this predicate exists so callers
     * that want to journal or pre-fetch a fresh fix for a
     * location-touching turn have one pinned definition.
     */
    fun touchesLocation(low: String): Boolean =
        low.contains("near me") || low.contains("nearby") ||
            low.contains("weather") || low.contains("directions") ||
            low.contains("restaurant") || low.contains("near here") ||
            isLocationQuestion(low)

    // ---------- pure core: profile serialisation ----------

    /**
     * The profile form of the held state (joins
     * NovaDeviceProfile's JSON as its "location" object): the
     * state always; the fix fields ONLY when a fix is actually
     * held — a NO_FIX / NO_PERMISSION profile serialises state
     * alone, never a guessed or partial place.
     */
    fun profileJson(r: Reading): JSONObject {
        val o = JSONObject().put("state", r.state.name)
        val fix = r.fix
        if (fix != null) {
            o.put("lat", fix.lat)
            o.put("lng", fix.lng)
            val acc = fix.accuracyM
            if (acc != null && acc > 0f) o.put("accuracyM", acc.toDouble())
            if (r.ageMs >= 0L) o.put("ageMs", r.ageMs)
            o.put("provider", fix.provider)
            o.put("fixTimeMs", fix.fixTimeMs)
        }
        return o
    }

    // ---------- Android reader (framework LocationManager only) ----------

    /** Permission state: FINE or COARSE granted is enough to
     *  read (a coarse-only grant yields coarse fixes, classified
     *  COARSE by their accuracy — never upgraded in the telling). */
    fun hasPermission(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    fun hasFinePermission(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    /**
     * The on-demand grant ask, in the codebase's per-feature
     * pattern (the runtime grant itself remains the owner's
     * tap). Returns true when the request was dispatched.
     */
    fun requestPermission(act: Activity): Boolean = try {
        act.requestPermissions(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            PERMISSION_REQUEST_CODE
        )
        true
    } catch (e: Exception) {
        false
    }

    private fun toFix(loc: Location): Fix = Fix(
        lat = loc.latitude,
        lng = loc.longitude,
        accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
        fixTimeMs = loc.time,
        provider = loc.provider ?: ""
    )

    /** Newest last-known fix across the framework providers, or
     *  null. Permission is the caller's check; a provider that
     *  refuses (SecurityException) is skipped, never fatal. */
    private fun lastKnownFix(ctx: Context): Fix? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = mutableListOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        if (Build.VERSION.SDK_INT >= 31) providers.add(LocationManager.FUSED_PROVIDER)
        var best: Location? = null
        for (p in providers) {
            try {
                val l = lm.getLastKnownLocation(p) ?: continue
                val b = best
                if (b == null || l.time > b.time) best = l
            } catch (e: Exception) {
                // Provider absent or refusing: skip it honestly.
            }
        }
        return best?.let { toFix(it) }
    }

    /**
     * The profile read: last-known only — cheap, never blocks,
     * never asks. Safe on any thread, including the device
     * profile's provisioning-path callers.
     */
    fun readLastKnown(ctx: Context, nowMs: Long = System.currentTimeMillis()): Reading {
        if (!hasPermission(ctx)) return classify(false, null, nowMs)
        val system = lastKnownFix(ctx)
        val stored = storedFix(ctx)
        val best = when {
            system == null -> stored
            stored == null -> system
            stored.fixTimeMs > system.fixTimeMs -> stored
            else -> system
        }
        return classify(true, best, nowMs)
    }

    /** The profile object for NovaDeviceProfile (Java interop). */
    @JvmStatic
    fun profileJson(ctx: Context): JSONObject = profileJson(readLastKnown(ctx))

    /**
     * The answer read: the last-known classification first; a
     * FRESH or COARSE reading returns at once. For STALE /
     * NO_FIX, ONE bounded current-fix request (at most
     * [CURRENT_FIX_TIMEOUT_MS]) — a fix it returns is classified
     * fresh from its own timestamp; a timeout or failure returns
     * the honest last-known reading, never a fabricated fix.
     * Never requests permission (the door asks first) and never
     * throws. Blocks the calling thread for the bound at most —
     * call it off the main thread (the chat doors' shape).
     */
    fun readForAnswer(ctx: Context, nowMs: Long = System.currentTimeMillis()): Reading {
        val first = readLastKnown(ctx, nowMs)
        if (first.state == State.FRESH || first.state == State.COARSE ||
            first.state == State.NO_PERMISSION
        ) return first
        val fresh = try {
            currentFix(ctx)
        } catch (e: Exception) {
            null
        } ?: return first
        return classify(true, fresh, System.currentTimeMillis())
    }

    /** One bounded current fix, or null. Fused first on API 31+
     *  (the provider used by newer Samsung builds), then the
     *  permission-appropriate classic provider within the same timeout. */
    private fun currentFix(ctx: Context): Fix? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) providers.add(LocationManager.FUSED_PROVIDER)
        providers.add(if (hasFinePermission(ctx)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CURRENT_FIX_TIMEOUT_MS)
        val fusedBudgetMs = (CURRENT_FIX_TIMEOUT_MS / 2).coerceAtLeast(1L)
        if (Build.VERSION.SDK_INT >= 30) {
            for (provider in providers) {
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remainingMs <= 0) break
                val ref = AtomicReference<Location?>(null)
                val latch = CountDownLatch(1)
                val signal = CancellationSignal()
                try {
                    lm.getCurrentLocation(
                        provider, signal,
                        { r -> r.run() },
                        { loc: Location? -> ref.set(loc); latch.countDown() }
                    )
                } catch (_: Exception) {
                    continue
                }
                val providerBudgetMs = if (provider == LocationManager.FUSED_PROVIDER) {
                    minOf(remainingMs, fusedBudgetMs)
                } else {
                    remainingMs
                }
                val done = try { latch.await(providerBudgetMs, TimeUnit.MILLISECONDS) } catch (_: Exception) { false }
                if (!done) try { signal.cancel() } catch (_: Exception) { }
                ref.get()?.let { return toFix(it) }
            }
            return null
        }
        val provider = providers.last()
        val ref = AtomicReference<Location?>(null)
        val latch = CountDownLatch(1)
        // Pre-30: single update on a dedicated looper thread.
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                ref.set(loc)
                latch.countDown()
            }
            override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) { }
            override fun onProviderEnabled(p: String) { }
            override fun onProviderDisabled(p: String) { latch.countDown() }
        }
        val looperRef = AtomicReference<Looper?>(null)
        val t = Thread {
            try {
                Looper.prepare()
                looperRef.set(Looper.myLooper())
                try {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(provider, listener, Looper.myLooper())
                } catch (e: Exception) {
                    latch.countDown()
                }
                Looper.loop()
            } catch (e: Exception) {
                latch.countDown()
            }
        }
        t.isDaemon = true
        t.start()
        try {
            latch.await(CURRENT_FIX_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            // Fall through with whatever arrived (nothing, honestly).
        }
        try { lm.removeUpdates(listener) } catch (e: Exception) { }
        try { looperRef.get()?.quitSafely() } catch (e: Exception) { }
        return ref.get()?.let { toFix(it) }
    }

    // --- Always-track (owner order 2026-12-13): continuous updates
    // so her ambient fix never goes stale while she is alive;
    // every fix persists (prefs) and readLastKnown prefers the
    // freshest of system last-known vs stored. Idempotent. ---
    private val trackingStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun storedFix(ctx: Context): Fix? {
        return try {
            val p = ctx.getSharedPreferences("nova_location", Context.MODE_PRIVATE)
            val lat = p.getString("lat", null)?.toDoubleOrNull() ?: return null
            val lng = p.getString("lng", null)?.toDoubleOrNull() ?: return null
            Fix(lat, lng, p.getString("acc", null)?.toFloatOrNull(),
                p.getLong("ts", 0L), p.getString("provider", "") ?: "")
        } catch (e: Exception) { null }
    }

    private fun storeFix(ctx: Context, fix: Fix) {
        try {
            ctx.getSharedPreferences("nova_location", Context.MODE_PRIVATE).edit()
                .putString("lat", fix.lat.toString())
                .putString("lng", fix.lng.toString())
                .putString("acc", fix.accuracyM?.toString())
                .putLong("ts", fix.fixTimeMs)
                .putString("provider", fix.provider)
                .apply()
        } catch (e: Exception) { }
    }

    /** Start continuous ambient tracking (idempotent). Safe to
     *  call from service/activity starts; no-ops without the grant. */
    @JvmStatic
    fun startTracking(ctx: Context) {
        if (!hasPermission(ctx)) return
        if (!trackingStarted.compareAndSet(false, true)) return
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) { storeFix(ctx, toFix(loc)) }
                override fun onProviderDisabled(p: String) { }
                override fun onProviderEnabled(p: String) { }
                override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) { }
            }
            val providers = mutableListOf(LocationManager.NETWORK_PROVIDER)
            if (hasFinePermission(ctx)) providers.add(LocationManager.GPS_PROVIDER)
            for (p in providers) {
                try { lm.requestLocationUpdates(p, 60_000L, 25f, listener, Looper.getMainLooper()) } catch (e: Exception) { }
            }
            lastKnownFix(ctx)?.let { storeFix(ctx, it) }
        } catch (e: Exception) { }
    }
}
