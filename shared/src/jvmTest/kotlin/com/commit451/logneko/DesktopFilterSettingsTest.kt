package com.commit451.logneko

import java.util.UUID
import java.util.prefs.Preferences
import org.junit.Test
import kotlin.test.*

class DesktopFilterSettingsTest {
    private fun withSettings(test: (Preferences, DesktopFilterSettings) -> Unit) {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try { test(node, DesktopFilterSettings(node)) }
        finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    private fun seedLegacy(node: Preferences, query: String, tag: String, pid: String, matchCase: Boolean = false): LogFilter {
        val original = LogFilter(query, minimum = LogLevel.WARN, matchCase = matchCase)
        DesktopFilterSettings(node).saveFilters(listOf(SavedLogFilter(assertNotNull(original.compiled.name), original)))
        node.node("savedFilters").node(node.node("savedFilters").childrenNames().single()).apply {
            put("tag", tag); put("pid", pid); flush()
        }
        return original
    }

    private fun row(tag: String = "Network", pid: Int? = 451, message: String = "request failed", level: LogLevel = LogLevel.ERROR) =
        LogEntry(0, "time", pid, 452, level, tag, message)

    @Test fun legacyControlsBecomeVisibleQueryTermsWithoutBroadeningOrConditions() = withSettings { node, settings ->
        val query = "name:\"Legacy errors\" tag:Network message:failed tag:Database | message:fatal"
        val original = seedLegacy(node, query, " Network ", "00451", matchCase = true)
        val saved = settings.savedFilters().single()
        assertEquals("Legacy errors", saved.name)
        assertEquals("($query) & tag:Network & pid:451 & level:WARN", saved.filter.search)
        assertEquals(LogLevel.VERBOSE, saved.filter.minimum)
        assertTrue(saved.filter.matchCase)
        for (tag in listOf("Network", "NetworkWorker", "Database", "network", "Other")) {
            for (pid in listOf(451, 1451, 452, null)) {
                for (message in listOf("request failed", "fatal", "other")) {
                    for (level in listOf(LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR)) {
                        val entry = row(tag, pid, message, level)
                        val expected = original.matches(entry) && tag.contains("Network") && pid == 451
                        assertEquals(expected, saved.filter.matches(entry), "$tag / $pid / $message / $level")
                    }
                }
            }
        }
        // Reading is non-destructive; saving removes the old hidden controls.
        assertEquals("00451", node.node("savedFilters").node(node.node("savedFilters").childrenNames().single()).get("pid", ""))
        settings.saveFilters(listOf(saved))
        val persisted = node.node("savedFilters").node(node.node("savedFilters").childrenNames().single())
        assertNull(persisted.get("tag", null)); assertNull(persisted.get("pid", null))
        assertEquals(saved.filter.search, persisted.get("query", ""))
        val reopened = DesktopFilterSettings(Preferences.userRoot().node(node.absolutePath()))
        assertEquals(listOf(saved), reopened.savedFilters())
        reopened.saveFilters(reopened.savedFilters())
        assertEquals(listOf(saved), reopened.savedFilters()) // No duplicate constraints on repeat migration.
    }

    @Test fun legacyTagValuesStayLiteralIncludingQuotesSlashesAndOperators() = withSettings { node, settings ->
        val tag = "Net \"quoted\" \\ path | tag:Other (日本語)"
        seedLegacy(node, "name:Escaped", "  $tag  ", "451")
        val filter = settings.savedFilters().single().filter
        assertNull(filter.validation)
        assertTrue(filter.matches(row(tag)))
        assertTrue(filter.matches(row(tag.lowercase())))
        assertFalse(filter.matches(row("Other")))
        assertFalse(filter.matches(row(tag, 999)))
    }

    @Test fun tagOnlyPidOnlyAndEmptyLegacyFieldsKeepTheirMeaning() = withSettings { node, settings ->
        for ((tag, pid, suffix) in listOf(
            Triple("Network", "", " & tag:Network"),
            Triple("", "+451", " & pid:451"),
            Triple("", "0", " & pid:0"),
        )) {
            seedLegacy(node, "name:Legacy", tag, pid)
            assertEquals("(name:Legacy)$suffix & level:WARN", settings.savedFilters().single().filter.search)
        }
        seedLegacy(node, "name:Legacy", "  ", "  ")
        assertEquals("(name:Legacy) & level:WARN", settings.savedFilters().single().filter.search)
    }

    @Test fun overBudgetMigrationRemainsRecoverableAcrossOtherSavesAndDeletion() = withSettings { node, settings ->
        val query = "name:Legacy " + "x".repeat(4096 - "name:Legacy ".length)
        seedLegacy(node, query, "Network", "451")
        val migrated = settings.savedFilters().single()
        assertEquals("Legacy", migrated.name)
        assertNotNull(migrated.filter.validation)
        assertEquals("($query) & tag:Network & pid:451 & level:WARN", migrated.filter.search)
        assertFalse(migrated.filter.matches(row()))
        val other = SavedLogFilter("Other", LogFilter("name:Other pid:999"))
        settings.saveFilters(listOf(migrated, other))
        assertEquals(listOf(migrated, other), settings.savedFilters())
        settings.saveFilters(listOf(migrated))
        assertEquals(listOf(migrated), settings.savedFilters())
        val repaired = migrated.copy(filter = migrated.filter.copy(search = "name:Legacy tag:Network pid:451"))
        settings.saveFilters(listOf(repaired))
        assertEquals(listOf(repaired), settings.savedFilters())
        settings.saveFilters(emptyList())
        assertTrue(settings.savedFilters().isEmpty())
    }

    @Test fun migrationDoesNotDiscardQueriesAtTheNestingLimit() = withSettings { node, settings ->
        val query = "name:Legacy " + "(".repeat(32) + "tag:Network" + ")".repeat(32)
        seedLegacy(node, query, "Network", "451")
        val migrated = settings.savedFilters().single()
        assertNotNull(migrated.filter.validation)
        assertEquals("($query) & tag:Network & pid:451 & level:WARN", migrated.filter.search)
        settings.saveFilters(listOf(migrated))
        assertEquals(listOf(migrated), settings.savedFilters())
        settings.saveFilters(emptyList())
        assertTrue(settings.savedFilters().isEmpty())
    }

    @Test fun minimumOnlyMigrationPreservesEverySeverityAndBooleanCombination() = withSettings { node, settings ->
        for (minimum in LogLevel.entries) {
            val original = LogFilter("name:Legacy (level:DEBUG message:failed | level:ERROR tag:Database)", minimum, true)
            settings.saveFilters(listOf(SavedLogFilter("Legacy", original)))
            val migrated = settings.savedFilters().single()
            assertEquals(LogLevel.VERBOSE, migrated.filter.minimum)
            assertTrue(migrated.filter.matchCase)
            assertNull(migrated.filter.validation)
            val hasMinimum = minimum != LogLevel.VERBOSE && minimum != LogLevel.UNKNOWN
            assertEquals(if (hasMinimum) "(${original.search}) & level:${minimum.name}" else original.search, migrated.filter.search)
            for (level in LogLevel.entries) for (tag in listOf("Network", "Database")) for (message in listOf("failed", "other")) {
                val entry = row(tag = tag, level = level, message = message)
                assertEquals(original.matches(entry), migrated.filter.matches(entry), "$minimum / $level / $tag / $message")
            }
            settings.saveFilters(listOf(migrated))
            assertEquals(listOf(migrated), settings.savedFilters())
        }
    }

    @Test fun minimumOnlyOverBudgetMigrationRetainsOriginalDataUntilExplicitRepair() = withSettings { node, settings ->
        val query = "name:Legacy " + "x".repeat(4096 - "name:Legacy ".length)
        seedLegacy(node, query, "", "")
        val migrated = settings.savedFilters().single()
        assertEquals("($query) & level:WARN", migrated.filter.search)
        assertNotNull(migrated.filter.validation)
        val other = SavedLogFilter("Other", LogFilter("name:Other level:INFO"))
        settings.saveFilters(listOf(migrated, other))
        assertEquals(listOf(migrated, other), settings.savedFilters())
        val repaired = migrated.copy(filter = LogFilter("name:Legacy level:WARN"))
        settings.saveFilters(listOf(repaired))
        assertEquals(listOf(repaired), settings.savedFilters())
    }

    @Test fun invalidLegacyPidsNeverTurnIntoUnrestrictedQueries() = withSettings { node, settings ->
        for (pid in listOf("abc", "-1", "2147483648")) {
            seedLegacy(node, "name:Legacy", "Network", pid)
            assertTrue(settings.savedFilters().isEmpty(), pid)
        }
    }
}
