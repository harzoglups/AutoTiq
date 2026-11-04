package com.cussou.autotiq.ui.eventlog

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cussou.autotiq.diagnostics.DiagnosticReport
import com.cussou.autotiq.domain.model.EventLogEntry
import com.cussou.autotiq.domain.model.EventType
import com.cussou.autotiq.domain.repository.EventLogRepository
import com.cussou.autotiq.domain.repository.ProximityRepository
import com.cussou.autotiq.domain.usecase.GetMapPointsUseCase
import com.cussou.autotiq.domain.usecase.GetSettingsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Groups of event types offered as filter chips on the journal screen. */
enum class EventFilter(val types: Set<EventType>?) {
    ALL(null),
    ALERTS(setOf(EventType.ALERT_SENT, EventType.ALERT_SKIPPED)),
    ZONES(setOf(EventType.GEOFENCE_ENTER, EventType.GEOFENCE_EXIT, EventType.STATE_CHANGED)),
    WORKER(setOf(EventType.WORKER_RUN)),
    SYSTEM(
        setOf(
            EventType.SYSTEM,
            EventType.PROCESS_START,
            EventType.BOOT,
            EventType.GEOFENCES_REGISTERED,
            EventType.TRACKING_CHANGED,
        )
    ),
    ERRORS(setOf(EventType.ERROR)),
    ;

    fun matches(type: EventType): Boolean = types == null || type in types
}

@HiltViewModel
class EventLogViewModel @Inject constructor(
    private val application: Application,
    private val eventLogRepository: EventLogRepository,
    private val getSettingsUseCase: GetSettingsUseCase,
    private val getMapPointsUseCase: GetMapPointsUseCase,
    private val proximityRepository: ProximityRepository,
) : ViewModel() {

    companion object {
        private const val TAG = "EventLogViewModel"
    }

    private val _filter = MutableStateFlow(EventFilter.ALL)
    val filter: StateFlow<EventFilter> = _filter.asStateFlow()

    private val allEvents: StateFlow<List<EventLogEntry>> = eventLogRepository.getRecentEvents()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val events: StateFlow<List<EventLogEntry>> = combine(allEvents, _filter) { events, filter ->
        events.filter { filter.matches(it.type) }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /** Whether the journal has any entry, regardless of the filter (enables share and clear). */
    val hasEvents: StateFlow<Boolean> = allEvents.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setFilter(filter: EventFilter) {
        _filter.value = filter
    }

    fun clear() {
        viewModelScope.launch {
            eventLogRepository.clear()
        }
    }

    /**
     * Builds the full report (header + every entry, whatever the filter) and writes it to a file.
     * Returns null if something failed, so the screen can tell the user.
     */
    suspend fun createReportFile(): Uri? = withContext(Dispatchers.IO) {
        try {
            val settings = getSettingsUseCase().first()
            val zones = getMapPointsUseCase().first().map { point ->
                point to proximityRepository.getProximityState(point.id).first()
            }
            val events = eventLogRepository.getRecentEvents().first()
            val report = DiagnosticReport.build(application, settings, zones, events)
            DiagnosticReport.writeToFile(application, report)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create the diagnostic report", e)
            null
        }
    }
}
