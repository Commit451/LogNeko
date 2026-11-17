package com.commit451.logneko

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import kotlin.test.assertTrue

/** Read the real unified Text's layout and field annotations; never fabricate per-column nodes. */
internal fun SemanticsNodeInteraction.logLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
    return layouts.single()
}

internal fun TextLayoutResult.columnRange(column: LogColumn): TextRange? = layoutInput.text
    .getStringAnnotations("log-column", 0, layoutInput.text.length).firstOrNull { it.item == column.key }
    ?.let { TextRange(it.start, it.end) }

internal fun SemanticsNodeInteraction.logColumnText(column: LogColumn): String? {
    val layout = logLayout()
    return layout.columnRange(column)?.let { layout.layoutInput.text.text.substring(it.start, it.end) }
}

internal fun SemanticsNodeInteraction.logColumnBounds(column: LogColumn): Rect {
    val layout = logLayout()
    val range = requireNotNull(layout.columnRange(column))
    val node = fetchSemanticsNode()
    val cursor = layout.getCursorRect(range.start)
    val origin = node.positionInRoot
    val left = origin.x + cursor.left
    val right = if (column == LogColumn.MESSAGE) node.boundsInRoot.right else origin.x + layout.getCursorRect(range.end).left
    return Rect(left, origin.y + cursor.top, right, origin.y + cursor.bottom)
}
