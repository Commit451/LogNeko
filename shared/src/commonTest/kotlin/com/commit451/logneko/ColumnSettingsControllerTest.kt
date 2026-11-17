package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ColumnSettingsControllerTest {
    private val row = LogEntry(0, "11-16 12:00:00.100", 451, 452, LogLevel.INFO, "SyntheticTag", "Synthetic message")
    private val gateway = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-emulator", "device", "Synthetic_fixture"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow { emit(row); awaitCancellation() }
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    @Test fun onlyPidTidIsHiddenByDefault() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = LogcatController(gateway, dispatcher, dispatcher)
        try {
            assertEquals(setOf(LogColumn.TIME, LogColumn.LEVEL, LogColumn.TAG, LogColumn.PACKAGE, LogColumn.MESSAGE), controller.state.value.visibleColumns)
            assertTrue(controller.state.value.includeDateInTime)
            assertNull(controller.state.value.columnSettingsError)
        } finally { controller.close() }
    }

    @Test fun restoredSettingsAreCopiedWithoutWritingDefaults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val initial = mutableSetOf(LogColumn.PID_TID, LogColumn.MESSAGE)
        var saves = 0
        val controller = LogcatController(gateway, dispatcher, dispatcher,
            initialVisibleColumns = initial, saveVisibleColumns = { saves++ },
            initialIncludeDateInTime = false, saveIncludeDateInTime = { saves++ })
        try {
            initial.clear()
            assertEquals(setOf(LogColumn.PID_TID, LogColumn.MESSAGE), controller.state.value.visibleColumns)
            assertFalse(controller.state.value.includeDateInTime)
            assertEquals(0, saves)
        } finally { controller.close() }
    }

    @Test fun eachColumnCanBeToggledWithoutLosingOtherChoicesOrCapturedState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saved = LogColumn.defaults
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveVisibleColumns = { saved = it })
        try {
            controller.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            controller.togglePause(); controller.toggleFollow(); controller.setFilter(LogFilter(search = "Synthetic")); runCurrent()
            val before = controller.state.value
            assertEquals(listOf(row), before.visible)

            // Queue rapid updates before the dispatcher runs: each must use the latest state.
            LogColumn.entries.forEach { controller.setColumnVisible(it, false) }
            runCurrent()
            assertTrue(saved.isEmpty())
            assertEquals(before.copy(visibleColumns = emptySet()), controller.state.value)

            LogColumn.entries.forEach { column ->
                controller.setColumnVisible(column, true); runCurrent()
                assertTrue(column in saved)
                assertEquals(saved, controller.state.value.visibleColumns)
            }
            assertEquals(LogColumn.entries.toSet(), saved)
            assertEquals(before.copy(visibleColumns = saved), controller.state.value)

            // Resetting filters and clearing the view must not reset presentation preferences.
            controller.setColumnVisible(LogColumn.MESSAGE, false); runCurrent()
            controller.setFilter(LogFilter()); controller.clearView(); runCurrent()
            assertEquals(saved, controller.state.value.visibleColumns)
            assertFalse(LogColumn.MESSAGE in saved)
        } finally { controller.close(); runCurrent() }
    }

    @Test fun saveFailureKeepsTheOldChoiceAndCanBeRetried() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fail = true
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveVisibleColumns = { if (fail) error("Synthetic disk failure") })
        try {
            controller.setColumnVisible(LogColumn.PID_TID, true); runCurrent()
            assertEquals(LogColumn.defaults, controller.state.value.visibleColumns)
            assertEquals("Could not save column settings: Synthetic disk failure", controller.state.value.columnSettingsError)
            assertNull(controller.state.value.error)
            fail = false
            controller.setColumnVisible(LogColumn.PID_TID, true); runCurrent()
            assertTrue(LogColumn.PID_TID in controller.state.value.visibleColumns)
            assertNull(controller.state.value.columnSettingsError)
        } finally { controller.close(); runCurrent() }
    }

    @Test fun timeFormatSavesWithoutChangingCapturedRowsFiltersPauseOrColumnVisibility() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saved = true
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveIncludeDateInTime = { saved = it })
        try {
            controller.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            controller.togglePause(); controller.setFilter(LogFilter(search = "Synthetic")); runCurrent()
            val before = controller.state.value
            controller.setIncludeDateInTime(false); runCurrent()
            assertFalse(saved)
            assertEquals(before.copy(includeDateInTime = false), controller.state.value)
            controller.setColumnVisible(LogColumn.TIME, false); controller.setColumnVisible(LogColumn.TIME, true); runCurrent()
            assertFalse(controller.state.value.includeDateInTime)
            controller.setIncludeDateInTime(true); runCurrent()
            assertTrue(saved)
            assertEquals(before, controller.state.value)
        } finally { controller.close(); runCurrent() }
    }

    @Test fun timeFormatSaveFailureKeepsTheOldFormatAndCanBeRetried() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fail = true
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveIncludeDateInTime = { if (fail) error("Synthetic disk failure") })
        try {
            controller.setIncludeDateInTime(false); runCurrent()
            assertTrue(controller.state.value.includeDateInTime)
            assertEquals("Could not save column settings: Synthetic disk failure", controller.state.value.columnSettingsError)
            fail = false
            controller.setIncludeDateInTime(false); runCurrent()
            assertFalse(controller.state.value.includeDateInTime)
            assertNull(controller.state.value.columnSettingsError)
        } finally { controller.close(); runCurrent() }
    }

    @Test fun timeFormatCancellationIsNotShownAsASaveFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveIncludeDateInTime = { throw CancellationException("Synthetic cancellation") })
        try {
            val update = controller.setIncludeDateInTime(false)
            runCurrent()
            assertTrue(update.isCancelled)
            assertTrue(controller.state.value.includeDateInTime)
            assertNull(controller.state.value.columnSettingsError)
        } finally { controller.close() }
    }

    @Test fun cancellationIsNotShownAsASaveFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = LogcatController(gateway, dispatcher, dispatcher, saveVisibleColumns = { throw CancellationException("Synthetic cancellation") })
        try {
            val update = controller.setColumnVisible(LogColumn.TIME, false)
            runCurrent()
            assertTrue(update.isCancelled)
            assertEquals(LogColumn.defaults, controller.state.value.visibleColumns)
            assertNull(controller.state.value.columnSettingsError)
        } finally { controller.close() }
    }
}
