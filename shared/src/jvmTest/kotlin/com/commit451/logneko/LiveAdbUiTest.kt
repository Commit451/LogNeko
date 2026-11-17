package com.commit451.logneko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.*

/** Opt-in: destructive clearing is restricted to an explicitly selected emulator. */
class LiveAdbUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realDeviceStreamSearchPauseLocalClearAndConfirmedDeviceClear() {
        val adb = System.getenv("LOGCAT_TEST_ADB").orEmpty()
        val serial = System.getenv("LOGCAT_TEST_SERIAL").orEmpty()
        assumeTrue("Set LOGCAT_TEST_ADB and LOGCAT_TEST_SERIAL to opt into emulator integration.", adb.isNotBlank() && serial.startsWith("emulator-"))
        val gateway = DesktopAdbGateway()
        val controller = LogcatController(gateway)
        val token = "verify-${UUID.randomUUID().toString().take(8)}"
        var copied = ""
        fun emit(priority: String, suffix: String) = runBlocking {
            gateway.command(listOf(adb, "-s", serial, "shell", "log", "-p", priority, "-t", "LogcatSmoke", "$token-$suffix"))
        }
        fun dump(): String = runBlocking {
            gateway.command(listOf(adb, "-s", serial, "logcat", "-b", "main", "-d", "-v", "threadtime", "LogcatSmoke:V", "*:S"))
        }
        try {
            compose.setContent { App(controller, onCopy = { copied = it }) }
            controller.start(adb)
            compose.waitUntil(20_000) { controller.state.value.devices.any { it.serial == serial && it.online } }
            controller.selectDevice(serial)
            compose.waitUntil(10_000) { controller.state.value.selectedSerial == serial && controller.state.value.connection == Connection.LIVE }
            compose.onNodeWithTag("search").performTextInput(token)
            emit("i", "info"); emit("w", "warning"); emit("e", "error")
            compose.waitUntil(10_000) { controller.state.value.visible.size == 3 }
            compose.onNodeWithTag("search").performTextReplacement("$token tag:LogcatSmoke")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("level-E").performClick()
            compose.waitUntil(5_000) { controller.state.value.visible.size == 1 }
            assertEquals(LogLevel.ERROR, controller.state.value.visible.single().level)
            val pid = controller.state.value.visible.single().pid.toString()
            compose.onNodeWithTag("search").performTextReplacement("$token tag:LogcatSmoke pid:999999991")
            compose.waitUntil(5_000) { controller.state.value.visible.isEmpty() }
            compose.onNodeWithText("No matching logs.").assertExists()
            compose.onNodeWithTag("search").performTextReplacement("$token tag:LogcatSmoke pid:$pid")
            compose.waitUntil(5_000) { controller.state.value.visible.size == 1 }
            compose.onNodeWithTag("search").performTextReplacement("$token tag:LogcatSmoke")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("level-V").performClick()
            compose.waitUntil(5_000) { controller.state.value.visible.size == 3 }
            val row = controller.state.value.visible.last()
            compose.onNodeWithTag("log-${row.id}").performClick()
            compose.onNodeWithTag("log-detail").assertTextContains("$token-error")
            compose.onNodeWithTag("copy-log").performClick()
            assertTrue(copied.contains("$token-error"))
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertIsDisplayed()
            val pauseScreenshot = File("build/reports/pause-button.png")
            pauseScreenshot.parentFile.mkdirs()
            ImageIO.write(compose.onNodeWithTag("pause").captureToImage().toAwtImage(), "png", pauseScreenshot)
            compose.onNodeWithTag("pause").performClick()
            compose.waitUntil { controller.state.value.paused }
            compose.onNodeWithTag("resume-icon", useUnmergedTree = true).assertIsDisplayed()
            ImageIO.write(compose.onNodeWithTag("pause").captureToImage().toAwtImage(), "png", File("build/reports/resume-button.png"))
            emit("i", "while-paused")
            Thread.sleep(250)
            assertEquals(3, controller.state.value.visible.size)
            compose.onNodeWithTag("pause").performClick()
            compose.waitUntil(5_000) { controller.state.value.visible.size == 4 }
            compose.onNodeWithTag("pause-icon", useUnmergedTree = true).assertIsDisplayed()

            val screenshot = File("build/reports/live-logcat.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", screenshot)

            compose.onNodeWithTag("clear-view").performClick()
            compose.waitUntil(5_000) { controller.state.value.visible.isEmpty() }
            assertTrue(dump().contains(token), "Clear view must not erase the device's logs")
            Thread.sleep(150)
            emit("i", "after-local-clear")
            compose.waitUntil(5_000) { controller.state.value.visible.size == 1 }
            assertTrue(controller.state.value.visible.single().message.endsWith("after-local-clear"))
            compose.onNodeWithTag("clear-device").performClick()
            compose.onNodeWithText("Cancel").performClick()
            assertTrue(dump().contains(token), "Cancelling the confirmation must not clear anything")
            compose.onNodeWithTag("clear-device").performClick()
            compose.onNodeWithTag("confirm-clear-device").performClick()
            compose.waitUntil(10_000) { !controller.state.value.clearing && controller.state.value.notice?.startsWith("Device buffers cleared") == true }
            assertFalse(dump().contains(token), "Read back the real device to prove confirmed clear took effect")
            emit("i", "after-device-clear")
            compose.waitUntil(5_000) { controller.state.value.visible.any { it.message.endsWith("after-device-clear") } }
            compose.onNodeWithTag("setup").performClick()
            compose.onNodeWithText("ADB is ready").assertExists()
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("search").assertTextContains(token)
            println("LIVE ADB VERIFIED: stream, severity/tag/PID/search, copy, pause/resume, local clear preserved device history, cancel preserved device history, confirmed clear read back empty, post-clear streaming, navigation.")
        } finally { controller.close() }
    }
}
