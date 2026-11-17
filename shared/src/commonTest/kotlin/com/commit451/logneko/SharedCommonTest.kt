package com.commit451.logneko

import kotlin.test.*

class LogModelsTest {
    private fun entry(id: Long = 1, message: String = "Request finished", tag: String = "HttpClient", level: LogLevel = LogLevel.INFO, pid: Int = 451) =
        LogEntry(id, "11-16 12:34:56.789", pid, 452, level, tag, message)

    @Test fun parsesThreadtimeWithPaddedTagAndColon() {
        val row = assertNotNull(LogParser.parse("11-16 12:34:56.789   451   452 I HttpClient  : status: 200", 9))
        assertEquals(9, row.id); assertEquals(451, row.pid); assertEquals(452, row.tid)
        assertEquals("HttpClient", row.tag); assertEquals("status: 200", row.message); assertEquals(LogLevel.INFO, row.level)
    }
    @Test fun fatalAssertAndEmptyMessageArePreserved() {
        assertEquals(LogLevel.FATAL, LogParser.parse("11-16 12:34:56.789 1 2 A libc : ", 1)?.level)
        assertEquals("", LogParser.parse("11-16 12:34:56.789 1 2 E tag: ", 1)?.message)
    }
    @Test fun skipsOnlyBoundariesAndBlankLines() {
        assertNull(LogParser.parse("--------- beginning of main", 1)); assertNull(LogParser.parse("  ", 1))
        assertEquals("    at example.Source(Source.kt:2)", LogParser.parse("    at example.Source(Source.kt:2)", 1)?.message)
    }
    @Test fun preservesUnknownLinesAndUnicode() {
        val row = assertNotNull(LogParser.parse("日本語 🐈 unstructured diagnostic", 2))
        assertEquals(LogLevel.UNKNOWN, row.level); assertTrue(LogFilter().matches(row))
        assertFalse(LogFilter(minimum = LogLevel.INFO).matches(row))
    }
    @Test fun capsOversizedMessages() { assertEquals(16_384, LogParser.parse("x".repeat(40_000), 1)?.message?.length) }
    @Test fun searchIsCaseInsensitiveLiteralAcrossMetadata() {
        assertTrue(LogFilter(search = "request FINISHED").matches(entry()))
        assertTrue(LogFilter(search = "451").matches(entry()))
        assertTrue(LogFilter(search = "httpclient").matches(entry()))
        assertFalse(LogFilter(search = ".*").matches(entry()))
    }
    @Test fun filtersCombineWithAnd() {
        val filter = LogFilter(search = "finished tag:http pid:451", minimum = LogLevel.INFO)
        assertTrue(filter.matches(entry()))
        assertFalse(filter.matches(entry(pid = 999)))
        assertFalse(filter.matches(entry(level = LogLevel.DEBUG)))
        assertFalse(filter.matches(entry(tag = "Database")))
        assertFalse(filter.matches(entry(message = "Starting")))
    }
    @Test fun levelThresholdIncludesMoreSevere() {
        assertTrue(LogFilter(minimum = LogLevel.WARN).matches(entry(level = LogLevel.ERROR)))
        assertFalse(LogFilter(minimum = LogLevel.WARN).matches(entry(level = LogLevel.INFO)))
    }
    @Test fun invalidPidIsExplicitAndCannotMatch() {
        for (pid in listOf("abc", "-1", "99999999999999999999")) {
            assertNotNull(LogFilter(search = "pid:$pid").validation)
            assertFalse(LogFilter(search = "pid:$pid").matches(entry()))
        }
        assertNull(LogFilter(search = "pid:0").validation)
    }
    @Test fun blankFiltersAreInactive() { assertFalse(LogFilter(search = " ").active); assertTrue(LogFilter(minimum = LogLevel.ERROR).active) }
    @Test fun rowBufferRotatesOldestAndClearResetsCounts() {
        val buffer = LogBuffer(maxEntries = 2)
        repeat(3) { buffer.add(entry(id = it.toLong())) }
        assertEquals(listOf(1L, 2L), buffer.snapshot().map { it.id }); assertEquals(1, buffer.evicted)
        buffer.clear(); assertEquals(0, buffer.size); assertEquals(0, buffer.evicted)
    }
    @Test fun characterBudgetAlsoBoundsMemory() {
        val buffer = LogBuffer(maxEntries = 100, maxCharacters = 45)
        buffer.add(entry(1, "hello")); buffer.add(entry(2, "world"))
        assertEquals(1, buffer.size); assertEquals(2, buffer.snapshot().single().id)
    }
    @Test fun snapshotDoesNotChangeWithBuffer() {
        val buffer = LogBuffer(); buffer.add(entry()); val snapshot = buffer.snapshot(); buffer.clear()
        assertEquals(1, snapshot.size)
    }
    @Test fun deviceParserHandlesStatusesAndDaemonNoise() {
        val devices = DeviceParser.parse("""
            * daemon started successfully
            List of devices attached
            emulator-5554 device product:sdk model:Pixel_9 device:emu transport_id:1
            USB123 unauthorized transport_id:2
            WIFI offline
            BAD no permissions (user in plugdev group)
            unrelated diagnostic
        """.trimIndent())
        assertEquals(4, devices.size); assertEquals("Pixel 9", devices[0].displayName)
        assertTrue(devices[0].online); assertFalse(devices[1].online)
        assertEquals("no permissions", devices[3].status)
    }
    @Test fun duplicateDevicesAreCollapsed() { assertEquals(1, DeviceParser.parse("x device\nx device").size) }
}
