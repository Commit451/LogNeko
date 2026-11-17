package com.commit451.logneko

import kotlin.test.*

class LogHorizontalScrollTest {
    private fun row(id: Long) = LogEntry(id, "", null, null, LogLevel.INFO, "", "Synthetic")

    @Test fun widthsSurviveLazyRecyclingButAreRemovedWhenTheRecordLeavesTheData() {
        val scroll = LogHorizontalScroll()
        scroll.resize(100f)
        scroll.measured(1, 1000f)
        scroll.measured(2, 200f)
        scroll.scrollToPosition(850f)
        scroll.retain(listOf(row(1), row(2)))
        assertEquals(850f, scroll.offset)
        assertEquals(900f, scroll.maximum)
        scroll.retain(listOf(row(2)))
        assertEquals(100f, scroll.maximum)
        assertEquals(100f, scroll.offset)
        scroll.retain(emptyList())
        assertEquals(0f, scroll.maximum)
        assertEquals(0f, scroll.offset)
    }

    @Test fun resizingAndRemeasuringClampOffsetsWithoutInventingScrollTravel() {
        val scroll = LogHorizontalScroll()
        scroll.resize(100f)
        scroll.measured(1, 500f)
        assertEquals(400f, scroll.scrollBy(1000f))
        assertEquals(0f, scroll.scrollBy(10f))
        scroll.resize(300f)
        assertEquals(200f, scroll.offset)
        scroll.measured(1, 250f)
        assertEquals(0f, scroll.offset)
        assertEquals(0f, scroll.maximum)
        assertEquals(0f, scroll.scrollBy(-100f))
    }
}
