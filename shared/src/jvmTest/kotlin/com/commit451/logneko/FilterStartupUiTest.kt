package com.commit451.logneko

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class FilterStartupUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun loadingErrorAndRetryNeverShowAnUnfilteredConsole() {
        var error by mutableStateOf<String?>(null)
        var retries = 0
        compose.setContent { FilterStartupScreen(false, error) { retries++; error = null } }
        compose.onNodeWithText("Loading saved filters…").assertIsDisplayed()
        compose.onNodeWithTag("console").assertDoesNotExist()
        compose.runOnIdle { error = "Could not load saved filters. Check access, then retry." }
        compose.onNodeWithText("Loading saved filters…").assertDoesNotExist()
        compose.onNodeWithTag("retry-filter-load").assertIsDisplayed().performClick()
        assertEquals(1, retries)
        compose.onNodeWithText("Loading saved filters…").assertIsDisplayed()
        compose.onNodeWithTag("console").assertDoesNotExist()
    }

    @Test fun closingExplainsPendingWritesAndDisablesRetry() {
        compose.setContent { FilterStartupScreen(true, "Prior load failure") {} }
        compose.onNodeWithText("Finishing filter saves…").assertIsDisplayed()
        compose.onNodeWithTag("retry-filter-load").assertDoesNotExist()
        compose.onNodeWithTag("console").assertDoesNotExist()
    }
}
