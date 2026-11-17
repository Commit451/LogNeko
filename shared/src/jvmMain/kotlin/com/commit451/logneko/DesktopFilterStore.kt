package com.commit451.logneko

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.*
import java.io.File
import java.util.prefs.Preferences as LegacyPreferences

/** Own exactly one instance per file, and close it only after controller writes drain. */
class DesktopFilterStore(
    val file: File = desktopFilterFile(),
    legacy: LegacyPreferences? = null,
) {
    private val job = SupervisorJob()
    private val store = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(job + Dispatchers.IO),
        migrations = legacy?.let { listOf(LegacyFilterMigration(it)) }.orEmpty(),
        produceFile = { file.absoluteFile },
    )
    val settings = DataStoreFilterSettings(store)

    suspend fun close() { job.cancelAndJoin() }
}

fun desktopFilterFile(
    home: File = File(System.getProperty("user.home")),
    osName: String = System.getProperty("os.name"),
    environment: Map<String, String> = System.getenv(),
): File {
    fun absoluteEnvironment(key: String): File? = environment[key]?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
    val directory = when {
        osName.startsWith("Mac", ignoreCase = true) -> home.resolve("Library/Application Support/LogNeko")
        osName.startsWith("Windows", ignoreCase = true) -> (absoluteEnvironment("APPDATA") ?: home.resolve("AppData/Roaming")).resolve("LogNeko")
        else -> (absoluteEnvironment("XDG_CONFIG_HOME") ?: home.resolve(".config")).resolve("logneko")
    }
    return directory.resolve("filters.preferences_pb")
}

private class LegacyFilterMigration(private val legacy: LegacyPreferences) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) = currentData[LegacyFiltersImported] != true

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        val old = DesktopFilterSettings(legacy)
        // Do not overwrite any already-committed DataStore values, including Reset.
        if (currentData[ActiveQuery] == null && currentData[ActiveMinimum] == null && currentData[ActiveMatchCase] == null) {
            putActiveFilter(old.activeFilter())
        }
        if (currentData[SavedFilters] == null) putSavedFilters(old.savedFilters())
        this[LegacyFiltersImported] = true
    }

    // Keep the old store read-only for downgrade safety. The committed marker
    // prevents subsequent launches, resets, or deletions from importing it again.
    override suspend fun cleanUp() = Unit
}
