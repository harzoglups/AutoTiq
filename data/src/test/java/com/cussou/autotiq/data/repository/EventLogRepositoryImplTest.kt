package com.cussou.autotiq.data.repository

import android.util.Log
import com.cussou.autotiq.data.local.dao.EventLogDao
import com.cussou.autotiq.data.local.entity.EventLogEntity
import com.cussou.autotiq.domain.model.EventType
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class EventLogRepositoryImplTest {

    private val dao = mockk<EventLogDao>(relaxed = true)
    private val now = 1_800_000_000_000L

    @Before
    fun setUp() {
        // The repository logs failures through android.util.Log, which is not available on the JVM
        mockkStatic(Log::class)
        every { Log.e(any(), any(), any()) } returns 0
    }

    private fun repository(enabled: Boolean) = EventLogRepositoryImpl(
        dao = dao,
        isJournalEnabled = { enabled },
        now = { now },
    )

    @Test
    fun `log writes nothing when the journal is disabled`() = runTest {
        // Given
        val repository = repository(enabled = false)

        // When
        repository.log(EventType.ALERT_SENT, "alert")

        // Then
        coVerify(exactly = 0) { dao.insert(any()) }
        coVerify(exactly = 0) { dao.deleteOlderThan(any()) }
    }

    @Test
    fun `log inserts the entry and prunes entries older than 7 days when enabled`() = runTest {
        // Given
        val repository = repository(enabled = true)
        val inserted = slot<EventLogEntity>()
        coEvery { dao.insert(capture(inserted)) } returns Unit

        // When
        repository.log(EventType.GEOFENCE_ENTER, "ENTER 'Gare'")

        // Then
        assertEquals("GEOFENCE_ENTER", inserted.captured.type)
        assertEquals("ENTER 'Gare'", inserted.captured.message)
        assertEquals(now, inserted.captured.timestamp)
        coVerify { dao.deleteOlderThan(now - EventLogRepositoryImpl.RETENTION_MS) }
        coVerify { dao.trimTo(EventLogRepositoryImpl.MAX_ENTRIES) }
    }

    @Test
    fun `isEnabled returns false when the switch cannot be read`() = runTest {
        // Given
        val repository = EventLogRepositoryImpl(dao = dao, isJournalEnabled = { error("DataStore broken") })

        // When
        val enabled = repository.isEnabled()

        // Then
        assertFalse(enabled)
        repository.log(EventType.ERROR, "ignored")
        coVerify(exactly = 0) { dao.insert(any()) }
    }

    @Test
    fun `log never throws when the database fails`() = runTest {
        // Given
        val repository = repository(enabled = true)
        coEvery { dao.insert(any()) } throws IllegalStateException("disk full")

        // When / Then (no exception)
        repository.log(EventType.WORKER_RUN, "run")
    }

    @Test
    fun `getLatest maps unknown stored types to ERROR and returns null when empty`() = runTest {
        // Given
        val repository = repository(enabled = true)
        coEvery { dao.getLatestByType("SYSTEM") } returns EventLogEntity(1, now, "REMOVED_TYPE", "x")
        coEvery { dao.getLatestByType("BOOT") } returns null

        // When
        val system = repository.getLatest(EventType.SYSTEM)
        val boot = repository.getLatest(EventType.BOOT)

        // Then
        assertEquals(EventType.ERROR, system?.type)
        assertNull(boot)
    }
}
