package com.commit451.logneko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.test.*

/** Minimum supported window size; all devices and logs are explicitly synthetic. */
@OptIn(ExperimentalTestApi::class)
class ConsoleLayoutUiTest {
    private lateinit var compose: DesktopComposeUiTest
    private fun atMinimumSize(block: () -> Unit) = runDesktopComposeUiTest(width = 1060, height = 640) {
        compose = this
        block()
    }
    private val first = AdbDevice("synthetic-one", "device", "Synthetic_demo_device")
    private val second = first.copy(serial = "synthetic-two")
    private val row = LogEntry(0, "11-17 12:00:00.100", 451, 452, LogLevel.WARN, "SyntheticTag", "Synthetic fixture")
    private val gateway = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(first, second,
            AdbDevice("synthetic-offline", "offline", "Synthetic_offline_device"),
            AdbDevice("synthetic-unauthorized", "unauthorized", "Synthetic_unauthorized_device"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow {
            emit(row.copy(message = "Synthetic fixture from $serial"))
            awaitCancellation()
        }
    }

    private fun start(controller: LogcatController) {
        controller.configureAdb()
        compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == 1 }
    }

    private fun capture(tag: String, filename: String) {
        val file = File("build/reports/$filename.png")
        file.parentFile.mkdirs()
        ImageIO.write(compose.onNodeWithTag(tag).captureToImage().toAwtImage(), "png", file)
    }

    @Test fun consoleReclaimsSidebarAndFooterSpaceAndDropdownSelectsTheExactDevice() = atMinimumSize {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            listOf("Log stream", "MINIMUM LEVEL", "DEVICES", "YOUR LOGS STAY HERE", "LOCAL ONLY").forEach {
                compose.onNodeWithText(it, substring = true).assertDoesNotExist()
            }
            compose.onNodeWithTag("log-count").assertDoesNotExist()
            compose.onNodeWithTag("setup").assertDoesNotExist()
            LogLevel.entries.forEach { compose.onNodeWithTag("level-${it.letter}").assertDoesNotExist() }
            listOf("pause", "clear-view", "settings").forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
            val console = compose.onNodeWithTag("console").fetchSemanticsNode().boundsInRoot
            val list = compose.onNodeWithTag("log-list").fetchSemanticsNode().boundsInRoot
            assertEquals(console.left, list.left)
            assertEquals(console.right, list.right)
            assertEquals(console.bottom, list.bottom, "No footer may reserve space below the log list")
            val selector = compose.onNodeWithTag("device-selector").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val search = compose.onNodeWithTag("search").fetchSemanticsNode().boundsInRoot
            assertTrue(selector.bottom <= search.top)
            compose.onNodeWithTag("connection-status").assertDoesNotExist()
            val controls = listOf(compose.onNodeWithTag("pause"), compose.onNodeWithText("Follow"), compose.onNodeWithTag("clear-view"))
            controls.forEach {
                val bounds = it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(search.right <= bounds.left && bounds.center.y in search.top..search.bottom,
                    "Filter query should sit alongside the capture controls")
            }
            val title = compose.onNodeWithText("LogNeko").fetchSemanticsNode().boundsInRoot
            val settings = compose.onNodeWithTag("settings").fetchSemanticsNode().boundsInRoot
            assertTrue(selector.left > title.right && selector.right < settings.left)
            assertTrue(title.center.y in selector.top..selector.bottom, "Selector belongs beside the app title")
            listOf("F search", "K clear", "P pause").forEach {
                compose.onNodeWithText(it, substring = true).assertDoesNotExist()
            }
            compose.onNodeWithTag("device-selector").assertTextContains(first.serial)
            capture("console", "console-minimum-size")

            compose.onNodeWithContentDescription("Select device or emulator").performClick()
            compose.onNodeWithTag("device-${first.serial}").assertIsSelected().assertTextContains(first.serial)
            compose.onNodeWithTag("device-${second.serial}").assertIsNotSelected().assertTextContains(second.serial)
            compose.onNodeWithTag("device-synthetic-offline").assertIsNotEnabled().assertTextContains("Offline")
            compose.onNodeWithTag("device-synthetic-unauthorized").assertIsNotEnabled().assertTextContains("Authorize USB debugging")
            val firstBounds = compose.onNodeWithTag("device-${first.serial}").fetchSemanticsNode().boundsInRoot
            val secondBounds = compose.onNodeWithTag("device-${second.serial}").fetchSemanticsNode().boundsInRoot
            assertTrue(secondBounds.top > firstBounds.bottom, "Device rows should have a vertical gap")
            capture("device-menu", "device-dropdown")
            compose.onNodeWithTag("device-${second.serial}").performClick()
            compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.selectedSerial == second.serial && controller.state.value.visible.singleOrNull()?.message == "Synthetic fixture from ${second.serial}" }
            compose.onNodeWithTag("device-menu").assertDoesNotExist()
            compose.onNodeWithTag("device-selector").assertTextContains(second.serial)
            compose.onNodeWithText("Synthetic fixture from ${second.serial}", substring = true).assertIsDisplayed()

            compose.onNodeWithTag("search").performTextInput("level:ERROR")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { controller.state.value.visible.isEmpty() }
            compose.onNodeWithText("No matching logs.").assertIsDisplayed()
            compose.onNodeWithTag("reset-filters").performClick()
            compose.waitUntil { controller.state.value.visible.size == 1 }
        } finally { controller.close() }
    }

    @Test fun dropdownSupportsKeyboardSelectionAndOutsideDismissal() = atMinimumSize {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("device-selector").performClick()
            compose.onNodeWithTag("device-menu").performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionDown)
                pressKey(Key.Enter)
            }
            compose.waitUntil { controller.state.value.selectedSerial == second.serial }
            compose.onNodeWithTag("device-menu").assertDoesNotExist()
            compose.onNodeWithTag("device-selector").performClick()
            compose.onNodeWithText("LogNeko").performClick()
            compose.onNodeWithTag("device-menu").assertDoesNotExist()
            assertEquals(second.serial, controller.state.value.selectedSerial)
        } finally { controller.close() }
    }

    @Test fun settingsFillsTheWindowWithTopLeftCloseAndSetupReturnsToSettings() = atMinimumSize {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithText("Match case").assertDoesNotExist()
            compose.onNodeWithTag("soft-wrap").assertDoesNotExist()
            val consoleBounds = compose.onNodeWithTag("console").fetchSemanticsNode().boundsInRoot
            compose.onNodeWithTag("settings").performClick()
            val settingsBounds = compose.onNodeWithTag("settings-screen").fetchSemanticsNode().boundsInRoot
            assertEquals(consoleBounds, settingsBounds, "Settings is a full-window destination, not a dialog")
            compose.onNodeWithTag("console").assertDoesNotExist()
            compose.onNodeWithTag("search").assertDoesNotExist()
            val close = compose.onNodeWithContentDescription("Close settings").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(close.left < settingsBounds.width / 10)
            assertTrue(close.top < settingsBounds.height / 10)
            compose.onNodeWithTag("setup").assertIsDisplayed()
            compose.onNodeWithText("Match case").assertIsDisplayed().assertIsOff()
            compose.onNodeWithTag("soft-wrap").assertIsDisplayed().assertIsOff()
            capture("settings-screen", "settings-minimum-size")
            // Even the last option stays reachable in a short window, while X stays fixed.
            compose.onNodeWithTag("column-toggle-message").performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil { LogColumn.MESSAGE !in controller.state.value.visibleColumns }
            compose.onNodeWithTag("close-settings").assertIsDisplayed()
            compose.onNodeWithTag("setup").performScrollTo().performClick()
            compose.onNodeWithTag("adb-path").assertIsDisplayed()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("settings-screen").assertIsDisplayed()
            compose.onNodeWithTag("column-toggle-message").performScrollTo().assertIsOff()
            compose.onNodeWithContentDescription("Close settings").performClick()
            compose.onNodeWithTag("settings-screen").assertDoesNotExist()
            compose.onNodeWithTag("console").assertIsDisplayed()
            compose.onNodeWithTag("column-header-message", useUnmergedTree = true).assertDoesNotExist()
        } finally { controller.close() }
    }

    @Test fun captureFilterPauseFollowAndSelectionSurviveFullScreenSettings() = atMinimumSize {
        val incoming = MutableSharedFlow<LogEntry>(extraBufferCapacity = 10)
        val streaming = object : AdbGateway by gateway {
            override fun records(adb: String, serial: String) = flow {
                emit(row)
                incoming.collect { emit(it) }
            }
        }
        val controller = LogcatController(streaming)
        try {
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("search").performTextInput("tag:SyntheticTag level:WARN")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("log-list").selectAllLogRecords()
            compose.onNodeWithTag("pause").performClick()
            compose.onNodeWithText("Follow").performClick()
            compose.waitUntil { controller.state.value.paused && !controller.state.value.follow }
            compose.onNodeWithTag("settings").performClick()
            compose.waitUntil { incoming.subscriptionCount.value == 1 }
            compose.runOnIdle { assertTrue(incoming.tryEmit(row.copy(message = "Synthetic arriving while in Settings"))) }
            compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.retained == 2 }
            assertEquals(1, controller.state.value.visible.size, "Paused snapshot is still frozen")
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithTag("search").assertTextContains("tag:SyntheticTag level:WARN")
            compose.onNodeWithTag("log-detail").assertDoesNotExist()
            compose.onNodeWithTag("selection-count").assertTextEquals("1 selected")
            compose.onNodeWithTag("log-0").assertIsSelected()
            compose.onNodeWithTag("pause").assertTextEquals("Resume").performClick()
            compose.waitUntil { controller.state.value.visible.size == 2 }
            assertFalse(controller.state.value.follow)
            compose.onNodeWithTag("log-1").assertIsDisplayed()
        } finally { controller.close() }
    }

    @Test fun openingDeviceMenuRefreshesAndRetainsDisconnectedSelectionUntilReconnected() = atMinimumSize {
        val devices = AtomicReference(emptyList<AdbDevice>())
        val calls = AtomicInteger()
        var pending: CompletableDeferred<Unit>? = null
        val discovery = object : AdbGateway by gateway {
            override suspend fun devices(adb: String): List<AdbDevice> {
                calls.incrementAndGet()
                pending?.await()
                return devices.get()
            }
        }
        val controller = LogcatController(discovery)
        try {
            compose.setContent { App(controller) }
            controller.configureAdb()
            compose.waitUntil { controller.state.value.adbPath != null && !controller.state.value.scanning && calls.get() == 1 }
            val gate = CompletableDeferred<Unit>()
            compose.runOnIdle { pending = gate }
            compose.onNodeWithTag("device-selector").performClick()
            compose.onNodeWithTag("refresh-devices").assertDoesNotExist()
            compose.waitUntil { controller.state.value.scanning }
            compose.onNodeWithTag("device-menu-empty").assertTextContains("Looking for devices…")
            devices.set(listOf(first))
            gate.complete(Unit)
            compose.waitUntil(timeoutMillis = 10_000) { !controller.state.value.scanning && controller.state.value.visible.size == 1 }
            compose.onNodeWithTag("device-menu-empty").assertDoesNotExist()
            compose.onNodeWithTag("device-${first.serial}").assertIsSelected().performClick()
            compose.onNodeWithTag("device-selector").assertTextContains(first.serial)

            devices.set(emptyList())
            compose.onNodeWithTag("device-selector").performClick()
            compose.waitUntil { controller.state.value.connection == Connection.DISCONNECTED }
            compose.onNodeWithTag("device-menu-empty").assertIsDisplayed()
            compose.onNodeWithTag("device-menu").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("device-menu").assertDoesNotExist()
            compose.onNodeWithTag("device-selector").assertTextContains(first.serial)
            compose.onNodeWithTag("clear-view").assertIsEnabled()
            compose.onNodeWithText("Synthetic fixture from ${first.serial}", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("device-selector").assertTextContains("Disconnected")

            devices.set(listOf(first))
            compose.onNodeWithTag("device-selector").performClick()
            compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.connection == Connection.LIVE && !controller.state.value.scanning }
            compose.onNodeWithTag("device-${first.serial}").assertIsSelected().performClick()
            compose.onNodeWithTag("device-selector").assert(!hasText("Disconnected"))
            compose.onNodeWithTag("clear-device").assertDoesNotExist()
            assertEquals(4, calls.get())
        } finally { controller.close() }
    }

    @Test fun cliSetupPromptsForOnlyMissingToolsAndRetries() = atMinimumSize {
        var status: AndroidCliStatus? = AndroidCliStatus.MISSING
        val controller = LogcatController(object : AdbGateway by gateway {
            override suspend fun resolve(override: String): String {
                status?.let { throw AndroidSetupRequired(it) }
                return "/synthetic/adb"
            }
        })
        try {
            compose.setContent { App(controller) }
            controller.configureAdb()
            compose.waitUntil { controller.state.value.cliStatus == AndroidCliStatus.MISSING }
            compose.onNodeWithText("Set up ADB").performClick()
            compose.onNodeWithTag("download-cli").assertIsDisplayed()
            capture("android-cli-guide", "android-cli-setup")
            status = AndroidCliStatus.UNUSABLE
            compose.onNodeWithText("Auto-detect").performScrollTo().performClick()
            compose.waitUntil { controller.state.value.cliStatus == AndroidCliStatus.UNUSABLE }
            compose.onNodeWithText("reinstall the CLI", substring = true).assertExists()
            status = AndroidCliStatus.NEEDS_PLATFORM_TOOLS
            compose.onNodeWithText("Auto-detect").performScrollTo().performClick()
            compose.waitUntil { controller.state.value.cliStatus == AndroidCliStatus.NEEDS_PLATFORM_TOOLS }
            compose.onNodeWithTag("download-cli").assertDoesNotExist()
            compose.onNodeWithText("android --no-metrics sdk install platform-tools").assertExists()
            status = null
            compose.onNodeWithText("Auto-detect").performScrollTo().performClick()
            compose.waitUntil { controller.state.value.adbPath != null }
            compose.onNodeWithText("ADB is ready").assertExists()
            compose.onNodeWithTag("android-cli-guide").assertDoesNotExist()
        } finally { controller.close() }
    }

    @Test fun missingAdbHasHonestDropdownGuidanceAndKeepsOnboardingAction() = atMinimumSize {
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("device-selector").performClick()
            compose.onNodeWithTag("device-menu-empty").assertTextEquals("Set up ADB in Settings to connect.")
            compose.onNodeWithTag("refresh-devices").assertDoesNotExist()
            compose.onNodeWithTag("device-menu").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("device-menu").assertDoesNotExist()
            compose.onNodeWithText("Set up ADB").performClick()
            compose.onNodeWithTag("adb-path").assertIsDisplayed()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("console").assertIsDisplayed()
        } finally { controller.close() }
    }
}
