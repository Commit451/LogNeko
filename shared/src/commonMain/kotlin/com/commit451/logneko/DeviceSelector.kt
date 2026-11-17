package com.commit451.logneko

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun DeviceSelector(state: LogcatState, onSelect: (String) -> Unit, onRefresh: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val menuFocus = remember { FocusRequester() }
    val device = state.selectedDevice
    Box(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().testTag("device-selector")
                .semantics { contentDescription = "Select device or emulator" },
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    device?.displayName ?: state.selectedSerial ?: "Select device or emulator",
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                device?.let {
                    Text(it.serial, style = MaterialTheme.typography.labelSmall, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(400.dp).heightIn(max = 440.dp).testTag("device-menu")
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { expanded = false; true } else false
                }.focusRequester(menuFocus).focusable(),
        ) {
            // Keep Escape usable even when the menu has no enabled device items.
            LaunchedEffect(state.devices) { menuFocus.requestFocus() }
            if (state.devices.isEmpty()) {
                Text(
                    when {
                        state.adbPath == null -> "Set up ADB in Settings to connect."
                        state.scanning -> "Looking for devices…"
                        else -> "No devices found. Connect a device or start an emulator."
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp).testTag("device-menu-empty"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.devices.forEach { candidate ->
                val isSelected = candidate.serial == state.selectedSerial
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(candidate.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(candidate.serial, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(candidate.statusLabel, style = MaterialTheme.typography.bodySmall,
                                color = if (candidate.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                    },
                    onClick = { expanded = false; onSelect(candidate.serial) },
                    enabled = candidate.online,
                    trailingIcon = { if (isSelected) Icon(Icons.Filled.Check, contentDescription = null) },
                    modifier = Modifier.testTag("device-${candidate.serial}").semantics { selected = isSelected },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = { Text(if (state.scanning) "Refreshing…" else "Refresh devices") },
                leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                onClick = { menuFocus.requestFocus(); onRefresh() },
                enabled = state.adbPath != null && !state.scanning,
                modifier = Modifier.testTag("refresh-devices"),
            )
        }
    }
}
