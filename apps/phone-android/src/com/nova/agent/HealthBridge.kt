package com.nova.agent

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Health Connect bridge (spec §7.1). Dependency:
 * androidx.health.connect:connect-client 1.1.0 (stable, pinned in
 * android/libs/ — see libs/README.md).
 *
 * Failure modes, as the spec requires:
 * - Health Connect not installed: status reports installed=false; the web
 *   app shows "Health Connect not installed" + the Play Store install
 *   link + the export-import offer. No read is attempted.
 * - A per-type permission is denied: that metric reports "not shared"
 *   (error code "not_shared") and is NEVER estimated.
 * - Apple Health is iOS-only and cannot run in this Android APK at all.
 *
 * Metrics are read on demand and shown with their date range. Nova never
 * uploads them anywhere.
 *
 * Device note: this bridge compiles and dexes here, and its pure logic is
 * unit-tested under Robolectric, but a live read needs a real phone with
 * Health Connect installed — that device test is deferred with the S23
 * gating noted in the Phase 0 record (§11.3).
 */
object HealthBridge {

    const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"
    const val HEALTH_CONNECT_PLAY_STORE_URL =
        "https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata"

    /** The nine read permissions Nova asks for, one per data type (§7.1).
     *  @JvmField so MainActivity.java can read it as a plain static field. */
    @JvmField
    val READ_PERMISSIONS: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(BloodPressureRecord::class)
    )

    interface Callback {
        fun onResult(json: String)
        fun onError(code: String, message: String)
    }

    fun isInstalled(context: Context): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(HEALTH_CONNECT_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Status JSON for the web app. Never throws. */
    fun getStatus(context: Context): String {
        val out = JSONObject()
        try {
            val installed = isInstalled(context)
            out.put("installed", installed)
            out.put("sdk_available",
                HealthConnectClient.getSdkStatus(context) ==
                    HealthConnectClient.SDK_AVAILABLE)
            out.put("play_store_url", HEALTH_CONNECT_PLAY_STORE_URL)
            out.put("granted", JSONArray())
            if (installed &&
                HealthConnectClient.getSdkStatus(context) ==
                    HealthConnectClient.SDK_AVAILABLE
            ) {
                // Granted-permission lookup is a suspend call; the web app
                // asks for it through readHealth() instead. Status stays
                // synchronous so the Connectors row renders immediately.
                out.put("granted_note",
                    "granted permissions are checked when a metric is read")
            }
        } catch (e: Exception) {
            out.put("installed", false)
            out.put("sdk_available", false)
            out.put("error", e.message ?: e.javaClass.simpleName)
        }
        return out.toString()
    }

    /**
     * Reads one metric type for the last 7 days. Result/error is delivered
     * on the main thread through the callback, as JSON for the web app.
     * Types: steps, heart_rate, hrv, sleep, exercise, distance, calories,
     * weight, blood_pressure.
     */
    fun read(context: Context, type: String, callback: Callback) {
        val main = Handler(Looper.getMainLooper())
        fun fail(code: String, message: String) {
            main.post { callback.onError(code, message) }
        }
        fun ok(json: JSONObject) {
            main.post { callback.onResult(json.toString()) }
        }
        if (!isInstalled(context)) {
            fail("not_installed",
                "Health Connect not installed — install it from the Play " +
                    "Store, or import a health export file instead.")
            return
        }
        if (HealthConnectClient.getSdkStatus(context) !=
            HealthConnectClient.SDK_AVAILABLE
        ) {
            fail("unavailable",
                "Health Connect is not available on this phone.")
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val client = HealthConnectClient.getOrCreate(context)
                val granted = client.permissionController.getGrantedPermissions()
                val needed = permissionFor(type)
                if (needed == null) {
                    fail("unknown_type", "Unknown health metric: $type")
                    return@launch
                }
                if (!granted.contains(needed)) {
                    // Denied per-type permission: "not shared", never estimated.
                    fail("not_shared",
                        "That metric is not shared with Nova. Grant it in " +
                            "Health Connect permissions to read it.")
                    return@launch
                }
                val end = Instant.now()
                val start = end.minus(7, ChronoUnit.DAYS)
                val range = TimeRangeFilter.between(start, end)
                val out = JSONObject()
                out.put("type", type)
                out.put("range_start", start.toString())
                out.put("range_end", end.toString())
                when (type) {
                    "steps" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(StepsRecord::class, range)).records
                        var total = 0L
                        val days = JSONObject()
                        for (r in recs) {
                            total += r.count
                            val day = r.startTime.toString().substring(0, 10)
                            days.put(day, days.optLong(day, 0L) + r.count)
                        }
                        out.put("total", total)
                        out.put("unit", "count")
                        out.put("days", days)
                    }
                    "heart_rate" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(HeartRateRecord::class, range)).records
                        val bpms = recs.flatMap { it.samples }
                            .map { it.beatsPerMinute }
                        if (bpms.isEmpty()) {
                            out.put("samples", 0)
                        } else {
                            out.put("samples", bpms.size)
                            out.put("min_bpm", bpms.minOrNull())
                            out.put("max_bpm", bpms.maxOrNull())
                            out.put("avg_bpm",
                                bpms.average().let { Math.round(it * 10) / 10.0 })
                            out.put("latest_bpm", bpms.last())
                        }
                        out.put("unit", "bpm")
                    }
                    "hrv" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(
                                HeartRateVariabilityRmssdRecord::class, range)).records
                        val latest = recs.maxByOrNull { it.time }
                        if (latest == null) {
                            out.put("samples", 0)
                        } else {
                            out.put("samples", recs.size)
                            out.put("latest_rmssd_ms", latest.heartRateVariabilityMillis)
                            out.put("time", latest.time.toString())
                        }
                        out.put("unit", "ms")
                    }
                    "sleep" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(SleepSessionRecord::class, range)).records
                        val arr = JSONArray()
                        for (r in recs) {
                            val o = JSONObject()
                            o.put("start", r.startTime.toString())
                            o.put("end", r.endTime.toString())
                            o.put("duration_minutes",
                                ChronoUnit.MINUTES.between(r.startTime, r.endTime))
                            arr.put(o)
                        }
                        out.put("sessions", arr)
                    }
                    "exercise" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(ExerciseSessionRecord::class, range)).records
                        val arr = JSONArray()
                        for (r in recs) {
                            val o = JSONObject()
                            o.put("start", r.startTime.toString())
                            o.put("end", r.endTime.toString())
                            o.put("exercise_type", r.exerciseType)
                            o.put("title", r.title ?: JSONObject.NULL)
                            arr.put(o)
                        }
                        out.put("sessions", arr)
                    }
                    "distance" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(DistanceRecord::class, range)).records
                        var total = 0.0
                        for (r in recs) total += r.distance.inMeters
                        out.put("total_meters", Math.round(total * 100) / 100.0)
                        out.put("unit", "m")
                    }
                    "calories" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(
                                TotalCaloriesBurnedRecord::class, range)).records
                        var total = 0.0
                        for (r in recs) total += r.energy.inKilocalories
                        out.put("total_kcal", Math.round(total * 100) / 100.0)
                        out.put("unit", "kcal")
                    }
                    "weight" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(WeightRecord::class, range)).records
                        val latest = recs.maxByOrNull { it.time }
                        if (latest == null) {
                            out.put("samples", 0)
                        } else {
                            out.put("latest_kg", latest.weight.inKilograms)
                            out.put("time", latest.time.toString())
                        }
                        out.put("unit", "kg")
                    }
                    "blood_pressure" -> {
                        val recs = client.readRecords(
                            ReadRecordsRequest(BloodPressureRecord::class, range)).records
                        val latest = recs.maxByOrNull { it.time }
                        if (latest == null) {
                            out.put("samples", 0)
                        } else {
                            out.put("systolic_mmhg",
                                latest.systolic.inMillimetersOfMercury)
                            out.put("diastolic_mmhg",
                                latest.diastolic.inMillimetersOfMercury)
                            out.put("time", latest.time.toString())
                        }
                        out.put("unit", "mmHg")
                    }
                }
                ok(out)
            } catch (e: Exception) {
                fail("read_failed",
                    "Health Connect read failed: " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun permissionFor(type: String): String? = when (type) {
        "steps" -> HealthPermission.getReadPermission(StepsRecord::class)
        "heart_rate" -> HealthPermission.getReadPermission(HeartRateRecord::class)
        "hrv" -> HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
        "sleep" -> HealthPermission.getReadPermission(SleepSessionRecord::class)
        "exercise" -> HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        "distance" -> HealthPermission.getReadPermission(DistanceRecord::class)
        "calories" -> HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class)
        "weight" -> HealthPermission.getReadPermission(WeightRecord::class)
        "blood_pressure" -> HealthPermission.getReadPermission(BloodPressureRecord::class)
        else -> null
    }

    /** The permission-request contract MainActivity registers (imported there). */
    fun requestContract() = PermissionController.createRequestPermissionResultContract()
}
