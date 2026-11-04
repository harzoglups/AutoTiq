package com.cussou.autotiq.domain.model

enum class EventType {
    GEOFENCE_ENTER,
    GEOFENCE_EXIT,
    ALERT_SENT,
    ALERT_SKIPPED,
    WORKER_RUN,
    TRACKING_CHANGED,
    GEOFENCES_REGISTERED,
    BOOT,
    ERROR,

    /** A zone's inside/outside state was changed by the polling worker. */
    STATE_CHANGED,

    /** Device conditions that affect detection (Play services version, power saver, standby bucket...). */
    SYSTEM,

    /** The app process started, with the reason the previous one ended. */
    PROCESS_START,
}

data class EventLogEntry(
    val id: Long = 0,
    val timestamp: Long,
    val type: EventType,
    val message: String,
)
