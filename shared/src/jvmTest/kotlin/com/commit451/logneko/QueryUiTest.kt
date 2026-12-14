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

/** Production UI driven by synthetic device metadata/logs, never a user's device. */
class QueryUiTest {
    @get:Rule val compose = createComposeRule()
    private fun controller(saved: List<SavedLogFilter> = emptyList(), save: (List<SavedLogFilter>) -> Unit = {}) = LogcatController(object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("fixture", "device", "Synthetic_demo_emulator"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow {
            emit(LogEntry(0, "11-17 12:00:00.100", 451, 452, LogLevel.ERROR, "Network", "Synthetic app message", packageName = "com.example.app"))
            emit(LogEntry(1, "11-17 12:00:00.200", 999, 999, LogLevel.ERROR, "Network", "Synthetic other app mentioning com.example.app", packageName = "com.other.app"))
            awaitCancellation()
        }
        override suspend fun metadata(adb: String, serial: String) = DeviceMetadata(installedPackages = setOf("com.example.app", "com.other.app"))
    }, initialSavedFilters = saved, saveFilters = save)

    private fun start(app: LogcatController) {
        app.configureAdb()
        compose.waitUntil(10_000) { app.state.value.visible.size == 2 && app.state.value.availablePackages.size == 2 }
    }

    @Test fun typingAndKeyboardCompletionInsertAnExplicitDevicePackageFilter() {
        val app = controller()
        try {
            compose.setContent { App(app) }
            start(app)
            val help = compose.onNodeWithText("Same key: OR", substring = true)
            help.assertDoesNotExist()
            compose.onNodeWithTag("search").performClick()
            help.assertIsDisplayed()
            compose.onNodeWithTag("search").performTextInput("pa")
            val first = compose.onNodeWithTag("suggestion-package:").fetchSemanticsNode().boundsInRoot
            assertTrue(help.fetchSemanticsNode().boundsInRoot.bottom <= first.top)
            compose.onNodeWithTag("suggestion-package:").assertIsDisplayed()
            compose.onNodeWithTag("suggestion-package:mine").assertDoesNotExist()
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Enter) }
            compose.waitUntil { app.state.value.filter.search == "package:" }
            compose.onNodeWithTag("suggestion-package:com.example.app").assertIsDisplayed()
            compose.onNodeWithTag("suggestion-package:com.other.app").assertIsDisplayed()
            compose.onNodeWithTag("suggestion-package:mine").assertDoesNotExist()
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Tab) }
            compose.waitUntil { app.state.value.filter.search == "package:com.example.app" && app.state.value.visible.size == 1 }
            assertEquals("com.example.app", app.state.value.visible.single().packageName)
            compose.onNodeWithTag("log-0").assertIsDisplayed()
            compose.onNodeWithTag("log-1").assertDoesNotExist()
            compose.onNodeWithTag("search").performTextClearance()
            compose.onNodeWithTag("search").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Spacebar); keyUp(Key.CtrlLeft) }
            QueryCompletion.keyDescriptions.keys.forEach { compose.onNodeWithTag("suggestion-$it").assertExists() }
            compose.onNodeWithTag("suggestion-package:mine").assertDoesNotExist()
            val screenshot = File("build/reports/query-suggestions.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onNodeWithTag("query-completions").captureToImage().toAwtImage(), "png", screenshot)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("query-completions").assertDoesNotExist()
        } finally { app.close() }
    }

    @Test fun namedFiltersCanBeSavedRestoredAndDeleted() {
        val app = controller()
        val query = "name:\"API errors\" package:com.example.app tag:Network pid:451 level:ERROR"
        try {
            compose.setContent { App(app) }
            compose.onNodeWithTag("search").performTextInput(query)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { app.state.value.filter.compiled.name == "API errors" }
            compose.onNodeWithTag("save-filter").assertDoesNotExist()
            compose.onNodeWithTag("saved-filters").assertDoesNotExist()
            compose.onNodeWithText("Reset").assertDoesNotExist()
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { app.state.value.savedFilters.size == 1 }
            compose.onNodeWithContentDescription("Reset filters").performClick()
            compose.onNodeWithTag("reset-filters").assertDoesNotExist()
            compose.waitUntil { app.state.value.filter.search.isEmpty() }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("saved-API errors").performClick()
            compose.waitUntil { app.state.value.filter.search == query }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("delete-saved-API errors").performClick()
            compose.waitUntil { app.state.value.savedFilters.isEmpty() }
        } finally { app.close() }
    }

    @Test fun setupHasNoMyPackagesConfigurationAndPreservesExplicitQueryOnBack() {
        val app = controller()
        val query = "package:com.example.app"
        try {
            compose.setContent { App(app) }
            start(app)
            compose.onNodeWithTag("search").performTextInput(query)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("configure-mine").assertDoesNotExist()
            compose.onNodeWithTag("settings").performClick()
            compose.onNodeWithTag("setup").performClick()
            compose.onNodeWithTag("adb-path").assertIsDisplayed()
            compose.onNodeWithText("My packages").assertDoesNotExist()
            compose.onNodeWithTag("my-packages").assertDoesNotExist()
            compose.onNodeWithTag("save-my-packages").assertDoesNotExist()
            val screenshot = File("build/reports/adb-setup.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", screenshot)
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("close-settings").performClick()
            compose.onNodeWithTag("search").assertTextContains(query)
            compose.waitUntil { app.state.value.visible.size == 1 }
        } finally { app.close() }
    }

    @Test fun legacySavedShortcutShowsAnErrorAndCanBeRepairedAndResaved() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        var app: LogcatController? = null
        try {
            val settings = DesktopFilterSettings(node)
            settings.saveFilters(listOf(SavedLogFilter("Legacy", LogFilter("name:Legacy"))))
            val child = node.node("savedFilters").node(node.node("savedFilters").childrenNames().single())
            child.put("query", "name:Legacy package:mine")
            node.put("myPackages", "com.example.app") // Inert old preference must not resurrect the alias.
            node.flush()
            val controller = controller(settings.savedFilters(), settings::saveFilters)
            app = controller
            compose.setContent { App(controller) }
            start(controller)
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("saved-Legacy").performClick()
            compose.waitUntil { controller.state.value.queryError != null && controller.state.value.visible.isEmpty() }
            compose.onNodeWithTag("search").assertTextContains("name:Legacy package:mine")
            compose.onNodeWithTag("search").assertTextContains(REMOVED_PACKAGE_ALIAS_MESSAGE).assertIsDisplayed()
            compose.onNodeWithTag("configure-mine").assertDoesNotExist()
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").assertIsNotEnabled()
            assertEquals(Connection.LIVE, controller.state.value.connection)
            val repaired = "name:Legacy package=:com.example.app"
            compose.onNodeWithTag("search").performTextReplacement(repaired)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { controller.state.value.queryError == null && controller.state.value.visible.size == 1 }
            compose.onNodeWithTag("query-suggestions").performClick()
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { controller.state.value.savedFilters.single().filter.search == repaired }
            assertEquals(repaired, child.get("query", ""))
            assertEquals(repaired, DesktopFilterSettings(Preferences.userRoot().node(node.absolutePath())).savedFilters().single().filter.search)
        } finally { app?.close(); node.removeNode(); Preferences.userRoot().flush() }
    }
}
