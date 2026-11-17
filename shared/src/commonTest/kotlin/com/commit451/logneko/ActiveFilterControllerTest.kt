package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveFilterControllerTest {
    private val query = "package=:com.example.app tag:Network pid:451 level:WARN"
    private val expected = LogFilter(query, matchCase = true)
    private val row = LogEntry(0, "time", 451, 452, LogLevel.ERROR, "Network", "Synthetic message", packageName = "com.example.app")
    private fun gateway() = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic", "device", "Synthetic"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow {
            emit(row)
            emit(row.copy(tag = "network"))
            emit(row.copy(pid = 999))
            emit(row.copy(level = LogLevel.DEBUG))
            emit(row.copy(packageName = "com.other.app"))
            awaitCancellation()
        }
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    @Test fun defaultsAreEmptyAndRestoredFilterIsAppliedToTheFirstCaptureWithoutSaving() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saves = 0
        val default = LogcatController(gateway(), dispatcher, dispatcher)
        val app = LogcatController(gateway(), dispatcher, dispatcher, initialFilter = expected, saveActiveFilter = { saves++ })
        try {
            assertEquals(LogFilter(), default.state.value.filter)
            assertEquals(expected, app.state.value.filter)
            assertTrue(app.state.value.visible.isEmpty())
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(5, app.state.value.retained)
            assertEquals(listOf(row), app.state.value.visible)
            assertEquals(0, saves)
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(expected, app.state.value.filter)
            assertEquals(1, app.state.value.visible.size)
            assertEquals(0, saves)
        } finally { default.close(); app.close() }
    }

    @Test fun rapidEditsCaseChangesAndResetPersistInOrderWithoutChangingNamedPresets() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val saved = mutableListOf<LogFilter>()
        val preset = SavedLogFilter("Preset", LogFilter("name:Preset tag:Network"))
        val app = LogcatController(gateway(), dispatcher, dispatcher,
            initialSavedFilters = listOf(preset), saveActiveFilter = { saved += it })
        try {
            val edits = listOf(LogFilter("tag:"), LogFilter(query), expected, preset.filter, LogFilter())
            edits.forEach { app.setFilter(it) }
            runCurrent()
            assertEquals(edits, saved)
            assertEquals(LogFilter(), app.state.value.filter)
            assertEquals(listOf(preset), app.state.value.savedFilters)
            app.close()
            app.setFilter(expected); runCurrent()
            assertEquals(edits, saved, "A closed controller must not keep writing preferences")
        } finally { app.close() }
    }

    @Test fun invalidRestoredQueryFailsClosedBeforeAdbStartsAndRemainsEditable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val invalid = LogFilter("tag:", matchCase = true)
        var saved: LogFilter? = null
        val app = LogcatController(gateway(), dispatcher, dispatcher, initialFilter = invalid, saveActiveFilter = { saved = it })
        try {
            assertEquals(invalid, app.state.value.filter)
            assertNotNull(app.state.value.queryError)
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(5, app.state.value.retained)
            assertTrue(app.state.value.visible.isEmpty())
            app.setFilter(expected); runCurrent()
            assertEquals(expected, saved)
            assertNull(app.state.value.queryError)
            assertEquals(1, app.state.value.visible.size)
        } finally { app.close() }
    }

    @Test fun failedPersistenceDoesNotBlockFilteringOrCaptureAndCanBeRetried() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fail = true
        var saved: LogFilter? = null
        val app = LogcatController(gateway(), dispatcher, dispatcher, saveActiveFilter = {
            if (fail) error("Synthetic disk failure")
            saved = it
        })
        try {
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            app.togglePause(); app.toggleFollow(); runCurrent()
            app.setFilter(expected); runCurrent()
            assertEquals(expected, app.state.value.filter)
            assertEquals(1, app.state.value.visible.size)
            assertEquals(5, app.state.value.retained)
            assertEquals(Connection.LIVE, app.state.value.connection)
            assertTrue(app.state.value.paused)
            assertFalse(app.state.value.follow)
            assertEquals("Could not remember filters for next launch: Synthetic disk failure", app.state.value.filterSettingsError)
            assertNull(app.state.value.error)
            fail = false
            app.setFilter(expected); runCurrent()
            assertEquals(expected, saved)
            assertNull(app.state.value.filterSettingsError)
        } finally { app.close() }
    }

    @Test fun pendingDataStoreWritesStayOrderedAndDrainBeforeCloseCompletes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val saved = mutableListOf<LogFilter>()
        val app = LogcatController(gateway(), dispatcher, dispatcher, saveActiveFilter = {
            gate.await()
            delay(10)
            saved += it
        })
        val edits = listOf(LogFilter("package:com.example.app"), LogFilter("package:com.example.app age:30s"), LogFilter())
        edits.forEach { app.setFilter(it) }
        runCurrent()
        assertEquals(LogFilter(), app.state.value.filter, "Typing/Reset must not wait for disk I/O")
        val closing = launch { app.closeAndJoin() }
        runCurrent()
        assertFalse(closing.isCompleted)
        assertTrue(saved.isEmpty())
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(edits, saved)
        assertTrue(closing.isCompleted)
    }

    @Test fun anOldWriteFailureCannotReplaceTheLatestEditsPersistenceState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val oldWrite = CompletableDeferred<Unit>()
        val newWrite = CompletableDeferred<Unit>()
        var saved: LogFilter? = null
        val latest = LogFilter("package:com.example.app age:30s")
        val app = LogcatController(gateway(), dispatcher, dispatcher, saveActiveFilter = {
            if (it.search == "old") { oldWrite.await(); error("Old failed write") }
            newWrite.await()
            saved = it
        })
        try {
            app.setFilter(LogFilter("old")); runCurrent()
            app.setFilter(latest); runCurrent()
            oldWrite.complete(Unit); runCurrent()
            assertNull(app.state.value.filterSettingsError)
            assertEquals(latest, app.state.value.filter)
            newWrite.complete(Unit); runCurrent()
            assertEquals(latest, saved)
        } finally { oldWrite.complete(Unit); newWrite.complete(Unit); app.close(); runCurrent() }
    }

    @Test fun unchangedEditorValuesDoNotQueueRedundantDataStoreWrites() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var writes = 0
        val app = LogcatController(gateway(), dispatcher, dispatcher, initialFilter = expected, saveActiveFilter = { writes++ })
        try {
            repeat(10) { app.setFilter(expected) }
            runCurrent()
            assertEquals(0, writes)
        } finally { app.close() }
    }

    @Test fun cancellationIsNotReportedAsAStorageFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val app = LogcatController(gateway(), dispatcher, dispatcher, saveActiveFilter = { throw CancellationException() })
        try {
            val update = app.setFilter(expected); runCurrent()
            assertTrue(update.isCancelled)
            assertNull(app.state.value.filterSettingsError)
        } finally { app.close() }
    }
}
