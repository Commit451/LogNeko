package com.commit451.logneko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertTrue

/** Renders the production UI with explicitly synthetic, non-device documentation data. */
class BrandingUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun renamedBrandRendersAndRetainsConsoleAndSetupBehavior() {
        val fixtureRows = listOf(
            LogEntry(1, "11-16 12:00:00.100", 451, 451, LogLevel.INFO, "DemoNetwork", "Synthetic fixture: connection opened"),
            LogEntry(2, "11-16 12:00:00.200", 451, 452, LogLevel.WARN, "DemoNetwork", "Synthetic fixture: retry scheduled"),
            LogEntry(3, "11-16 12:00:00.300", 451, 452, LogLevel.ERROR, "DemoNetwork", "Synthetic fixture: request timed out"),
        )
        val gateway = object : AdbGateway {
            override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-emulator", "device", "Synthetic_demo_emulator"))
            override fun lines(adb: String, serial: String) = emptyFlow<String>()
            override fun records(adb: String, serial: String) = flow {
                fixtureRows.forEach { emit(it) }
                awaitCancellation()
            }
            override suspend fun clear(adb: String, serial: String) = Unit
        }
        val controller = LogcatController(gateway)
        var copied = ""
        try {
            compose.setContent { App(controller, onCopy = { copied = it }) }
            controller.configureAdb()
            compose.waitUntil(10_000) { controller.state.value.visible.size == fixtureRows.size }
            compose.onNodeWithText("LogNeko").assertIsDisplayed()
            val selectedId = controller.state.value.visible.last().id
            compose.onNodeWithTag("log-list").selectAllLogRecords()
            compose.onNodeWithTag("copy-selection").performClick()
            assertTrue(copied.contains("Synthetic fixture: request timed out"))
            val screenshot = File("build/reports/logneko.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", screenshot)

            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("setup").performClick()
            compose.onNodeWithText("Use the Android SDK you already have. LogNeko does not download tools, install anything on your device, or stop your ADB server.").assertExists()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithText("LogNeko").assertIsDisplayed()
            compose.onNodeWithTag("log-$selectedId").assertExists()
            compose.onNodeWithTag("log-detail").assertDoesNotExist()
            compose.onNodeWithTag("selection-count").assertTextEquals("3 selected")
            compose.onNodeWithTag("copy-selection").performClick()
            assertTrue(copied.contains("Synthetic fixture: request timed out"))
        } finally { controller.close() }
    }
}
