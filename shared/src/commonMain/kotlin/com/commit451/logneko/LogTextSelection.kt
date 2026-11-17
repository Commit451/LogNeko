package com.commit451.logneko

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.textSelectionRange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** UTF-16 caret offsets come from Compose's shaping/layout, never estimated glyph widths. */
internal data class LogTextPosition(val id: Long, val column: LogColumn, val offset: Int) : Comparable<LogTextPosition> {
    override fun compareTo(other: LogTextPosition): Int =
        compareValuesBy(this, other, { it.id }, { it.column.ordinal }, { it.offset })
}

internal data class LogTextRange(
    val anchor: LogTextPosition,
    val end: LogTextPosition,
    val columns: List<LogColumn>,
    val includeDate: Boolean,
) {
    val start: LogTextPosition get() = minOf(anchor, end)
    val finish: LogTextPosition get() = maxOf(anchor, end)
    val collapsed: Boolean get() = anchor == end

    fun slice(id: Long, column: LogColumn, length: Int): TextRange? {
        val first = start
        val last = finish
        if (id < first.id || id > last.id || column !in columns ||
            (id == first.id && column.ordinal < first.column.ordinal) ||
            (id == last.id && column.ordinal > last.column.ordinal)) return null
        val from = if (id == first.id && column == first.column) first.offset.coerceIn(0, length) else 0
        val to = if (id == last.id && column == last.column) last.offset.coerceIn(from, length) else length
        return TextRange(from, to)
    }

    /** Soft wraps are layout only. Preserve the original spaces, Unicode, and embedded newlines. */
    fun copyText(rows: List<LogEntry>): String = LogRowRange(anchor.id, end.id).entriesIn(rows).joinToString("\n") { entry ->
        columns.mapNotNull { column ->
            val text = entry.columnText(column, includeDate)
            slice(entry.id, column, text.length)?.let { text.substring(it.start, it.end) }
        }.joinToString("\t")
    }
}

/** Only composed cells are registered; the selection itself retains no layouts or log snapshots. */
internal class LogTextLayouts {
    internal class Cell(val id: Long, val column: LogColumn) {
        var coordinates: LayoutCoordinates? = null
        var layout: TextLayoutResult? = null
    }

    private val cells = mutableMapOf<Pair<Long, LogColumn>, Cell>()
    var coordinates: LayoutCoordinates? = null
    fun register(cell: Cell) { cells[cell.id to cell.column] = cell }
    fun unregister(cell: Cell) { if (cells[cell.id to cell.column] === cell) cells.remove(cell.id to cell.column) }

    fun positionAt(position: Offset, rowId: Long, requireGlyph: Boolean): LogTextPosition? {
        val list = coordinates?.takeIf { it.isAttached } ?: return null
        data class Hit(val cell: Cell, val layout: TextLayoutResult, val local: Offset)
        val hits = LogColumn.entries.mapNotNull { column ->
            val cell = cells[rowId to column] ?: return@mapNotNull null
            val coords = cell.coordinates?.takeIf { it.isAttached } ?: return@mapNotNull null
            val layout = cell.layout ?: return@mapNotNull null
            Hit(cell, layout, coords.localPositionOf(list, position))
        }
        // On wrapped continuation lines the message owns the line, including its empty margins.
        val sameLine = hits.filter { it.local.y >= 0 && it.local.y < it.layout.size.height }
        val candidates = sameLine.ifEmpty { hits }
        val hit = if (requireGlyph) candidates.firstOrNull {
            val line = it.layout.getLineForVerticalPosition(it.local.y)
            it.local.y >= 0 && it.local.y < it.layout.size.height &&
                it.local.x >= it.layout.getLineLeft(line) && it.local.x <= it.layout.getLineRight(line)
        } else candidates.minByOrNull {
            when {
                it.local.x < 0 -> abs(it.local.x)
                it.local.x > it.layout.size.width -> it.local.x - it.layout.size.width
                else -> 0f
            }
        }
        hit ?: return null
        val offset = hit.layout.getOffsetForPosition(hit.local).coerceIn(0, hit.layout.layoutInput.text.length)
        return LogTextPosition(rowId, hit.cell.column, offset)
    }
}

@Composable
internal fun SelectableLogCell(
    entry: LogEntry,
    column: LogColumn,
    includeDate: Boolean,
    selection: LogSelectionState,
    layouts: LogTextLayouts,
    color: Color,
    modifier: Modifier,
) {
    val text = entry.columnText(column, includeDate)
    val cell = remember(layouts, entry.id, column) { LogTextLayouts.Cell(entry.id, column) }
    DisposableEffect(cell) {
        layouts.register(cell)
        onDispose { layouts.unregister(cell) }
    }
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val range = selection.textRange?.slice(entry.id, column, text.length)
    Text(
        text,
        modifier
            .onGloballyPositioned { cell.coordinates = it }
            .pointerHoverIcon(PointerIcon.Text)
            .drawBehind {
                val layout = cell.layout
                if (layout != null && range != null && !range.collapsed) {
                    drawPath(layout.getPathForRange(range.start, range.end), highlight)
                }
            }
            .semantics { if (range != null) textSelectionRange = range }
            .testTag("column-cell-${column.key}-${entry.id}"),
        fontFamily = Mono, fontSize = if (column == LogColumn.MESSAGE) 12.sp else 11.sp,
        color = color,
        // Long JSON and stack traces must be reachable in the console, not hidden after an ellipsis.
        maxLines = if (column == LogColumn.MESSAGE) Int.MAX_VALUE else 1,
        overflow = if (column == LogColumn.MESSAGE) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { cell.layout = it },
    )
}
