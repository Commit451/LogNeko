package com.commit451.logneko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

/** Recreates production Compose UI and DataStore, with synthetic logs and isolated files. */
@OptIn(ExperimentalTestApi::class)
class ActiveFilterUiTest {
    private val query = "package=:com.example.app tag:Network pid:451 level:WARN age:30s"
    private val expected = LogFilter(query, matchCase = true)
    private fun withApp(file: File, failSave: () -> Boolean = { false }, now: Long = 100_000L,
        block: DesktopComposeUiTest.(LogcatController, DataStoreFilterSettings) -> Unit) =
        runDesktopComposeUiTest(width = 1060, height = 640) {
            val owner = DesktopFilterStore(file)
            val settings = owner.settings
            val initial = runBlocking { settings.data.first() }
            val app = LogcatController(object : AdbGateway {
                override suspend fun resolve(override: String) = "/synthetic/adb"
                override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic", "device", "Synthetic_device"))
                override fun lines(adb: String, serial: String) = emptyFlow<String>()
                override fun records(adb: String, serial: String) = flow {
                    val row = LogEntry(0, "11-17 12:00:00.000", 451, 452, LogLevel.ERROR, "Network", "Synthetic matching log",
                        timestampMillis = 90_000L, packageName = "com.example.app")
                    emit(row)
                    emit(row.copy(tag = "network", message = "Synthetic lowercase log"))
                    emit(row.copy(pid = 999))
                    emit(row.copy(level = LogLevel.DEBUG))
                    emit(row.copy(packageName = "com.other.app"))
                    emit(row.copy(timestampMillis = 69_000L, message = "Synthetic expired log"))
                    awaitCancellation()
                }
            }, initialFilter = initial.activeFilter, saveActiveFilter = {
                if (failSave()) error("Synthetic disk failure")
                settings.saveActiveFilter(it)
            }, initialSavedFilters = initial.savedFilters, saveFilters = settings::saveFilters, clock = { now })
            try {
                setContent { App(app) }
                block(app, settings)
            } finally { runBlocking { app.closeAndJoin(); owner.close() } }
        }
    private fun DesktopComposeUiTest.start(app: LogcatController) {
        app.configureAdb()
        waitUntil(timeoutMillis = 10_000) { app.state.value.retained == 6 }
    }
    private fun DesktopComposeUiTest.dismissCompletion() {
        onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
    }
    private fun DesktopComposeUiTest.awaitSaved(settings: DataStoreFilterSettings, filter: LogFilter) {
        waitUntil(timeoutMillis = 5_000) { runBlocking { settings.activeFilter() } == filter }
    }

    @Test fun unnamedPackageAgeAndCaseSurviveReopeningThenResetSurvivesAnotherLaunch() = withFilterFile { file ->
        withApp(file) { app, settings ->
            start(app)
            onNodeWithTag("search").performTextInput(query)
            dismissCompletion()
            inLogViewSettings { onNodeWithText("Match case").performClick() }
            waitUntil { app.state.value.filter == expected && app.state.value.visible.size == 1 }
            awaitSaved(settings, expected)
            assertTrue(runBlocking { settings.savedFilters() }.isEmpty(), "No named Save was required")
        }
        withApp(file) { app, settings ->
            assertEquals(expected, app.state.value.filter, "Restored before connecting to a device")
            onNodeWithTag("search").assertTextContains(query)
            inLogViewSettings { onNodeWithText("Match case").assertIsOn() }
            start(app)
            waitUntil { app.state.value.visible.size == 1 }
            onNodeWithTag("log-0").assertIsDisplayed()
            onNodeWithTag("log-1").assertDoesNotExist()
            onNodeWithTag("log-4").assertDoesNotExist() // Wrong package.
            onNodeWithTag("log-5").assertDoesNotExist() // Older than 30 seconds.
            val screenshot = File("build/reports/restored-filters.png").apply { parentFile.mkdirs() }
            ImageIO.write(onNodeWithTag("console").captureToImage().toAwtImage(), "png", screenshot)
            onNodeWithTag("reset-filters").performClick()
            waitUntil { app.state.value.visible.size == 6 }
            awaitSaved(settings, LogFilter())
        }
        withApp(file) { app, _ ->
            inLogViewSettings { onNodeWithText("Match case").assertIsOff() }
            onNodeWithTag("reset-filters").assertDoesNotExist()
            assertEquals(LogFilter(), app.state.value.filter)
            start(app)
            waitUntil { app.state.value.visible.size == 6 }
        }
    }

    @Test fun choosingAPresetIsRememberedButEditingOrResettingDoesNotOverwriteIt() = withFilterFile { file ->
        val preset = SavedLogFilter("Errors", expected.copy(search = "name:Errors $query"))
        withFilterStore(file) { it.saveFilters(listOf(preset)) }
        withApp(file) { app, settings ->
            onNodeWithTag("query-suggestions").performClick()
            onNodeWithTag("saved-filters").performClick()
            onNodeWithTag("saved-Errors").performClick()
            waitUntil { app.state.value.filter == preset.filter }
            awaitSaved(settings, preset.filter)
        }
        withApp(file) { app, settings ->
            onNodeWithTag("search").assertTextContains(preset.filter.search)
            inLogViewSettings { onNodeWithText("Match case").assertIsOn() }
            start(app)
            waitUntil { app.state.value.visible.size == 1 }
            onNodeWithTag("search").performTextReplacement("tag:")
            dismissCompletion()
            waitUntil { app.state.value.queryError != null }
            assertEquals(listOf(preset), runBlocking { settings.savedFilters() })
            // No explicit wait for persistence: closing must drain this last edit.
        }
        withApp(file) { app, settings ->
            onNodeWithTag("search").assertTextContains("tag:")
            assertNotNull(app.state.value.queryError)
            start(app)
            assertTrue(app.state.value.visible.isEmpty())
            onNodeWithTag("reset-filters").performClick()
            waitUntil { app.state.value.visible.size == 6 }
            assertEquals(listOf(preset), runBlocking { settings.savedFilters() })
        }
    }

    @Test fun autocompleteIsRememberedAndAFailedSaveIsVisibleWithoutBlockingEdits() = withFilterFile { file ->
        var fail = true
        withApp(file, failSave = { fail }) { app, settings ->
            start(app)
            onNodeWithTag("search").performTextInput("lev")
            onNodeWithTag("search").performKeyInput { pressKey(Key.Enter) }
            waitUntil { app.state.value.filter.search == "level:" }
            onNodeWithTag("filter-settings-error").assertTextContains("Synthetic disk failure", substring = true)
            runOnIdle { fail = false }
            onNodeWithTag("suggestion-level:WARN").performClick()
            waitUntil { app.state.value.visible.size == 5 }
            awaitSaved(settings, LogFilter("level:WARN"))
            waitUntil { app.state.value.filterSettingsError == null }
            onNodeWithTag("filter-settings-error").assertDoesNotExist()
        }
        withApp(file) { app, _ ->
            onNodeWithTag("search").assertTextContains("level:WARN")
            start(app)
            waitUntil { app.state.value.visible.size == 5 }
            onNodeWithTag("log-3").assertDoesNotExist()
        }
    }

    @Test fun ageThirtySecondsUsesTheNewLaunchClockRatherThanTheOldCutoff() = withFilterFile { file ->
        withApp(file) { app, _ ->
            start(app)
            onNodeWithTag("search").performTextInput(query)
            dismissCompletion()
            waitUntil { app.state.value.visible.size == 2 }
        }
        withApp(file, now = 131_000L) { app, _ ->
            assertEquals(query, app.state.value.filter.search)
            start(app)
            waitUntil { app.state.value.visible.isEmpty() }
            onNodeWithText("No matching logs.").assertIsDisplayed()
            assertTrue(app.state.value.filter.compiled.hasAge)
        }
    }
}
