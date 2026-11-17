package com.commit451.logneko

import java.util.UUID
import java.util.prefs.Preferences
import org.junit.Test
import kotlin.test.*

class DesktopColumnSettingsTest {
    private fun withPreferences(test: (Preferences) -> Unit) {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try { test(node) }
        finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun freshOrInvalidPreferencesUseEachColumnsDefault() = withPreferences { node ->
        val settings = DesktopColumnSettings(node)
        assertEquals(LogColumn.defaults, settings.visibleColumns())
        assertTrue(settings.includeDateInTime())
        assertTrue(node.node("columns").keys().isEmpty(), "Reading defaults should not save them")
        node.node("columns").put("pidTid", "invalid")
        node.node("columns").put("time", "invalid")
        node.node("columns").put("includeDateInTime", "invalid")
        assertEquals(LogColumn.defaults, settings.visibleColumns())
        assertTrue(settings.includeDateInTime())
    }

    @Test fun everyChoiceSurvivesRecreatingTheSettingsStore() = withPreferences { node ->
        val settings = DesktopColumnSettings(node)
        val all = LogColumn.entries.toSet()
        val combinations = listOf(emptySet(), all, LogColumn.defaults) + LogColumn.entries.flatMap { listOf(setOf(it), all - it) }
        combinations.forEach { visible ->
            settings.saveVisibleColumns(visible)
            val restored = DesktopColumnSettings(Preferences.userRoot().node(node.absolutePath()))
            assertEquals(visible, restored.visibleColumns())
        }
    }

    @Test fun missingKeysUseDefaultsWithoutResettingExistingChoices() = withPreferences { node ->
        node.node("columns").putBoolean("time", false)
        node.node("columns").putBoolean("pidTid", true)
        assertEquals(LogColumn.defaults - LogColumn.TIME + LogColumn.PID_TID, DesktopColumnSettings(node).visibleColumns())
    }

    @Test fun timeFormatPersistsIndependentlyOfColumnVisibility() = withPreferences { node ->
        val settings = DesktopColumnSettings(node)
        settings.saveVisibleColumns(setOf(LogColumn.MESSAGE))
        listOf(false, true).forEach { includeDate ->
            settings.saveIncludeDateInTime(includeDate)
            val restored = DesktopColumnSettings(Preferences.userRoot().node(node.absolutePath()))
            assertEquals(includeDate, restored.includeDateInTime())
            assertEquals(setOf(LogColumn.MESSAGE), restored.visibleColumns())
        }
        settings.saveIncludeDateInTime(false)
        settings.saveVisibleColumns(LogColumn.defaults)
        assertFalse(DesktopColumnSettings(node).includeDateInTime())
    }

    @Test fun columnWritesPreserveAdbPackagesAndSavedFilters() = withPreferences { node ->
        node.put("adbPath", "/synthetic-fixture/adb")
        val filters = DesktopFilterSettings(node)
        val query = SavedLogFilter("Synthetic filter", LogFilter(search = "name:\"Synthetic filter\" tag:Synthetic"))
        filters.saveMyPackages(setOf("com.example.synthetic"))
        filters.saveFilters(listOf(query))
        DesktopColumnSettings(node).saveVisibleColumns(setOf(LogColumn.MESSAGE))
        DesktopColumnSettings(node).saveIncludeDateInTime(false)
        assertEquals("/synthetic-fixture/adb", node.get("adbPath", ""))
        assertEquals(setOf("com.example.synthetic"), filters.myPackages())
        assertEquals(listOf(query), filters.savedFilters())
        assertEquals(setOf(LogColumn.MESSAGE), DesktopColumnSettings(node).visibleColumns())
    }
}
