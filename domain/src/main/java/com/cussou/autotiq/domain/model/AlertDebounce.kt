package com.cussou.autotiq.domain.model

/**
 * Anti-bounce rule: once a zone has alerted, a new entry into the same zone does not alert again
 * before the delay set in the settings. It absorbs geofence EXIT/ENTER flapping at the zone edge and
 * inaccurate worker fixes while the user stays put.
 */
object AlertDebounce {
    const val DEFAULT_MINUTES: Int = 30
    const val MIN_MINUTES: Int = 1
    const val MAX_MINUTES: Int = 720

    /**
     * True when an alert for a zone last alerted at [lastAlertAt] must be skipped at [now],
     * with a delay of [minutes].
     */
    fun isDebounced(lastAlertAt: Long, now: Long, enabled: Boolean, minutes: Int = DEFAULT_MINUTES): Boolean {
        if (!enabled || lastAlertAt <= 0L) return false
        val windowMs = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES) * 60_000L
        val elapsed = now - lastAlertAt
        // A clock set backwards gives a negative elapsed time: do not block alerts because of it
        return elapsed in 0 until windowMs
    }

    /** Minutes since the last alert, for the diagnostic log. */
    fun minutesSince(lastAlertAt: Long, now: Long): Long = (now - lastAlertAt) / 60_000L
}
