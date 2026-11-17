package com.commit451.logneko

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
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
    // Keep existing non-filter settings and import legacy filters once into DataStore.
    val preferences = remember { Preferences.userRoot().node("com/commit451/logcat") }
    val gateway = remember { DesktopAdbGateway() }
    val filterStore = remember { DesktopFilterStore(legacy = preferences) }
    val columnSettings = remember { DesktopColumnSettings(preferences) }
    val viewSettings = remember { DesktopViewSettings(preferences) }
    val scope = rememberCoroutineScope()
    val closing = remember { AtomicBoolean(false) }
    val controllerRef = remember { AtomicReference<LogcatController?>(null) }
    var controller by remember { mutableStateOf<LogcatController?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }

    LaunchedEffect(filterStore, loadAttempt) {
        loadError = null
        try {
            // Never flash an unfiltered console or start capture before storage loads.
            val filters = filterStore.settings.data.first()
            if (closing.get()) return@LaunchedEffect
            val app = LogcatController(gateway, saveAdbOverride = { preferences.put("adbPath", it) },
                initialFilter = filters.activeFilter, saveActiveFilter = filterStore.settings::saveActiveFilter,
                initialSavedFilters = filters.savedFilters, saveFilters = filterStore.settings::saveFilters,
                initialVisibleColumns = columnSettings.visibleColumns(), saveVisibleColumns = columnSettings::saveVisibleColumns,
                initialIncludeDateInTime = columnSettings.includeDateInTime(), saveIncludeDateInTime = columnSettings::saveIncludeDateInTime,
                initialSoftWrap = viewSettings.softWrap(), saveSoftWrap = viewSettings::saveSoftWrap)
            controllerRef.set(app)
            if (closing.get()) { app.close(); return@LaunchedEffect }
            controller = app
            app.start(preferences.get("adbPath", ""))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            // Do not overwrite unreadable settings with defaults or show broader logs.
            loadError = "Could not load saved filters. Check access to ${filterStore.file.absolutePath}, then retry."
        }
    }

    DisposableEffect(filterStore) {
        val shutdown = Thread({
            closing.set(true)
            controllerRef.get()?.close()
            gateway.close()
            runBlocking {
                controllerRef.get()?.closeAndJoin()
                filterStore.close()
            }
        }, "logcat-shutdown")
        Runtime.getRuntime().addShutdownHook(shutdown)
        onDispose {
            closing.set(true)
            controllerRef.get()?.close()
            gateway.close()
            // Retain the hook for OS/application exits that bypass onCloseRequest;
            // DataStore must outlive accepted asynchronous writes.
        }
    }
    Window(
        onCloseRequest = {
            if (closing.compareAndSet(false, true)) {
                finishing = true
                controllerRef.get()?.close()
                gateway.close()
                scope.launch {
                    controllerRef.get()?.closeAndJoin()
                    filterStore.close()
                    exitApplication()
                }
            }
        },
        title = "LogNeko",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
    ) {
        window.minimumSize = Dimension(1060, 640)
        val app = controller
        if (app != null && !finishing) {
            App(app, onCopy = { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) })
        } else FilterStartupScreen(finishing, loadError, onRetry = { loadAttempt++ })
    }
}
