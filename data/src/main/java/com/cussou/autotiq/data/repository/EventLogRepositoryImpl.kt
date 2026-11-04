package com.cussou.autotiq.data.repository

import android.content.Context
import android.util.Log
import com.cussou.autotiq.data.local.AutoTiqDatabase
import com.cussou.autotiq.data.local.DIAGNOSTIC_LOG_ENABLED_KEY
import com.cussou.autotiq.data.local.dao.EventLogDao
import com.cussou.autotiq.data.local.entity.EventLogEntity
import com.cussou.autotiq.data.local.settingsDataStore
import com.cussou.autotiq.domain.model.EventLogEntry
import com.cussou.autotiq.domain.model.EventType
import com.cussou.autotiq.domain.repository.EventLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * @param isJournalEnabled reads the user's "diagnostic journal" switch; nothing is written while it is off.
 * @param now clock, injectable for tests.
 */
class EventLogRepositoryImpl(
    private val dao: EventLogDao,
    private val isJournalEnabled: suspend () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) : EventLogRepository {

    companion object {
        private const val TAG = "EventLogRepository"

        /** Entries older than this are pruned on every write. */
        const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000

        /** Safety net in case something logs in a loop (a normal week is ~5,000 rows). */
        const val MAX_ENTRIES = 20_000
    }

    override fun getRecentEvents(): Flow<List<EventLogEntry>> {
        return dao.getAll().map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun isEnabled(): Boolean {
        return try {
            isJournalEnabled()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read the diagnostic journal switch", e)
            false
        }
    }

    override suspend fun log(type: EventType, message: String) {
        if (!isEnabled()) return
        try {
            val timestamp = now()
            dao.insert(
                EventLogEntity(
                    timestamp = timestamp,
                    type = type.name,
                    message = message
                )
            )
            dao.deleteOlderThan(timestamp - RETENTION_MS)
            dao.trimTo(MAX_ENTRIES)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write event log entry", e)
        }
    }

    override suspend fun getLatest(type: EventType): EventLogEntry? {
        return try {
            dao.getLatestByType(type.name)?.toDomain()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read latest $type entry", e)
            null
        }
    }

    override suspend fun clear() {
        try {
            dao.clear()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear event log", e)
        }
    }

    private fun EventLogEntity.toDomain(): EventLogEntry {
        val eventType = try {
            EventType.valueOf(type)
        } catch (e: IllegalArgumentException) {
            EventType.ERROR
        }
        return EventLogEntry(id = id, timestamp = timestamp, type = eventType, message = message)
    }
}

/**
 * Event log for components that cannot use Hilt injection (BroadcastReceivers, GeofenceManager).
 * Shares the database singleton with the Hilt-provided instance.
 */
fun Context.eventLog(): EventLogRepository {
    val appContext = applicationContext
    return EventLogRepositoryImpl(
        dao = AutoTiqDatabase.getInstance(appContext).eventLogDao(),
        isJournalEnabled = { appContext.isDiagnosticJournalEnabled() },
    )
}

private suspend fun Context.isDiagnosticJournalEnabled(): Boolean {
    return settingsDataStore.data.first()[DIAGNOSTIC_LOG_ENABLED_KEY] ?: false
}
