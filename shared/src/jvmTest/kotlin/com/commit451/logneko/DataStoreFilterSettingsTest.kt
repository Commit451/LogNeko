package com.commit451.logneko

import androidx.datastore.core.CorruptionException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.*

class DataStoreFilterSettingsTest {
    @Test fun defaultsAndCompleteQueryTextRoundTripThroughClosedAndReopenedFiles() = withFilterFile { file ->
        withFilterStore(file) { assertEquals(FilterSettingsSnapshot(), it.data.first()) }
        val queries = listOf(
            "package:com.example.app age:30s",
            "package=:com.example.app package=:com.example.app.debug -tag:Choreographer age:30s",
            "(tag:Network | level:ERROR) & package=:com.example.app & age:30s",
            "pid:451 process=:com.example.app:worker is:crash age:30s",
            "  message:\"日本語 🐈\" tag~:\"Network|Database\" line:needle  ",
            "age:30s", "tag:", "package:mine", "x".repeat(9_000), "",
        )
        for (query in queries) {
            val expected = LogFilter(query, LogLevel.WARN, true)
            withFilterStore(file) { it.saveActiveFilter(expected) }
            assertTrue(file.isFile)
            withFilterStore(file) {
                assertEquals(expected, it.activeFilter())
                assertEquals(expected.validation, it.activeFilter().validation)
            }
        }
        for (minimum in LogLevel.entries) for (matchCase in listOf(false, true)) {
            val expected = LogFilter("package:com.example.app age:30s", minimum, matchCase)
            withFilterStore(file) { it.saveActiveFilter(expected) }
            withFilterStore(file) { assertEquals(expected, it.activeFilter()) }
        }
    }

    @Test fun namedPresetsStayIndependentOfTheActiveQueryAndReset() = withFilterFile { file ->
        val preset = SavedLogFilter("Recent", LogFilter("name:Recent package:com.example.app age:30s", matchCase = true))
        withFilterStore(file) {
            it.saveFilters(listOf(preset))
            it.saveActiveFilter(preset.filter)
            it.saveActiveFilter(LogFilter("package:com.other age:10s"))
            assertEquals(listOf(preset), it.savedFilters())
            it.saveActiveFilter(LogFilter())
        }
        withFilterStore(file) {
            assertEquals(LogFilter(), it.activeFilter())
            assertEquals(listOf(preset), it.savedFilters())
            it.saveActiveFilter(preset.filter)
            it.saveFilters(emptyList())
        }
        withFilterStore(file) {
            assertEquals(preset.filter, it.activeFilter())
            assertTrue(it.savedFilters().isEmpty())
        }
    }

    @Test fun dataFlowObservesCommittedWritesWithoutASecondMutablePreferenceCache() = withFilterFile { file ->
        withFilterStore(file) { settings ->
            coroutineScope {
                val observed = mutableListOf<FilterSettingsSnapshot>()
                val subscription = launch(start = CoroutineStart.UNDISPATCHED) { settings.data.take(2).collect { observed += it } }
                while (observed.isEmpty()) yield()
                val next = LogFilter("package:com.example.app age:30s", matchCase = true)
                settings.saveActiveFilter(next)
                withTimeout(5_000) { subscription.join() }
                assertEquals(listOf(FilterSettingsSnapshot(), FilterSettingsSnapshot(activeFilter = next)), observed)
            }
        }
    }

    @Test fun legacyMigrationPreservesFiltersAndDoesNotResurrectThemAfterResetOrDelete() = withFilterFile { file ->
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try {
            val legacy = DesktopFilterSettings(node)
            val active = LogFilter("package:com.example.app age:30s", LogLevel.WARN, true)
            val preset = SavedLogFilter("Recent", LogFilter("name:Recent package=:com.example.app age:30s", matchCase = true))
            legacy.saveActiveFilter(active)
            legacy.saveFilters(listOf(preset))
            node.put("adbPath", "/synthetic/adb")
            node.node("columns").putBoolean("time", false)
            node.node("view").putBoolean("softWrap", true)
            withFilterStore(file, node) {
                assertEquals(FilterSettingsSnapshot(active, listOf(preset)), it.data.first())
                it.saveActiveFilter(LogFilter())
                it.saveFilters(emptyList())
            }
            // Source is intentionally read-only for downgrade safety.
            assertEquals(active, legacy.activeFilter())
            assertEquals(listOf(preset), legacy.savedFilters())
            withFilterStore(file, node) { assertEquals(FilterSettingsSnapshot(), it.data.first()) }
            assertEquals("/synthetic/adb", node.get("adbPath", ""))
            assertFalse(node.node("columns").getBoolean("time", true))
            assertTrue(node.node("view").getBoolean("softWrap", false))
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun existingDataStoreValuesWinOverLegacyEvenBeforeTheMigrationMarkerExists() = withFilterFile { file ->
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try {
            DesktopFilterSettings(node).saveActiveFilter(LogFilter("package:old.app age:30s"))
            DesktopFilterSettings(node).saveFilters(listOf(SavedLogFilter("Old", LogFilter("name:Old tag:Old"))))
            withFilterStore(file) { it.saveActiveFilter(LogFilter()); it.saveFilters(emptyList()) }
            withFilterStore(file, node) { assertEquals(FilterSettingsSnapshot(), it.data.first()) }
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun legacyRestrictionsAndRepairableQueriesSurviveMigrationAndUnrelatedSaves() = withFilterFile { file ->
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try {
            val legacy = DesktopFilterSettings(node)
            legacy.saveFilters(listOf(SavedLogFilter("Legacy", LogFilter("name:Legacy", LogLevel.WARN, true))))
            val child = node.node("savedFilters").node(node.node("savedFilters").childrenNames().single())
            child.put("query", "name:Legacy package:mine")
            child.put("tag", "Network"); child.put("pid", "451"); child.flush()
            val expected = SavedLogFilter("Legacy", LogFilter("(name:Legacy package:mine) & tag:Network & pid:451 & level:WARN", matchCase = true))
            withFilterStore(file, node) {
                assertEquals(listOf(expected), it.savedFilters())
                assertEquals(REMOVED_PACKAGE_ALIAS_MESSAGE, it.savedFilters().single().filter.validation)
                val other = SavedLogFilter("Other", LogFilter("name:Other age:30s"))
                it.saveFilters(listOf(expected, other))
            }
            withFilterStore(file, node) {
                assertEquals(expected, it.savedFilters().first())
                val repaired = SavedLogFilter("Legacy", LogFilter("name:Legacy package:com.example.app age:30s"))
                it.saveFilters(listOf(repaired))
                assertEquals(listOf(repaired), it.savedFilters())
                assertFailsWith<IllegalArgumentException> {
                    it.saveFilters(listOf(SavedLogFilter("New", LogFilter("name:New package:mine"))))
                }
                assertEquals(listOf(repaired), it.savedFilters())
            }
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun corruptStorageFailsInsteadOfSilentlyDiscardingTheUsersFilters() = withFilterFile { file ->
        val corrupt = byteArrayOf(0, 1, 2, 3, 4)
        file.writeBytes(corrupt)
        withFilterStore(file) {
            assertFailsWith<CorruptionException> { it.data.first() }
        }
        assertContentEquals(corrupt, file.readBytes())
    }

    @Test fun desktopPathsUseApplicationStorageAndIgnoreRelativeEnvironmentPaths() {
        val home = File("synthetic-home").absoluteFile
        val custom = home.resolve("custom-settings")
        assertEquals(home.resolve("Library/Application Support/LogNeko/filters.preferences_pb"), desktopFilterFile(home, "Mac OS X", emptyMap()))
        assertEquals(home.resolve("AppData/Roaming/LogNeko/filters.preferences_pb"), desktopFilterFile(home, "Windows 11", emptyMap()))
        assertEquals(custom.resolve("LogNeko/filters.preferences_pb"), desktopFilterFile(home, "Windows 11", mapOf("APPDATA" to custom.path)))
        assertEquals(home.resolve(".config/logneko/filters.preferences_pb"), desktopFilterFile(home, "Linux", mapOf("XDG_CONFIG_HOME" to "relative")))
        assertEquals(custom.resolve("logneko/filters.preferences_pb"), desktopFilterFile(home, "Linux", mapOf("XDG_CONFIG_HOME" to custom.path)))
    }
}
