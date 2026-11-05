package com.cussou.autotiq.geofence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.cussou.autotiq.data.local.ALERT_DEBOUNCE_ENABLED_KEY
import com.cussou.autotiq.data.local.ALERT_DEBOUNCE_MINUTES_KEY
import com.cussou.autotiq.data.local.AutoTiqDatabase
import com.cussou.autotiq.data.local.entity.MapPointEntity
import com.cussou.autotiq.data.local.entity.ProximityStateEntity
import com.cussou.autotiq.data.local.settingsDataStore
import com.cussou.autotiq.data.repository.eventLog
import com.cussou.autotiq.diagnostics.Diagnostics
import com.cussou.autotiq.domain.model.AlertDebounce
import com.cussou.autotiq.domain.model.EventType
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

/**
 * Receives geofence transition events from Google Play Services.
 * 
 * When the device enters a registered geofence zone, this receiver:
 * 1. Validates the transition (checks settings, time windows, proximity state)
 * 2. Updates proximity state in database to prevent duplicate triggers
 * 3. Triggers the alert (vibration + notification)
 *
 * When the device leaves a zone, it resets the proximity state so the next entry triggers again.
 * EXIT is handled unconditionally (no settings or time window check) so the state can never stay
 * stuck on "inside".
 * 
 * This provides near-instant zone detection compared to WorkManager polling.
 */
class GeofenceBroadcastReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "GeofenceReceiver"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "Geofence transition received")
        
        val geofencingEvent = GeofencingEvent.fromIntent(intent)
        
        if (geofencingEvent == null) {
            Log.e(TAG, "GeofencingEvent is null")
            logAsync(context, EventType.ERROR, "Geofence broadcast received without a valid GeofencingEvent")
            return
        }
        
        if (geofencingEvent.hasError()) {
            val errorMessage = GeofenceStatusCodes.getStatusCodeString(geofencingEvent.errorCode)
            Log.e(TAG, "Geofence error: $errorMessage (code: ${geofencingEvent.errorCode})")
            logAsync(context, EventType.ERROR, "Geofence error: $errorMessage (code ${geofencingEvent.errorCode})")
            return
        }

        val transitionType = geofencingEvent.geofenceTransition

        if (transitionType != Geofence.GEOFENCE_TRANSITION_ENTER &&
            transitionType != Geofence.GEOFENCE_TRANSITION_EXIT
        ) {
            Log.d(TAG, "Ignoring unsupported transition: $transitionType")
            return
        }

        val triggeringGeofences = geofencingEvent.triggeringGeofences
        if (triggeringGeofences.isNullOrEmpty()) {
            Log.w(TAG, "No triggering geofences")
            return
        }

        val transitionName = if (transitionType == Geofence.GEOFENCE_TRANSITION_ENTER) "ENTER" else "EXIT"
        Log.d(TAG, "$transitionName transition for ${triggeringGeofences.size} geofence(s)")

        // Location that made Play services fire the transition: its age shows how late the event arrived
        val triggeringLocation = geofencingEvent.triggeringLocation

        // Process asynchronously to not block the main thread
        val pendingResult = goAsync()
        
        scope.launch {
            try {
                Diagnostics.recordSystemStateIfChanged(context, context.eventLog())
                if (transitionType == Geofence.GEOFENCE_TRANSITION_EXIT) {
                    processGeofenceExit(context, triggeringGeofences, triggeringLocation)
                } else {
                    processGeofenceTransition(context, triggeringGeofences, triggeringLocation)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing geofence transition", e)
                context.eventLog().log(EventType.ERROR, "Error processing $transitionName: ${e.message}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun logAsync(context: Context, type: EventType, message: String) {
        val pendingResult = goAsync()
        scope.launch {
            try {
                context.eventLog().log(type, message)
            } finally {
                pendingResult.finish()
            }
        }
    }

    /**
     * Marks every exited zone as "outside" so the next ENTER can trigger an alert again.
     */
    private suspend fun processGeofenceExit(
        context: Context,
        geofences: List<Geofence>,
        triggeringLocation: Location?,
    ) {
        val database = AutoTiqDatabase.getInstance(context)
        val proximityDao = database.proximityStateDao()
        val mapPointDao = database.mapPointDao()
        val eventLog = context.eventLog()

        for (geofence in geofences) {
            val pointId = geofence.requestId.toLongOrNull()
            if (pointId == null) {
                Log.w(TAG, "Invalid geofence requestId: ${geofence.requestId}")
                continue
            }

            val previousState = proximityDao.getProximityStateOnce(pointId)
            proximityDao.insertProximityState(
                ProximityStateEntity(
                    pointId = pointId,
                    isInside = false,
                    lastChecked = System.currentTimeMillis(),
                    lastAlertAt = previousState?.lastAlertAt ?: 0L,
                )
            )
            val point = mapPointDao.getPointById(pointId)
            val pointName = point?.name ?: "id=$pointId"
            Log.d(TAG, "Point id=$pointId exited, proximity state reset to outside")
            eventLog.log(
                EventType.GEOFENCE_EXIT,
                "EXIT '$pointName': state reset to outside (was inside=${previousState?.isInside})" +
                    describeTrigger(triggeringLocation, point)
            )
        }
    }

    private suspend fun processGeofenceTransition(
        context: Context,
        geofences: List<Geofence>,
        triggeringLocation: Location?,
    ) {
        val eventLog = context.eventLog()

        // Read settings directly from DataStore file to avoid dependency injection complexity
        val settings = readSettingsFromDataStore(context)
        
        if (!settings.isTrackingEnabled) {
            Log.d(TAG, "Tracking disabled, ignoring geofence transition")
            eventLog.log(EventType.ALERT_SKIPPED, "ENTER ignored: background tracking is disabled")
            return
        }

        // Check if today is an active weekday
        val calendar = Calendar.getInstance()
        val currentDayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
        val isoDayOfWeek = if (currentDayOfWeek == Calendar.SUNDAY) 7 else currentDayOfWeek - 1
        
        if (!settings.activeWeekdays.contains(isoDayOfWeek)) {
            Log.d(TAG, "Today (ISO day $isoDayOfWeek) is not an active day, ignoring geofence")
            eventLog.log(EventType.ALERT_SKIPPED, "ENTER ignored: today (ISO day $isoDayOfWeek) is not an active day")
            return
        }

        // Get current time for time window check
        val currentHour = calendar.get(Calendar.HOUR_OF_DAY)
        val currentMinute = calendar.get(Calendar.MINUTE)

        // Get database to check proximity state and read point details
        val database = AutoTiqDatabase.getInstance(context)
        val proximityDao = database.proximityStateDao()
        val mapPointDao = database.mapPointDao()

        var shouldTrigger = false
        val alertedPointIds = mutableListOf<Long>()
        val now = System.currentTimeMillis()
        
        for (geofence in geofences) {
            val pointId = geofence.requestId.toLongOrNull()
            if (pointId == null) {
                Log.w(TAG, "Invalid geofence requestId: ${geofence.requestId}")
                continue
            }

            Log.d(TAG, "Processing geofence for point id=$pointId")

            // Get point details for time window check
            val pointEntity = mapPointDao.getPointById(pointId)
            if (pointEntity == null) {
                Log.w(TAG, "Point $pointId not found in database")
                eventLog.log(EventType.ERROR, "ENTER for unknown point id=$pointId (geofence without a saved zone)")
                continue
            }

            // Check time window
            if (!isWithinTimeWindow(currentHour, currentMinute, 
                    pointEntity.startHour, pointEntity.startMinute, 
                    pointEntity.endHour, pointEntity.endMinute)) {
                Log.d(TAG, "Point '${pointEntity.name}' outside time window " +
                    "(current: $currentHour:${currentMinute.toString().padStart(2, '0')}, " +
                    "window: ${pointEntity.startHour}:${pointEntity.startMinute.toString().padStart(2, '0')}-" +
                    "${pointEntity.endHour}:${pointEntity.endMinute.toString().padStart(2, '0')})")
                eventLog.log(
                    EventType.GEOFENCE_ENTER,
                    "ENTER '${pointEntity.name}': outside its time window " +
                        "(${formatTime(pointEntity.startHour, pointEntity.startMinute)}-" +
                        "${formatTime(pointEntity.endHour, pointEntity.endMinute)}), no alert" +
                        describeTrigger(triggeringLocation, pointEntity)
                )
                continue
            }

            // Check proximity state to avoid duplicate triggers (unless test mode)
            val previousState = proximityDao.getProximityStateOnce(pointId)
            val wasInside = previousState?.isInside ?: false

            if (settings.testModeEnabled) {
                Log.d(TAG, "TEST MODE: Triggering for '${pointEntity.name}' regardless of previous state")
                eventLog.log(
                    EventType.GEOFENCE_ENTER,
                    "ENTER '${pointEntity.name}': test mode, alerting" +
                        describeTrigger(triggeringLocation, pointEntity)
                )
                shouldTrigger = true
                alertedPointIds.add(pointId)
            } else if (!wasInside && AlertDebounce.isDebounced(
                    previousState?.lastAlertAt ?: 0L, now, settings.alertDebounceEnabled, settings.alertDebounceMinutes
                )
            ) {
                Log.d(TAG, "Point '${pointEntity.name}' alerted recently, skipping (anti-bounce)")
                eventLog.log(
                    EventType.ALERT_SKIPPED,
                    "ENTER '${pointEntity.name}': entered again " +
                        "${AlertDebounce.minutesSince(previousState?.lastAlertAt ?: 0L, now)} min after its last alert " +
                        "(anti-bounce ${settings.alertDebounceMinutes} min), no alert" +
                        describeTrigger(triggeringLocation, pointEntity)
                )
            } else if (!wasInside) {
                Log.d(TAG, "Point '${pointEntity.name}' transition: outside → inside, will trigger")
                eventLog.log(
                    EventType.GEOFENCE_ENTER,
                    "ENTER '${pointEntity.name}': outside -> inside, alerting" +
                        describeTrigger(triggeringLocation, pointEntity)
                )
                shouldTrigger = true
                alertedPointIds.add(pointId)
            } else {
                Log.d(TAG, "Point '${pointEntity.name}' was already inside, skipping (wasInside=$wasInside)")
                eventLog.log(
                    EventType.ALERT_SKIPPED,
                    "ENTER '${pointEntity.name}': state was still 'inside' (no EXIT seen since last alert), no alert" +
                        describeTrigger(triggeringLocation, pointEntity)
                )
            }

            // Update proximity state
            proximityDao.insertProximityState(
                ProximityStateEntity(
                    pointId = pointId,
                    isInside = true,
                    lastChecked = now,
                    lastAlertAt = if (pointId in alertedPointIds) now else previousState?.lastAlertAt ?: 0L,
                )
            )
        }

        if (shouldTrigger) {
            Log.d(TAG, "Triggering proximity alert from geofence")
            val outcome = GeofenceHelper.triggerProximityAlert(context, settings.vibrationCount)
            eventLog.log(EventType.ALERT_SENT, "Geofence alert: $outcome")
        } else {
            Log.d(TAG, "No alert triggered (all points filtered by time window or state)")
        }
    }

    /**
     * " [fix 43.52511,1.40287 ±12 m, 35 s old, 87 m from center]": accuracy and distance explain
     * edge flapping, the age of the fix shows how long Play services took to deliver the event.
     */
    private fun describeTrigger(location: Location?, point: MapPointEntity?): String {
        if (location == null) return ""
        val distance = point?.let {
            val meters = Diagnostics.distanceMeters(location.latitude, location.longitude, it.latitude, it.longitude)
            ", $meters m from center"
        } ?: ""
        return " [fix ${Diagnostics.describeLocation(location)}$distance]"
    }

    private fun formatTime(hour: Int, minute: Int): String {
        return "$hour:${minute.toString().padStart(2, '0')}"
    }

    /**
     * Simple settings reader that reads directly from DataStore file.
     * This avoids the complexity of injecting repositories into a BroadcastReceiver.
     * 
     * Note: We use a timeout to avoid hanging if DataStore is locked by another process.
     */
    private suspend fun readSettingsFromDataStore(context: Context): GeofenceSettings {
        return try {
            // Use withTimeout to avoid hanging if DataStore is locked
            kotlinx.coroutines.withTimeoutOrNull(2000L) {
                val dataStore = context.settingsDataStore
                val preferences = dataStore.data.first()
                
                val isTrackingEnabled = preferences[booleanPreferencesKey("location_tracking_enabled")] ?: false
                val vibrationCount = preferences[intPreferencesKey("vibration_count")] ?: 3
                val testModeEnabled = preferences[booleanPreferencesKey("test_mode_enabled")] ?: false
                val alertDebounceEnabled = preferences[ALERT_DEBOUNCE_ENABLED_KEY] ?: true
                val alertDebounceMinutes = preferences[ALERT_DEBOUNCE_MINUTES_KEY] ?: AlertDebounce.DEFAULT_MINUTES
                val weekdaysString = preferences[stringPreferencesKey("active_weekdays")] 
                    ?: "1,2,3,4,5,6,7" // Default: all days
                val activeWeekdays = try {
                    weekdaysString.split(",").mapNotNull { it.toIntOrNull() }.toSet()
                } catch (e: Exception) {
                    setOf(1, 2, 3, 4, 5, 6, 7)
                }
                
                Log.d(TAG, "Read settings: tracking=$isTrackingEnabled, vibrations=$vibrationCount, testMode=$testModeEnabled, antiBounce=$alertDebounceEnabled ($alertDebounceMinutes min)")
                
                GeofenceSettings(
                    isTrackingEnabled = isTrackingEnabled,
                    vibrationCount = vibrationCount,
                    testModeEnabled = testModeEnabled,
                    activeWeekdays = activeWeekdays,
                    alertDebounceEnabled = alertDebounceEnabled,
                    alertDebounceMinutes = alertDebounceMinutes,
                )
            } ?: run {
                // Timeout - DataStore might be locked, assume tracking is enabled
                // (better to trigger than to miss a notification)
                Log.w(TAG, "DataStore read timeout, assuming tracking is enabled")
                context.eventLog().log(EventType.ERROR, "Settings read timed out, using default settings")
                GeofenceSettings(
                    isTrackingEnabled = true,
                    vibrationCount = 3,
                    testModeEnabled = false,
                    activeWeekdays = setOf(1, 2, 3, 4, 5, 6, 7)
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reading settings from DataStore: ${e.message}", e)
            context.eventLog().log(EventType.ERROR, "Settings read failed (${e.javaClass.simpleName}), using defaults")
            // On error, assume tracking is enabled (better to trigger than to miss)
            // The WorkManager will also check and won't double-trigger due to proximity state
            GeofenceSettings(
                isTrackingEnabled = true,
                vibrationCount = 3,
                testModeEnabled = false,
                activeWeekdays = setOf(1, 2, 3, 4, 5, 6, 7)
            )
        }
    }

    private fun isWithinTimeWindow(
        currentHour: Int, 
        currentMinute: Int, 
        startHour: Int, 
        startMinute: Int, 
        endHour: Int, 
        endMinute: Int
    ): Boolean {
        val currentTimeInMinutes = currentHour * 60 + currentMinute
        val startTimeInMinutes = startHour * 60 + startMinute
        val endTimeInMinutes = endHour * 60 + endMinute
        
        return if (startTimeInMinutes <= endTimeInMinutes) {
            currentTimeInMinutes in startTimeInMinutes..endTimeInMinutes
        } else {
            currentTimeInMinutes >= startTimeInMinutes || currentTimeInMinutes <= endTimeInMinutes
        }
    }

    /**
     * Simple data class for settings needed by geofence processing.
     */
    private data class GeofenceSettings(
        val isTrackingEnabled: Boolean,
        val vibrationCount: Int,
        val testModeEnabled: Boolean,
        val activeWeekdays: Set<Int>,
        val alertDebounceEnabled: Boolean = true,
        val alertDebounceMinutes: Int = AlertDebounce.DEFAULT_MINUTES,
    )
}
