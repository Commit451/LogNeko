package com.commit451.logneko

import androidx.compose.ui.test.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test

class DesktopUiTest {
    @get:Rule val compose = createComposeRule()
    private val unusedGateway = object : AdbGateway {
        override suspend fun resolve(override: String) = error("No SDK configured")
        override suspend fun devices(adb: String) = emptyList<AdbDevice>()
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
    }

    @Test fun setupNavigationReturnsToConsole() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithText("LogNeko").assertExists()
            compose.onNodeWithText("v${AppVersion.NAME}").assertExists()
            compose.onNodeWithText("Set up Android tools").assertExists()
            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("setup").performClick()
            compose.onNodeWithTag("download-cli").assertIsDisplayed()
            compose.onNodeWithTag("adb-path").assertExists()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("settings-screen").assertIsDisplayed()
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithTag("search").assertExists()
        } finally { controller.close() }
    }

    @Test fun searchTagPidAndResetAreWiredToController() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("tag-filter").assertDoesNotExist()
            compose.onNodeWithTag("pid-filter").assertDoesNotExist()
            compose.onNodeWithTag("search").performTextInput("connection tag:Network pid:451 level:ERROR")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("level-E").assertDoesNotExist()
            compose.waitUntil { controller.state.value.filter == LogFilter("connection tag:Network pid:451 level:ERROR") }
            compose.onNodeWithTag("reset-filters").performClick()
            compose.waitUntil { !controller.state.value.filter.active }
            compose.onNodeWithTag("search").assertTextContains("")
        } finally { controller.close() }
    }

    @Test fun pauseAndResumeSwitchMaterialIconsWithoutChangingTheAction() {
        val gateway = object : AdbGateway by unusedGateway {
            override suspend fun resolve(override: String) = "/test/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("test-emulator", "device", "Test_device"))
            override fun records(adb: String, serial: String) = flow<LogEntry> { awaitCancellation() }
        }
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            controller.configureAdb()
            compose.waitUntil { controller.state.value.selectedSerial == "test-emulator" }

            compose.onNodeWithTag("pause").assertIsEnabled().assertTextEquals("Pause")
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("resume-icon", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("pause").performClick()
            compose.waitUntil { controller.state.value.paused }

            compose.onNodeWithTag("pause").assertTextEquals("Resume")
            compose.onNodeWithTag("resume-icon", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("pause").performClick()
            compose.waitUntil { !controller.state.value.paused }

            compose.onNodeWithTag("pause").assertTextEquals("Pause")
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertIsDisplayed()
        } finally { controller.close() }
    }

    @Test fun clearViewRemovesRowsWithoutShowingConfirmation() {
        val gateway = object : AdbGateway by unusedGateway {
            override suspend fun resolve(override: String) = "/test/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("test-emulator", "device", "Test_device"))
            override fun records(adb: String, serial: String) = flow {
                emit(LogParser.parse("11-16 12:34:56.789 451 452 I Test: before clear", 0)!!)
                awaitCancellation()
            }
        }
        val controller = LogcatController(gateway)
        try {
            compose.setContent { App(controller) }
            controller.configureAdb()
            compose.waitUntil { controller.state.value.visible.size == 1 }
            compose.onNodeWithText("before clear", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Clear view").assertDoesNotExist()
            compose.onNodeWithContentDescription("Clear view").performClick()
            compose.waitUntil { controller.state.value.visible.isEmpty() && controller.state.value.retained == 0 }
            compose.onNodeWithText("before clear", substring = true).assertDoesNotExist()
            compose.onNodeWithText("View cleared. Device logs were not changed.").assertDoesNotExist()
            compose.onNodeWithText("Dismiss").assertDoesNotExist()
        } finally { controller.close() }
    }

    @Test fun onlyLocalClearIsAvailableWithoutADevice() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("clear-device").assertDoesNotExist()
            compose.onNodeWithTag("pause").assertIsNotEnabled().assertTextEquals("Pause")
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("clear-view").assertIsEnabled().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("View cleared. Device logs were not changed.").assertDoesNotExist()
        } finally { controller.close() }
    }
}
