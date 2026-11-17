package com.commit451.logneko

import kotlin.test.*

class ExplicitPackageQueryTest {
    private val context = FilterContext(1_000)
    private fun row(pkg: String?, message: String = "fixture message") =
        LogEntry(0, "time", 451, 452, LogLevel.ERROR, "Fixture", message, packageName = pkg)

    @Test fun retiredShortcutFailsClosedWithAnActionableMessage() {
        for (query in listOf("package:mine", "-package:mine", "package:\"mine\"", "PACKAGE:mine", "name:Legacy package:mine | tag:Fixture")) {
            val compiled = LogQuery.compile(query)
            assertTrue(assertNotNull(compiled.error, query).contains("explicit package"), query)
            assertFalse(compiled.matches(row("com.example.mine"), context), query)
        }
    }

    @Test fun packageSuggestionsOnlyContainDeviceValuesAndNeverInventMine() {
        assertFalse(QueryCompletion.suggestions("pa", 2).any { it.label == "package:mine" })
        assertTrue(QueryCompletion.suggestions("package:", 8).isEmpty())
        assertEquals(listOf("package:com.example.app", "package:com.example.debug"),
            QueryCompletion.suggestions("package:", 8, packages = listOf("com.example.app", "com.example.debug")).map { it.label })
        assertEquals(listOf("package:com.example.app"),
            QueryCompletion.suggestions("package:app", 11, packages = listOf("com.example.app", "com.example.debug")).map { it.label })
    }

    @Test fun actualDevicePackageNamedMineUsesAnExplicitExactMatch() {
        for (prefix in listOf("package:", "-package:")) {
            val suggestion = QueryCompletion.suggestions(prefix, prefix.length, packages = listOf("mine")).single()
            val query = suggestion.apply(prefix).first
            assertEquals(prefix.dropLast(1) + "=:mine", query)
            val compiled = LogQuery.compile(query)
            assertNull(compiled.error)
            assertEquals(!prefix.startsWith('-'), compiled.matches(row("mine"), context))
        }
    }

    @Test fun explicitPackagesMatchMetadataWithoutGuessingFromErrorMessages() {
        val query = LogQuery.compile("package=:com.example.app")
        assertNull(query.error)
        assertTrue(query.matches(row("com.example.app"), context))
        assertFalse(query.matches(row("com.example.app.debug"), context))
        assertFalse(query.matches(row("android", "Crash in com.example.app"), context))
        assertFalse(query.matches(row(null, "Crash in com.example.app"), context))
    }

    @Test fun quotedTextExactValuesAndRegexesAreNotTheRetiredShortcut() {
        for (query in listOf("\"package:mine\"", "message:package:mine", "package=:mine", "package~:mine", "package:com.example.mine")) {
            val compiled = LogQuery.compile(query)
            assertNull(compiled.error, query)
            assertTrue(compiled.matches(row(if (query == "package=:mine") "mine" else "com.example.mine", "package:mine"), context), query)
        }
    }
}
