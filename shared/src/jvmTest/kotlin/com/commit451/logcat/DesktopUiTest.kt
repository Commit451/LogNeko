package com.commit451.logcat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test

class DesktopUiTest {
    @get:Rule val compose = createComposeRule()
    private val unusedGateway = object : AdbGateway {
        override suspend fun resolve(override: String) = error("No SDK configured")
        override suspend fun devices(adb: String) = emptyList<AdbDevice>()
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    @Test fun setupNavigationReturnsToConsole() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithText("LogNekko").assertExists()
            compose.onNodeWithText("Bring your own ADB.").assertExists()
            compose.onNodeWithTag("setup").performClick()
            compose.onNodeWithTag("adb-path").assertExists()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("search").assertExists()
        } finally { controller.close() }
    }

    @Test fun searchTagPidAndResetAreWiredToController() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("search").performTextInput("connection")
            compose.onNodeWithTag("tag-filter").performTextInput("Network")
            compose.onNodeWithTag("pid-filter").performTextInput("451")
            compose.onNodeWithTag("level-E").performClick()
            compose.waitUntil { controller.state.value.filter == LogFilter("connection", "Network", "451", LogLevel.ERROR) }
            compose.onNodeWithTag("reset-filters").performClick()
            compose.waitUntil { !controller.state.value.filter.active }
            compose.onNodeWithTag("search").assertTextContains("")
        } finally { controller.close() }
    }

    @Test fun noDeviceDisablesDestructiveClear() {
        val controller = LogcatController(unusedGateway)
        try {
            compose.setContent { App(controller) }
            compose.onNodeWithTag("clear-device").assertIsNotEnabled()
            compose.onNodeWithTag("clear-view").performClick()
            compose.waitUntil { controller.state.value.notice?.contains("Device logs were not changed") == true }
        } finally { controller.close() }
    }
}
