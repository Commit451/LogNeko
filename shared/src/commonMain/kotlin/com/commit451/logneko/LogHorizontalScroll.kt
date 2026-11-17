package com.commit451.logneko

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.*

/** Virtual horizontal extent: never create a million-pixel-wide Compose layout for a long log. */
@Stable
internal class LogHorizontalScroll : ScrollbarAdapter {
    var offset by mutableFloatStateOf(0f)
        private set
    var viewport by mutableFloatStateOf(0f)
        private set
    private var widest by mutableFloatStateOf(0f)
    private val measuredWidths = mutableMapOf<Long, Float>()
    val maximum: Float get() = (widest - viewport).coerceAtLeast(0f)
    val scrollableState = ScrollableState { delta -> scrollBy(delta) }

    override val scrollOffset: Double get() = offset.toDouble()
    override val contentSize: Double get() = maxOf(widest, viewport).toDouble()
    override val viewportSize: Double get() = viewport.toDouble()
    override suspend fun scrollTo(scrollOffset: Double) { scrollToPosition(scrollOffset.toFloat()) }

    fun scrollToPosition(value: Float) { offset = value.coerceIn(0f, maximum) }
    fun scrollBy(delta: Float): Float {
        val before = offset
        scrollToPosition(before + delta)
        return offset - before
    }
    fun resize(width: Float) { viewport = width; scrollToPosition(offset) }
    fun measured(id: Long, width: Float) {
        val previous = measuredWidths.put(id, width)
        if (width > widest) widest = width
        else if (previous != null && previous == widest && width < previous) recomputeExtent()
    }
    fun retain(rows: List<LogEntry>) {
        // Check only measured records against the ordered snapshot, not every log's text.
        if (measuredWidths.keys.removeAll { id -> rows.binarySearchBy(id) { it.id } < 0 }) recomputeExtent()
    }
    private fun recomputeExtent() {
        widest = measuredWidths.values.maxOrNull() ?: 0f
        scrollToPosition(offset)
    }
}
