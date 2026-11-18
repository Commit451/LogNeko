package com.commit451.logneko

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.test.*

/** Production app UI with explicitly synthetic, non-device log records. */
class ColumnSettingsUiTest {
    @get:Rule val compose = createComposeRule()
    private val row = LogEntry(0, "11-16 12:00:00.100", 451, 452, LogLevel.INFO, "SyntheticTag", "Synthetic fixture message", packageName = "com.example.synthetic")
    private val gateway = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-emulator", "device", "Synthetic_demo_emulator"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow { emit(row); awaitCancellation() }
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    private fun start(controller: LogcatController) {
        controller.configureAdb()
        compose.waitUntil(10_000) { controller.state.value.visible.size == 1 }
    }

    private fun toggle(column: LogColumn) = compose.onNodeWithTag("column-toggle-${column.key}").performScrollTo()
    private fun header(column: LogColumn) = compose.onNodeWithTag("column-header-${column.key}", useUnmergedTree = true)
    private fun record() = compose.onNodeWithTag("log-text-0", useUnmergedTree = true)
    private fun assertTime(value: String) { assertEquals(value, record().logColumnText(LogColumn.TIME)) }

    private fun assertColumns(expected: Set<LogColumn>) {
        LogColumn.entries.forEach { column ->
            if (column in expected) {
                header(column).assertIsDisplayed()
                record().assertIsDisplayed()
                assertNotNull(record().logColumnText(column))
                assertEquals(header(column).fetchSemanticsNode().boundsInRoot.left.toDouble(), record().logColumnBounds(column).left.toDouble(), 2.0, "${column.label} header and rendered text must align")
            } else {
                header(column).assertDoesNotExist()
                if (expected.isEmpty()) record().assertDoesNotExist() else assertNull(record().logColumnText(column))
            }
        }
    }

    @Test fun topRightSettingsShowsAccessibleSwitchesAndEveryColumnTogglesLive() {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            assertColumns(LogColumn.defaults)
            compose.onNodeWithTag("settings").assertIsDisplayed()
            compose.onNodeWithTag("setup").assertDoesNotExist()
            compose.onNodeWithContentDescription("Settings").performClick()
            LogColumn.entries.forEach { column ->
                toggle(column).assertIsDisplayed().assertIsToggleable()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                if (column.visibleByDefault) toggle(column).assertIsOn() else toggle(column).assertIsOff()
            }
            val screenshot = File("build/reports/column-settings.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onNodeWithTag("settings-screen").captureToImage().toAwtImage(), "png", screenshot)

            var expected = LogColumn.defaults
            LogColumn.entries.forEach { column ->
                val wasVisible = column in expected
                toggle(column).performClick()
                expected = if (wasVisible) expected - column else expected + column
                compose.waitUntil { controller.state.value.visibleColumns == expected }
                if (wasVisible) toggle(column).assertIsOff() else toggle(column).assertIsOn()
                // Settings replaces the console; returning shows the updated table immediately.
                compose.onNodeWithTag("close-settings").performClick()
                assertColumns(expected)
                compose.onNodeWithTag("settings").performClick()
                toggle(column).performClick()
                expected = LogColumn.defaults
                compose.waitUntil { controller.state.value.visibleColumns == expected }
                compose.onNodeWithTag("close-settings").performClick()
                assertColumns(expected)
                compose.onNodeWithTag("settings").performClick()
            }
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithTag("settings-screen").assertDoesNotExist()
        } finally { controller.close() }
    }

    @Test fun hiddenColumnsReleaseSpaceAndFilteringAndWholeRecordCopyKeepFullRecord() {
        val controller = LogcatController(gateway)
        var copied = ""
        try {
            compose.setContent { App(controller, onCopy = { copied = it }) }
            start(controller)
            val before = record().logColumnBounds(LogColumn.MESSAGE)
            compose.onNodeWithTag("settings").performClick()
            toggle(LogColumn.TIME).performClick()
            compose.waitUntil { LogColumn.TIME !in controller.state.value.visibleColumns }
            compose.onNodeWithTag("close-settings").performClick()
            val after = record().logColumnBounds(LogColumn.MESSAGE)
            assertTrue(after.left < before.left)
            assertTrue(after.width > before.width)
            compose.onNodeWithTag("settings").performClick()
            toggle(LogColumn.MESSAGE).performClick()
            compose.onNodeWithTag("close-settings").performClick()
            assertNull(record().logColumnText(LogColumn.MESSAGE))
            compose.onNodeWithTag("search").performTextInput("message:\"Synthetic fixture message\"")
            compose.waitUntil { controller.state.value.filter.search.isNotEmpty() && controller.state.value.visible.size == 1 }
            compose.onNodeWithTag("log-list").selectAllLogRecords()
            compose.onNodeWithTag("log-detail").assertDoesNotExist()
            compose.onNodeWithTag("copy-selection").performClick()
            assertEquals(row.asText(), copied)
        } finally { controller.close() }
    }

    @Test fun includeDateSwitchUpdatesTimeImmediatelyReclaimsWidthAndPreservesCopy() {
        val controller = LogcatController(gateway)
        var copied = ""
        try {
            compose.setContent { App(controller, onCopy = { copied = it }) }
            start(controller)
            assertTime("11-16 12:00:00.100")
            val datedTimeWidth = header(LogColumn.TIME).fetchSemanticsNode().boundsInRoot.width
            val datedMessageWidth = record().logColumnBounds(LogColumn.MESSAGE).width
            compose.onNodeWithTag("settings").performClick()
            val includeDate = compose.onNodeWithTag("time-include-date")
            includeDate.assertIsDisplayed().assertIsEnabled().assertIsOn()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            includeDate.performClick()
            includeDate.assertIsOff()
            compose.waitUntil { !controller.state.value.includeDateInTime }
            includeDate.assertTextContains("Example: 12:00:00.100")
            val screenshot = File("build/reports/time-format-settings.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onNodeWithTag("settings-screen").captureToImage().toAwtImage(), "png", screenshot)
            compose.onNodeWithTag("close-settings").performClick()
            assertTime("12:00:00.100")
            assertColumns(LogColumn.defaults)
            assertTrue(header(LogColumn.TIME).fetchSemanticsNode().boundsInRoot.width < datedTimeWidth)
            assertTrue(record().logColumnBounds(LogColumn.MESSAGE).width > datedMessageWidth)
            compose.onNodeWithTag("log-list").selectAllLogRecords()
            compose.onNodeWithTag("copy-selection").performClick()
            assertEquals(row.asText(), copied)
            assertEquals(row.timestamp, controller.state.value.visible.single().timestamp)
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", File("build/reports/time-only.png"))

            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("time-include-date").performClick()
            compose.onNodeWithTag("time-include-date").assertIsOn()
            compose.onNodeWithTag("close-settings").performClick()
            assertTime(row.timestamp)
            assertEquals(datedTimeWidth, header(LogColumn.TIME).fetchSemanticsNode().boundsInRoot.width)
        } finally { controller.close() }
    }

    @Test fun allColumnsCanBeHiddenAndRecoveredWithoutLosingLogs() {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("settings").performClick()
            LogColumn.defaults.forEach { toggle(it).performClick() }
            compose.waitUntil { controller.state.value.visibleColumns.isEmpty() }
            compose.onNodeWithTag("close-settings").performClick()
            assertColumns(emptySet())
            compose.onNodeWithText("All columns are hidden.").assertIsDisplayed()
            assertEquals(listOf(row), controller.state.value.visible)
            compose.onNodeWithTag("show-column-settings").performClick()
            toggle(LogColumn.MESSAGE).performClick()
            compose.onNodeWithTag("close-settings").performClick()
            assertColumns(setOf(LogColumn.MESSAGE))
            compose.onNodeWithText("All columns are hidden.").assertDoesNotExist()
        } finally { controller.close() }
    }

    @Test fun captureContinuesWithAllColumnsHiddenAndFollowReturnsToTheNewestRow() {
        val incoming = MutableSharedFlow<LogEntry>(extraBufferCapacity = 100)
        val streamingGateway = object : AdbGateway by gateway {
            override fun records(adb: String, serial: String) = flow {
                emit(row)
                incoming.collect { emit(it) }
            }
        }
        val controller = LogcatController(streamingGateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("settings").performClick()
            LogColumn.defaults.forEach { toggle(it).performClick() }
            compose.onNodeWithTag("close-settings").performClick()
            compose.waitUntil { controller.state.value.visibleColumns.isEmpty() }
            compose.runOnIdle {
                repeat(100) { assertTrue(incoming.tryEmit(row.copy(message = "Synthetic arriving message $it"))) }
            }
            try {
                compose.waitUntil(10_000) { controller.state.value.visible.size == 101 }
            } catch (error: ComposeTimeoutException) {
                val state = controller.state.value
                val messages = state.visible.map { it.message }.toSet()
                val missing = (0 until 100).filter { "Synthetic arriving message $it" !in messages }
                throw AssertionError("Expected all 101 fixture rows; retained=${state.retained}, visible=${state.visible.size}, subscribers=${incoming.subscriptionCount.value}, missing=$missing, connection=${state.connection}, error=${state.error}", error)
            }
            compose.onNodeWithTag("show-column-settings").performClick()
            toggle(LogColumn.TAG).performClick()
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithTag("log-100").assertIsDisplayed()

            // Showing Message changes row height; Follow must still show the newest row.
            compose.onNodeWithTag("settings").performClick()
            toggle(LogColumn.MESSAGE).performClick()
            compose.onNodeWithTag("close-settings").performClick()
            assertEquals("Synthetic arriving message 99", compose.onNodeWithTag("log-text-100", useUnmergedTree = true)
                .assertIsDisplayed().logColumnText(LogColumn.MESSAGE))
            assertEquals(101, controller.state.value.retained)
        } finally { controller.close() }
    }

    @Test fun choicesSurviveClosingSettingsSetupNavigationAndRecreatingTheApp() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        fun newController(): LogcatController {
            val settings = DesktopColumnSettings(Preferences.userRoot().node(node.absolutePath()))
            return LogcatController(gateway,
                initialVisibleColumns = settings.visibleColumns(), saveVisibleColumns = settings::saveVisibleColumns,
                initialIncludeDateInTime = settings.includeDateInTime(), saveIncludeDateInTime = settings::saveIncludeDateInTime)
        }
        var controller by mutableStateOf(newController())
        val expected = LogColumn.defaults - LogColumn.TAG - LogColumn.PACKAGE + LogColumn.PID_TID
        try {
            compose.setContent { key(controller) { App(controller) } }
            start(controller)
            compose.onNodeWithTag("settings").performClick()
            toggle(LogColumn.TAG).performClick()
            toggle(LogColumn.PACKAGE).performClick()
            toggle(LogColumn.PID_TID).performClick()
            compose.waitUntil { controller.state.value.visibleColumns == expected }
            compose.onNodeWithTag("time-include-date").performClick()
            toggle(LogColumn.TIME).performClick()
            compose.onNodeWithTag("time-include-date").assertIsOff().assertIsNotEnabled()
                .performTouchInput { click() }
            assertFalse(controller.state.value.includeDateInTime)
            toggle(LogColumn.TIME).performClick()
            compose.onNodeWithTag("time-include-date").assertIsEnabled().assertIsOff()
            compose.onNodeWithTag("setup").performScrollTo().performClick()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("settings-screen").assertIsDisplayed()
            compose.onNodeWithTag("close-settings").performClick()
            assertColumns(expected)
            assertTime("12:00:00.100")

            compose.runOnIdle { controller.close(); controller = newController() }
            start(controller)
            assertColumns(expected)
            assertTime("12:00:00.100")
            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("time-include-date").assertIsEnabled().assertIsOff()
            toggle(LogColumn.TAG).assertIsOff()
            toggle(LogColumn.PACKAGE).assertIsOff()
            toggle(LogColumn.PID_TID).assertIsOn()
        } finally {
            controller.close()
            node.removeNode()
            Preferences.userRoot().flush()
        }
    }

    @Test fun failedTimeFormatSaveIsVisibleAndCanBeRetried() {
        var fail = true
        val controller = LogcatController(gateway, saveIncludeDateInTime = { if (fail) error("Synthetic disk failure") })
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("time-include-date").performClick()
            compose.onNodeWithTag("column-settings-error").performScrollTo().assertTextContains("Could not save column settings: Synthetic disk failure")
            compose.onNodeWithTag("time-include-date").performScrollTo().assertIsOn()
            compose.onNodeWithTag("close-settings").performClick()
            assertTime(row.timestamp)
            compose.onNodeWithTag("settings").performClick()
            compose.runOnIdle { fail = false }
            compose.onNodeWithTag("time-include-date").performClick()
            compose.onNodeWithTag("time-include-date").assertIsOff()
            compose.onNodeWithTag("column-settings-error").assertDoesNotExist()
            compose.onNodeWithTag("close-settings").performClick()
            assertTime("12:00:00.100")
        } finally { controller.close() }
    }

    @Test fun failedSaveIsVisibleAndSwitchCanBeRetried() {
        var fail = true
        val controller = LogcatController(gateway, saveVisibleColumns = { if (fail) error("Synthetic disk failure") })
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("settings").performClick()
            toggle(LogColumn.PID_TID).performClick()
            compose.onNodeWithTag("column-settings-error").performScrollTo().assertTextContains("Could not save column settings: Synthetic disk failure")
            toggle(LogColumn.PID_TID).assertIsOff()
            compose.runOnIdle { fail = false }
            toggle(LogColumn.PID_TID).performClick()
            toggle(LogColumn.PID_TID).assertIsOn()
            compose.onNodeWithTag("column-settings-error").assertDoesNotExist()
        } finally { controller.close() }
    }
}
