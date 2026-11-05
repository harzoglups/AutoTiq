package com.cussou.autotiq.domain.model

data class ProximityState(
    val pointId: Long,
    val isInside: Boolean,
    val lastChecked: Long = System.currentTimeMillis(),
    /** Time of the last alert sent for this zone (0 = never), used by the anti-bounce delay. */
    val lastAlertAt: Long = 0L,
)
