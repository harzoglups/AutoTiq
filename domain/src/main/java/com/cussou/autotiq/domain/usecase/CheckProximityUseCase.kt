package com.cussou.autotiq.domain.usecase

import com.cussou.autotiq.domain.model.MapPoint
import com.cussou.autotiq.domain.model.ProximityState
import com.cussou.autotiq.domain.repository.MapPointRepository
import com.cussou.autotiq.domain.repository.ProximityRepository
import kotlinx.coroutines.flow.first
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class CheckProximityUseCase(
    private val mapPointRepository: MapPointRepository,
    private val proximityRepository: ProximityRepository
) {
    data class ProximityCheckDetails(
        val pointsToTrigger: List<MapPoint>,
        val allPointsDetails: List<PointCheckDetail>
    )
    
    data class PointCheckDetail(
        val point: MapPoint,
        val distance: Float,
        /** State saved for the zone after this check. */
        val isInside: Boolean,
        val wasInside: Boolean,
        val triggered: Boolean,
        /**
         * The fix was outside the radius, but its accuracy did not prove the user left: the zone was
         * kept "inside" (the geofence EXIT resets it when the user really leaves).
         */
        val keptInsideUncertain: Boolean = false,
        /** Time of the last alert for this zone (0 = never). */
        val lastAlertAt: Long = 0L,
    )

    suspend operator fun invoke(
        currentLatitude: Double,
        currentLongitude: Double,
        proximityDistanceMeters: Int
    ): List<MapPoint> {
        val result = invokeWithDetails(currentLatitude, currentLongitude, proximityDistanceMeters)
        return result.pointsToTrigger
    }

    /**
     * Compares the fix with every zone and saves the new state.
     *
     * A zone becomes "inside" as soon as the fix is within the radius. It only goes back to "outside"
     * when the fix proves it, i.e. `distance - accuracy > radius`: a coarse fix (e.g. ±300 m indoors)
     * must not reset a zone the user is still in, or the next accurate fix would alert again.
     *
     * @param accuracyMeters horizontal accuracy of the fix (0 when unknown)
     */
    suspend fun invokeWithDetails(
        currentLatitude: Double,
        currentLongitude: Double,
        proximityDistanceMeters: Int,
        accuracyMeters: Float = 0f,
    ): ProximityCheckDetails {
        val points = mapPointRepository.getAllPoints().first()
        val pointsToTrigger = mutableListOf<MapPoint>()
        val allPointsDetails = mutableListOf<PointCheckDetail>()

        points.forEach { point ->
            val distance = calculateDistance(
                currentLatitude,
                currentLongitude,
                point.latitude,
                point.longitude
            )

            val fixInside = distance <= proximityDistanceMeters
            val previousState = proximityRepository.getProximityState(point.id).first()
            val wasInside = previousState?.isInside ?: false
            val provenOutside = distance - accuracyMeters.coerceAtLeast(0f) > proximityDistanceMeters
            val keptInsideUncertain = wasInside && !fixInside && !provenOutside
            val isInside = fixInside || keptInsideUncertain

            // Trigger only on an outside -> inside transition (no previous state counts as outside)
            val triggered = fixInside && !wasInside
            if (triggered) {
                pointsToTrigger.add(point)
            }

            val lastAlertAt = previousState?.lastAlertAt ?: 0L
            allPointsDetails.add(
                PointCheckDetail(
                    point = point,
                    distance = distance,
                    isInside = isInside,
                    wasInside = wasInside,
                    triggered = triggered,
                    keptInsideUncertain = keptInsideUncertain,
                    lastAlertAt = lastAlertAt,
                )
            )

            // Update the state, keeping the time of the last alert
            proximityRepository.updateProximityState(
                ProximityState(
                    pointId = point.id,
                    isInside = isInside,
                    lastAlertAt = lastAlertAt,
                )
            )
        }

        return ProximityCheckDetails(pointsToTrigger, allPointsDetails)
    }

    /** Records the alert time of the zones that just alerted (anti-bounce). */
    suspend fun markAlerted(pointIds: Collection<Long>, timestamp: Long) {
        pointIds.forEach { proximityRepository.markAlerted(it, timestamp) }
    }

    private fun calculateDistance(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Float {
        // Haversine formula to calculate distance between two coordinates
        val earthRadius = 6371000.0 // meters
        
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        
        return (earthRadius * c).toFloat()
    }
}

