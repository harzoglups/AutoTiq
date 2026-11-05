package com.cussou.autotiq.domain.model

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertDebounceTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `alert within the window is debounced`() {
        // Given a zone that alerted 10 minutes ago
        val lastAlertAt = now - 10 * 60_000L

        // When / Then
        assertTrue(AlertDebounce.isDebounced(lastAlertAt, now, enabled = true))
    }

    @Test
    fun `alert after the window is allowed`() {
        // Given a zone that alerted just over 30 minutes ago
        val lastAlertAt = now - 30 * 60_000L - 1

        // When / Then
        assertFalse(AlertDebounce.isDebounced(lastAlertAt, now, enabled = true))
    }

    @Test
    fun `disabled setting never debounces`() {
        assertFalse(AlertDebounce.isDebounced(now - 60_000L, now, enabled = false))
    }

    @Test
    fun `zone that never alerted is allowed`() {
        assertFalse(AlertDebounce.isDebounced(0L, now, enabled = true))
    }

    @Test
    fun `last alert in the future after a clock change is allowed`() {
        assertFalse(AlertDebounce.isDebounced(now + 60_000L, now, enabled = true))
    }

    @Test
    fun `custom delay is applied`() {
        // Given a zone that alerted 20 minutes ago
        val lastAlertAt = now - 20 * 60_000L

        // When / Then: blocked with a 60 min delay, allowed with a 15 min delay
        assertTrue(AlertDebounce.isDebounced(lastAlertAt, now, enabled = true, minutes = 60))
        assertFalse(AlertDebounce.isDebounced(lastAlertAt, now, enabled = true, minutes = 15))
    }

    @Test
    fun `out of range delay is clamped`() {
        // Given a zone that alerted 30 seconds ago and a delay of 0 min (clamped to 1 min)
        val lastAlertAt = now - 30_000L

        // When / Then
        assertTrue(AlertDebounce.isDebounced(lastAlertAt, now, enabled = true, minutes = 0))
    }
}
