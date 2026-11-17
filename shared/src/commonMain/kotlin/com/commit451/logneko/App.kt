package com.commit451.logneko

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.ui.NavDisplay
import kotlinx.serialization.Serializable

@Serializable
private sealed interface Route : NavKey {
    @Serializable data object Console : Route
    @Serializable data object Setup : Route
}

@Composable
fun App(controller: LogcatController, onCopy: (String) -> Unit = {}) {
    val state by controller.state.collectAsState()
    val stack = rememberSerializable(serializer = NavBackStackSerializer<Route>()) { NavBackStack<Route>(Route.Console) }
    val back: () -> Unit = { if (stack.size > 1) stack.removeLastOrNull() }
    LogcatTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            NavDisplay(
                backStack = stack,
                onBack = back,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                entryProvider = entryProvider {
                    entry<Route.Console> {
                        ConsoleScreen(state, controller, onSetup = { stack.add(Route.Setup) }, onCopy = onCopy)
                    }
                    entry<Route.Setup> { SetupScreen(state, controller::configureAdb, controller::configureMyPackages, back) }
                },
            )
        }
    }
}

@Composable
internal fun ConsoleScreen(state: LogcatState, controller: LogcatController, onSetup: () -> Unit, onCopy: (String) -> Unit) {
    var clearTarget by remember { mutableStateOf<AdbDevice?>(null) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val selected = state.visible.firstOrNull { it.id == selectedId }

    Column(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && (event.isMetaPressed || event.isCtrlPressed)) {
            when (event.key) {
                Key.F -> { searchFocus.requestFocus(); true }
                Key.K -> { controller.clearView(); true }
                Key.P -> { controller.togglePause(); true }
                else -> false
            }
        } else false
    }) {
        Header(onSetup, onSettings = { showSettings = true })
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.weight(1f)) {
            Sidebar(state, controller)
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Log stream", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(if (state.paused) "Paused view · still capturing" else connectionLabel(state.connection), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { controller.togglePause() }, enabled = state.selectedSerial != null, modifier = Modifier.testTag("pause")) {
                        Icon(
                            imageVector = if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null, // The adjacent label names the action.
                            modifier = Modifier.size(ButtonDefaults.IconSize).testTag(if (state.paused) "resume-icon" else "pause-icon"),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(if (state.paused) "Resume" else "Pause")
                    }
                    FilterChip(selected = state.follow, onClick = { controller.toggleFollow() }, label = { Text("Follow") })
                    OutlinedButton(onClick = { controller.clearView() }, modifier = Modifier.testTag("clear-view")) { Text("Clear view") }
                    TextButton(onClick = { clearTarget = state.selectedDevice }, enabled = state.selectedDevice?.online == true && !state.clearing, modifier = Modifier.testTag("clear-device")) { Text(if (state.clearing) "Clearing…" else "Clear device") }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { FilterQueryField(state, controller, searchFocus) }
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = state.filter.tag, onValueChange = { controller.setFilter(state.filter.copy(tag = it)) }, modifier = Modifier.width(150.dp).testTag("tag-filter"), label = { Text("Tag contains") }, singleLine = true)
                    OutlinedTextField(value = state.filter.pid, onValueChange = { controller.setFilter(state.filter.copy(pid = it)) }, modifier = Modifier.width(96.dp).testTag("pid-filter"), label = { Text("PID") }, singleLine = true, isError = state.filter.pidValidation != null)
                    FilterChip(selected = state.filter.matchCase, onClick = { controller.setFilter(state.filter.copy(matchCase = !state.filter.matchCase)) }, label = { Text("Match case") })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { controller.saveCurrentFilter() }, enabled = state.filter.compiled.name != null && state.filter.validation == null && state.queryError == null, modifier = Modifier.testTag("save-filter")) { Text("Save") }
                    SavedFiltersMenu(state, controller)
                    TextButton(onClick = { controller.setFilter(LogFilter()) }, enabled = state.filter.active, modifier = Modifier.testTag("reset-filters")) { Text("Reset") }
                }
                if (state.filter.compiled.usesMine && state.myPackages.isEmpty()) {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("package:mine needs your application IDs.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onSetup, modifier = Modifier.testTag("configure-mine")) { Text("Set up My packages") }
                    }
                }
                if (state.filter.compiled.needsIdentity) state.metadataWarning?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                (state.error ?: state.notice)?.let { message ->
                    Row(Modifier.fillMaxWidth().background(if (state.error != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = if (state.error != null) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
                        TextButton(onClick = { controller.dismissMessage() }) { Text("Dismiss") }
                    }
                }
                LogTable(state, selectedId, onSelect = { selectedId = it }, onSetup, onSettings = { showSettings = true }, modifier = Modifier.weight(1f))
                if (selected != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 18.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${selected.level.label.uppercase()}  /  ${selected.tag}  /  PID ${selected.pid ?: "—"}", Modifier.weight(1f), fontFamily = Mono, fontSize = 11.sp, color = levelColor(selected.level))
                            TextButton(onClick = { onCopy(selected.asText()) }, modifier = Modifier.testTag("copy-log")) { Text("Copy") }
                            TextButton(onClick = { selectedId = null }) { Text("Close") }
                        }
                        Text("Package: ${selected.packageName ?: "unknown"}\nProcess: ${selected.processName ?: "unknown"}   ·   UID: ${selected.uid ?: "—"}", Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("log-identity"), fontFamily = Mono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer { Text(selected.message, Modifier.fillMaxWidth().heightIn(max = 130.dp).verticalScroll(rememberScrollState()).testTag("log-detail"), fontFamily = Mono, fontSize = 12.sp) }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${state.visible.size} shown  /  ${state.retained} buffered${if (state.evicted > 0) "  /  ${state.evicted} rotated" else ""}", fontFamily = Mono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("log-count"))
                    Text("LOCAL ONLY  ·  ${if (state.paused) "VIEW PAUSED" else "MAIN + SYSTEM + CRASH"}", fontSize = 10.sp, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (showSettings) {
        ColumnSettingsDialog(
            visibleColumns = state.visibleColumns,
            includeDateInTime = state.includeDateInTime,
            error = state.columnSettingsError,
            onColumnVisible = { column, visible -> controller.setColumnVisible(column, visible) },
            onIncludeDateInTime = { controller.setIncludeDateInTime(it) },
            onDismiss = { showSettings = false },
        )
    }
    clearTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { clearTarget = null },
            title = { Text("Clear device logs?") },
            text = { Text("Erase the main, system, and crash Logcat buffers on ${target.displayName} (${target.serial}). Other tools reading this device will also lose that history. This cannot be undone.\n\nUse Clear view if you only want to empty this window.") },
            confirmButton = { Button(onClick = { controller.clearDevice(target.serial); clearTarget = null }, modifier = Modifier.testTag("confirm-clear-device")) { Text("Clear device logs") } },
            dismissButton = { TextButton(onClick = { clearTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(onSetup: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text(">_", Modifier.padding(horizontal = 12.dp, vertical = 9.dp), fontFamily = Mono, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("LogNeko", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("v${AppVersion.NAME}", fontFamily = Mono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("A LITTLE LESS NOISE.", fontSize = 10.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("⌘ / Ctrl  F search   K clear   P pause", fontFamily = Mono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onSetup, modifier = Modifier.testTag("setup")) { Text("ADB setup") }
        IconButton(onClick = onSettings, modifier = Modifier.testTag("settings")) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings")
        }
    }
}

@Composable
private fun Sidebar(state: LogcatState, controller: LogcatController) {
    Column(Modifier.width(206.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            SectionLabel("DEVICES")
            TextButton(onClick = { controller.refresh() }, enabled = !state.scanning, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Refresh", fontSize = 11.sp) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (state.devices.isEmpty()) {
                Text(if (state.adbPath == null) "Set up ADB to connect." else "No devices found.\nConnect a device or start an emulator.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 12.dp))
            }
            state.devices.forEach { device ->
                val selected = state.selectedSerial == device.serial
                Surface(onClick = { controller.selectDevice(device.serial) }, enabled = device.online, color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag("device-${device.serial}")) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(device.displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        Text(device.serial, fontFamily = Mono, fontSize = 10.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${if (device.online) "●" else "○"}  ${device.statusLabel}", fontSize = 10.sp, color = if (device.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            SectionLabel("MINIMUM LEVEL")
            Spacer(Modifier.height(10.dp))
            LogLevel.entries.filter { it != LogLevel.UNKNOWN }.forEach { level ->
                val selected = state.filter.minimum == level
                Surface(onClick = { controller.setFilter(state.filter.copy(minimum = level)) }, shape = RoundedCornerShape(8.dp), color = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("level-${level.letter}")) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(level.letter, Modifier.width(26.dp), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = levelColor(level))
                        Text(if (level == LogLevel.VERBOSE) "All levels" else "${level.label} and up", fontSize = 12.sp)
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(14.dp))
        Text("YOUR LOGS STAY HERE", fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.primary)
        Text("50,000 rows · 16M text cap\nIn memory. Never uploaded.", Modifier.padding(top = 6.dp), fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionLabel(text: String) { Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun LogTable(state: LogcatState, selectedId: Long?, onSelect: (Long) -> Unit, onSetup: () -> Unit, onSettings: () -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    val columns = remember(state.visibleColumns) { LogColumn.entries.filter { it in state.visibleColumns } }
    LaunchedEffect(state.visible.lastOrNull()?.id, state.follow, state.paused, state.filter, columns) {
        if (columns.isNotEmpty() && state.follow && !state.paused && state.visible.isNotEmpty()) listState.scrollToItem(state.visible.lastIndex)
    }
    Column(modifier.fillMaxWidth()) {
        if (columns.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 9.dp)) {
            columns.forEach { column ->
                Text(
                    if (column == LogColumn.LEVEL) "LVL" else column.label.uppercase(),
                    columnModifier(column, state.includeDateInTime).testTag("column-header-${column.key}"),
                    fontSize = 10.sp, letterSpacing = 0.6.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (columns.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("All columns are hidden.", style = MaterialTheme.typography.titleLarge)
                    Text("Choose a column to see your logs. Hiding columns does not change capture or filters.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Button(onClick = onSettings, modifier = Modifier.testTag("show-column-settings")) { Text("Show column settings") }
                }
            }
        } else if (state.visible.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(">_", fontFamily = Mono, fontSize = 34.sp, color = MaterialTheme.colorScheme.primary)
                    val (title, detail) = when {
                        state.queryError != null -> "Check your filter query." to state.queryError
                        state.adbPath == null -> "Bring your own ADB." to "LogNeko uses the Android SDK already installed on your computer."
                        state.selectedSerial == null -> "Ready when your device is." to "Connect an Android device with USB debugging enabled, or start an emulator."
                        state.connection == Connection.DISCONNECTED -> "Device disconnected." to "Reconnect it and authorize USB debugging. We'll pick it back up."
                        state.connection == Connection.ERROR -> "Couldn't read logs." to "Check the error above, then refresh the device list."
                        state.filter.active -> "No matching logs." to "Try a broader search, a different level, or reset your filters."
                        state.paused -> "View paused." to "Resume to see logs arriving in the background."
                        else -> "Listening for logs…" to "New device logs will appear here. Click a row to inspect and copy it."
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (state.adbPath == null) Button(onClick = onSetup) { Text("Set up ADB") }
                }
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("log-list")) {
                items(state.visible, key = { it.id }) { entry ->
                    val bg = when {
                        selectedId == entry.id -> MaterialTheme.colorScheme.primaryContainer
                        entry.id % 2L == 0L -> MaterialTheme.colorScheme.surfaceContainerLowest
                        else -> MaterialTheme.colorScheme.surface
                    }
                    Row(Modifier.fillMaxWidth().background(bg).clickable { onSelect(entry.id) }.padding(horizontal = 16.dp, vertical = 5.dp).testTag("log-${entry.id}"), verticalAlignment = Alignment.CenterVertically) {
                        columns.forEach { column ->
                            val color = when (column) {
                                LogColumn.LEVEL, LogColumn.TAG -> levelColor(entry.level)
                                LogColumn.MESSAGE -> MaterialTheme.colorScheme.onSurface
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(
                                entry.columnText(column, state.includeDateInTime),
                                columnModifier(column, state.includeDateInTime).padding(end = 8.dp).testTag("column-cell-${column.key}-${entry.id}"),
                                fontFamily = Mono, fontSize = if (column == LogColumn.MESSAGE) 12.sp else 11.sp,
                                color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Share widths between headers and cells so hidden columns leave no gaps. */
private fun RowScope.columnModifier(column: LogColumn, includeDateInTime: Boolean): Modifier = when (column) {
    LogColumn.TIME -> Modifier.width(if (includeDateInTime) 146.dp else 104.dp)
    LogColumn.LEVEL -> Modifier.width(32.dp)
    LogColumn.PID_TID -> Modifier.width(100.dp)
    LogColumn.TAG -> Modifier.width(150.dp)
    LogColumn.PACKAGE -> Modifier.width(180.dp)
    LogColumn.MESSAGE -> Modifier.weight(1f)
}

private fun LogEntry.columnText(column: LogColumn, includeDateInTime: Boolean): String = when (column) {
    LogColumn.TIME -> formatLogTimestamp(timestamp, includeDateInTime)
    LogColumn.LEVEL -> level.letter
    LogColumn.PID_TID -> "${pid ?: "—"} / ${tid ?: "—"}"
    LogColumn.TAG -> tag
    LogColumn.PACKAGE -> packageName ?: "—"
    LogColumn.MESSAGE -> message
}

private fun connectionLabel(connection: Connection): String = when (connection) {
    Connection.SETUP -> "Waiting for ADB setup"
    Connection.IDLE -> "Waiting for a device"
    Connection.CONNECTING -> "Connecting…"
    Connection.LIVE -> "● Live · listening to your device"
    Connection.DISCONNECTED -> "Disconnected · waiting to reconnect"
    Connection.ERROR -> "Connection needs attention"
}

@Composable
private fun SetupScreen(state: LogcatState, onApply: (String) -> Unit, onMyPackages: (String) -> Unit, onBack: () -> Unit) {
    var path by remember { mutableStateOf(state.adbPath.orEmpty()) }
    var myPackages by remember { mutableStateOf(state.myPackages.sorted().joinToString("\n")) }
    Column(Modifier.fillMaxSize().padding(28.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("back")) { Text("← Back to logs") }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SectionLabel("LOCAL TOOLS, ZERO CLOUD")
                Text("ADB setup", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("Use the Android SDK you already have. LogNeko does not download tools, install anything on your device, or stop your ADB server.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (state.adbPath != null) "ADB is ready" else "Locate Android Debug Bridge", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        state.adbPath?.let { SelectionContainer { Text(it, fontFamily = Mono, fontSize = 12.sp) } }
                        Text("Auto-detection checks ANDROID_HOME, ANDROID_SDK_ROOT, PATH, and standard Android Studio SDK folders on macOS, Windows, and Linux.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(value = path, onValueChange = { path = it }, modifier = Modifier.fillMaxWidth().testTag("adb-path"), label = { Text("ADB executable or SDK folder") }, placeholder = { Text("Leave blank to auto-detect") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { onApply(path) }, enabled = !state.scanning, modifier = Modifier.testTag("apply-adb")) { Text(if (state.scanning) "Checking…" else "Use this path") }
                    OutlinedButton(onClick = { path = ""; onApply("") }, enabled = !state.scanning) { Text("Auto-detect") }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("My packages", style = MaterialTheme.typography.titleMedium)
                Text("LogNeko is not attached to an Android Studio project. Enter your application IDs to define package:mine. Separate IDs with commas or newlines; include each build variant you use.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = myPackages, onValueChange = { myPackages = it }, modifier = Modifier.fillMaxWidth().testTag("my-packages"), label = { Text("Application IDs") }, placeholder = { Text("com.example.app\ncom.example.app.debug") }, minLines = 2, maxLines = 4)
                Button(onClick = { onMyPackages(myPackages) }, modifier = Modifier.testTag("save-my-packages")) { Text("Save My packages") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("On your device", style = MaterialTheme.typography.titleMedium)
                Text("Enable Developer options → USB debugging, connect your device, and accept its authorization prompt. Running emulators appear automatically. Already-connected wireless ADB devices work too.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Privacy & storage", style = MaterialTheme.typography.titleMedium)
                Text("Your ADB path, My packages, explicitly saved filters, and column display settings are stored locally. Logs stay in memory, limited to 50,000 entries or 16 million text characters. Closing LogNeko discards them. A fresh connection loads the most recent 2,000 entries. Package/process identities come from device metadata; unavailable or ambiguous names stay unknown. No account, telemetry, or cloud service.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
