package com.commit451.logneko

import androidx.compose.ui.test.*

internal fun SemanticsNodeInteractionsProvider.inLogViewSettings(check: SemanticsNodeInteractionsProvider.() -> Unit) {
    onNodeWithTag("settings").performClick()
    check()
    onNodeWithTag("close-settings").performClick()
}
