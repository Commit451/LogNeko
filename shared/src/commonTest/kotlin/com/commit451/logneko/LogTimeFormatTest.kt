package com.commit451.logneko

import kotlin.test.Test
import kotlin.test.assertEquals

class LogTimeFormatTest {
    @Test fun includeDatePreservesTheOriginalTimestampExactly() {
        listOf("11-16 12:00:00.100", "01-01   00:00:00.000001", "", "unknown time").forEach {
            assertEquals(it, formatLogTimestamp(it, includeDate = true))
        }
    }

    @Test fun timeOnlyRemovesTheDateWithoutChangingClockTimeOrPrecision() {
        val examples = mapOf(
            "11-16 12:00:00.100" to "12:00:00.100",
            "12-31 23:59:59.999" to "23:59:59.999",
            "01-01 00:00:00.000" to "00:00:00.000",
            "01-02 03:04:05.123456789" to "03:04:05.123456789",
            "01-02 03:04:05" to "03:04:05",
            "01-02   03:04:05.001" to "03:04:05.001",
            "01-02\t03:04:05.001" to "03:04:05.001",
        )
        examples.forEach { (timestamp, expected) -> assertEquals(expected, formatLogTimestamp(timestamp, includeDate = false)) }
    }

    @Test fun emptyUnknownAndAlreadyTimeOnlyValuesAreNotTruncated() {
        listOf("", "—", "12:00:00.100", "unknown timestamp", "not-a-date 12:00:00.100", "11-16 invalid", "11-16").forEach {
            assertEquals(it, formatLogTimestamp(it, includeDate = false))
        }
    }

    @Test fun threadtimeRecordsKeepTheFullDateForCopy() {
        val row = requireNotNull(LogParser.parse("11-16 12:00:00.123456 451 452 I SyntheticTag: Synthetic message", 7))
        val originalCopy = row.asText()
        assertEquals("12:00:00.123456", formatLogTimestamp(row.timestamp, includeDate = false))
        assertEquals("11-16 12:00:00.123456", row.timestamp)
        assertEquals(originalCopy, row.asText())
    }
}
