package com.commit451.logneko

import java.util.prefs.Preferences

/** Column preferences share the existing app store without touching filters or logs. */
class DesktopColumnSettings(preferences: Preferences) {
    private val columns = preferences.node("columns")

    fun includeDateInTime(): Boolean = columns.getBoolean("includeDateInTime", true)

    fun saveIncludeDateInTime(includeDate: Boolean) {
        columns.putBoolean("includeDateInTime", includeDate)
        columns.flush()
    }

    fun visibleColumns(): Set<LogColumn> = LogColumn.entries.filter { column ->
        columns.getBoolean(column.key, column.visibleByDefault)
    }.toSet()

    fun saveVisibleColumns(visible: Set<LogColumn>) {
        LogColumn.entries.forEach { column -> columns.putBoolean(column.key, column in visible) }
        columns.flush()
    }
}
