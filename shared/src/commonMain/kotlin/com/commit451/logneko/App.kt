package com.commit451.logneko

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.ui.NavDisplay
import kotlinx.serialization.Serializable
import kotlinx.coroutines.launch

@Serializable
private sealed interface Route : NavKey {
    @Serializable data object Console : Route
    @Serializable data object Settings : Route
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
                        ConsoleScreen(state, controller, onSetup = { stack.add(Route.Setup) }, onSettings = { stack.add(Route.Settings) }, onCopy = onCopy)
                    }
                    entry<Route.Settings> {
                        SettingsScreen(
                            matchCase = state.filter.matchCase,
                            softWrap = state.effectiveSoftWrap,
                            softWrapForced = state.softWrapForced,
                            onMatchCase = { controller.setFilter(state.filter.copy(matchCase = it)) },
                            onSoftWrap = { controller.setSoftWrap(it) },
                            visibleColumns = state.visibleColumns,
                            includeDateInTime = state.includeDateInTime,
                            error = state.columnSettingsError,
                            onColumnVisible = { column, visible -> controller.setColumnVisible(column, visible) },
                            onIncludeDateInTime = { controller.setIncludeDateInTime(it) },
                            onSetup = { stack.add(Route.Setup) },
                            onClose = back,
                        )
                    }
                    entry<Route.Setup> { SetupScreen(state, controller::configureAdb, back) }
                },
            )
        }
    }
}

@Composable
internal fun ConsoleScreen(state: LogcatState, controller: LogcatController, onSetup: () -> Unit, onSettings: () -> Unit, onCopy: (String) -> Unit) {
    val selection = rememberSaveable(state.selectedSerial, state.filter, state.visibleColumns.isEmpty(), saver = LogSelectionState.Saver) { LogSelectionState() }
    val selectedRows = selection.range?.entriesIn(state.visible).orEmpty()
    val searchFocus = remember { FocusRequester() }

    Column(Modifier.fillMaxSize().testTag("console").onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && (event.isMetaPressed || event.isCtrlPressed)) {
            when (event.key) {
                Key.F -> { searchFocus.requestFocus(); true }
                Key.K -> { controller.clearView(); true }
                Key.P -> { controller.togglePause(); true }
                else -> false
            }
        } else false
    }) {
        Header(onSettings) {
            DeviceSelector(state, onSelect = { controller.selectDevice(it) }, onRefresh = { controller.refresh() })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { FilterQueryField(state, controller, searchFocus) }
                // Align with the input itself, independent of any validation text below it.
                Row(
                    Modifier.align(Alignment.Top).padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedRows.isNotEmpty() && selection.textRange?.collapsed != true) {
                        Text(if (selection.textRange != null) "Text selected" else "${selectedRows.size} selected", fontSize = 11.sp, modifier = Modifier.testTag("selection-count"))
                        TextButton(onClick = { selection.copyText(state.visible).takeIf { it.isNotEmpty() }?.let(onCopy) }, modifier = Modifier.testTag("copy-selection")) { Text("Copy") }
                        TextButton(onClick = { selection.clear() }, modifier = Modifier.testTag("clear-selection")) { Text("Deselect") }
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
                    IconButton(onClick = { controller.clearView() }, modifier = Modifier.testTag("clear-view")) {
                        Icon(Icons.Filled.Delete, contentDescription = "Clear view")
                    }
                }
            }
            if (state.filter.compiled.needsIdentity) state.metadataWarning?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            state.viewSettingsError?.let { Text(it, Modifier.padding(horizontal = 20.dp).testTag("view-settings-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            state.filterSettingsError?.let { Text(it, Modifier.padding(horizontal = 20.dp).testTag("filter-settings-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (state.softWrapForced) Text("Soft wrap is required while a visible line exceeds 100,000 characters.",
                Modifier.padding(horizontal = 20.dp).testTag("soft-wrap-required"), style = MaterialTheme.typography.bodySmall)
            (state.error ?: state.notice)?.let { message ->
                Row(Modifier.fillMaxWidth().background(if (state.error != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = if (state.error != null) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = { controller.dismissMessage() }) { Text("Dismiss") }
                }
            }
            LogTable(state, selection, onCopy, onSetup, onSettings, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Header(onSettings: () -> Unit, deviceSelector: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text(">_", Modifier.padding(horizontal = 12.dp, vertical = 9.dp), fontFamily = Mono, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("LogNeko", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("v${AppVersion.NAME}", fontFamily = Mono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("A LITTLE LESS NOISE.", fontSize = 10.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.weight(1f)) { deviceSelector() }
        IconButton(onClick = onSettings, modifier = Modifier.testTag("settings")) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings")
        }
    }
}

@Composable
private fun SectionLabel(text: String) { Text(text, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun LogTable(state: LogcatState, selection: LogSelectionState, onCopy: (String) -> Unit, onSetup: () -> Unit, onSettings: () -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    val textLayouts = remember { LogTextLayouts() }
    val columns = remember(state.visibleColumns) { LogColumn.entries.filter { it in state.visibleColumns } }
    val softWrap = state.effectiveSoftWrap
    val horizontal = remember(state.selectedSerial, state.filter, columns, state.includeDateInTime, softWrap, state.visible.isEmpty()) { LogHorizontalScroll() }
    LaunchedEffect(horizontal, state.visible) { horizontal.retain(state.visible) }
    val density = LocalDensity.current
    val paddingPx = with(density) { 32.dp.toPx() }
    val textMeasurer = rememberTextMeasurer()
    val characterWidth = with(density) { textMeasurer.measure("M", style = LogRecordStyle).getCursorRect(1).left.toDp() }
    val scope = rememberCoroutineScope()
    var viewportSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    LaunchedEffect(state.visible.lastOrNull()?.id, state.follow, state.paused, state.filter, columns, softWrap, selection.holdsFollow, viewportSize) {
        if (columns.isNotEmpty() && state.follow && !state.paused && !selection.holdsFollow && state.visible.isNotEmpty()) {
            listState.scrollToItem(state.visible.lastIndex)
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.let { listState.scrollBy(it.size.toFloat()) }
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (columns.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .drawWithContent { clipRect { translate(left = if (softWrap) 0f else -horizontal.offset) { this@drawWithContent.drawContent() } } }
            .padding(horizontal = 16.dp, vertical = 9.dp)) {
            columns.forEach { column ->
                Text(
                    if (column == LogColumn.LEVEL) "LVL" else column.label.uppercase(),
                    (if (column == LogColumn.MESSAGE) Modifier.weight(1f) else Modifier.width(characterWidth * (logColumnWidth(column, state.includeDateInTime) + 1)))
                        .testTag("column-header-${column.key}"),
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
                        state.adbPath == null && state.scanning -> "Checking Android tools…" to "Looking for ADB and Android CLI."
                        state.adbPath == null -> "Set up Android tools" to when (state.cliStatus) {
                            AndroidCliStatus.NEEDS_PLATFORM_TOOLS -> "Android CLI found. Install Platform-Tools to connect your device."
                            AndroidCliStatus.UNUSABLE -> "Android CLI couldn't locate your SDK. Check its setup or choose ADB manually."
                            else -> "Choose an existing ADB installation or get Android CLI from Google."
                        }
                        state.selectedSerial == null -> "Ready when your device is." to "Connect an Android device with USB debugging enabled, or start an emulator."
                        state.connection == Connection.DISCONNECTED -> "Device disconnected." to "Reconnect it and authorize USB debugging. We'll pick it back up."
                        state.connection == Connection.ERROR -> "Couldn't read logs." to "Check the error above, then refresh the device list."
                        state.filter.active -> "No matching logs." to "Try a broader search, a different level, or reset your filters."
                        state.paused -> "View paused." to "Resume to see logs arriving in the background."
                        else -> "Listening for logs…" to "Drag across messages to select text, then copy with ⌘C / Ctrl+C. Keep dragging at an edge or use the scroll wheel to select beyond the window."
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (state.adbPath == null && !state.scanning) Button(onClick = onSetup) { Text("Set up ADB") }
                }
            }
        } else {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().testTag("log-list")
                .onSizeChanged { viewportSize = it; horizontal.resize((it.width - paddingPx).coerceAtLeast(0f)) }
                .scrollable(horizontal.scrollableState, Orientation.Horizontal, enabled = !softWrap, reverseDirection = true)
                .semantics {
                    horizontalScrollAxisRange = ScrollAxisRange({ horizontal.offset }, { horizontal.maximum })
                    scrollBy { x, y -> scope.launch { if (!softWrap) horizontal.scrollBy(x); listState.scrollBy(y) }; true }
                }
                .logSelectionInput(listState, state.visible, selection, columns, state.includeDateInTime, softWrap, horizontal, textLayouts, onCopy)) {
                items(state.visible, key = { it.id }) { entry ->
                    val inRange = selection.range?.contains(entry.id) == true
                    val bg = when {
                        inRange && selection.textRange == null -> MaterialTheme.colorScheme.primaryContainer
                        entry.id % 2L == 0L -> MaterialTheme.colorScheme.surfaceContainerLowest
                        else -> MaterialTheme.colorScheme.surface
                    }
                    Box(Modifier.fillMaxWidth().background(bg)
                        .semantics { selected = inRange }
                        .padding(horizontal = 16.dp, vertical = 5.dp).testTag("log-${entry.id}")) {
                        SelectableLogRecord(entry, columns, state.includeDateInTime, softWrap, selection, textLayouts, horizontal, Modifier.fillMaxWidth())
                    }
                }
            }
            if (!softWrap && horizontal.maximum > 0f) HorizontalScrollbar(horizontal,
                Modifier.fillMaxWidth().height(12.dp).background(MaterialTheme.colorScheme.surfaceContainer).testTag("log-horizontal-scrollbar"),
                style = LocalScrollbarStyle.current.copy(unhoverColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), hoverColor = MaterialTheme.colorScheme.primary))
        }
    }
}


internal fun LogEntry.columnText(column: LogColumn, includeDateInTime: Boolean): String = when (column) {
    LogColumn.TIME -> formatLogTimestamp(timestamp, includeDateInTime)
    LogColumn.LEVEL -> level.letter
    LogColumn.PID_TID -> "${pid ?: "—"} / ${tid ?: "—"}"
    LogColumn.TAG -> tag
    LogColumn.PACKAGE -> packageName ?: "—"
    LogColumn.MESSAGE -> message
}

@Composable
private fun AndroidCliGuide(status: AndroidCliStatus?) {
    val browser = LocalUriHandler.current
    val download = "https://developer.android.com/tools/agents/android-cli/download"
    var showLink by remember { mutableStateOf(false) }
    Column(Modifier.testTag("android-cli-guide"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status == AndroidCliStatus.NEEDS_PLATFORM_TOOLS) {
            Text("Android CLI found. Install Platform-Tools to get ADB.")
        } else {
            Text(if (status == AndroidCliStatus.UNUSABLE)
                "Android CLI isn't responding correctly. Run android info in a terminal, or reinstall the CLI."
            else "No working ADB found. Install Android CLI from Google, then open a new terminal.")
            Button(onClick = {
                try { browser.openUri(download) } catch (_: Exception) { showLink = true }
            }, modifier = Modifier.testTag("download-cli")) { Text("Download Android CLI") }
            if (showLink) SelectionContainer { Text(download) }
        }
        Text("Run this in your terminal, then select Auto-detect:")
        SelectionContainer { Text("android --no-metrics sdk install platform-tools", fontFamily = Mono) }
    }
}

@Composable
private fun SetupScreen(state: LogcatState, onApply: (String) -> Unit, onBack: () -> Unit) {
    var path by remember { mutableStateOf(state.adbPath.orEmpty()) }
    Column(Modifier.fillMaxSize().padding(28.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("back")) { Text("← Back") }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SectionLabel("LOCAL TOOLS, ZERO CLOUD")
                Text("ADB setup", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                if (state.adbPath == null && !state.scanning) AndroidCliGuide(state.cliStatus)
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (state.adbPath != null) "ADB is ready" else "Locate Android Debug Bridge", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        state.adbPath?.let { SelectionContainer { Text(it, fontFamily = Mono, fontSize = 12.sp) } }
                        Text("Auto-detection checks SDK folders, PATH, and Android CLI. You can also choose ADB manually.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(value = path, onValueChange = { path = it }, modifier = Modifier.fillMaxWidth().testTag("adb-path"), label = { Text("ADB executable or SDK folder") }, placeholder = { Text("Leave blank to auto-detect") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { onApply(path) }, enabled = !state.scanning, modifier = Modifier.testTag("apply-adb")) { Text(if (state.scanning) "Checking…" else "Use this path") }
                    OutlinedButton(onClick = { path = ""; onApply("") }, enabled = !state.scanning) { Text("Auto-detect") }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("On your device", style = MaterialTheme.typography.titleMedium)
                Text("Enable Developer options → USB debugging, connect your device, and accept its authorization prompt. Running emulators appear automatically. Already-connected wireless ADB devices work too.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Privacy & storage", style = MaterialTheme.typography.titleMedium)
                Text("Your ADB path, current filter (including search text and Match case), named saved filters, and view settings are stored locally. Filters are remembered automatically between launches; the × in the query field clears the remembered current filter without deleting named filters. Avoid entering secrets as query values. Logs stay in memory, limited to 50,000 entries or 16 million text characters. Closing LogNeko discards them. A fresh connection loads the most recent 2,000 entries. Package/process identities come from device metadata; unavailable or ambiguous names stay unknown. No account, telemetry, or cloud service.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
