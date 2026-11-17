package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ViewSettingsControllerTest {
    private val row = LogEntry(0, "11-17 12:00:00.000", 451, 452, LogLevel.INFO, "Synthetic", "Synthetic message")
    private fun gateway(message: String = row.message) = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-wrap", "device", "Synthetic"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow { emit(row.copy(message = message)); awaitCancellation() }
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    @Test fun wrappingDefaultsOffAndRestoresWithoutWritingPreferences() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saves = 0
        val default = LogcatController(gateway(), dispatcher, dispatcher)
        val restored = LogcatController(gateway(), dispatcher, dispatcher, initialSoftWrap = true, saveSoftWrap = { saves++ })
        try {
            assertFalse(default.state.value.softWrap)
            assertFalse(default.state.value.effectiveSoftWrap)
            assertTrue(restored.state.value.softWrap)
            assertEquals(0, saves)
        } finally { default.close(); restored.close() }
    }

    @Test fun togglingWrappingPreservesCapturePauseFiltersAndColumns() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val saved = mutableListOf<Boolean>()
        val controller = LogcatController(gateway(), dispatcher, dispatcher, saveSoftWrap = { saved += it })
        try {
            controller.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            controller.togglePause(); controller.setFilter(LogFilter("Synthetic")); runCurrent()
            val before = controller.state.value
            controller.setSoftWrap(true); runCurrent()
            assertEquals(before.copy(softWrap = true), controller.state.value)
            controller.setSoftWrap(false); runCurrent()
            assertEquals(before, controller.state.value)
            assertEquals(listOf(true, false), saved)
        } finally { controller.close() }
    }

    @Test fun failedSaveRetainsTheOldSettingAndCanBeRetried() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fail = true
        val controller = LogcatController(gateway(), dispatcher, dispatcher, saveSoftWrap = { if (fail) error("Synthetic disk failure") })
        try {
            controller.setSoftWrap(true); runCurrent()
            assertFalse(controller.state.value.softWrap)
            assertEquals("Could not save wrapping preference: Synthetic disk failure", controller.state.value.viewSettingsError)
            fail = false
            controller.setSoftWrap(true); runCurrent()
            assertTrue(controller.state.value.softWrap)
            assertNull(controller.state.value.viewSettingsError)
        } finally { controller.close() }
    }

    @Test fun cancellationIsNotReportedAsAPreferenceError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = LogcatController(gateway(), dispatcher, dispatcher, saveSoftWrap = { throw CancellationException() })
        try {
            val update = controller.setSoftWrap(true); runCurrent()
            assertTrue(update.isCancelled)
            assertFalse(controller.state.value.softWrap)
            assertNull(controller.state.value.viewSettingsError)
        } finally { controller.close() }
    }

    @Test fun safetyWrappingFollowsTheVisibleRecordsWithoutOverwritingTheSavedChoice() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var writes = 0
        val controller = LogcatController(gateway("x".repeat(FORCE_SOFT_WRAP_LENGTH + 1)), dispatcher, dispatcher, saveSoftWrap = { writes++ })
        try {
            controller.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertTrue(controller.state.value.softWrapForced)
            assertTrue(controller.state.value.effectiveSoftWrap)
            assertFalse(controller.state.value.softWrap)
            controller.setFilter(LogFilter("does-not-match")); runCurrent()
            assertFalse(controller.state.value.effectiveSoftWrap)
            controller.setFilter(LogFilter()); runCurrent()
            assertTrue(controller.state.value.effectiveSoftWrap)
            controller.setColumnVisible(LogColumn.MESSAGE, false); runCurrent()
            assertFalse(controller.state.value.effectiveSoftWrap)
            controller.setColumnVisible(LogColumn.MESSAGE, true); runCurrent()
            assertTrue(controller.state.value.effectiveSoftWrap)
            controller.clearView(); runCurrent()
            assertFalse(controller.state.value.effectiveSoftWrap)
            assertEquals(0, writes)
        } finally { controller.close() }
    }
}
