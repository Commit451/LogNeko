package com.commit451.logneko

import kotlin.test.*

class LogQueryTest {
    private val now = 1_000_000L
    private val context = FilterContext(now)
    private fun row(tag: String = "Network", message: String = "request finished", level: LogLevel = LogLevel.INFO,
                    pkg: String? = "com.example.app", process: String? = "com.example.app:worker", time: Long? = now - 1000) =
        LogEntry(1, "11-16 12:34:56.789", 451, 452, level, tag, message, time, 10123, pkg, process)
    private fun matches(query: String, entry: LogEntry = row(), ctx: FilterContext = context, matchCase: Boolean = false): Boolean {
        val compiled = LogQuery.compile(query, matchCase)
        assertNull(compiled.error, query)
        return compiled.matches(entry, ctx)
    }

    @Test fun everyScreenshotCompletionIsPresent() {
        assertEquals(listOf("age:", "is:", "level:", "line:", "message:", "name:", "package:", "pid:", "process:", "tag:"), QueryCompletion.suggestions("", 0).map { it.label })
    }
    @Test fun eachTextFieldUsesItsOwnValue() {
        assertTrue(matches("package:example")); assertFalse(matches("package:Network"))
        assertTrue(matches("process:worker")); assertFalse(matches("process:Network"))
        assertTrue(matches("tag:network")); assertFalse(matches("tag:request"))
        assertTrue(matches("message:finished")); assertFalse(matches("message:example"))
        assertTrue(matches("line:451")); assertTrue(matches("line:worker")); assertTrue(matches("line:example"))
    }
    @Test fun pidMatchesOnlyTheExactNumericProcessId() {
        assertTrue(matches("pid:451"))
        assertTrue(matches("pid:00451"))
        assertTrue(matches("pid=:451"))
        assertTrue(matches("PID:451", matchCase = true))
        assertFalse(matches("pid:45"))
        assertFalse(matches("pid:452")) // TID is not PID.
        assertFalse(matches("pid:451", row().copy(pid = 1451, message = "pid:451")))
        assertFalse(matches("pid:451", row().copy(pid = null, message = "451")))
        assertTrue(matches("pid:0", row().copy(pid = 0)))
        assertTrue(matches("pid:2147483647", row().copy(pid = Int.MAX_VALUE)))
    }
    @Test fun pidCombinesWithTagsAlternativesAndExclusions() {
        assertTrue(matches("tag:Network pid:451"))
        assertFalse(matches("tag:Other pid:451"))
        assertTrue(matches("pid:123 tag:Network pid:451"))
        assertFalse(matches("pid:123 tag:Other pid:451"))
        assertTrue(matches("-pid:123 -pid:456"))
        assertFalse(matches("-pid:451"))
        assertFalse(matches("-pid=:451"))
        assertFalse(matches("pid:451 -pid:451"))
        assertTrue(matches("(pid:123 | pid:451) & tag:Network"))
        assertFalse(matches("pid:123 & pid:451"))
    }
    @Test fun invalidPidsReportErrorsInsteadOfBecomingPlainText() {
        for (query in listOf("pid:", "pid:abc", "pid:-1", "pid:+1", "pid:1.5", "pid:2147483648", "pid:99999999999999999999", "pid:\"\"", "pid~:45.*")) {
            val compiled = LogQuery.compile(query)
            assertNotNull(compiled.error, query)
            assertFalse(compiled.matches(row(message = query), context), query)
        }
    }
    @Test fun pidCompletionSupportsExactMatchingAndExclusionButNotRegex() {
        assertEquals(listOf("pid:"), QueryCompletion.suggestions("pi", 2).map { it.label })
        assertEquals(listOf("-pid:"), QueryCompletion.suggestions("-pi", 3).map { it.label })
        assertEquals(listOf("pid=:"), QueryCompletion.suggestions("pid=", 4).map { it.label })
        assertTrue(QueryCompletion.suggestions("pid~", 4).isEmpty())
        val query = "tag:Network pi level:ERROR"
        val suggestion = QueryCompletion.suggestions(query, "tag:Network pi".length).single()
        assertEquals("tag:Network pid: level:ERROR", suggestion.apply(query).first)
    }
    @Test fun repeatedPositiveKeysUseOrAcrossTheImplicitGroup() {
        assertTrue(matches("tag:Database package:example tag:Network"))
        assertFalse(matches("tag:Database tag:Network package:other"))
        assertTrue(matches("message:first message:finished"))
        assertTrue(matches("level:ERROR level:INFO"))
    }
    @Test fun negatedTermsAreAndedNotOred() {
        assertTrue(matches("tag:Network -tag:Database -tag:Noise"))
        assertFalse(matches("-tag:Network -tag:Database"))
        assertFalse(matches("package:example -package:app"))
    }
    @Test fun plainAdjacentWordsStayAPhrase() {
        assertTrue(matches("request finished"))
        assertFalse(matches("finished request"))
        assertTrue(matches("request finished tag:Other | tag:Network"))
        assertFalse(matches("request missing tag:Other | tag:Network"))
    }
    @Test fun explicitOperatorsAndParenthesesHaveCorrectPrecedence() {
        assertTrue(matches("tag:Network | level:ERROR & package:other"))
        assertFalse(matches("(tag:Network | level:ERROR) & package:other"))
        assertTrue(matches("(tag:Database | tag:Network) & package=:com.example.app"))
        assertFalse(matches("tag:Database & tag:Network"))
    }
    @Test fun quotedValuesAndEscapedQuotesWork() {
        assertTrue(matches("message:\"request finished\""))
        assertTrue(matches("message:'request finished'"))
        assertTrue(matches("message:request\\ finished"))
        assertTrue(matches("message:\"say \\\"hello\\\"\"", row(message = "say \"hello\" now")))
    }
    @Test fun exactAndRegexModifiersWorkIncludingNegation() {
        assertTrue(matches("tag=:Network")); assertFalse(matches("tag=:Net"))
        assertTrue(matches("tag=:\"\"", row(tag = "")))
        assertTrue(matches("tag~:Net.*")); assertTrue(matches("tag~:Database|Network"))
        assertTrue(matches("message~:\"request (finished|failed)\""))
        assertFalse(matches("-process~:.*worker"))
        assertTrue(matches("-package=:com.example"))
    }
    @Test fun matchCaseIsAppliedToStringsAndRegex() {
        assertTrue(matches("tag:network")); assertFalse(matches("tag:network", matchCase = true))
        assertTrue(matches("tag~:network")); assertFalse(matches("tag~:network", matchCase = true))
    }
    @Test fun minimumLevelsAndExactIsLevelsDiffer() {
        assertTrue(matches("level:warn", row(level = LogLevel.ERROR)))
        assertFalse(matches("is:warn", row(level = LogLevel.ERROR)))
        assertTrue(matches("is:error", row(level = LogLevel.ERROR)))
        assertTrue(matches("level:ASSERT", row(level = LogLevel.FATAL)))
        assertFalse(matches("level:ERROR", row(level = LogLevel.UNKNOWN)))
    }
    @Test fun ageSupportsAllUnitsAndHostTimeBoundaries() {
        for ((query, age) in listOf("age:1s" to 1000L, "age:1m" to 60_000L, "age:1h" to 3_600_000L, "age:1d" to 86_400_000L)) {
            assertTrue(matches(query, row(time = now - age)))
            assertFalse(matches(query, row(time = now - age - 1)))
        }
        assertTrue(matches("age: 5m")); assertFalse(matches("age:1s", row(time = null)))
        assertTrue(matches("age:0s", row(time = now + 1000))) // Same host-clock comparison as Studio.
        assertTrue(matches("age:1s age:1m", row(time = now - 10_000)))
    }
    @Test fun explicitPackageListsUseOrAndCanBeExcluded() {
        assertTrue(matches("package=:com.example.app package=:com.example.app.debug"))
        assertTrue(matches("package=:com.example.app package=:com.example.app.debug", row(pkg = "com.example.app.debug")))
        assertFalse(matches("package=:com.example.app", row(pkg = "com.example.app.debug")))
        assertFalse(matches("-package=:com.example.app"))
        assertTrue(matches("-package=:com.example.app", row(pkg = "com.example.app.debug")))
    }
    @Test fun crashAndStacktraceFiltersUseCompleteMessages() {
        val crash = row(tag = "AndroidRuntime", level = LogLevel.ERROR, message = "FATAL EXCEPTION: main\nProcess: com.example.app\njava.lang.IllegalStateException: test\n    at sample.Main.run(Main.kt:12)\n")
        assertTrue(matches("is:crash", crash)); assertTrue(matches("is:stacktrace", crash))
        assertTrue(matches("is:crash", row(tag = "libc", level = LogLevel.FATAL, message = "Fatal signal 11")))
        assertFalse(matches("is:crash", row(tag = "AndroidRuntime", level = LogLevel.ERROR, message = "ordinary error")))
        assertTrue(matches("is:stacktrace", row(message = "trace\n at sample.Main.run(Main.kt:12)\n")))
        assertTrue(matches("is:crash is:stacktrace", crash))
        assertTrue(matches("is:firebase", row(tag = "FirebaseDatabase")))
    }
    @Test fun lastNameWinsAndNamesDoNotFilterRows() {
        val query = LogQuery.compile("name:first name:\"My useful filter\" tag:Network")
        assertEquals("My useful filter", query.name); assertTrue(query.matches(row(), context))
        assertTrue(matches("name:Everything", row(pkg = null, message = "unrelated")))
    }
    @Test fun invalidAndIncompleteQueriesHaveActionableErrors() {
        for (query in listOf("age:", "age:1w", "age:99999999999999999999d", "level:banana", "is:unknown", "tag~:[", "tag:\"unfinished", "(tag:x", "tag:x &", "()", "-age:1m", "level~:ERROR")) {
            assertNotNull(LogQuery.compile(query).error, query)
        }
    }
    @Test fun literalPunctuationIsNotAccidentallyAKey() {
        assertTrue(matches("https://example.test", row(message = "https://example.test")))
        assertTrue(matches("custom:thing", row(message = "custom:thing")))
    }
    @Test fun completionReplacesOnlyTheCaretTerm() {
        val text = "tag:Net level:ERROR"
        val suggestion = QueryCompletion.suggestions(text, "tag:Net".length, tags = listOf("Network")).single()
        val (result, caret) = suggestion.apply(text)
        assertEquals("tag:Network level:ERROR", result)
        assertEquals(result.indexOf(" level:"), caret)
    }
    @Test fun completionQuotesValuesAndSuggestsKnownPackagesProcessesAndTypes() {
        val tag = QueryCompletion.suggestions("tag:With", 8, tags = listOf("With spaces")).single()
        assertEquals("tag:\"With spaces\"", tag.apply("tag:With").first)
        assertTrue(QueryCompletion.suggestions("package:", 8, packages = listOf("com.example.app")).any { it.label == "package:com.example.app" })
        assertTrue(QueryCompletion.suggestions("process:work", 12, processes = listOf("com.example.app:worker")).isNotEmpty())
        assertTrue(QueryCompletion.suggestions("is:", 3).any { it.label == "is:crash" })
        assertEquals(listOf("age:10s", "age:10m", "age:10h", "age:10d"), QueryCompletion.suggestions("age:10", 6).map { it.label })
    }
}
