package com.cussou.autotiq.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.cussou.autotiq.domain.model.EventType
import com.cussou.autotiq.domain.repository.EventLogRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Builds the detailed lines of the diagnostic journal: locations, device conditions and process
 * restarts. Everything here is read-only and best effort; callers only use it when the journal is on.
 */
object Diagnostics {

    private const val PLAY_SERVICES_PACKAGE = "com.google.android.gms"

    /** e.g. "43.52511,1.40287 ±12 m, 8 s old". */
    fun describeLocation(location: Location): String {
        return String.format(
            Locale.US,
            "%.5f,%.5f ±%d m, %d s old",
            location.latitude,
            location.longitude,
            location.accuracy.roundToInt(),
            locationAgeSeconds(location),
        )
    }

    fun locationAgeSeconds(location: Location): Long {
        return (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000_000L
    }

    fun distanceMeters(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Int {
        val result = FloatArray(1)
        Location.distanceBetween(fromLat, fromLon, toLat, toLon, result)
        return result[0].roundToInt()
    }

    /**
     * Logs a SYSTEM entry when the slowly changing device conditions differ from the last logged
     * ones (Play services update, power saver, standby bucket, permissions...). Explains bursts of
     * geofence events and silent periods without flooding the journal.
     */
    suspend fun recordSystemStateIfChanged(context: Context, eventLog: EventLogRepository) {
        if (!eventLog.isEnabled()) return
        val state = try {
            systemState(context)
        } catch (e: Exception) {
            "unavailable (${e.javaClass.simpleName})"
        }
        if (eventLog.getLatest(EventType.SYSTEM)?.message != state) {
            eventLog.log(EventType.SYSTEM, state)
        }
    }

    fun systemState(context: Context): String {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return listOf(
            "Play services ${playServicesVersion(context)}",
            "location ${onOff(LocationManagerCompat.isLocationEnabled(locationManager))}",
            "background location ${grantedOrNot(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)}",
            "battery optimization ${
                if (powerManager.isIgnoringBatteryOptimizations(context.packageName)) "exempt" else "applied"
            }",
            "power saver ${onOff(powerManager.isPowerSaveMode)}",
            "standby bucket ${standbyBucket(context)}",
            "pause if unused ${pauseIfUnused(context)}",
        ).joinToString(", ")
    }

    /** Conditions that change from one minute to the next, added to each worker run line. */
    fun volatileState(context: Context): String {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = if (batteryManager.isCharging) ", charging" else ""
        val idle = if (powerManager.isDeviceIdleMode) ", doze" else ""
        val screen = if (powerManager.isInteractive) "screen on" else "screen off"
        return "battery $level%$charging, $screen$idle"
    }

    /** Logs why the previous process ended (crash, low memory, update...) when a new one starts. */
    suspend fun recordProcessStart(context: Context, eventLog: EventLogRepository) {
        if (!eventLog.isEnabled()) return
        val previous = try {
            previousExit(context)
        } catch (e: Exception) {
            "unknown (${e.javaClass.simpleName})"
        }
        eventLog.log(EventType.PROCESS_START, "App process started; previous process: $previous")
    }

    fun playServicesVersion(context: Context): String {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(PLAY_SERVICES_PACKAGE, 0).versionName ?: "?"
        } catch (e: PackageManager.NameNotFoundException) {
            "not installed"
        }
    }

    fun pauseIfUnused(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "n/a"
        return if (context.packageManager.isAutoRevokeWhitelisted) "off" else "ON"
    }

    fun standbyBucket(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "n/a"
        val usageStats = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        return when (val bucket = usageStats.appStandbyBucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "active"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "working set"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "frequent"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "rare"
            UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> "restricted"
            else -> "other ($bucket)"
        }
    }

    fun grantedOrNot(context: Context, permission: String): String {
        val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        return if (granted) "granted" else "DENIED"
    }

    private fun previousExit(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "n/a (Android < 11)"
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val exit = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            ?: return "none recorded"
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(exit.timestamp))
        val description = exit.description?.let { " ($it)" } ?: ""
        return "ended $time, ${exitReasonName(exit.reason)}$description"
    }

    private fun exitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource usage"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited itself"
        ApplicationExitInfo.REASON_FREEZER -> "frozen app killed"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "package state change"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "app updated"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_OTHER -> "killed by the system"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
        ApplicationExitInfo.REASON_SIGNALED -> "signaled"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested (force stop or update)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        else -> "reason $reason"
    }

    private fun onOff(value: Boolean): String = if (value) "on" else "off"
}
