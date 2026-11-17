package com.commit451.logneko

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.textSelectionRange
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil

internal val LogRecordStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 24.sp)
internal val LogLayoutScaleKey = SemanticsPropertyKey<Float>("Log text layout scale")

/** Offsets into the actual formatted text, obtained from Compose's shaping/layout. */
internal data class LogTextPosition(val id: Long, val offset: Int) : Comparable<LogTextPosition> {
    override fun compareTo(other: LogTextPosition): Int = compareValuesBy(this, other, { it.id }, { it.offset })
}

internal data class LogTextRange(
    val anchor: LogTextPosition,
    val end: LogTextPosition,
    val columns: List<LogColumn>,
    val includeDate: Boolean,
    val softWrap: Boolean,
) {
    val start: LogTextPosition get() = minOf(anchor, end)
    val finish: LogTextPosition get() = maxOf(anchor, end)
    val collapsed: Boolean get() = anchor == end

    fun slice(id: Long, length: Int): TextRange? {
        if (id < start.id || id > finish.id) return null
        val from = if (id == start.id) start.offset.coerceIn(0, length) else 0
        val to = if (id == finish.id) finish.offset.coerceIn(from, length) else length
        return TextRange(from, to)
    }

    /** Copy the selected document text, excluding visual soft-wrap line breaks. */
    fun copyText(rows: List<LogEntry>): String = LogRowRange(anchor.id, end.id).entriesIn(rows).joinToString("\n") { entry ->
        val text = formatLogRecord(entry, columns, includeDate, softWrap).text
        val range = slice(entry.id, text.length)!!
        text.substring(range.start, range.end)
    }
}

/** Retain layouts only while their lazy records are composed. */
internal class LogTextLayouts {
    internal class Record(val id: Long) {
        var coordinates: LayoutCoordinates? = null
        var layout: TextLayoutResult? = null
        var scale = 1f
    }
    private val records = mutableMapOf<Long, Record>()
    var coordinates: LayoutCoordinates? = null
    var horizontal: LogHorizontalScroll? = null
    fun register(record: Record) { records[record.id] = record }
    fun unregister(record: Record) { if (records[record.id] === record) records.remove(record.id) }

    fun positionAt(position: Offset, rowId: Long, requireGlyph: Boolean): LogTextPosition? {
        val list = coordinates?.takeIf { it.isAttached } ?: return null
        val record = records[rowId] ?: return null
        val coords = record.coordinates?.takeIf { it.isAttached } ?: return null
        val layout = record.layout ?: return null
        val local = coords.localPositionOf(list, position) + Offset((horizontal?.offset ?: 0f) / record.scale, 0f)
        val line = layout.getLineForVerticalPosition(local.y)
        if (requireGlyph && (local.y < 0 || local.y >= layout.size.height || local.x < layout.getLineLeft(line) || local.x > layout.getLineRight(line))) return null
        val text = layout.layoutInput.text.text
        val lineStart = layout.getLineStart(line)
        var lineEnd = layout.getLineEnd(line)
        while (lineEnd > lineStart && text[lineEnd - 1] in "\r\n") lineEnd--
        val ltr = layout.getParagraphDirection(lineStart) == ResolvedTextDirection.Ltr
        // Skia's hit-test can return the last glyph instead of the end caret for very
        // long runs. Honor measured line boundaries, including trailing spaces, explicitly.
        val tolerance = 0.5f / record.scale
        val offset = when {
            local.x <= layout.getLineLeft(line) + tolerance -> if (ltr) lineStart else lineEnd
            local.x >= layout.getLineRight(line) - tolerance -> if (ltr) lineEnd else lineStart
            else -> layout.getOffsetForPosition(local)
        }
        return LogTextPosition(rowId, offset.coerceIn(0, text.length))
    }
}

@Composable
internal fun SelectableLogRecord(
    entry: LogEntry,
    columns: List<LogColumn>,
    includeDate: Boolean,
    softWrap: Boolean,
    selection: LogSelectionState,
    layouts: LogTextLayouts,
    horizontal: LogHorizontalScroll,
    modifier: Modifier,
) {
    val formatted = remember(entry, columns, includeDate, softWrap) { formatLogRecord(entry, columns, includeDate, softWrap) }
    val record = remember(layouts, entry.id) { LogTextLayouts.Record(entry.id) }
    DisposableEffect(record) {
        layouts.register(record)
        onDispose { layouts.unregister(record) }
    }
    val messageColor = MaterialTheme.colorScheme.onSurface
    val metadataColor = MaterialTheme.colorScheme.onSurfaceVariant
    val priorityColor = levelColor(entry.level)
    val styled = remember(formatted, messageColor, metadataColor, priorityColor) {
        buildAnnotatedString {
            append(formatted.text)
            formatted.fields.forEach { (column, range) ->
                val color = when (column) {
                    LogColumn.LEVEL, LogColumn.TAG -> priorityColor
                    LogColumn.MESSAGE -> messageColor
                    else -> metadataColor
                }
                addStyle(SpanStyle(color = color), range.start, range.end)
                addStringAnnotation("log-column", column.key, range.start, range.end)
            }
        }
    }
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val range = selection.textRange?.slice(entry.id, formatted.text.length)
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    // Compose packs Constraints widths into at most 262143 pixels. Even softWrap=false
    // otherwise silently wraps wider paragraphs. Use a smaller *layout coordinate system*
    // for those exceptional lines, then scale glyphs/carets back to the normal display size.
    val layoutScale = remember(styled, softWrap, density, resolver, direction) {
        var scale = 1f
        if (!softWrap && styled.length * with(density) { LogRecordStyle.fontSize.toPx() } * 2 > 200_000f) {
            val intrinsic = MultiParagraphIntrinsics(styled, resolveDefaults(LogRecordStyle, direction), emptyList(), density, resolver, false)
            while (intrinsic.maxIntrinsicWidth / scale > 200_000f) scale *= 2f
        }
        scale
    }
    record.scale = layoutScale
    val displayStyle = if (layoutScale == 1f) LogRecordStyle else LogRecordStyle.copy(
        fontSize = LogRecordStyle.fontSize / layoutScale, lineHeight = LogRecordStyle.lineHeight / layoutScale)
    Text(
        styled,
        modifier
            .then(if (layoutScale == 1f) Modifier else Modifier.layout { measurable, constraints ->
                val width = (constraints.maxWidth / layoutScale).toInt().coerceAtLeast(1)
                val child = measurable.measure(Constraints(minWidth = width, maxWidth = width))
                layout(constraints.maxWidth, ceil(child.height * layoutScale).toInt()) {
                    child.placeWithLayer(0, 0) { scaleX = layoutScale; scaleY = layoutScale; transformOrigin = TransformOrigin(0f, 0f) }
                }
            })
            .onGloballyPositioned { record.coordinates = it }
            .pointerHoverIcon(PointerIcon.Text)
            .drawWithContent {
                clipRect {
                    translate(left = if (softWrap) 0f else -horizontal.offset / layoutScale) {
                        val layout = record.layout
                        if (layout != null && range != null && !range.collapsed) drawPath(layout.getPathForRange(range.start, range.end), highlight)
                        this@drawWithContent.drawContent()
                    }
                }
            }
            .semantics { this[LogLayoutScaleKey] = layoutScale; if (range != null) textSelectionRange = range }
            .testTag("log-text-${entry.id}"),
        style = displayStyle,
        color = messageColor, softWrap = softWrap, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Visible,
        onTextLayout = {
            record.layout = it
            if (!softWrap) horizontal.measured(entry.id, it.multiParagraph.width * layoutScale)
        },
    )
}
