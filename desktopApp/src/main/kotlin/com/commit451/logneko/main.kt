package com.commit451.logneko

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.prefs.Preferences

fun main(args: Array<String>) {
    // Match Compose's system theme before AWT initializes; macOS otherwise defaults to light chrome.
    System.setProperty("apple.awt.application.appearance", "system")
    if (args.contentEquals(arrayOf("--version"))) {
        println("LogNeko ${AppVersion.NAME}")
        return
    }
    launchUi()
}

private fun launchUi() = application {
    // Retain the storage path so the bundle/package rename does not reset saved settings.
    val preferences = remember { Preferences.userRoot().node("com/commit451/logcat") }
    val gateway = remember { DesktopAdbGateway() }
    val filterSettings = remember { DesktopFilterSettings(preferences) }
    val columnSettings = remember { DesktopColumnSettings(preferences) }
    val viewSettings = remember { DesktopViewSettings(preferences) }
    val controller = remember {
        LogcatController(gateway, saveAdbOverride = { preferences.put("adbPath", it) },
            initialSavedFilters = filterSettings.savedFilters(), saveFilters = filterSettings::saveFilters,
            initialVisibleColumns = columnSettings.visibleColumns(), saveVisibleColumns = columnSettings::saveVisibleColumns,
            initialIncludeDateInTime = columnSettings.includeDateInTime(), saveIncludeDateInTime = columnSettings::saveIncludeDateInTime,
            initialSoftWrap = viewSettings.softWrap(), saveSoftWrap = viewSettings::saveSoftWrap)
    }
    DisposableEffect(controller) {
        val shutdown = Thread({ controller.close(); gateway.close() }, "logcat-shutdown")
        Runtime.getRuntime().addShutdownHook(shutdown)
        controller.start(preferences.get("adbPath", ""))
        onDispose {
            controller.close()
            gateway.close()
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdown) }
        }
    }
    Window(
        onCloseRequest = { controller.close(); gateway.close(); exitApplication() },
        title = "LogNeko",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
    ) {
        window.minimumSize = Dimension(1060, 640)
        App(controller, onCopy = { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) })
    }
}
