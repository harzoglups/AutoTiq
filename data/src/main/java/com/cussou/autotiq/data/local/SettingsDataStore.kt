package com.cussou.autotiq.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

/**
 * Single DataStore instance for the "settings" file.
 *
 * DataStore throws if several instances are active for the same file in one process, so every
 * component (repository, BroadcastReceivers) must go through this accessor instead of declaring
 * its own `preferencesDataStore` delegate.
 */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * Diagnostic journal switch, shared by the settings repository and the event log repository
 * (which must check it before every write).
 */
val DIAGNOSTIC_LOG_ENABLED_KEY = booleanPreferencesKey("diagnostic_log_enabled")

/**
 * Anti-bounce switch (on by default), shared by the settings repository and the geofence receiver.
 */
val ALERT_DEBOUNCE_ENABLED_KEY = booleanPreferencesKey("alert_debounce_enabled")

/** Anti-bounce delay in minutes, shared like [ALERT_DEBOUNCE_ENABLED_KEY]. */
val ALERT_DEBOUNCE_MINUTES_KEY = intPreferencesKey("alert_debounce_minutes")
