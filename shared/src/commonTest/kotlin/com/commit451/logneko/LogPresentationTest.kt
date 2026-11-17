package com.commit451.logneko

import kotlin.test.*

class LogPresentationTest {
    private val row = LogEntry(7, "11-17 12:00:00.123456", 451, 452, LogLevel.INFO, "SyntheticTag", "first\n  second\nthird", packageName = "synthetic.example")
    private val columns = LogColumn.entries.filter { it in LogColumn.defaults }

    @Test fun hardNewlinesReceiveHeaderPaddingOnlyWithoutWrapping() {
        val off = formatLogRecord(row, columns, true, false)
        val on = formatLogRecord(row, columns, true, true)
        assertTrue(off.headerWidth > 0)
        assertEquals(off.headerWidth, on.headerWidth)
        assertEquals("first\n" + " ".repeat(off.headerWidth) + "  second\n" + " ".repeat(off.headerWidth) + "third", off.text.substring(off.headerWidth))
        assertEquals(row.message, on.text.substring(on.headerWidth))
        assertEquals(row.message, formatLogRecord(row, listOf(LogColumn.MESSAGE), true, false).text)
        assertEquals("first\n  second\nthird", row.message)
    }

    @Test fun singleLineJsonAndWhitespaceAreNeverPrettyPrintedOrTruncated() {
        val json = "  {\"value\":\"" + "日本語 🐈 ".repeat(800) + "\",\"key\":7}  "
        val record = row.copy(message = json)
        listOf(false, true).forEach { wrap ->
            val rendered = formatLogRecord(record, columns, true, wrap)
            assertEquals(json, rendered.text.substring(rendered.headerWidth))
        }
        assertEquals(json, record.message)
    }

    @Test fun metadataUsesStudioLengthLimitsAndMiddleEllipsesButRawCopyRemainsComplete() {
        val record = row.copy(tag = "abcdefghij0123456789ABCDEFGHIJ", packageName = "com.example.synthetic.very.long.application.package")
        val text = formatLogRecord(record, columns, true, false)
        fun field(c: LogColumn) = text.fields.getValue(c).let { text.text.substring(it.start, it.end) }
        assertEquals("abcdefghij...ABCDEFGHIJ", field(LogColumn.TAG))
        assertEquals(23, field(LogColumn.TAG).length)
        assertEquals(35, field(LogColumn.PACKAGE).length)
        assertTrue(field(LogColumn.PACKAGE).startsWith("com.ex..."))
        assertTrue(field(LogColumn.PACKAGE).endsWith("application.package"))
        assertTrue(record.asText().contains(record.tag))
        assertTrue(record.asText().contains(record.packageName!!))
    }

    @Test fun metadataEllipsesDoNotLeaveUnpairedSurrogates() {
        val record = row.copy(tag = "x".repeat(9) + "🐈".repeat(20), packageName = "x".repeat(5) + "🐈".repeat(40))
        listOf(LogColumn.TAG, LogColumn.PACKAGE).forEach { column ->
            val value = record.displayColumnText(column, true)
            value.forEachIndexed { index, c ->
                if (c.isHighSurrogate()) assertTrue(index + 1 < value.length && value[index + 1].isLowSurrogate())
                if (c.isLowSurrogate()) assertTrue(index > 0 && value[index - 1].isHighSurrogate())
            }
        }
    }

    @Test fun hiddenColumnsDisappearFromTheTextWithoutRemovingCapturedFields() {
        val text = formatLogRecord(row, listOf(LogColumn.TAG, LogColumn.MESSAGE), false, true)
        assertEquals(setOf(LogColumn.TAG, LogColumn.MESSAGE), text.fields.keys)
        assertEquals("SyntheticTag".padEnd(24) + row.message, text.text)
        assertFalse(text.text.contains(row.timestamp))
        assertTrue(row.asText().contains(row.timestamp))
    }

    @Test fun forcedWrappingCountsLogicalLinesAndIncludesTheFormattedHeader() {
        val onlyMessage = listOf(LogColumn.MESSAGE)
        assertFalse(requiresSoftWrap(listOf(row.copy(message = "x".repeat(FORCE_SOFT_WRAP_LENGTH))), onlyMessage, true))
        assertTrue(requiresSoftWrap(listOf(row.copy(message = "x".repeat(FORCE_SOFT_WRAP_LENGTH + 1))), onlyMessage, true))
        assertFalse(requiresSoftWrap(listOf(row.copy(message = "x\n".repeat(FORCE_SOFT_WRAP_LENGTH))), onlyMessage, true), "Total record length is not the single-line limit")
        val header = formatLogRecord(row, columns, true, false).headerWidth
        assertFalse(requiresSoftWrap(listOf(row.copy(message = "x".repeat(FORCE_SOFT_WRAP_LENGTH - header))), columns, true))
        assertTrue(requiresSoftWrap(listOf(row.copy(message = "x".repeat(FORCE_SOFT_WRAP_LENGTH - header + 1))), columns, true))
        assertFalse(requiresSoftWrap(listOf(row.copy(message = "x".repeat(FORCE_SOFT_WRAP_LENGTH + 1))), listOf(LogColumn.TAG), true))
    }

    @Test fun selectedTextCopiesFormattedSpacingButNotVisualWraps() {
        val off = formatLogRecord(row, columns, true, false)
        val on = formatLogRecord(row, columns, true, true)
        val start = off.headerWidth
        val offRange = LogTextRange(LogTextPosition(row.id, start), LogTextPosition(row.id, off.text.length), columns, true, false)
        val onRange = LogTextRange(LogTextPosition(row.id, start), LogTextPosition(row.id, on.text.length), columns, true, true)
        assertEquals(off.text.substring(start), offRange.copyText(listOf(row)))
        assertEquals(row.message, onRange.copyText(listOf(row)))
    }
}
