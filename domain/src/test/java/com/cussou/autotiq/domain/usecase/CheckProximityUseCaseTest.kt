package com.cussou.autotiq.domain.usecase

import com.cussou.autotiq.domain.model.MapPoint
import com.cussou.autotiq.domain.model.ProximityState
import com.cussou.autotiq.domain.repository.MapPointRepository
import com.cussou.autotiq.domain.repository.ProximityRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckProximityUseCaseTest {

    private lateinit var mapPointRepository: MapPointRepository
    private lateinit var proximityRepository: ProximityRepository
    private lateinit var useCase: CheckProximityUseCase

    // Zone center; 0.001 degree of latitude is about 111 m
    private val zone = MapPoint(id = 1, latitude = 43.3422, longitude = 1.5203, name = "Cussou")
    private val savedState = slot<ProximityState>()

    @Before
    fun setup() {
        mapPointRepository = mockk()
        proximityRepository = mockk(relaxed = true)
        every { mapPointRepository.getAllPoints() } returns flowOf(listOf(zone))
        coEvery { proximityRepository.updateProximityState(capture(savedState)) } returns Unit
        useCase = CheckProximityUseCase(mapPointRepository, proximityRepository)
    }

    private fun givenPreviousState(state: ProximityState?) {
        every { proximityRepository.getProximityState(zone.id) } returns flowOf(state)
    }

    @Test
    fun `entering the zone from outside triggers`() = runTest {
        // Given
        givenPreviousState(ProximityState(pointId = 1, isInside = false))

        // When: fix 55 m from the center, radius 100 m
        val result = useCase.invokeWithDetails(43.3427, 1.5203, 100, accuracyMeters = 10f)

        // Then
        assertEquals(listOf(zone), result.pointsToTrigger)
        assertTrue(savedState.captured.isInside)
    }

    @Test
    fun `inaccurate fix outside the radius keeps the zone inside`() = runTest {
        // Given the user is inside
        givenPreviousState(ProximityState(pointId = 1, isInside = true, lastAlertAt = 42L))

        // When: fix 222 m from the center, radius 100 m, but accuracy 300 m
        val result = useCase.invokeWithDetails(43.3442, 1.5203, 100, accuracyMeters = 300f)

        // Then the zone stays inside and the alert time is kept
        val detail = result.allPointsDetails.single()
        assertTrue(detail.keptInsideUncertain)
        assertTrue(detail.isInside)
        assertTrue(savedState.captured.isInside)
        assertEquals(42L, savedState.captured.lastAlertAt)
        assertTrue(result.pointsToTrigger.isEmpty())
    }

    @Test
    fun `accurate fix outside the radius resets the zone to outside`() = runTest {
        // Given the user is inside
        givenPreviousState(ProximityState(pointId = 1, isInside = true, lastAlertAt = 42L))

        // When: fix 222 m from the center, radius 100 m, accuracy 20 m
        val result = useCase.invokeWithDetails(43.3442, 1.5203, 100, accuracyMeters = 20f)

        // Then
        assertFalse(result.allPointsDetails.single().keptInsideUncertain)
        assertFalse(savedState.captured.isInside)
        assertEquals(42L, savedState.captured.lastAlertAt)
    }

    @Test
    fun `staying inside does not trigger again`() = runTest {
        // Given
        givenPreviousState(ProximityState(pointId = 1, isInside = true))

        // When
        val result = useCase.invokeWithDetails(43.3422, 1.5203, 100, accuracyMeters = 5f)

        // Then
        assertTrue(result.pointsToTrigger.isEmpty())
    }

    @Test
    fun `markAlerted records the alert time for each zone`() = runTest {
        // When
        useCase.markAlerted(listOf(1L, 2L), 1000L)

        // Then
        coVerify { proximityRepository.markAlerted(1L, 1000L) }
        coVerify { proximityRepository.markAlerted(2L, 1000L) }
    }
}
