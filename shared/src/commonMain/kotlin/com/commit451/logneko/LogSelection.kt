package com.commit451.logneko

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** IDs are assigned monotonically by the controller, including across clears/reconnections. */
internal data class LogRowRange(val anchorId: Long, val endId: Long) {
    fun entriesIn(rows: List<LogEntry>): List<LogEntry> {
        val anchor = rows.binarySearchBy(anchorId) { it.id }
        val end = rows.binarySearchBy(endId) { it.id }
        // Never let an evicted endpoint silently select unrelated replacement records.
        if (anchor < 0 || end < 0) return emptyList()
        return rows.subList(minOf(anchor, end), maxOf(anchor, end) + 1)
    }

    operator fun contains(id: Long): Boolean = id in minOf(anchorId, endId)..maxOf(anchorId, endId)
}

@Stable
internal class LogSelectionState {
    var anchorId by mutableStateOf<Long?>(null)
        private set
    var range by mutableStateOf<LogRowRange?>(null)
        private set
    var textRange by mutableStateOf<LogTextRange?>(null)
        private set
    var textAnchor: LogTextPosition? = null
    var pressed by mutableStateOf(false)
    var dragging by mutableStateOf(false)
    var pointer by mutableStateOf(Offset.Zero)
    val holdsFollow: Boolean get() = pressed || range != null

    fun placeAnchor(id: Long, text: LogTextPosition? = null) { anchorId = id; range = null; textRange = null; textAnchor = text }
    fun extend(anchor: Long, end: Long) {
        anchorId = anchor; range = LogRowRange(anchor, end); textRange = null; textAnchor = null
    }
    fun selectText(anchor: LogTextPosition, end: LogTextPosition, columns: List<LogColumn>, includeDate: Boolean, softWrap: Boolean) {
        anchorId = anchor.id
        textAnchor = anchor
        range = LogRowRange(anchor.id, end.id)
        textRange = LogTextRange(anchor, end, columns, includeDate, softWrap)
    }
    fun copyText(rows: List<LogEntry>): String = textRange?.copyText(rows)
        ?: range?.entriesIn(rows)?.joinToString("\n") { it.asText() }
        ?: ""
    fun clear() { anchorId = null; range = null; textRange = null; textAnchor = null }
    fun reconcile(rows: List<LogEntry>, columns: List<LogColumn>, includeDate: Boolean, softWrap: Boolean) {
        if (anchorId?.let { id -> rows.binarySearchBy(id) { it.id } < 0 } == true ||
            range?.entriesIn(rows)?.isEmpty() == true ||
            textRange?.let { it.columns != columns || it.includeDate != includeDate || it.softWrap != softWrap } == true) clear()
    }

    companion object {
        val Saver = listSaver<LogSelectionState, Long>(
            save = { state ->
                listOfNotNull(state.anchorId, state.range?.endId) + (state.textRange?.let { text ->
                    listOf(text.anchor.offset.toLong(), text.end.offset.toLong(),
                        text.columns.fold(0L) { mask, column -> mask or (1L shl column.ordinal) },
                        if (text.includeDate) 1L else 0L, if (text.softWrap) 1L else 0L)
                } ?: emptyList())
            },
            restore = { saved -> LogSelectionState().apply {
                saved.firstOrNull()?.let { placeAnchor(it) }
                if (saved.size == 2) extend(saved[0], saved[1])
                if (saved.size == 7) selectText(
                    LogTextPosition(saved[0], saved[2].toInt()), LogTextPosition(saved[1], saved[3].toInt()),
                    LogColumn.entries.filter { saved[4] and (1L shl it.ordinal) != 0L }, saved[5] == 1L, saved[6] == 1L,
                )
            } },
        )
    }
}

/** Hit-test lazy items, not composed Text nodes: offscreen selected rows must still copy. */
private fun LazyListState.rowAt(y: Float, clampToEdge: Boolean): Long? {
    val layout = layoutInfo
    val items = layout.visibleItemsInfo.filter {
        it.offset + it.size > layout.viewportStartOffset && it.offset < layout.viewportEndOffset
    }
    val hit = items.firstOrNull { y >= it.offset && y < it.offset + it.size }
        ?: if (clampToEdge) {
            if (y < (items.firstOrNull()?.offset ?: 0)) items.firstOrNull() else items.lastOrNull()
        } else null
    return hit?.key as? Long
}

/** Primary mouse input only selects; clicks never open UI or implicitly copy a record. */
@Composable
internal fun Modifier.logSelectionInput(
    listState: LazyListState,
    rows: List<LogEntry>,
    selection: LogSelectionState,
    columns: List<LogColumn>,
    includeDate: Boolean,
    softWrap: Boolean,
    horizontal: LogHorizontalScroll,
    textLayouts: LogTextLayouts,
    onCopy: (String) -> Unit,
): Modifier {
    val focus = remember { FocusRequester() }
    val currentRows by rememberUpdatedState(rows)
    val currentColumns by rememberUpdatedState(columns)
    val currentIncludeDate by rememberUpdatedState(includeDate)
    val currentSoftWrap by rememberUpdatedState(softWrap)
    val copy by rememberUpdatedState(onCopy)
    val edge = with(LocalDensity.current) { 32.dp.toPx() }
    val scrollStep = with(LocalDensity.current) { 12.dp.toPx() }

    fun textPosition(position: Offset, id: Long): LogTextPosition? {
        val viewport = listState.layoutInfo
        val width = textLayouts.coordinates?.size?.width?.toFloat() ?: position.x
        val clipped = Offset(position.x.coerceIn(0f, (width - 1f).coerceAtLeast(0f)), position.y.coerceIn(viewport.viewportStartOffset.toFloat(), (viewport.viewportEndOffset - 1).coerceAtLeast(viewport.viewportStartOffset).toFloat()))
        return textLayouts.positionAt(clipped, id, requireGlyph = false)
    }

    LaunchedEffect(selection, rows, columns, includeDate, softWrap) { selection.reconcile(rows, columns, includeDate, softWrap) }
    LaunchedEffect(selection, selection.dragging, edge, scrollStep, horizontal, softWrap) {
        // Keep scrolling while the button is held at an edge, even without further mouse moves.
        while (selection.dragging && isActive) {
            delay(16)
            val anchor = selection.range?.anchorId ?: continue
            val layout = listState.layoutInfo
            val y = selection.pointer.y
            val distance = when {
                y < layout.viewportStartOffset + edge -> -((layout.viewportStartOffset + edge - y) / edge).coerceIn(0f, 1f)
                y > layout.viewportEndOffset - edge -> ((y - layout.viewportEndOffset + edge) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            val width = textLayouts.coordinates?.size?.width?.toFloat() ?: 0f
            val x = selection.pointer.x
            val horizontalDistance = if (softWrap || selection.textRange == null) 0f else when {
                x < edge -> -((edge - x) / edge).coerceIn(0f, 1f)
                x > width - edge -> ((x - width + edge) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (distance != 0f || horizontalDistance != 0f) {
                if (distance != 0f) listState.scrollBy(distance * scrollStep)
                if (horizontalDistance != 0f) horizontal.scrollBy(horizontalDistance * scrollStep)
            }
            // Wheel/trackpad scrolling can move records beneath a stationary
            // mouse anywhere in the viewport, not just in the auto-scroll zone.
            // Refresh on every held-drag tick, including recycled rows.
            listState.rowAt(y, clampToEdge = true)?.let { id ->
                val text = selection.textRange
                if (text == null) selection.extend(anchor, id)
                else textPosition(selection.pointer, id)?.let { selection.selectText(text.anchor, it, text.columns, text.includeDate, text.softWrap) }
            }
        }
    }

    return this
        .onGloballyPositioned { textLayouts.coordinates = it; textLayouts.horizontal = if (softWrap) null else horizontal }
        .focusRequester(focus)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                (event.isMetaPressed || event.isCtrlPressed) && event.key == Key.C -> {
                    val selected = selection.copyText(currentRows)
                    if (selected.isEmpty()) false else {
                        copy(selected)
                        true
                    }
                }
                (event.isMetaPressed || event.isCtrlPressed) && event.key == Key.A && currentRows.isNotEmpty() -> {
                    selection.extend(currentRows.first().id, currentRows.last().id)
                    true
                }
                event.key == Key.Escape && selection.range != null -> { selection.clear(); true }
                else -> false
            }
        }
        .focusable()
        .pointerInput(selection, listState, textLayouts, columns, includeDate, softWrap, horizontal) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val start = listState.rowAt(down.position.y, clampToEdge = false) ?: return@awaitEachGesture
                val startText = if (down.position.x < 16.dp.toPx()) null else textLayouts.positionAt(down.position, start, requireGlyph = true)
                val shift = currentEvent.keyboardModifiers.isShiftPressed
                val anchor = if (shift) selection.anchorId?.takeIf { id -> currentRows.binarySearchBy(id) { it.id } >= 0 } ?: start else start
                val anchorText = if (shift) selection.textAnchor?.takeIf { it.id == anchor }
                    else startText
                down.consume() // Selection owns this primary drag, not the scrollable.
                focus.requestFocus()
                selection.pressed = true
                selection.pointer = down.position
                var moved = false
                try {
                    if (shift) {
                        if (anchorText != null) textPosition(down.position, start)?.let { selection.selectText(anchorText, it, currentColumns, currentIncludeDate, currentSoftWrap) }
                        else selection.extend(anchor, start)
                    }
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // Scroll changes are not drag/release events. Let the lazy
                        // list and horizontal scroller handle them; the held-drag
                        // loop above follows the newly positioned text.
                        if (event.type == PointerEventType.Scroll) continue
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (currentRows.binarySearchBy(anchor) { it.id } < 0) break
                        selection.pointer = change.position
                        val end = listState.rowAt(change.position.y, clampToEdge = true) ?: start
                        val endText = if (anchorText != null) textPosition(change.position, end) else null
                        val changedCharacter = anchorText != null && endText != null && endText != startText
                        if (!moved && (changedCharacter || (change.position - down.position).getDistance() > viewConfiguration.touchSlop || end != start)) {
                            moved = true
                            selection.dragging = true
                        }
                        if (moved) {
                            if (anchorText != null && endText != null) selection.selectText(anchorText, endText, currentColumns, currentIncludeDate, currentSoftWrap)
                            else if (anchorText == null) selection.extend(anchor, end)
                        }
                        change.consume()
                        if (!change.pressed || !event.buttons.isPrimaryPressed) {
                            if (!moved && !shift && change.changedToUpIgnoreConsumed()) {
                                selection.placeAnchor(start, startText)
                            }
                            if (selection.textRange?.collapsed == true) selection.clear()
                            break
                        }
                    }
                } finally {
                    selection.pressed = false
                    selection.dragging = false
                }
            }
        }
}
