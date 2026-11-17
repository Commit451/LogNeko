package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LogcatControllerTest {
    private class FakeGateway : AdbGateway {
        var available = listOf(AdbDevice("one", "device", "Test_phone"), AdbDevice("two", "device", "Second_phone"))
        val streams = mutableMapOf<String, MutableSharedFlow<String>>()
        var activeReaders = 0
        var clears = mutableListOf<String>()
        var failClear = false
        var discoveries = 0
        var metadataReads = 0
        override suspend fun resolve(override: String): String { check(override != "bad") { "Invalid path" }; return "/sdk/adb" }
        override suspend fun devices(adb: String): List<AdbDevice> { discoveries++; return available }
        override suspend fun metadata(adb: String, serial: String): DeviceMetadata { metadataReads++; return DeviceMetadata() }
        override fun lines(adb: String, serial: String) = streams.getOrPut(serial) { MutableSharedFlow(extraBufferCapacity = 100) }
            .onStart { activeReaders++ }.onCompletion { activeReaders-- }
        override suspend fun clear(adb: String, serial: String) { if (failClear) error("permission denied"); clears.add(serial) }
        fun emit(message: String, serial: String = "one", level: String = "I", tag: String = "Test") {
            check(streams.getValue(serial).tryEmit("11-16 12:34:56.789 451 452 $level $tag: $message"))
        }
    }
    private suspend fun TestScope.flush() { runCurrent(); advanceTimeBy(100); runCurrent() }
    private fun TestScope.controller(gateway: FakeGateway): LogcatController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return LogcatController(gateway, dispatcher, dispatcher)
    }

    @Test fun finalPartialBatchSurvivesStreamFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = object : AdbGateway by FakeGateway() {
            override fun records(adb: String, serial: String) = flow {
                emit(LogParser.parse("11-16 12:34:56.789 451 452 E Test: final diagnostic", 0)!!)
                error("fixture disconnected")
            }
        }
        val app = LogcatController(gateway, dispatcher, dispatcher)
        try {
            app.configureAdb(); runCurrent()
            assertEquals("final diagnostic", app.state.value.visible.single().message)
            assertEquals(Connection.ERROR, app.state.value.connection)
            assertTrue(app.state.value.error.orEmpty().contains("fixture disconnected"))
        } finally { app.close(); runCurrent() }
    }

    @Test fun closingStopsReadersPollingQueuedLogsAndCannotRestart() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        app.start(); runCurrent()
        fake.emit("visible before close"); flush()
        fake.emit("pending at close"); runCurrent()
        app.close(); runCurrent()
        val snapshot = app.state.value
        val discoveries = fake.discoveries
        val metadataReads = fake.metadataReads
        fake.emit("after close")
        app.start(); app.refresh(); app.configureAdb(); app.selectDevice("two")
        advanceTimeBy(30_000); runCurrent()
        assertEquals(0, fake.activeReaders)
        assertEquals(discoveries, fake.discoveries)
        assertEquals(metadataReads, fake.metadataReads)
        assertEquals(snapshot, app.state.value)
        assertEquals(listOf("visible before close"), app.state.value.visible.map { it.message })
        app.close()
    }

    @Test fun connectsAndFiltersIncomingRows() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); assertEquals("one", app.state.value.selectedSerial)
            fake.emit("needle"); fake.emit("other", level = "E"); flush()
            assertEquals(2, app.state.value.visible.size)
            app.setFilter(LogFilter(search = "NEEDLE")); runCurrent()
            assertEquals("needle", app.state.value.visible.single().message)
        } finally { app.close(); runCurrent() }
    }
    @Test fun localClearDropsPendingBatchButDoesNotClearDevice() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("old pending row"); runCurrent()
            app.clearView(); runCurrent()
            assertTrue(app.state.value.visible.isEmpty())
            assertNull(app.state.value.notice)
            fake.emit("fresh row"); flush()
            assertTrue(fake.clears.isEmpty())
            assertEquals("fresh row", app.state.value.visible.single().message)
        } finally { app.close(); runCurrent() }
    }
    @Test fun pauseFreezesViewButCapturesAndCanFilterFrozenRows() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("before"); flush()
            app.togglePause(); runCurrent(); fake.emit("after"); flush()
            assertEquals(2, app.state.value.retained); assertEquals(listOf("before"), app.state.value.visible.map { it.message })
            app.setFilter(LogFilter(search = "after")); runCurrent(); assertTrue(app.state.value.visible.isEmpty())
            app.togglePause(); runCurrent(); assertEquals("after", app.state.value.visible.single().message)
        } finally { app.close(); runCurrent() }
    }
    @Test fun clearWhilePausedDoesNotRestoreOldRows() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("before"); flush(); app.togglePause(); runCurrent()
            app.clearView(); runCurrent(); flush(); assertTrue(app.state.value.visible.isEmpty())
            assertNull(app.state.value.notice)
            fake.emit("after"); flush(); assertTrue(app.state.value.visible.isEmpty())
            app.togglePause(); runCurrent(); assertEquals("after", app.state.value.visible.single().message)
        } finally { app.close(); runCurrent() }
    }
    @Test fun changingDeviceCancelsOldReaderAndClearsHistory() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("first device"); flush()
            app.selectDevice("two"); runCurrent(); assertEquals(1, fake.activeReaders)
            fake.emit("stale", serial = "one"); fake.emit("second device", serial = "two"); flush()
            assertEquals("second device", app.state.value.visible.single().message)
        } finally { app.close(); runCurrent(); assertEquals(0, fake.activeReaders) }
    }
    @Test fun confirmedClearTargetsOnlyTheSelectedDevice() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("old"); flush()
            app.clearDevice("one"); runCurrent(); assertEquals(listOf("one"), fake.clears)
            assertTrue(app.state.value.visible.isEmpty()); assertFalse(app.state.value.clearing)
        } finally { app.close(); runCurrent() }
    }
    @Test fun staleConfirmationCannotClearNewSelection() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); app.selectDevice("two"); runCurrent()
            app.clearDevice("one"); runCurrent(); assertTrue(fake.clears.isEmpty())
        } finally { app.close(); runCurrent() }
    }
    @Test fun failedClearPreservesRowsAndReportsFailure() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.start(); runCurrent(); fake.emit("keep me"); flush(); fake.failClear = true
            app.clearDevice("one"); runCurrent()
            advanceTimeBy(3_500); runCurrent()
            assertEquals(0, fake.activeReaders, "Automatic discovery must not destroy the retained view after a failed clear")
            assertEquals("keep me", app.state.value.visible.single().message)
            assertTrue(app.state.value.error.orEmpty().contains("Clear failed")); assertFalse(app.state.value.clearing)
        } finally { app.close(); runCurrent() }
    }
    @Test fun disconnectedDeviceRetainsRowsAndReconnectsFresh() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); fake.emit("history"); flush()
            fake.available = emptyList(); app.refresh(); runCurrent()
            assertEquals(Connection.DISCONNECTED, app.state.value.connection); assertEquals(1, app.state.value.visible.size)
            fake.available = listOf(AdbDevice("one", "device", "Phone")); app.refresh(); runCurrent()
            assertEquals(Connection.LIVE, app.state.value.connection); assertTrue(app.state.value.visible.isEmpty())
        } finally { app.close(); runCurrent() }
    }
    @Test fun unauthorizedDeviceDoesNotStartReader() = runTest {
        val fake = FakeGateway(); fake.available = listOf(AdbDevice("one", "unauthorized", "")); val app = controller(fake)
        try { app.configureAdb(); runCurrent(); assertEquals(0, fake.activeReaders); assertNull(app.state.value.selectedSerial) }
        finally { app.close(); runCurrent() }
    }
    @Test fun invalidAdbOverrideDoesNotReplaceWorkingConnection() = runTest {
        val fake = FakeGateway(); val app = controller(fake)
        try {
            app.configureAdb(); runCurrent(); app.configureAdb("bad"); runCurrent()
            assertEquals("/sdk/adb", app.state.value.adbPath); assertEquals(1, fake.activeReaders)
            assertTrue(app.state.value.error.orEmpty().contains("Invalid path"))
        } finally { app.close(); runCurrent() }
    }
}
