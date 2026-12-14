package com.commit451.logneko

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties

private enum class FilterMenu { Closed, Open, Completing, Saved }

@Composable
internal fun FilterQueryField(state: LogcatState, controller: LogcatController, focusRequester: FocusRequester) {
    var value by remember { mutableStateOf(TextFieldValue(state.filter.search, TextRange(state.filter.search.length))) }
    var focused by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(FilterMenu.Closed) }
    val showSaved = menu == FilterMenu.Saved && state.savedFilters.isNotEmpty()
    val error = state.queryError ?: state.filter.validation
    var selected by remember { mutableStateOf(0) }
    var width by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val menuScroll = rememberScrollState()
    LaunchedEffect(state.filter.search) {
        if (state.filter.search != value.text) {
            value = TextFieldValue(state.filter.search, TextRange(state.filter.search.length))
            menu = FilterMenu.Closed
        }
    }
    val suggestions = remember(value, menu, showSaved, focused, state.availablePackages, state.availableProcesses, state.availableTags) {
        if (menu != FilterMenu.Closed && focused && !showSaved) QueryCompletion.suggestions(value.text, value.selection.end, state.availablePackages, state.availableProcesses, state.availableTags) else emptyList()
    }
    val choose: (QuerySuggestion) -> Unit = { suggestion ->
        val (text, caret) = suggestion.apply(value.text)
        value = TextFieldValue(text, TextRange(caret))
        controller.setFilter(state.filter.copy(search = text))
        selected = 0
        menu = if (suggestion.replacement.endsWith(':')) FilterMenu.Completing else FilterMenu.Closed
        focusRequester.requestFocus()
    }
    LaunchedEffect(selected, suggestions.size) {
        if (suggestions.isNotEmpty()) menuScroll.scrollTo(with(density) { (44.dp * selected.coerceIn(0, suggestions.lastIndex)).roundToPx() })
    }
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                value = it
                selected = 0
                menu = FilterMenu.Completing
                controller.setFilter(state.filter.copy(search = it.text))
            },
            modifier = Modifier.fillMaxWidth().onSizeChanged { width = it.width }.focusRequester(focusRequester)
                .onFocusChanged {
                    if (focused != it.isFocused) {
                        focused = it.isFocused
                        menu = if (focused) FilterMenu.Open else FilterMenu.Closed
                        selected = 0
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false
                    else if (event.isCtrlPressed && event.key == Key.Spacebar) { menu = FilterMenu.Open; selected = 0; true }
                    else if (suggestions.isNotEmpty() && event.key == Key.DirectionDown) { selected = (selected + 1) % suggestions.size; true }
                    else if (suggestions.isNotEmpty() && event.key == Key.DirectionUp) { selected = (selected - 1 + suggestions.size) % suggestions.size; true }
                    else if (suggestions.isNotEmpty() && (event.key == Key.Enter || event.key == Key.Tab)) { choose(suggestions[selected.coerceIn(0, suggestions.lastIndex)]); true }
                    else if (menu != FilterMenu.Closed && event.key == Key.Escape) { menu = FilterMenu.Closed; true }
                    else if (event.key == Key.Enter) { controller.saveCurrentFilter(); true }
                    else false
                }.testTag("search"),
            label = { Text("Filter query") },
            placeholder = { Text("tag:HttpClient pid:1234 level:WARN   ·   Ctrl+Space for suggestions", fontSize = 12.sp) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
            leadingIcon = {
                IconButton(onClick = { focusRequester.requestFocus(); menu = FilterMenu.Open; selected = 0 }, modifier = Modifier.testTag("query-suggestions")) {
                    Icon(Icons.Filled.FilterList, contentDescription = "Show filter suggestions and presets")
                }
            },
            trailingIcon = if (state.filter.active || value.text.isNotEmpty()) ({
                IconButton(
                    onClick = { menu = FilterMenu.Closed; controller.setFilter(LogFilter()) },
                    modifier = Modifier.testTag("reset-filters"),
                ) { Icon(Icons.Filled.Close, contentDescription = "Reset filters") }
            }) else null,
            supportingText = if (error != null) ({ Text(error, fontSize = 11.sp) }) else null,
            isError = error != null,
            singleLine = true,
        )
        DropdownMenu(
            expanded = focused && menu != FilterMenu.Closed &&
                (menu != FilterMenu.Completing || suggestions.isNotEmpty() || state.filter.compiled.name != null),
            onDismissRequest = { menu = FilterMenu.Closed },
            properties = PopupProperties(focusable = false),
            scrollState = menuScroll,
            modifier = Modifier.width(with(density) { width.toDp() }).heightIn(max = 480.dp).testTag("query-completions"),
        ) {
            Text(
                "Same key: OR  ·  Different keys: AND  ·  Quotes, -tag:, tag~:, & and | supported",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { controller.saveCurrentFilter(); menu = FilterMenu.Closed },
                    enabled = state.filter.compiled.name != null && error == null,
                    modifier = Modifier.testTag("save-filter"),
                ) { Text("Save") }
                FilterChip(
                    selected = showSaved, onClick = { menu = if (showSaved) FilterMenu.Open else FilterMenu.Saved },
                    enabled = state.savedFilters.isNotEmpty(), modifier = Modifier.testTag("saved-filters"),
                    label = { Text("Saved (${state.savedFilters.size})") },
                )
            }
            if (showSaved) SavedFilterItems(state, controller) { menu = FilterMenu.Closed }
            suggestions.forEachIndexed { index, suggestion ->
                DropdownMenuItem(
                    text = {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(suggestion.label, Modifier.weight(1f), fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(suggestion.description, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { choose(suggestion) },
                    modifier = Modifier.height(44.dp).background(if (selected == index) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                        .testTag("suggestion-${suggestion.label}"),
                )
            }
        }
    }
}

@Composable
private fun SavedFilterItems(state: LogcatState, controller: LogcatController, onSelected: () -> Unit) {
    state.savedFilters.forEach { saved ->
        Row(Modifier.fillMaxWidth()) {
            DropdownMenuItem(
                text = { Column { Text(saved.name, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(saved.filter.search, fontFamily = Mono, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                onClick = { controller.setFilter(saved.filter); onSelected() },
                modifier = Modifier.weight(1f).testTag("saved-${saved.name}"),
            )
            IconButton(onClick = { controller.deleteSavedFilter(saved.name) }, modifier = Modifier.testTag("delete-saved-${saved.name}")) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete saved filter ${saved.name}")
            }
        }
    }
}
