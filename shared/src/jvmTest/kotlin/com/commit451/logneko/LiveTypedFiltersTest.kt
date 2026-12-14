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

/** A real installed fixture supplies distinct main/worker processes and an actual Java crash. */
class LiveTypedFiltersTest {
    @get:Rule val compose = createComposeRule()
    private val packageName = "com.commit451.logneko.testfixture"

    @Test fun everyTypedFilterWorksAgainstRealDeviceMetadataAndLogRecords() {
        val adb = System.getenv("LOGCAT_TEST_ADB").orEmpty()
        val serial = System.getenv("LOGCAT_TEST_SERIAL").orEmpty()
        val apk = System.getenv("LOGCAT_TEST_FIXTURE_APK").orEmpty()
        assumeTrue("Opt in with an explicit disposable emulator and the test fixture APK.", adb.isNotBlank() && serial.startsWith("emulator-") && apk.isNotBlank())
        assertTrue(File(apk).isFile)
        val gateway = DesktopAdbGateway()
        val app = LogcatController(gateway)
        val token = "typed-${UUID.randomUUID().toString().take(8)}"
        fun command(vararg args: String) = runBlocking { gateway.command(listOf(adb, "-s", serial) + args) }
        fun filter(query: String) {
            compose.onNodeWithTag("search").performTextReplacement(query)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil(5000) { app.state.value.filter.search == query && app.state.value.queryError == null }
        }
        try {
            assertTrue(command("install", "-r", apk).contains("Success"))
            assertTrue(command("shell", "cmd", "package", "path", packageName).contains("package:"))
            compose.setContent { App(app) }
            app.start(adb)
            compose.waitUntil(20_000) { app.state.value.devices.any { it.serial == serial && it.online } }
            app.selectDevice(serial)
            compose.waitUntil(15_000) { app.state.value.selectedSerial == serial && packageName in app.state.value.availablePackages }
            filter("package:$packageName message:$token")
            command("shell", "am", "force-stop", packageName)
            command("shell", "am", "start", "-W", "-n", "$packageName/.EmitterActivity", "--es", "token", token)
            compose.waitUntil(20_000) { app.state.value.visible.size == 5 }
            assertTrue(app.state.value.visible.all { it.packageName == packageName && it.timestampMillis != null && it.uid != null })
            compose.waitUntil(10_000) { app.state.value.visible.any { it.processName == "$packageName:worker" } }

            filter("package=:$packageName process:worker message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 1 }
            assertEquals("FixtureWorker", app.state.value.visible.single().tag)

            filter("package=:$packageName tag:FixtureAlpha tag:FixtureBeta message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 3 }
            filter("package=:$packageName tag:FixtureAlpha level:ERROR message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 1 }
            assertEquals(LogLevel.ERROR, app.state.value.visible.single().level)

            filter("message:\"$token beta warning\"")
            compose.waitUntil(5000) { app.state.value.visible.size == 1 }
            assertEquals("FixtureBeta", app.state.value.visible.single().tag)
            filter("line:$packageName age:1d message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 5 }

            filter("is:stacktrace package=:$packageName message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 1 }
            assertEquals("FixtureTrace", app.state.value.visible.single().tag)
            assertEquals(LogLevel.INFO, app.state.value.visible.single().level)
            assertTrue(app.state.value.visible.single().message.contains('\n'))

            filter("name:\"Fixture errors\" package=:$packageName level:ERROR message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 1 }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { app.state.value.savedFilters.singleOrNull()?.name == "Fixture errors" }

            filter("is:crash package=:$packageName message:$token")
            command("shell", "am", "broadcast", "-n", "$packageName/.CrashReceiver", "--es", "token", token)
            compose.waitUntil(20_000) { app.state.value.visible.any { it.isCrash } }
            assertTrue(app.state.value.visible.any { it.tag == "AndroidRuntime" && it.message.contains("Expected LogNeko fixture crash") })

            filter("package=:$packageName tag:FixtureAlpha tag:FixtureBeta message:$token")
            compose.waitUntil(5000) { app.state.value.visible.size == 3 }
            val selected = app.state.value.visible.last()
            compose.onNodeWithTag("log-${selected.id}").performMouseInput { click() }
            compose.onNodeWithTag("log-identity").assertDoesNotExist()
            assertEquals(packageName, selected.packageName)
            assertEquals(packageName, compose.onNodeWithTag("log-text-${selected.id}", useUnmergedTree = true).logColumnText(LogColumn.PACKAGE))
            val screenshot = File("build/reports/typed-filters-live.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", screenshot)
            println("REAL TYPED FILTERS VERIFIED: package contains/exact, process, tag OR, level, message, line, age, name/save, multiline stacktrace, and an actual fixture-process crash.")
        } finally {
            app.close()
            runBlocking {
                gateway.command(listOf(adb, "-s", serial, "shell", "am", "force-stop", packageName))
                check(gateway.command(listOf(adb, "-s", serial, "uninstall", packageName)).contains("Success"))
            }
            gateway.close()
        }
    }
}
