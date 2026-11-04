package com.cussou.autotiq.domain.repository

import com.cussou.autotiq.domain.model.EventLogEntry
import com.cussou.autotiq.domain.model.EventType
import kotlinx.coroutines.flow.Flow

/**
 * Diagnostic journal of what the background detection did (geofence events, alerts, worker runs).
 * Used to find out why an alert was missed or duplicated without needing adb.
 *
 * The journal is a debug tool: it is off by default and records nothing until the user enables
 * it in Settings → Advanced options. Entries stay on the device unless the user shares them.
 */
interface EventLogRepository {
    fun getRecentEvents(): Flow<List<EventLogEntry>>

    /** Whether the user enabled the diagnostic journal. Never throws (returns false on error). */
    suspend fun isEnabled(): Boolean

    /**
     * Records an event if the journal is enabled, otherwise does nothing.
     * Never throws: logging must not break the detection itself.
     */
    suspend fun log(type: EventType, message: String)

    /** Most recent entry of [type], used to log a state only when it changed. Null on error. */
    suspend fun getLatest(type: EventType): EventLogEntry?

    suspend fun clear()
}
