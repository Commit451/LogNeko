package com.commit451.logneko

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Test
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

/** Real mouse/key input against the production UI; records and clipboard are isolated fixtures. */
@OptIn(ExperimentalTestApi::class)
class LogSelectionUiTest {
    private lateinit var compose: DesktopComposeUiTest
    private val clipboard = Clipboard("LogNeko selection test")
    private var copies = 0
    private val rows = List(80) { index ->
        LogEntry(index.toLong(), "11-17 12:00:00.123456", 451, 452, LogLevel.INFO,
            "SyntheticSelection", "Synthetic record $index" + if (index == 2) "\n    at synthetic.Frame.call(Frame.kt:42)\n" + "untruncated ".repeat(40) else "",
            packageName = "synthetic.example", processName = "synthetic.example:worker")
    }
    private val gateway = object : AdbGateway {
        override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
        override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-selection", "device", "Synthetic_device"))
        override fun lines(adb: String, serial: String) = emptyFlow<String>()
        override fun records(adb: String, serial: String) = flow {
            rows.forEach { emit(it) }
            awaitCancellation()
        }
        override suspend fun clear(adb: String, serial: String) = Unit
    }

    private fun withLogs(
        source: AdbGateway = gateway,
        buffer: LogBuffer = LogBuffer(),
        initialRows: Int = rows.size,
        width: Int = 1280,
        block: (LogcatController) -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = 820) {
        compose = this
        val controller = LogcatController(source, buffer = buffer, initialIncludeDateInTime = false)
        try {
            controller.toggleFollow()
            setContent { App(controller, onCopy = {
                copies++
                clipboard.setContents(StringSelection(it), null)
            }) }
            controller.configureAdb()
            waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == initialRows }
            onNodeWithTag("log-${controller.state.value.visible.first().id}").assertIsDisplayed()
            block(controller)
        } finally { controller.close() }
    }

    private fun rowPosition(id: Long): Offset {
        val list = compose.onNodeWithTag("log-list").fetchSemanticsNode().boundsInRoot
        val row = compose.onNodeWithTag("log-$id").fetchSemanticsNode().boundsInRoot
        // The left gutter explicitly selects complete records; glyph drags now select text.
        return Offset(8f, row.center.y - list.top)
    }

    private fun drag(from: Long, to: Long) {
        val start = rowPosition(from)
        val end = rowPosition(to)
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(start)
            press()
            moveTo(Offset(start.x + 12f, start.y), delayMillis = 30)
            moveTo(end, delayMillis = 80)
            release()
        }
    }

    private fun copyWith(key: Key) {
        compose.onNodeWithTag("log-list").performKeyInput {
            keyDown(key)
            pressKey(Key.C)
            keyUp(key)
        }
    }

    private fun copied(): String = clipboard.getData(DataFlavor.stringFlavor) as String

    private fun click(id: Long) {
        val position = rowPosition(id)
        compose.onNodeWithTag("log-list").performMouseInput { click(position) }
    }

    private fun expected(from: Int, to: Int) = rows.subList(from, to + 1).joinToString("\n") { it.asText() }

    @Test fun dragHighlightsAndCopiesCompleteRowsInsteadOfOpeningDetails() = withLogs {
        drag(1, 4)
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        (1L..4L).forEach { compose.onNodeWithTag("log-$it").assertIsSelected() }
        compose.onNodeWithTag("log-0").assertIsNotSelected()
        compose.onNodeWithTag("log-5").assertIsNotSelected()
        val expected = rows.subList(1, 5).joinToString("\n") { it.asText() }
        copyWith(Key.MetaLeft)
        assertEquals(expected, copied(), "Copy includes hidden PID/TID, full date, and untruncated multiline messages")
        copyWith(Key.CtrlLeft)
        assertEquals(expected, copied())
        compose.onNodeWithTag("copy-selection").performClick()
        assertEquals(expected, copied())
        assertEquals(3, copies)
    }

    @Test fun reverseDragKeepsChronologicalCopyOrderAndEscapeClearsTheHighlight() = withLogs {
        drag(6, 2)
        (2L..6L).forEach { compose.onNodeWithTag("log-$it").assertIsSelected() }
        compose.onNodeWithTag("log-1").assertIsNotSelected()
        copyWith(Key.CtrlLeft)
        assertEquals(expected(2, 6), copied())
        compose.onNodeWithTag("log-list").performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        (2L..6L).forEach { compose.onNodeWithTag("log-$it").assertIsNotSelected() }
        copyWith(Key.MetaLeft)
        assertEquals(1, copies)
    }

    @Test fun ordinaryClickAndSmallJitterOpenNoUiAndCopyOnlyAfterDragging() = withLogs {
        val start = rowPosition(1)
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(start)
            press()
            moveTo(start + Offset(1f, 1f), delayMillis = 25)
            release()
        }
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        compose.onNodeWithTag("copy-log").assertDoesNotExist()
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        compose.onNodeWithTag("log-1").assertIsNotSelected()
        copyWith(Key.MetaLeft)
        assertEquals(0, copies, "A click is only a selection anchor, not an implicit whole-record Copy")
        val position = rowPosition(2)
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(position)
            press()
            moveTo(position + Offset(150f, 0f), delayMillis = 80)
            release()
        }
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        compose.onNodeWithTag("selection-count").assertTextEquals("1 selected")
        compose.onNodeWithTag("log-2").assertIsSelected()
        copyWith(Key.CtrlLeft)
        assertEquals(rows[2].asText(), copied())
        compose.onNodeWithTag("log-list").performScrollToIndex(3)
        click(3)
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        compose.onNodeWithTag("log-3").assertIsNotSelected()
        copyWith(Key.CtrlLeft)
        assertEquals(1, copies, "Clicking after a drag must clear it without copying another record")
    }

    @Test fun shiftClickExtendsFromTheAnchorWithoutOpeningDetails() = withLogs {
        click(2)
        compose.onNodeWithTag("log-list").performScrollToIndex(5)
        compose.onNodeWithTag("log-list").performKeyInput { keyDown(Key.ShiftLeft) }
        click(5)
        compose.onNodeWithTag("log-list").performKeyInput { keyUp(Key.ShiftLeft) }
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        copyWith(Key.CtrlLeft)
        assertEquals(expected(2, 5), copied())
        compose.onNodeWithTag("log-list").performScrollToIndex(0)
        compose.onNodeWithTag("log-list").performKeyInput { keyDown(Key.ShiftLeft) }
        click(0)
        compose.onNodeWithTag("log-list").performKeyInput { keyUp(Key.ShiftLeft) }
        copyWith(Key.MetaLeft)
        assertEquals(expected(0, 2), copied())
    }

    @Test fun selectAllIncludesOffscreenFilteredRowsButNotHiddenRecords() = withLogs { controller ->
        controller.setFilter(LogFilter("message~:^Synthetic.record.[1357]$"))
        compose.waitUntil { controller.state.value.visible.size == 4 }
        click(1)
        compose.onNodeWithTag("log-list").performKeyInput {
            keyDown(Key.CtrlLeft); pressKey(Key.A); keyUp(Key.CtrlLeft)
        }
        copyWith(Key.CtrlLeft)
        assertEquals(listOf(1, 3, 5, 7).joinToString("\n") { rows[it].asText() }, copied())
        controller.setFilter(LogFilter())
        compose.waitUntil { controller.state.value.visible.size == rows.size }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        click(1)
        compose.onNodeWithTag("log-list").performKeyInput {
            keyDown(Key.MetaLeft); pressKey(Key.A); keyUp(Key.MetaLeft)
        }
        compose.onNodeWithTag("selection-count").assertTextEquals("80 selected")
        copyWith(Key.MetaLeft)
        assertEquals(expected(0, 79), copied())
    }

    @Test fun heldDragAutoScrollsBothEdgesAndCopiesRowsRecycledOutOfTheViewport() = withLogs {
        val start = rowPosition(1)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(start); press(); moveTo(Offset(start.x, height.toFloat() - 1f), delayMillis = 80)
        }
        compose.mainClock.advanceTimeBy(1_600)
        // End the gesture without moving: the endpoint must have followed the scrolling viewport.
        compose.onNodeWithTag("log-list").performMouseInput { release() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("log-1").assertDoesNotExist()
        copyWith(Key.CtrlLeft)
        val lastId = Regex("Synthetic record (\\d+)").findAll(copied()).last().groupValues[1].toInt()
        assertTrue(lastId > 20, "Holding at the bottom must extend beyond the original viewport")
        assertEquals(expected(1, lastId), copied(), "Offscreen intermediate rows must not disappear from Copy")
        // Start near the current top, then hold at the upper edge to return all the way to row zero.
        val current = compose.onAllNodes(hasTestTag("log-list")).fetchSemanticsNodes().single()
        val visible = compose.onAllNodes(isSelected()).fetchSemanticsNodes().filter { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.TestTag) }
        val startRow = visible.first { it.boundsInRoot.center.y > current.boundsInRoot.top + 40f }
        val anchor = startRow.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag].removePrefix("log-").toInt()
        val reverseStart = rowPosition(anchor.toLong())
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(reverseStart); press(); moveTo(Offset(reverseStart.x, 1f), delayMillis = 80)
        }
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithTag("log-list").performMouseInput { release() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("log-0").assertIsDisplayed().assertIsSelected()
        copyWith(Key.MetaLeft)
        assertEquals(expected(0, anchor), copied())
    }

    @Test fun selectionSurvivesSettingsAndColumnChangesAtMinimumWidth() = withLogs(width = 1060) { controller ->
        drag(1, 4)
        compose.onNodeWithTag("selection-count").assertTextEquals("4 selected")
        compose.onNodeWithTag("copy-selection").assertIsDisplayed()
        compose.onNodeWithTag("clear-selection").assertIsDisplayed()
        val file = File("build/reports/drag-selection.png").apply { parentFile.mkdirs() }
        ImageIO.write(compose.onNodeWithTag("console").captureToImage().toAwtImage(), "png", file)
        compose.onNodeWithTag("settings").performClick()
        compose.onNodeWithTag("column-toggle-time").performClick()
        compose.waitUntil { LogColumn.TIME !in controller.state.value.visibleColumns }
        compose.onNodeWithTag("close-settings").performClick()
        compose.onNodeWithTag("selection-count").assertTextEquals("4 selected")
        compose.onNodeWithTag("copy-selection").performClick()
        assertEquals(expected(1, 4), copied())
        compose.onNodeWithTag("clear-selection").performClick()
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
    }

    @Test fun searchKeyboardShortcutsDoNotCopyTheLogSelectionAndClearRemovesIt() = withLogs { controller ->
        drag(1, 4)
        compose.onNodeWithTag("search").performClick()
        compose.onNodeWithTag("search").performKeyInput {
            keyDown(Key.MetaLeft); pressKey(Key.A); pressKey(Key.C); keyUp(Key.MetaLeft)
        }
        assertEquals(0, copies, "Text-field shortcuts must never bubble into the log selection")
        compose.onNodeWithTag("selection-count").assertTextEquals("4 selected")
        compose.onNodeWithTag("search").performTextInput("Synthetic record 1")
        compose.waitUntil { controller.state.value.filter.search == "Synthetic record 1" }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        controller.setFilter(LogFilter())
        compose.waitUntil { controller.state.value.visible.size == rows.size }
        compose.onNodeWithTag("search").performKeyInput { pressKey(Key.Escape) }
        drag(1, 3)
        compose.onNodeWithTag("clear-view").performClick()
        compose.waitUntil { controller.state.value.visible.isEmpty() }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
    }

    @Test fun incomingLogsDoNotMoveOrExpandSelectionAndFollowResumesAfterDeselecting() {
        val incoming = MutableSharedFlow<LogEntry>(extraBufferCapacity = 100)
        val streaming = object : AdbGateway by gateway {
            override fun records(adb: String, serial: String) = flow {
                rows.forEach { emit(it) }
                incoming.collect { emit(it) }
            }
        }
        withLogs(source = streaming) { controller ->
            drag(1, 4)
            controller.toggleFollow()
            compose.waitUntil { controller.state.value.follow && incoming.subscriptionCount.value == 1 }
            val position = rowPosition(1)
            compose.runOnIdle { assertTrue(incoming.tryEmit(rows[0].copy(message = "Synthetic arriving after selection"))) }
            compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == 81 }
            assertEquals(position, rowPosition(1))
            copyWith(Key.CtrlLeft)
            assertEquals(expected(1, 4), copied())
            compose.onNodeWithTag("clear-selection").performClick()
            compose.onNodeWithTag("log-80").assertIsDisplayed()
            assertFalse(controller.state.value.paused, "Selection holds Follow, not capture")
        }
    }

    @Test fun bufferEvictionClearsSelectionInsteadOfCopyingReplacementRows() {
        val incoming = MutableSharedFlow<LogEntry>(extraBufferCapacity = 100)
        val streaming = object : AdbGateway by gateway {
            override fun records(adb: String, serial: String) = flow {
                rows.take(8).forEach { emit(it) }
                incoming.collect { emit(it) }
            }
        }
        withLogs(source = streaming, buffer = LogBuffer(maxEntries = 8), initialRows = 8) { controller ->
            drag(1, 4)
            compose.waitUntil { incoming.subscriptionCount.value == 1 }
            compose.runOnIdle { rows.take(3).forEach { assertTrue(incoming.tryEmit(it)) } }
            compose.waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.first().id == 3L }
            compose.onNodeWithTag("copy-selection").assertDoesNotExist()
            copyWith(Key.CtrlLeft)
            assertEquals(0, copies)
        }
    }
}
