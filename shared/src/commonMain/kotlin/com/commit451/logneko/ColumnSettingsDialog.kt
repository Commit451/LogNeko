package com.commit451.logneko

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ColumnSettingsDialog(
    visibleColumns: Set<LogColumn>,
    includeDateInTime: Boolean,
    error: String?,
    onColumnVisible: (LogColumn, Boolean) -> Unit,
    onIncludeDateInTime: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("column-settings"),
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Visible columns", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Changes apply immediately and are saved on this computer.",
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("close-settings")) { Text("Done") }
        },
    )
}
