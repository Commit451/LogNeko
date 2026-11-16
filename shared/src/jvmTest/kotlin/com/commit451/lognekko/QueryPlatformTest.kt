package com.commit451.lognekko

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.prefs.Preferences
import org.junit.Test
import kotlin.test.*

class QueryPlatformTest {
    private fun packet(message: String = "line one\n at sample.Foo.run(Foo.java:12)\n", headerSize: Int = 28): ByteArray {
        val payload = byteArrayOf(6) + "AndroidRuntime".toByteArray() + byteArrayOf(0) + message.toByteArray() + byteArrayOf(0)
        return ByteBuffer.allocate(headerSize + payload.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(payload.size.toShort()); putShort(if (headerSize == 20) 0 else headerSize.toShort())
            putInt(451); putInt(452); putInt(1_800_000_000); putInt(123_000_000)
            if (headerSize >= 24) putInt(0)
            if (headerSize >= 28) putInt(10123)
            put(payload)
        }.array()
    }
    @Test fun binaryRecordsPreserveUidTimestampUnicodeAndMultilineMessage() {
        val message = "日本語 🐈\n at sample.Foo.run(Foo.java:12)\n"
        val reader = BinaryLogcatReader(ByteArrayInputStream(packet(message)))
        val row = assertNotNull(reader.read())
        assertEquals(message, row.message); assertEquals("AndroidRuntime", row.tag)
        assertEquals(10123, row.uid); assertEquals(451, row.pid); assertEquals(LogLevel.ERROR, row.level)
        assertEquals(1_800_000_000L * 1000 + 123, row.timestampMillis); assertTrue(row.isStacktrace)
        assertNull(reader.read())
    }
    @Test fun binaryReaderHandlesConsecutiveAndLegacyRecords() {
        val reader = BinaryLogcatReader(ByteArrayInputStream(packet("one") + packet("two", 20)))
        assertEquals("one", reader.read()?.message)
        val legacy = assertNotNull(reader.read()); assertEquals("two", legacy.message); assertNull(legacy.uid)
        assertNull(reader.read())
    }
    @Test fun truncatedBinaryPayloadNeverProducesInventedRows() {
        val data = packet()
        assertFailsWith<EOFException> { BinaryLogcatReader(ByteArrayInputStream(data.copyOf(data.size - 2))).read() }
        assertFailsWith<IllegalArgumentException> { BinaryLogcatReader(ByteArrayInputStream(byteArrayOf(4, 0, 1, 0))).read() }
    }
    @Test(timeout = 3000) fun pathologicalRegexHasABoundedEvaluationBudget() {
        val compiled = compileQueryPattern("(a+)+$", false)
        assertFailsWith<QueryEvaluationException> { compiled.contains("a".repeat(16_000) + "!") }
    }
    @Test fun javaRegexLookaroundRemainsSupported() {
        assertTrue(compileQueryPattern("(?<=request )finished", false).contains("request finished"))
    }
    @Test fun settingsPersistExplicitQueriesAndDoNotDeleteOtherPreferences() {
        val node = Preferences.userRoot().node("com/commit451/lognekko-tests/${UUID.randomUUID()}")
        try {
            node.put("adbPath", "keep-this-path")
            val settings = DesktopFilterSettings(node)
            val name = "Errors / 日本語"
            val filter = LogFilter(search = "name:${quoteQueryValue(name)} package:mine", tag = "Network", pid = "451", minimum = LogLevel.ERROR, matchCase = true)
            settings.saveMyPackages(setOf("com.example.app", "com.example.app.debug"))
            settings.saveFilters(listOf(SavedLogFilter(name, filter)))
            val restored = DesktopFilterSettings(Preferences.userRoot().node(node.absolutePath()))
            assertEquals(setOf("com.example.app", "com.example.app.debug"), restored.myPackages())
            assertEquals(listOf(SavedLogFilter(name, filter)), restored.savedFilters())
            restored.saveFilters(emptyList()); assertTrue(restored.savedFilters().isEmpty())
            assertEquals("keep-this-path", node.get("adbPath", ""))
            assertEquals(setOf("com.example.app", "com.example.app.debug"), restored.myPackages())
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }
}
