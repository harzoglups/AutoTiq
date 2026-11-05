package com.cussou.autotiq.diagnostics

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cussou.autotiq.BuildConfig
import com.cussou.autotiq.domain.model.AppSettings
import com.cussou.autotiq.domain.model.EventLogEntry
import com.cussou.autotiq.domain.model.MapPoint
import com.cussou.autotiq.domain.model.ProximityState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Turns the journal into a self-contained text file: a header describing the app, device,
 * settings, permissions and zones, then every entry oldest first. Shared by the user through
 * the Android share sheet or an email to the developer.
 */
object DiagnosticReport {

    const val DEVELOPER_EMAIL = "dev@cussou.com"

    private const val FAIRTIQ_PACKAGE = "com.fairtiq.android"
    private const val REPORT_DIR = "diagnostics"

    fun build(
        context: Context,
        settings: AppSettings,
        zones: List<Pair<MapPoint, ProximityState?>>,
        events: List<EventLogEntry>,
        now: Long = System.currentTimeMillis(),
    ): String {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US)
        return buildString {
            appendLine("AutoTiq diagnostic log")
            appendLine("Generated: ${dateFormat.format(Date(now))} (${TimeZone.getDefault().id})")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Play services: ${Diagnostics.playServicesVersion(context)}")
            appendLine("Fairtiq installed: ${if (isInstalled(context, FAIRTIQ_PACKAGE)) "yes" else "NO"}")
            appendLine()
            appendLine("Settings:")
            appendLine("  tracking ${if (settings.isLocationTrackingEnabled) "on" else "OFF"}")
            appendLine("  check interval ${settings.checkIntervalSeconds} s, radius ${settings.proximityDistanceMeters} m")
            appendLine("  active days ${settings.activeWeekdays.sorted().joinToString(",")} (1 = Monday)")
            appendLine("  vibrations ${settings.vibrationCount}, test mode ${if (settings.testModeEnabled) "ON" else "off"}")
            appendLine(
                "  anti-bounce ${if (settings.alertDebounceEnabled) "on, ${settings.alertDebounceMinutes} min" else "OFF"}"
            )
            appendLine()
            appendLine("Permissions and system:")
            appendLine("  fine location ${Diagnostics.grantedOrNot(context, Manifest.permission.ACCESS_FINE_LOCATION)}")
            appendLine(
                "  background location " +
                    Diagnostics.grantedOrNot(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            )
            appendLine("  notifications ${notificationsState(context)}")
            appendLine("  full-screen intent ${fullScreenIntentState(context)}")
            appendLine("  display over other apps ${if (Settings.canDrawOverlays(context)) "allowed" else "DENIED"}")
            appendLine("  battery optimization ${batteryOptimizationState(context)}")
            appendLine("  pause app activity if unused ${Diagnostics.pauseIfUnused(context)}")
            appendLine("  standby bucket ${Diagnostics.standbyBucket(context)}")
            appendLine()
            appendLine("Zones (${zones.size}):")
            zones.forEach { (point, state) ->
                val window = "${formatTime(point.startHour, point.startMinute)}-${formatTime(point.endHour, point.endMinute)}"
                val stateText = when {
                    state == null -> "no state yet"
                    // lastChecked is rewritten by every worker run, so it is not the time of the transition
                    state.isInside -> "inside (updated ${dateFormat.format(Date(state.lastChecked))})"
                    else -> "outside (updated ${dateFormat.format(Date(state.lastChecked))})"
                }
                appendLine(
                    String.format(
                        Locale.US,
                        "  - '%s' %.5f,%.5f, window %s, %s",
                        point.name,
                        point.latitude,
                        point.longitude,
                        window,
                        stateText,
                    )
                )
            }
            appendLine()
            appendLine("Events (${events.size}, oldest first):")
            events.sortedBy { it.id }.forEach { entry ->
                appendLine("${dateFormat.format(Date(entry.timestamp))} [${entry.type.name}] ${entry.message}")
            }
        }
    }

    /** Writes the report to the app cache and returns a content URI other apps can read. */
    fun writeToFile(context: Context, report: String): Uri {
        val dir = File(context.cacheDir, REPORT_DIR).apply { mkdirs() }
        val file = File(dir, "autotiq-diagnostic-log.txt")
        file.writeText(report)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun isInstalled(context: Context, packageName: String): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun notificationsState(context: Context): String {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return if (notificationManager.areNotificationsEnabled()) "enabled" else "DISABLED"
    }

    private fun fullScreenIntentState(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return "n/a"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return if (notificationManager.canUseFullScreenIntent()) "allowed" else "DENIED"
    }

    private fun batteryOptimizationState(context: Context): String {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return if (powerManager.isIgnoringBatteryOptimizations(context.packageName)) "exempt" else "APPLIED"
    }

    private fun formatTime(hour: Int, minute: Int): String = "$hour:${minute.toString().padStart(2, '0')}"
}
