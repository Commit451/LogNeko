package com.commit451.logneko

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
private fun SettingSwitch(
    label: String, checked: Boolean, onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@Composable
internal fun SettingsScreen(
    matchCase: Boolean,
    softWrap: Boolean,
    softWrapForced: Boolean,
    onMatchCase: (Boolean) -> Unit,
    onSoftWrap: (Boolean) -> Unit,
    visibleColumns: Set<LogColumn>,
    includeDateInTime: Boolean,
    error: String?,
    onColumnVisible: (LogColumn, Boolean) -> Unit,
    onIncludeDateInTime: (Boolean) -> Unit,
    onSetup: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxSize().testTag("settings-screen")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("close-settings")) {
                Icon(Icons.Filled.Close, contentDescription = "Close settings")
            }
            Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // Scroll across the full window, even in the margins of the readable content column.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 728.dp).fillMaxWidth().padding(24.dp)) {
                Text("Connection", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Configure the Android SDK tools used to connect to your devices and emulators.",
                    Modifier.padding(top = 8.dp, bottom = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onSetup, modifier = Modifier.testTag("setup")) { Text("ADB setup") }
                HorizontalDivider(Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text("Log view", style = MaterialTheme.typography.titleMedium)
                SettingSwitch("Match case", matchCase, onMatchCase)
                SettingSwitch("Soft wrap", softWrap, onSoftWrap, Modifier.testTag("soft-wrap"), enabled = !softWrapForced)
                if (softWrapForced) Text("Required while a visible line exceeds 100,000 characters.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text("Visible columns", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Changes apply immediately and are saved on this computer.",
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LogColumn.entries.forEach { column ->
                    val checked = column in visibleColumns
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(value = checked, role = Role.Switch, onValueChange = { onColumnVisible(column, it) })
                            .padding(vertical = 4.dp)
                            .testTag("column-toggle-${column.key}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(column.label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                        // The whole labeled row owns one accessible switch action.
                        Switch(checked = checked, onCheckedChange = null)
                    }
                    if (column == LogColumn.TIME) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 20.dp)
                                .toggleable(value = includeDateInTime, enabled = checked, role = Role.Switch, onValueChange = onIncludeDateInTime)
                                .padding(vertical = 4.dp)
                                .testTag("time-include-date"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (checked) 1f else 0.38f)
                            Column(Modifier.weight(1f)) {
                                Text("Include date", color = contentColor, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Example: ${formatLogTimestamp("11-16 12:00:00.100", includeDateInTime)}",
                                    color = contentColor, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(checked = includeDateInTime, onCheckedChange = null, enabled = checked)
                        }
                    }
                }
                error?.let {
                    Text(it, Modifier.padding(top = 12.dp).testTag("column-settings-error"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
