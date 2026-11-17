package com.commit451.logneko

import androidx.compose.ui.text.TextRange

/** Mirrors the inspected IntelliJ long-line safeguard, not a JSON-specific heuristic. */
internal const val FORCE_SOFT_WRAP_LENGTH = 100_000

internal fun logColumnWidth(column: LogColumn, includeDate: Boolean): Int = when (column) {
    LogColumn.TIME -> if (includeDate) 24 else 18 // Preserve up to nanosecond precision.
    LogColumn.LEVEL -> 3
    LogColumn.PID_TID -> 23
    LogColumn.TAG -> 23
    LogColumn.PACKAGE -> 35
    LogColumn.MESSAGE -> 0
}

/** Shorten metadata only; a message is never ellipsized or reformatted as JSON. */
internal fun LogEntry.displayColumnText(column: LogColumn, includeDate: Boolean): String = when (column) {
    LogColumn.TAG -> shortenLogField(tag, 23, 10)
    LogColumn.PACKAGE -> shortenLogField(packageName ?: "—", 35, 6)
    else -> columnText(column, includeDate)
}

private fun shortenLogField(value: String, width: Int, prefixLength: Int): String {
    if (value.length <= width) return value
    var prefix = prefixLength
    var suffixStart = value.length - (width - prefixLength - 3)
    // Avoid leaving half of an emoji/supplementary character beside the ellipsis.
    if (prefix > 0 && value[prefix - 1].isHighSurrogate() && value[prefix].isLowSurrogate()) prefix--
    if (suffixStart > 0 && value[suffixStart].isLowSurrogate() && value[suffixStart - 1].isHighSurrogate()) suffixStart++
    return value.take(prefix) + "..." + value.substring(suffixStart)
}

internal data class FormattedLogRecord(val text: String, val fields: Map<LogColumn, TextRange>, val headerWidth: Int)

/**
 * A record is one text stream, not a row of independently wrapping cells.
 * Like Studio's MessageFormatter, hard newlines are padded only when wrapping is off.
 * Soft-wrap line breaks belong to the renderer and never enter this string.
 */
internal fun formatLogRecord(entry: LogEntry, columns: List<LogColumn>, includeDate: Boolean, softWrap: Boolean): FormattedLogRecord {
    val text = StringBuilder()
    val fields = linkedMapOf<LogColumn, TextRange>()
    var headerWidth = 0
    columns.forEach { column ->
        val start = text.length
        val value = entry.displayColumnText(column, includeDate)
        if (column == LogColumn.MESSAGE) {
            headerWidth = start
            text.append(if (softWrap || start == 0) value else value.replace("\n", "\n" + " ".repeat(start)))
            fields[column] = TextRange(start, text.length)
        } else {
            text.append(value)
            fields[column] = TextRange(start, text.length)
            text.append(" ".repeat((logColumnWidth(column, includeDate) - value.length).coerceAtLeast(0) + 1))
        }
    }
    return FormattedLogRecord(text.toString(), fields, headerWidth)
}

internal fun requiresSoftWrap(rows: List<LogEntry>, columns: List<LogColumn>, includeDate: Boolean): Boolean = rows.any { entry ->
    // The bounded metadata other than Time fits well below this conservative allowance.
    // Most captured rows skip formatting/scanning entirely, including at a full 50k-row buffer.
    entry.message.length.toLong() + entry.timestamp.length + 256 > FORCE_SOFT_WRAP_LENGTH &&
        formatLogRecord(entry, columns, includeDate, softWrap = false).text.lineSequence().any { it.length > FORCE_SOFT_WRAP_LENGTH }
}
