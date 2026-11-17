package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class QueryControllerTest {
    private class Gateway(private val row: LogEntry, private val failMetadata: Boolean = false) : AdbGateway {
        override suspend fun resolve(override: String) = "/fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("fixture", "device", "Fixture"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow { emit(row); awaitCancellation() }
        override suspend fun clear(adb: String, serial: String) = Unit
        override suspend fun metadata(adb: String, serial: String): DeviceMetadata {
            if (failMetadata) error("fixture metadata denied")
            return DeviceMetadata()
        }
    }
    private fun row(time: Long) = LogEntry(0, "time", 451, 451, LogLevel.INFO, "Fixture", "message", time, 10123, "com.example.app", "com.example.app:worker")

    @Test fun ageExpiresWithoutNewMessagesAndPauseFreezesItsCutoff() = runTest {
        var now = 100_000L
        val dispatcher = StandardTestDispatcher(testScheduler)
        val app = LogcatController(Gateway(row(now)), dispatcher, dispatcher, clock = { now })
        try {
            app.setFilter(LogFilter(search = "age:1s")); app.start(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(1, app.state.value.visible.size)
            app.togglePause(); runCurrent(); now += 5000
            advanceTimeBy(5000); runCurrent(); assertEquals(1, app.state.value.visible.size)
            app.togglePause(); runCurrent(); assertTrue(app.state.value.visible.isEmpty())
            app.setFilter(LogFilter(search = "age:10s")); runCurrent(); assertEquals(1, app.state.value.visible.size)
            now += 20_000; advanceTimeBy(1000); runCurrent(); assertTrue(app.state.value.visible.isEmpty())
        } finally { app.close(); runCurrent() }
    }
    @Test fun explicitPackageQueriesRefilterExistingRowsAndRecoverFromRetiredSyntax() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val app = LogcatController(Gateway(row(1000)), dispatcher, dispatcher)
        try {
            app.setFilter(LogFilter(search = "package:mine")); app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertTrue(app.state.value.visible.isEmpty())
            assertEquals(REMOVED_PACKAGE_ALIAS_MESSAGE, app.state.value.queryError)
            assertEquals(Connection.LIVE, app.state.value.connection)
            app.setFilter(LogFilter(search = "package=:com.example.app")); runCurrent()
            assertNull(app.state.value.queryError)
            assertEquals(1, app.state.value.visible.size)
            app.setFilter(LogFilter(search = "package=:com.example.app.debug")); runCurrent()
            assertTrue(app.state.value.visible.isEmpty())
        } finally { app.close(); runCurrent() }
    }
    @Test fun namedFiltersSaveUpdateAndDeleteTheCompleteFilter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var saved = emptyList<SavedLogFilter>()
        val app = LogcatController(Gateway(row(1000)), dispatcher, dispatcher, saveFilters = { saved = it })
        try {
            val first = LogFilter(search = "name:\"My errors\" package:com.example.app tag:Fixture pid:451", minimum = LogLevel.ERROR, matchCase = true)
            app.setFilter(first); runCurrent(); app.saveCurrentFilter(); runCurrent()
            assertEquals(SavedLogFilter("My errors", first), saved.single())
            val updated = first.copy(search = "name:\"My errors\" tag:Updated")
            app.setFilter(updated); runCurrent(); app.saveCurrentFilter(); runCurrent()
            assertEquals(updated, saved.single().filter)
            app.deleteSavedFilter("My errors"); runCurrent(); assertTrue(saved.isEmpty())
        } finally { app.close(); runCurrent() }
    }
    @Test fun tagSuggestionsStayBoundedButIncludeNewTags() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = object : AdbGateway by Gateway(row(1000)) {
            override fun records(adb: String, serial: String) = flow {
                repeat(600) { emit(row(1000).copy(tag = "Tag$it")) }
                awaitCancellation()
            }
        }
        val app = LogcatController(gateway, dispatcher, dispatcher)
        try {
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(512, app.state.value.availableTags.size)
            assertTrue("Tag599" in app.state.value.availableTags)
            assertFalse("Tag0" in app.state.value.availableTags)
        } finally { app.close(); runCurrent() }
    }

    @Test fun invalidQueryAndMetadataFailureDoNotStopCapture() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val app = LogcatController(Gateway(row(1000), failMetadata = true), dispatcher, dispatcher)
        try {
            app.configureAdb(); runCurrent(); advanceTimeBy(100); runCurrent()
            assertEquals(Connection.LIVE, app.state.value.connection); assertNotNull(app.state.value.metadataWarning)
            app.setFilter(LogFilter(search = "age:nope")); runCurrent()
            assertNotNull(app.state.value.queryError); assertTrue(app.state.value.visible.isEmpty())
            app.setFilter(LogFilter(search = "package:example")); runCurrent()
            assertNull(app.state.value.queryError); assertEquals(1, app.state.value.visible.size)
            assertEquals(Connection.LIVE, app.state.value.connection)
        } finally { app.close(); runCurrent() }
    }
}
