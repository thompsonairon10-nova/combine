package com.nova.agent

import android.content.Context
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * NovaSituation — SITUATION AWARENESS for the hands-free voice
 * mode (owner spec, 2026-11-22 08:26 EST): she understands
 * what he is doing — walking / on the bus / in a car / still —
 * and adapts how she talks (driving = short, urgent-only;
 * walking = no long lists read aloud).
 *
 * The classifier is pure and rides SHIPPED inputs only: GPS
 * movement derived from successive NovaLocation fixes (the Fix
 * record carries no speed, so speed is derived — [speedMps]
 * over two fixes) plus the step counter's recent cadence. NO
 * Play-services activity-recognition dependency is added —
 * the tree carries none, and adding one is a freeze decision,
 * named in this lane's papers. UNKNOWN wears the STILL manner:
 * when she doesn't know, she talks normally rather than
 * clipping him on a guess.
 *
 * PROACTIVE ROUTES — the honesty rule applied (the lane's one
 * named partial): live traffic-grade rerouting needs a maps
 * data source, and NO maps/traffic source is connected in
 * this tree. [routeOfferAllowed] therefore never fires today:
 * the gate stands, the offer-what-she-knows form is the gate
 * itself, and no ETA or congestion is ever invented. The leg
 * lands when a maps source connects.
 */
object NovaSituation {

    enum class Situation { STILL, WALKING, VEHICLE, UNKNOWN }

    /** How she talks in a situation: reply clipping, list
     *  handling, and whether options read as numbers only. */
    data class MannerProfile(
        val maxSentences: Int,
        val readListsAloud: Boolean,
        val numbersOnlyOptions: Boolean
    )

    /** Vehicle at ~16 km/h and above. */
    const val VEHICLE_MIN_MPS: Double = 4.5

    /** Walking band's floor — below it, with no steps, he is
     *  still. */
    const val WALK_MIN_MPS: Double = 0.8

    /** A walking cadence: steps in the last minute at or above
     *  this read as walking even at low GPS speed. */
    const val WALK_STEPS_PER_MIN: Int = 50

    /** Below this many steps in the last minute, with low
     *  speed, he is still. */
    const val STILL_STEPS_PER_MIN: Int = 10

    /**
     * Classify from (derived GPS speed, recent step cadence).
     * Either input may be missing; a single strong signal is
     * enough for its class, no signal at all is UNKNOWN. Pure.
     */
    fun classify(speedMps: Double?, stepsLastMinute: Int?): Situation {
        if (speedMps != null && speedMps >= VEHICLE_MIN_MPS) return Situation.VEHICLE
        if (speedMps != null && speedMps >= WALK_MIN_MPS) return Situation.WALKING
        if (stepsLastMinute != null && stepsLastMinute >= WALK_STEPS_PER_MIN) return Situation.WALKING
        if (speedMps != null && speedMps < WALK_MIN_MPS) {
            return if (stepsLastMinute == null || stepsLastMinute < STILL_STEPS_PER_MIN) {
                Situation.STILL
            } else {
                Situation.WALKING
            }
        }
        if (stepsLastMinute != null) {
            return if (stepsLastMinute < STILL_STEPS_PER_MIN) Situation.STILL else Situation.WALKING
        }
        return Situation.UNKNOWN
    }

    /** The manner a situation wears. Pure. */
    fun mannerFor(s: Situation): MannerProfile = when (s) {
        Situation.VEHICLE -> MannerProfile(maxSentences = 1, readListsAloud = false, numbersOnlyOptions = true)
        Situation.WALKING -> MannerProfile(maxSentences = 3, readListsAloud = false, numbersOnlyOptions = false)
        Situation.STILL, Situation.UNKNOWN -> MannerProfile(maxSentences = Int.MAX_VALUE, readListsAloud = true, numbersOnlyOptions = false)
    }

    /**
     * Clip a reply for the manner: at most [MannerProfile
     *.maxSentences] sentences (the first ones — her answers
     * lead with the point), and a list-shaped reply (3+ short
     * lines) collapses to its first line + the offer of the
     * rest in chat when lists don't read aloud. Pure.
     */
    fun clipForManner(text: String, profile: MannerProfile): String {
        var t = text.trim()
        if (t.isEmpty()) return t
        if (!profile.readListsAloud) {
            val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val listLines = lines.count { it.startsWith("-") || it.startsWith("•") || Regex("^\\d+[.)]\\s").containsMatchIn(it) }
            if (lines.size >= 3 && listLines >= 3) {
                t = lines.first() + " — the rest is in the chat, I won't read a list aloud right now."
                return t
            }
        }
        if (profile.maxSentences == Int.MAX_VALUE) return t
        val sentences = Regex("(?<=[.!?])\\s+").split(t).filter { it.isNotBlank() }
        if (sentences.size <= profile.maxSentences) return t
        return sentences.take(profile.maxSentences).joinToString(" ")
    }

    /** Speed between two fixes (haversine / elapsed), or null
     *  when the pair can't carry one (same instant, no fix).
     *  Pure. */
    fun speedMps(a: NovaLocation.Fix?, b: NovaLocation.Fix?): Double? {
        if (a == null || b == null) return null
        val dt = (b.fixTimeMs - a.fixTimeMs) / 1000.0
        if (dt < 5.0) return null
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2) * sin(dLng / 2)
        val dist = 2 * r * asin(sqrt(h))
        return dist / dt
    }

    /**
     * The proactive-route gate: she may offer a better route
     * only while he is in a vehicle, only toward a destination
     * she actually holds, and only with a traffic source
     * connected. NO traffic source is connected in this tree —
     * [trafficSourceConnected] has no true caller today, so
     * the gate never fires and nothing is faked. Pure.
     */
    fun routeOfferAllowed(situation: Situation, destinationKnown: Boolean, trafficSourceConnected: Boolean): Boolean =
        situation == Situation.VEHICLE && destinationKnown && trafficSourceConnected

    // ---------- live read (device leg) ----------

    @Volatile
    private var lastFix: NovaLocation.Fix? = null

    @Volatile
    private var lastStepTotal: Int = -1

    @Volatile
    private var lastStepAtMs: Long = 0L

    /** The standing classification, refreshed from the
     *  shipped location read + the step counter. Best-effort
     *  throughout: any missing sensor reads as its null and
     *  the classifier answers honestly (UNKNOWN included). */
    fun read(ctx: Context): Situation {
        val reading = try {
            NovaLocation.readLastKnown(ctx)
        } catch (e: Exception) {
            null
        }
        val fix = reading?.fix
        val speed = speedMps(lastFix, fix)
        if (fix != null) lastFix = fix
        val steps = stepCadence(ctx)
        return classify(speed, steps)
    }

    /** Steps in the last minute from the step counter's
     *  deltas, or null when the sensor is absent/unread. */
    private fun stepCadence(ctx: Context): Int? {
        return try {
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager ?: return null
            val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER) ?: return null
            // A one-shot read needs a live listener; the counter
            // is sampled by the wake/call services' standing
            // registrations where they run. Here the last
            // sampled total (fed by noteStepTotal) is the input.
            val now = System.currentTimeMillis()
            val total = lastStepTotal
            if (total < 0 || lastStepAtMs == 0L) return null
            val minutes = (now - lastStepAtMs) / 60_000.0
            if (minutes < 0.5) return null
            // Cadence is maintained by noteStepTotal's own
            // bookkeeping (it stores the per-minute rate).
            lastCadencePerMin
        } catch (e: Exception) {
            null
        }
    }

    @Volatile
    private var lastCadencePerMin: Int? = null

    /** The step services' feed: each new counter total updates
     *  the standing per-minute cadence. */
    fun noteStepTotal(total: Int, nowMs: Long) {
        val prevTotal = lastStepTotal
        val prevAt = lastStepAtMs
        lastStepTotal = total
        lastStepAtMs = nowMs
        if (prevTotal >= 0 && prevAt > 0L && total >= prevTotal) {
            val minutes = (nowMs - prevAt) / 60_000.0
            if (minutes >= 0.5) {
                lastCadencePerMin = ((total - prevTotal) / minutes).toInt()
            }
        }
    }
}
