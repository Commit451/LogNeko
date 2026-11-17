package com.commit451.logneko

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class FilterSettingsSnapshot(
    val activeFilter: LogFilter = LogFilter(),
    val savedFilters: List<SavedLogFilter> = emptyList(),
)

/** One application-owned DataStore; all query syntax is preserved as editor text. */
class DataStoreFilterSettings(private val dataStore: DataStore<Preferences>) {
    val data: Flow<FilterSettingsSnapshot> = dataStore.data.map { preferences ->
        FilterSettingsSnapshot(
            activeFilter = LogFilter(
                search = preferences[ActiveQuery] ?: "",
                minimum = LogLevel.entries.firstOrNull { it.name == preferences[ActiveMinimum] } ?: LogLevel.VERBOSE,
                matchCase = preferences[ActiveMatchCase] ?: false,
            ),
            savedFilters = decodeSavedFilters(preferences),
        )
    }

    suspend fun activeFilter(): LogFilter = data.first().activeFilter
    suspend fun savedFilters(): List<SavedLogFilter> = data.first().savedFilters

    suspend fun saveActiveFilter(filter: LogFilter) {
        // edit is atomic and returns only after the new snapshot is durable.
        // Keep invalid/incomplete drafts too; never silently broaden a query.
        dataStore.edit { it.putActiveFilter(filter) }
    }

    suspend fun saveFilters(filters: List<SavedLogFilter>) {
        require(filters.size <= 20)
        require(filters.map { it.name }.distinct().size == filters.size)
        dataStore.edit { preferences ->
            val pendingRepairs = decodeSavedFilters(preferences).filter { it.filter.validation != null }.associateBy { it.name }
            filters.forEach { saved ->
                require(saved.name.length <= 120)
                require((saved.filter.validation == null && saved.filter.compiled.name == saved.name) || pendingRepairs[saved.name] == saved)
            }
            preferences.putSavedFilters(filters)
        }
    }
}

internal val ActiveQuery = stringPreferencesKey("active_query")
internal val ActiveMinimum = stringPreferencesKey("active_minimum")
internal val ActiveMatchCase = booleanPreferencesKey("active_match_case")
internal val SavedFilters = stringPreferencesKey("saved_filters")
internal val LegacyFiltersImported = booleanPreferencesKey("legacy_filters_imported")

private val filterJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
private data class StoredSavedFilter(val name: String, val query: String, val minimum: String, val matchCase: Boolean)

private fun decodeSavedFilters(preferences: Preferences): List<SavedLogFilter> =
    preferences[SavedFilters]?.let { encoded ->
        filterJson.decodeFromString<List<StoredSavedFilter>>(encoded).map {
            SavedLogFilter(it.name, LogFilter(it.query,
                LogLevel.entries.firstOrNull { level -> level.name == it.minimum } ?: LogLevel.VERBOSE, it.matchCase))
        }.sortedBy { it.name }
    }.orEmpty()

internal fun MutablePreferences.putActiveFilter(filter: LogFilter) {
    this[ActiveQuery] = filter.search
    this[ActiveMinimum] = filter.minimum.name
    this[ActiveMatchCase] = filter.matchCase
}

internal fun MutablePreferences.putSavedFilters(filters: List<SavedLogFilter>) {
    this[SavedFilters] = filterJson.encodeToString(filters.map {
        StoredSavedFilter(it.name, it.filter.search, it.filter.minimum.name, it.filter.matchCase)
    })
}
