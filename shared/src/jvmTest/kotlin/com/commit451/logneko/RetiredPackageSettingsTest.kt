package com.commit451.logneko

import java.util.UUID
import java.util.prefs.Preferences
import org.junit.Test
import kotlin.test.*

class RetiredPackageSettingsTest {
    private fun withSettings(test: (Preferences, DesktopFilterSettings) -> Unit) {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try { test(node, DesktopFilterSettings(node)) }
        finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    private fun seed(node: Preferences, query: String): Preferences {
        DesktopFilterSettings(node).saveFilters(listOf(SavedLogFilter("Legacy", LogFilter("name:Legacy", LogLevel.WARN, true))))
        return node.node("savedFilters").node(node.node("savedFilters").childrenNames().single()).apply {
            put("query", query); flush()
        }
    }

    @Test fun retiredQueriesRemainEditableWithTheirTextAndOptionsPreservedInQuery() = withSettings { node, settings ->
        for (query in listOf(
            "name:Legacy package:mine",
            "-package:mine name:Legacy",
            "name:Old PACKAGE:'mine' name:Legacy -package:\"mine\"",
            "name:Legacy (package:mine | package:com.other) tag:Network",
        )) {
            val child = seed(node, query)
            val saved = settings.savedFilters().single()
            assertEquals("Legacy", saved.name)
            assertEquals("($query) & level:WARN", saved.filter.search)
            assertEquals(LogLevel.VERBOSE, saved.filter.minimum)
            assertTrue(saved.filter.matchCase)
            assertEquals(REMOVED_PACKAGE_ALIAS_MESSAGE, saved.filter.validation)
            assertEquals(query, child.get("query", ""))
            settings.saveFilters(listOf(saved))
            assertEquals(query, child.get("query", ""))
            settings.saveFilters(emptyList())
        }
    }

    @Test fun unresolvedQueriesSurviveUnrelatedSavesAndCanBeRepairedOrDeleted() = withSettings { node, settings ->
        val raw = "name:Legacy package:mine"
        val child = seed(node, raw)
        child.put("tag", "Network"); child.put("pid", "451"); child.flush()
        node.put("myPackages", "com.example.app")
        node.put("adbPath", "keep-this-path")
        val legacy = settings.savedFilters().single()
        assertEquals("($raw) & tag:Network & pid:451 & level:WARN", legacy.filter.search)
        assertEquals(REMOVED_PACKAGE_ALIAS_MESSAGE, legacy.filter.validation)
        val other = SavedLogFilter("Other", LogFilter("name:Other package=:com.other"))
        settings.saveFilters(listOf(legacy, other))
        assertEquals(listOf(legacy, other), DesktopFilterSettings(Preferences.userRoot().node(node.absolutePath())).savedFilters())
        assertEquals(raw, child.get("query", ""))
        assertEquals("Network", child.get("tag", "")); assertEquals("451", child.get("pid", ""))
        settings.saveFilters(listOf(legacy))
        assertEquals(listOf(legacy), settings.savedFilters())
        val repaired = legacy.copy(filter = legacy.filter.copy(search = "name:Legacy package=:com.example.app tag:Network pid:451"))
        settings.saveFilters(listOf(repaired))
        assertEquals(listOf(repaired), settings.savedFilters())
        assertNull(child.get("tag", null)); assertNull(child.get("pid", null))
        assertEquals("keep-this-path", node.get("adbPath", ""))
        assertEquals("com.example.app", node.get("myPackages", "")) // Old data is inert, not silently rewritten.
        seed(node, raw)
        settings.saveFilters(emptyList())
        assertTrue(settings.savedFilters().isEmpty())
        assertTrue(node.node("savedFilters").childrenNames().isEmpty())
    }

    @Test fun literalMentionsAreNotRewrittenOrMarkedInvalid() = withSettings { node, settings ->
        for (query in listOf(
            "name:Legacy message:package:mine",
            "name:Legacy \"package:mine\"",
            "name:Legacy package=:mine",
            "name:Legacy package~:mine",
        )) {
            seed(node, query)
            val saved = settings.savedFilters().single()
            assertEquals("($query) & level:WARN", saved.filter.search)
            assertNull(saved.filter.validation)
            settings.saveFilters(listOf(saved))
            assertEquals(listOf(saved), settings.savedFilters())
        }
    }

    @Test fun legacyCompatibilityDoesNotBypassOtherValidationOrAcceptNewInvalidSaves() = withSettings { node, settings ->
        for (query in listOf("name:Legacy package:mine age:nope", "name:Legacy package:mine (", "name:Different package:mine")) {
            seed(node, query)
            assertTrue(settings.savedFilters().isEmpty(), query)
        }
        assertFailsWith<IllegalArgumentException> {
            settings.saveFilters(listOf(SavedLogFilter("New", LogFilter("name:New package:mine"))))
        }
    }
}
