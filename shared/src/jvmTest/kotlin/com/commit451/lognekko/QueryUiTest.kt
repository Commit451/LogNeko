package com.commit451.lognekko

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals

class QueryUiTest {
    @get:Rule val compose = createComposeRule()
    private fun controller() = LogcatController(object : AdbGateway {
        override suspend fun resolve(override: String) = error("No SDK needed in this UI fixture")
        override suspend fun devices(adb: String) = emptyList<AdbDevice>()
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override suspend fun clear(adb: String, serial: String) = Unit
    })

    @Test fun typingAndKeyboardCompletionInsertARealFilter() {
        val app = controller()
        try {
            compose.setContent { App(app) }
            compose.onNodeWithTag("search").performTextInput("pa")
            compose.onNodeWithTag("suggestion-package:").assertIsDisplayed()
            compose.onNodeWithTag("suggestion-package:mine").assertIsDisplayed()
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.Enter) }
            compose.waitUntil { app.state.value.filter.search == "package:mine" }
            compose.onNodeWithTag("configure-mine").assertIsDisplayed()
            compose.onNodeWithTag("search").performTextClearance()
            compose.onNodeWithTag("search").performKeyInput { keyDown(Key.CtrlLeft); pressKey(Key.Spacebar); keyUp(Key.CtrlLeft) }
            QueryCompletion.keyDescriptions.keys.forEach { compose.onNodeWithTag("suggestion-$it").assertExists() }
            val screenshot = File("build/reports/query-suggestions.png")
            screenshot.parentFile.mkdirs()
            ImageIO.write(compose.onNodeWithTag("query-completions").captureToImage().toAwtImage(), "png", screenshot)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("query-completions").assertDoesNotExist()
        } finally { app.close() }
    }
    @Test fun namedFiltersCanBeSavedRestoredAndDeleted() {
        val app = controller()
        val query = "name:\"API errors\" tag:Network level:ERROR"
        try {
            compose.setContent { App(app) }
            compose.onNodeWithTag("search").performTextInput(query)
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.waitUntil { app.state.value.filter.compiled.name == "API errors" }
            compose.onNodeWithTag("save-filter").performClick()
            compose.waitUntil { app.state.value.savedFilters.size == 1 }
            compose.onNodeWithTag("reset-filters").performClick()
            compose.waitUntil { app.state.value.filter.search.isEmpty() }
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("saved-API errors").performClick()
            compose.waitUntil { app.state.value.filter.search == query }
            compose.onNodeWithTag("saved-filters").performClick()
            compose.onNodeWithTag("delete-saved-API errors").performClick()
            compose.waitUntil { app.state.value.savedFilters.isEmpty() }
        } finally { app.close() }
    }
    @Test fun mineConfigurationIsReachableAndSurvivesBackNavigation() {
        val app = controller()
        try {
            compose.setContent { App(app) }
            compose.onNodeWithTag("search").performTextInput("package:mine")
            compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
            compose.onNodeWithTag("configure-mine").performClick()
            compose.onNodeWithTag("my-packages").performScrollTo().performTextInput("com.example.app\ncom.example.app.debug")
            compose.onNodeWithTag("save-my-packages").performScrollTo().performClick()
            compose.waitUntil { app.state.value.myPackages.size == 2 }
            assertEquals(setOf("com.example.app", "com.example.app.debug"), app.state.value.myPackages)
            compose.onNodeWithTag("back").performClick()
            compose.onNodeWithTag("search").assertTextContains("package:mine")
            compose.onNodeWithTag("configure-mine").assertDoesNotExist()
        } finally { app.close() }
    }
}
