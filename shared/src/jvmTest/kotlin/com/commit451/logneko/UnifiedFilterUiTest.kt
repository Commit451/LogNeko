package com.commit451.logneko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.test.*

/** Production Compose UI, with explicitly synthetic log records and isolated preferences. */
class UnifiedFilterUiTest {
    @get:Rule val compose = createComposeRule()
    private val rows = listOf(
        LogEntry(0, "11-17 12:00:00.100", 451, 452, LogLevel.ERROR, "Network", "Synthetic matching record"),
        LogEntry(1, "11-17 12:00:00.200", 1451, 451, LogLevel.ERROR, "Network", "Synthetic decoy mentioning pid:451"),
        LogEntry(2, "11-17 12:00:00.300", 451, 452, LogLevel.ERROR, "Database", "Synthetic wrong-tag record"),
        LogEntry(3, "11-17 12:00:00.400", 999, 451, LogLevel.ERROR, "Other", "Synthetic message mentioning Network pid:451"),
    )
    private val gateway = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-emulator", "device", "Synthetic_demo_emulator"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow { rows.forEach { emit(it) }; awaitCancellation() }
    }

    private fun start(app: LogcatController) {
        app.configureAdb()
        compose.waitUntil(10_000) { app.state.value.visible.size == rows.size }
        compose.onNodeWithTag("tag-filter").assertDoesNotExist()
        compose.onNodeWithTag("pid-filter").assertDoesNotExist()
    }

    @Test fun oneQueryFiltersExactPidAndTagWithCompletionErrorsAndReset() {
        val app = LogcatController(gateway)
        try {
            compose.setContent { App(app) }
            start(app)
            compose.onNodeWithTag("search").performTextInput("tag:Network pi")
            compose.onNodeWithTag("suggestion-pid:").assertIsDisplayed()
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Tab) }
            compose.waitUntil { app.state.value.filter.search == "tag:Network pid:" }
            compose.onNodeWithTag("search").performTextInput("451")
            compose.waitUntil { app.state.value.visible.size == 1 }
            assertEquals(rows.first().message, app.state.value.visible.single().message)
            compose.onNodeWithTag("log-0").assertIsDisplayed()
            compose.onNodeWithTag("log-1").assertDoesNotExist()
            compose.onNodeWithTag("log-2").assertDoesNotExist()
            compose.onNodeWithTag("log-3").assertDoesNotExist()
            val screenshot = File("build/reports/unified-filter.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", screenshot)

            compose.onNodeWithTag("search").performTextReplacement("name:Invalid tag:Network pid:abc")
            compose.waitUntil { app.state.value.queryError != null && app.state.value.visible.isEmpty() }
            compose.onNodeWithTag("search").assertTextContains("PID must be a non-negative whole number", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").assertIsNotEnabled()
            assertEquals(Connection.LIVE, app.state.value.connection)

            compose.onNodeWithTag("search").performTextReplacement("tag:Network pid:999")
            compose.waitUntil { app.state.value.queryError == null }
            compose.onNodeWithText("No matching logs.").assertIsDisplayed()
            compose.onNodeWithTag("search").performTextReplacement("tag:Network -pid:451")
            compose.waitUntil { app.state.value.visible.size == 1 }
            assertEquals(1451, app.state.value.visible.single().pid)
            compose.onNodeWithTag("reset-filters").performClick()
            compose.waitUntil { !app.state.value.filter.active && app.state.value.visible.size == rows.size }
            assertEquals("", app.state.value.filter.search)
        } finally { app.close() }
    }

    @Test fun legacySavedLevelIsVisibleEditableAndResavedWithoutHiddenConstraints() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        var app: LogcatController? = null
        try {
            val settings = DesktopFilterSettings(node)
            settings.saveFilters(listOf(SavedLogFilter("Legacy", LogFilter("name:Legacy tag:Network", LogLevel.FATAL))))
            val controller = LogcatController(gateway, initialSavedFilters = settings.savedFilters(), saveFilters = settings::saveFilters)
            app = controller
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("saved-Legacy").performClick()
            compose.waitUntil { controller.state.value.visible.isEmpty() }
            compose.onNodeWithTag("search").assertTextContains("(name:Legacy tag:Network) & level:FATAL")
            assertEquals(LogLevel.VERBOSE, controller.state.value.filter.minimum)
            compose.onNodeWithTag("search").performTextReplacement("name:Legacy tag:Network level:ERROR")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { controller.state.value.visible.size == 2 }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { controller.state.value.savedFilters.single().filter.search == "name:Legacy tag:Network level:ERROR" }
            assertEquals(controller.state.value.filter, settings.savedFilters().single().filter)
            compose.onNodeWithTag("search").performTextReplacement("name:Legacy tag:Network")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { settings.savedFilters().single().filter.search == "name:Legacy tag:Network" }
            assertEquals(LogLevel.VERBOSE, settings.savedFilters().single().filter.minimum)
        } finally { app?.close(); node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun legacySavedTagAndPidAreVisibleEditableAndResavedWithoutHiddenConstraints() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        var app: LogcatController? = null
        try {
            val settings = DesktopFilterSettings(node)
            settings.saveFilters(listOf(SavedLogFilter("Legacy", LogFilter("name:Legacy"))))
            val child = node.node("savedFilters").node(node.node("savedFilters").childrenNames().single())
            child.put("tag", "Network"); child.put("pid", "451"); child.flush()
            val controller = LogcatController(gateway, initialSavedFilters = settings.savedFilters(), saveFilters = settings::saveFilters)
            app = controller
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("saved-Legacy").performClick()
            compose.waitUntil { controller.state.value.visible.size == 1 }
            compose.onNodeWithTag("search").assertTextContains("(name:Legacy) & tag:Network & pid:451")
            assertEquals(451, controller.state.value.visible.single().pid)

            compose.onNodeWithTag("search").performTextReplacement("name:Legacy tag:Network")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { controller.state.value.visible.size == 2 }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { controller.state.value.savedFilters.single().filter.search == "name:Legacy tag:Network" }
            assertNull(child.get("tag", null)); assertNull(child.get("pid", null))
            val restored = DesktopFilterSettings(Preferences.userRoot().node(node.absolutePath())).savedFilters().single().filter
            assertEquals("name:Legacy tag:Network", restored.search)
            assertEquals(listOf(451, 1451), rows.filter(restored::matches).map { it.pid })
        } finally {
            app?.close()
            node.removeNode(); Preferences.userRoot().flush()
        }
    }
}
