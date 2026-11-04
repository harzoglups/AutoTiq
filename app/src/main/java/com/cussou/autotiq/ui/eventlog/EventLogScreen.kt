package com.cussou.autotiq.ui.eventlog

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cussou.autotiq.BuildConfig
import com.cussou.autotiq.R
import com.cussou.autotiq.diagnostics.DiagnosticReport
import com.cussou.autotiq.domain.model.EventLogEntry
import com.cussou.autotiq.domain.model.EventType
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventLogScreen(
    onNavigateBack: () -> Unit,
    viewModel: EventLogViewModel = hiltViewModel()
) {
    val events by viewModel.events.collectAsStateWithLifecycle()
    val hasEvents by viewModel.hasEvents.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    val shareTitle = stringResource(R.string.event_log_share)
    val sendTitle = stringResource(R.string.event_log_send_developer)

    // Both actions share the same file: header (app, device, settings, zones) + every entry
    fun withReport(action: (Uri) -> Unit) {
        scope.launch {
            val uri = viewModel.createReportFile()
            if (uri == null) {
                Toast.makeText(context, R.string.event_log_export_failed, Toast.LENGTH_LONG).show()
            } else {
                action(uri)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.event_log)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        enabled = hasEvents,
                        onClick = { withReport { uri -> sendToDeveloper(context, uri, sendTitle) } }
                    ) {
                        Icon(Icons.Default.Email, contentDescription = sendTitle)
                    }
                    IconButton(
                        enabled = hasEvents,
                        onClick = { withReport { uri -> shareReport(context, uri, shareTitle) } }
                    ) {
                        Icon(Icons.Default.Share, contentDescription = shareTitle)
                    }
                    IconButton(
                        enabled = hasEvents,
                        onClick = viewModel::clear
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.event_log_clear))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            FilterRow(selected = filter, onSelect = viewModel::setFilter)
            if (events.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.event_log_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Text(
                            text = stringResource(R.string.event_log_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(events, key = { it.id }) { entry ->
                        EventRow(entry = entry, time = dateFormat.format(Date(entry.timestamp)))
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRow(selected: EventFilter, onSelect: (EventFilter) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EventFilter.entries.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.labelRes())) }
            )
        }
    }
}

@StringRes
private fun EventFilter.labelRes(): Int = when (this) {
    EventFilter.ALL -> R.string.event_log_filter_all
    EventFilter.ALERTS -> R.string.event_log_filter_alerts
    EventFilter.ZONES -> R.string.event_log_filter_zones
    EventFilter.WORKER -> R.string.event_log_filter_worker
    EventFilter.SYSTEM -> R.string.event_log_filter_system
    EventFilter.ERRORS -> R.string.event_log_filter_errors
}

/**
 * Opens an email app with the developer address, subject and the log attached.
 *
 * Email apps are found through their "mailto:" handler, then each one gets an ACTION_SEND aimed at
 * its package: a mailto selector is refused on recent Android because the mailto activity does not
 * accept ACTION_SEND, and plain ACTION_SENDTO drops the attachment in some apps.
 */
private fun sendToDeveloper(context: Context, uri: Uri, title: String) {
    val emailPackages = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0)
        .map { it.activityInfo.packageName }
        .distinct()
    val intents = emailPackages.map { packageName ->
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage(packageName)
            putExtra(Intent.EXTRA_EMAIL, arrayOf(DiagnosticReport.DEVELOPER_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.event_log_email_subject, BuildConfig.VERSION_NAME))
            putExtra(Intent.EXTRA_TEXT, context.getString(R.string.event_log_email_body))
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    try {
        when (intents.size) {
            0 -> Toast.makeText(context, R.string.event_log_no_email_app, Toast.LENGTH_LONG).show()
            1 -> context.startActivity(intents.first())
            else -> context.startActivity(
                Intent.createChooser(intents.first(), title)
                    .putExtra(Intent.EXTRA_INITIAL_INTENTS, intents.drop(1).toTypedArray())
            )
        }
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.event_log_no_email_app, Toast.LENGTH_LONG).show()
    }
}

private fun shareReport(context: Context, uri: Uri, title: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.event_log_email_subject, BuildConfig.VERSION_NAME))
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, title))
}

@Composable
private fun EventRow(entry: EventLogEntry, time: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "$time  ·  ${entry.type.name}",
                style = MaterialTheme.typography.labelSmall,
                color = entry.type.color()
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun EventType.color(): Color = when (this) {
    EventType.ERROR -> MaterialTheme.colorScheme.error
    EventType.ALERT_SENT -> MaterialTheme.colorScheme.primary
    EventType.ALERT_SKIPPED, EventType.STATE_CHANGED -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
