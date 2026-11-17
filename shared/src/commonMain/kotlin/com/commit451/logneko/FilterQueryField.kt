package com.commit451.logneko

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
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

@Composable
internal fun FilterQueryField(state: LogcatState, controller: LogcatController, focusRequester: FocusRequester) {
    var value by remember { mutableStateOf(TextFieldValue(state.filter.search, TextRange(state.filter.search.length))) }
    var focused by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(0) }
    var width by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val menuScroll = rememberScrollState()
    LaunchedEffect(state.filter.search) {
        if (state.filter.search != value.text) {
            value = TextFieldValue(state.filter.search, TextRange(state.filter.search.length))
            offer = false
        }
    }
    val suggestions = remember(value, offer, focused, state.availablePackages, state.availableProcesses, state.availableTags) {
        if (offer && focused) QueryCompletion.suggestions(value.text, value.selection.end, state.availablePackages, state.availableProcesses, state.availableTags) else emptyList()
    }
    val choose: (QuerySuggestion) -> Unit = { suggestion ->
        val (text, caret) = suggestion.apply(value.text)
        value = TextFieldValue(text, TextRange(caret))
        controller.setFilter(state.filter.copy(search = text))
        selected = 0
        offer = suggestion.replacement.endsWith(':')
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
                offer = true
                controller.setFilter(state.filter.copy(search = it.text))
            },
            modifier = Modifier.fillMaxWidth().onSizeChanged { width = it.width }.focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused; if (!focused) offer = false }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false
                    else if (event.isCtrlPressed && event.key == Key.Spacebar) { offer = true; selected = 0; true }
                    else if (suggestions.isNotEmpty() && event.key == Key.DirectionDown) { selected = (selected + 1) % suggestions.size; true }
                    else if (suggestions.isNotEmpty() && event.key == Key.DirectionUp) { selected = (selected - 1 + suggestions.size) % suggestions.size; true }
                    else if (suggestions.isNotEmpty() && (event.key == Key.Enter || event.key == Key.Tab)) { choose(suggestions[selected.coerceIn(0, suggestions.lastIndex)]); true }
                    else if (offer && event.key == Key.Escape) { offer = false; true }
                    else if (event.key == Key.Enter) { controller.saveCurrentFilter(); true }
                    else false
                }.testTag("search"),
            label = { Text("Filter query") },
            placeholder = { Text("tag:HttpClient pid:1234 level:WARN   ·   Ctrl+Space for suggestions", fontSize = 12.sp) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
            leadingIcon = {
                IconButton(onClick = { focusRequester.requestFocus(); offer = true; selected = 0 }, modifier = Modifier.testTag("query-suggestions")) {
                    Icon(Icons.Filled.FilterList, contentDescription = "Show filter suggestions")
                }
            },
            supportingText = {
                Text(state.queryError ?: state.filter.validation ?: "Same key: OR  ·  Different keys: AND  ·  Quotes, -tag:, tag~:, & and | supported", fontSize = 11.sp)
            },
            isError = state.queryError != null || state.filter.validation != null,
            singleLine = true,
        )
        DropdownMenu(
            expanded = suggestions.isNotEmpty(),
            onDismissRequest = { offer = false },
            properties = PopupProperties(focusable = false),
            scrollState = menuScroll,
            modifier = Modifier.width(with(density) { width.toDp() }).heightIn(max = 480.dp).testTag("query-completions"),
        ) {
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
internal fun SavedFiltersMenu(state: LogcatState, controller: LogcatController) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = state.savedFilters.isNotEmpty(), modifier = Modifier.testTag("saved-filters")) { Text("Saved (${state.savedFilters.size})") }
        DropdownMenu(expanded = expanded && state.savedFilters.isNotEmpty(), onDismissRequest = { expanded = false }, modifier = Modifier.width(400.dp)) {
            state.savedFilters.forEach { saved ->
                Row(Modifier.fillMaxWidth()) {
                    DropdownMenuItem(
                        text = { Column { Text(saved.name, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(saved.filter.search, fontFamily = Mono, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                        onClick = { controller.setFilter(saved.filter); expanded = false },
                        modifier = Modifier.weight(1f).testTag("saved-${saved.name}"),
                    )
                    IconButton(onClick = { controller.deleteSavedFilter(saved.name) }, modifier = Modifier.testTag("delete-saved-${saved.name}")) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete saved filter ${saved.name}")
                    }
                }
            }
        }
    }
}
