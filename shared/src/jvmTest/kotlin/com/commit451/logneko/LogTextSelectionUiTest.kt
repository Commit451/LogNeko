package com.commit451.logneko

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Test
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

/** Pixel-accurate mouse drags over actual glyphs, not semantic selection shortcuts. */
@OptIn(ExperimentalTestApi::class)
class LogTextSelectionUiTest {
    private lateinit var compose: DesktopComposeUiTest
    private val clipboard = Clipboard("LogNeko exact text selection test")
    private val message = "{\"id\":7,\"name\":\"Synthetic cat\",\"ready\":true}"
    private fun entry(id: Int, text: String) = LogEntry(id.toLong(), "11-17 12:34:56.123456", 451, 452,
        LogLevel.INFO, "SyntheticJson", text, packageName = "synthetic.example", processName = "synthetic.example:worker")

    private fun withLogs(messages: List<String> = listOf(message), softWrap: Boolean = true, block: (LogcatController) -> Unit) =
        runDesktopComposeUiTest(width = 1060, height = 640) {
            compose = this
            val gateway = object : AdbGateway {
                override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
                override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-json", "device", "Synthetic_device"))
                override fun lines(adb: String, serial: String) = emptyFlow<String>()
                override fun records(adb: String, serial: String) = flow {
                    messages.forEachIndexed { index, text -> emit(entry(index, text)) }
                    awaitCancellation()
                }
                override suspend fun clear(adb: String, serial: String) = Unit
            }
            val controller = LogcatController(gateway, initialSoftWrap = softWrap)
            try {
                controller.toggleFollow()
                setContent { App(controller, onCopy = { clipboard.setContents(StringSelection(it), null) }) }
                controller.configureAdb()
                waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == messages.size }
                block(controller)
            } finally { controller.close() }
        }

    private fun cell(id: Int) = compose.onNodeWithTag("log-text-$id", useUnmergedTree = true)

    private fun layout(id: Int): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        cell(id).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        return results.single()
    }

    private fun caret(id: Int, offset: Int, column: LogColumn = LogColumn.MESSAGE): Offset {
        val layout = layout(id)
        val cursor = layout.getCursorRect(layout.columnRange(column)!!.start + offset)
        val origin = cell(id).fetchSemanticsNode().positionInRoot
        val list = compose.onNodeWithTag("log-list").fetchSemanticsNode().positionInRoot
        return origin + Offset(cursor.left, cursor.center.y) - list
    }

    private fun drag(from: Offset, to: Offset) {
        compose.onNodeWithTag("log-list").performMouseInput {
            moveTo(from); press(); moveTo(to, delayMillis = 100); release()
        }
    }

    private fun copy(key: Key = Key.MetaLeft): String {
        compose.onNodeWithTag("log-list").performKeyInput { keyDown(key); pressKey(Key.C); keyUp(key) }
        return clipboard.getData(DataFlavor.stringFlavor) as String
    }

    @Test fun clickingTextNeverOpensDetailsOrCopiesAnUnselectedRecord() = withLogs {
        clipboard.setContents(StringSelection("unchanged"), null)
        val before = compose.onNodeWithTag("log-list").fetchSemanticsNode().boundsInRoot
        val position = caret(0, message.indexOf("Synthetic"))
        compose.onNodeWithTag("log-list").performMouseInput { click(position) }
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        compose.onNodeWithTag("log-identity").assertDoesNotExist()
        compose.onNodeWithTag("copy-log").assertDoesNotExist()
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        compose.onNodeWithTag("log-0").assertIsNotSelected().assertHasNoClickAction()
        assertEquals(before, compose.onNodeWithTag("log-list").fetchSemanticsNode().boundsInRoot)
        assertEquals("unchanged", copy(), "A plain click must not copy hidden whole-record text")
        drag(caret(0, 1), caret(0, 7))
        assertEquals(message.substring(1, 7), copy())
        compose.onNodeWithTag("log-list").performMouseInput { click(position) }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        assertEquals(message.substring(1, 7), copy(), "Clicking clears selection without changing the clipboard")
    }

    @Test fun wheelScrollingWhileDraggingSelectsAcrossOffscreenMessagesInBothDirections() {
        val texts = List(100) { "prefix record $it suffix" + if (it % 7 == 5) "\n    continuation 日本語 🐈 $it" else "" }
        for (softWrap in listOf(false, true)) withLogs(texts, softWrap = softWrap) { controller ->
            LogColumn.entries.filter { it != LogColumn.MESSAGE }.forEach { controller.setColumnVisible(it, false) }
            compose.waitUntil { controller.state.value.visibleColumns == setOf(LogColumn.MESSAGE) }
            val start = caret(0, 7)
            val end = caret(2, 13)
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("log-list").performMouseInput { moveTo(start); press(); moveTo(end, delayMillis = 100) }
                repeat(4) {
                    compose.onNodeWithTag("log-list").performMouseInput { scroll(10f) }
                    compose.mainClock.advanceTimeBy(400)
                }
                assertTrue(selectedRowIds().any { it > 10 }, "Highlight must follow wheel scrolling before the mouse is released")
            } finally {
                // No mouse move after the wheel: the endpoint must already track layout.
                compose.onNodeWithTag("log-list").performMouseInput { release() }
                compose.mainClock.autoAdvance = true
            }
            compose.waitForIdle()
            cell(0).assertDoesNotExist()
            val lastId = selectedRowIds().max()
            assertTrue(lastId > 10, "Wheel must scroll while the primary button stays down (softWrap=$softWrap)")
            val lastRange = cell(lastId).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val expected = listOf(texts[0].drop(7)) + texts.subList(1, lastId) + texts[lastId].take(lastRange.end)
            assertEquals(expected.joinToString("\n"), copy())
            compose.onNodeWithTag("copy-selection").performClick()
            assertEquals(expected.joinToString("\n"), clipboard.getData(DataFlavor.stringFlavor))
            compose.onNodeWithTag("log-detail").assertDoesNotExist()
            val screenshot = File("build/reports/multi-message-drag-${if (softWrap) "wrapped" else "unwrapped"}.png").apply { parentFile.mkdirs() }
            ImageIO.write(compose.onNodeWithTag("console").captureToImage().toAwtImage(), "png", screenshot)

            // Prepare a later viewport, then exercise real upward wheel input mid-drag.
            compose.onNodeWithTag("log-list").performScrollToIndex(70)
            val reverseStart = caret(72, 13)
            val reverseEnd = caret(71, 7)
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("log-list").performMouseInput { moveTo(reverseStart); press(); moveTo(reverseEnd, delayMillis = 100) }
                repeat(4) {
                    compose.onNodeWithTag("log-list").performMouseInput { scroll(-10f) }
                    compose.mainClock.advanceTimeBy(400)
                }
                assertTrue(selectedRowIds().any { it < 60 }, "Upward scrolling must extend the highlight before release")
            } finally {
                compose.onNodeWithTag("log-list").performMouseInput { release() }
                compose.mainClock.autoAdvance = true
            }
            compose.waitForIdle()
            cell(72).assertDoesNotExist()
            val firstId = selectedRowIds().min()
            assertTrue(firstId < 60, "Upward wheel must extend the same held selection")
            val firstRange = cell(firstId).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val reverseExpected = listOf(texts[firstId].drop(firstRange.start)) + texts.subList(firstId + 1, 72) + texts[72].take(13)
            assertEquals(reverseExpected.joinToString("\n"), copy(Key.CtrlLeft))
        }
    }

    private fun selectedRowIds() = compose.onAllNodes(isSelected()).fetchSemanticsNodes().mapNotNull {
        if (it.config.contains(SemanticsProperties.TestTag)) it.config[SemanticsProperties.TestTag].removePrefix("log-").toIntOrNull() else null
    }

    @Test fun draggingWithinJsonCopiesOnlyTheHighlightedSubstring() = withLogs {
        val start = message.indexOf("Synthetic")
        val end = start + "Synthetic cat".length
        drag(caret(0, start), caret(0, end))
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
        assertEquals("Synthetic cat", copy())
        compose.onNodeWithTag("copy-selection").performClick()
        assertEquals("Synthetic cat", clipboard.getData(DataFlavor.stringFlavor))
    }

    @Test fun reverseAndSingleCharacterDragsDoNotExpandToTheWholeRecord() = withLogs {
        val start = message.indexOf("Synthetic")
        drag(caret(0, start + 9), caret(0, start))
        assertEquals("Synthetic", copy(Key.CtrlLeft))
        val base = layout(0).columnRange(LogColumn.MESSAGE)!!.start
        cell(0).assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(base + start, base + start + 9)))
        val digit = message.indexOf('7')
        drag(caret(0, digit), caret(0, digit + 1))
        assertEquals("7", copy(), "One character must select even below the row-drag touch slop")
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
    }

    @Test fun multilineJsonHighlightsOnlyGlyphRangesAndCopiesOriginalWhitespace() {
        val json = """
            {
              "requestId": "synthetic-fixture",
              "payload": {
                "name": "Synthetic cat",
                "enabled": true
              },
              "ignored": "not selected"
            }
        """.trimIndent()
        withLogs(listOf(json)) {
            val start = json.indexOf("\"name\"")
            val end = json.indexOf("true") + 4
            // Compare the same hovered row state; Material's hover tint is not a text selection.
            val first = caret(0, start)
            compose.onNodeWithTag("log-list").performMouseInput { moveTo(first) }
            val before = compose.onNodeWithTag("log-0").captureToImage().toAwtImage()
            drag(caret(0, start), caret(0, end))
            assertEquals(json.substring(start, end), copy())
            val after = compose.onNodeWithTag("log-0").captureToImage().toAwtImage()
            val base = layout(0).columnRange(LogColumn.MESSAGE)!!.start
            val allowed = layout(0).getPathForRange(base + start, base + end).getBounds().translate(
                cell(0).fetchSemanticsNode().positionInRoot - compose.onNodeWithTag("log-0").fetchSemanticsNode().positionInRoot)
            var changed = 0
            for (y in 0 until minOf(before.height, after.height)) for (x in 0 until before.width) {
                if (before.getRGB(x, y) != after.getRGB(x, y)) {
                    assertTrue(x >= allowed.left - 1 && x <= allowed.right + 1 && y >= allowed.top - 1 && y <= allowed.bottom + 1,
                        "Only the measured selected glyph range may change; pixel ($x,$y), allowed $allowed")
                    changed++
                }
            }
            assertTrue(changed > 0, "Character selection must be visibly painted, not just stored")
            val file = File("build/reports/json-text-selection.png").apply { parentFile.mkdirs() }
            ImageIO.write(compose.onNodeWithTag("console").captureToImage().toAwtImage(), "png", file)
        }
    }

    @Test fun longJsonSoftWrapsAndItsOffscreenMiddleCanBeSelectedWithoutInsertedNewlines() {
        val json = (0 until 180).joinToString(prefix = "{", postfix = "}", separator = ",") {
            "\"key$it\":{\"name\":\"Synthetic 日本語 🐈 $it\",\"enabled\":true}"
        }
        withLogs(listOf(json)) {
            val start = json.indexOf("\"key110\"")
            val end = json.indexOf("\"key112\"") - 1
            val layout = layout(0)
            assertTrue(layout.lineCount > 50, "The entire message is wrapped rather than ellipsized")
            assertFalse(layout.hasVisualOverflow)
            var position = caret(0, start)
            val viewport = compose.onNodeWithTag("log-list").fetchSemanticsNode().boundsInRoot
            assertTrue(position.y > viewport.height, "Fixture section starts outside the initial viewport")
            repeat(4) {
                if (position.y > viewport.height - 180f || position.y < 30f) {
                    compose.onNodeWithTag("log-list").performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, position.y - 50f) }
                    compose.waitForIdle()
                    position = caret(0, start)
                }
            }
            assertTrue(position.y in 0f..viewport.height)
            val ending = caret(0, end)
            assertTrue(ending.y in 0f..viewport.height)
            drag(position, ending)
            assertEquals(json.substring(start, end), copy(), "Visual wraps must not add newline characters to JSON")
            assertFalse(copy(Key.CtrlLeft).contains('\n'))
        }
    }

    @Test fun emojiAndCombiningCharactersCopyExactly() {
        val text = "{\"value\":\"Synthetic 日本語 👩‍💻 cafe\u0301 🐈\",\"other\":0}"
        withLogs(listOf(text)) {
            val start = text.indexOf("日本語")
            val end = text.indexOf("\",\"other")
            drag(caret(0, start), caret(0, end))
            assertEquals(text.substring(start, end), copy())
        }
    }

    @Test fun textSelectionCanCrossRecordsWithPartialFirstAndLastMessages() {
        val texts = listOf("prefix first suffix", "middle record", "prefix last suffix")
        withLogs(texts) { controller ->
            // Message-only layout proves no hidden metadata is injected into a text selection.
            LogColumn.entries.filter { it != LogColumn.MESSAGE }.forEach { controller.setColumnVisible(it, false) }
            compose.waitUntil { controller.state.value.visibleColumns == setOf(LogColumn.MESSAGE) }
            drag(caret(0, 7), caret(2, 11))
            assertEquals("first suffix\nmiddle record\nprefix last", copy())
            drag(caret(2, 11), caret(0, 7))
            assertEquals("first suffix\nmiddle record\nprefix last", copy(Key.CtrlLeft))
        }
    }

    @Test fun crossRecordTextSelectionKeepsPartialEndpointsAfterLazyRecycling() {
        val texts = List(90) { "Synthetic record $it with exact text" }
        for (softWrap in listOf(false, true)) withLogs(texts, softWrap = softWrap) { controller ->
            LogColumn.entries.filter { it != LogColumn.MESSAGE }.forEach { controller.setColumnVisible(it, false) }
            compose.waitUntil { controller.state.value.visibleColumns == setOf(LogColumn.MESSAGE) }
            val start = caret(0, 10)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("log-list").performMouseInput {
                moveTo(start); press(); moveTo(Offset(start.x, height.toFloat() - 1f), delayMillis = 100)
            }
            compose.mainClock.advanceTimeBy(1_500)
            compose.onNodeWithTag("log-list").performMouseInput { release() }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            cell(0).assertDoesNotExist()
            val lastId = compose.onAllNodes(isSelected()).fetchSemanticsNodes().mapNotNull {
                if (it.config.contains(SemanticsProperties.TestTag)) it.config[SemanticsProperties.TestTag].removePrefix("log-").toIntOrNull() else null
            }.max()
            assertTrue(lastId > 20)
            val lastRange = cell(lastId).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val expected = listOf(texts.first().drop(10)) + texts.subList(1, lastId) + texts[lastId].take(lastRange.end)
            assertEquals(expected.joinToString("\n"), copy())
        }
    }

    @Test fun metadataSubstringsAndCrossColumnSelectionUseDisplayedTextOnly() = withLogs {
        drag(caret(0, 9, LogColumn.TAG), caret(0, 13, LogColumn.TAG))
        assertEquals("Json", copy())
        drag(caret(0, 9, LogColumn.TAG), caret(0, 7))
        assertEquals("Json".padEnd(23 - 9 + 1) + "synthetic.example".padEnd(36) + message.take(7), copy())
    }

    @Test fun shiftClickExtendsTextSelectionAndSettingsRestoresIt() = withLogs {
        val start = message.indexOf("Synthetic")
        drag(caret(0, start), caret(0, start + 9))
        compose.onNodeWithTag("log-list").performKeyInput { keyDown(Key.ShiftLeft) }
        val end = caret(0, start + 13)
        compose.onNodeWithTag("log-list").performMouseInput { click(end) }
        compose.onNodeWithTag("log-list").performKeyInput { keyUp(Key.ShiftLeft) }
        assertEquals("Synthetic cat", copy())
        compose.onNodeWithTag("settings").performClick()
        compose.onNodeWithTag("close-settings").performClick()
        val base = layout(0).columnRange(LogColumn.MESSAGE)!!.start
        cell(0).assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(base + start, base + start + 13)))
        compose.onNodeWithTag("copy-selection").performClick()
        assertEquals("Synthetic cat", clipboard.getData(DataFlavor.stringFlavor))
    }

    @Test fun changingColumnPresentationClearsTextOffsetsRatherThanCopyingDifferentText() = withLogs { controller ->
        drag(caret(0, 0, LogColumn.TIME), caret(0, 5, LogColumn.TIME))
        assertEquals("11-17", copy())
        controller.setIncludeDateInTime(false)
        compose.waitUntil { !controller.state.value.includeDateInTime }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        drag(caret(0, 1), caret(0, 7))
        assertEquals(message.substring(1, 7), copy())
        controller.setColumnVisible(LogColumn.MESSAGE, false)
        compose.waitUntil { LogColumn.MESSAGE !in controller.state.value.visibleColumns }
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
    }

    @Test fun heldEdgeDragSelectsBeyondViewportWithinOneGiantMessage() {
        val text = (0 until 200).joinToString("\n") { "  \"synthetic-line-$it\": \"value $it\"," }
        withLogs(listOf(text)) {
            val startOffset = text.indexOf("synthetic-line-1")
            val start = caret(0, startOffset)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("log-list").performMouseInput {
                moveTo(start); press(); moveTo(Offset(start.x, height.toFloat() - 1f), delayMillis = 100)
            }
            compose.mainClock.advanceTimeBy(1_500)
            compose.onNodeWithTag("log-list").performMouseInput { release() }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            val range = cell(0).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val base = layout(0).columnRange(LogColumn.MESSAGE)!!.start
            assertEquals(base + startOffset, range.start)
            assertTrue(range.end > base + text.indexOf("synthetic-line-30"))
            assertTrue(caret(0, startOffset).y < 0, "Selection anchor actually scrolled offscreen")
            assertEquals(text.substring(range.start - base, range.end - base), copy())
        }
    }
}
