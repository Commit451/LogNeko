package com.commit451.logneko

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Test
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class LogWrappingUiTest {
    private lateinit var compose: DesktopComposeUiTest
    private val clipboard = Clipboard("LogNeko wrap tests")
    private fun withLog(message: String, width: Int = 1060, contentWidth: State<Dp>? = null,
        createController: (AdbGateway) -> LogcatController = { LogcatController(it) },
        block: (LogcatController) -> Unit) = runDesktopComposeUiTest(width = width, height = 640) {
        compose = this
        val gateway = object : AdbGateway {
            override suspend fun resolve(override: String) = "/synthetic/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-wrap", "device", "Synthetic_device"))
            override fun lines(adb: String, serial: String) = emptyFlow<String>()
            override fun records(adb: String, serial: String) = flow {
                emit(LogEntry(0, "11-17 12:00:00.000", 451, 452, LogLevel.INFO, "SyntheticWrap", message, packageName = "synthetic.example"))
                awaitCancellation()
            }
        }
        val controller = createController(gateway)
        try {
            controller.toggleFollow()
            setContent { Box(Modifier.width(contentWidth?.value ?: width.dp).fillMaxHeight()) {
                App(controller, onCopy = { clipboard.setContents(StringSelection(it), null) })
            } }
            controller.configureAdb()
            waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == 1 }
            block(controller)
        } finally { controller.close() }
    }
    private fun record() = compose.onNodeWithTag("log-text-0", useUnmergedTree = true)
    private fun list() = compose.onNodeWithTag("log-list")
    private fun axis() = list().fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
    private fun caret(offset: Int): Offset {
        val rect = record().logLayout().getCursorRect(offset)
        val node = record().fetchSemanticsNode()
        val scale = node.config[LogLayoutScaleKey]
        return node.positionInRoot + Offset(rect.left * scale - axis().value(), rect.center.y * scale) - list().fetchSemanticsNode().positionInRoot
    }
    private fun copy(): String {
        list().performKeyInput { keyDown(Key.MetaLeft); pressKey(Key.C); keyUp(Key.MetaLeft) }
        return clipboard.getData(DataFlavor.stringFlavor) as String
    }
    private fun capture(name: String) {
        val file = File("build/reports/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(compose.onNodeWithTag("console").captureToImage().toAwtImage(), "png", file)
    }
    private fun select(from: Int, until: Int) {
        val start = caret(from)
        val end = caret(until)
        list().performMouseInput { moveTo(start); press(); moveTo(end, delayMillis = 100); release() }
    }

    @Test fun defaultUnwrappedLineScrollsHorizontallyAndCopiesAnOffscreenSubstring() = withLog("prefix " + "0123456789 ".repeat(180) + "TARGET_SUFFIX") { controller ->
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOff() }
        assertFalse(controller.state.value.softWrap)
        assertEquals(1, record().logLayout().lineCount)
        compose.onNodeWithTag("log-horizontal-scrollbar").assertIsDisplayed()
        assertTrue(axis().maxValue() > 1000f)
        compose.onNodeWithTag("log-horizontal-scrollbar").performMouseInput { click(Offset(width * 0.75f, center.y)) }
        compose.waitForIdle()
        assertTrue(axis().value() > 0f, "The visible scrollbar must scroll the same text viewport")
        val beforeWheel = axis().value()
        list().performMouseInput { moveTo(center); scroll(12f, ScrollWheel.Horizontal) }
        compose.waitForIdle()
        assertTrue(axis().value() > beforeWheel, "A real sideways wheel event must scroll the log text")
        val text = record().logLayout().layoutInput.text.text
        val from = text.indexOf("TARGET_SUFFIX")
        val target = caret(from)
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(target.x - 300f, 0f) }
        compose.waitForIdle()
        val start = caret(from)
        val end = caret(from + "TARGET_SUFFIX".length)
        assertTrue(start.x in 0f..1060f)
        assertTrue(end.x in 0f..1060f)
        list().performMouseInput { moveTo(start); press(); moveTo(end, delayMillis = 100); release() }
        assertEquals("TARGET_SUFFIX", copy())
        capture("log-unwrapped-scrolled-selection")
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
        compose.waitUntil { controller.state.value.softWrap }
        compose.onNodeWithTag("log-horizontal-scrollbar").assertDoesNotExist()
        assertTrue(record().logLayout().lineCount > 2)
        assertTrue(record().logLayout().getLineLeft(1) < 2f, "Continuation uses the whole editor width, not a message cell")
        assertEquals(text, record().logLayout().layoutInput.text.text, "Soft wrapping a single logical line must not insert newlines")
        capture("log-soft-wrapped")
        compose.onNodeWithTag("copy-selection").assertDoesNotExist()
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
        compose.waitUntil { !controller.state.value.softWrap }
        assertEquals(1, record().logLayout().lineCount)
        compose.onNodeWithTag("log-horizontal-scrollbar").assertIsDisplayed()
    }

    @Test fun hardNewlinesStayMultilineButOnlyUnwrappedModePadsTheHeaderWidth() = withLog("first\n  second\nthird") { controller ->
        val unwrapped = record().logLayout()
        val original = unwrapped.layoutInput.text.text
        val header = unwrapped.columnRange(LogColumn.MESSAGE)!!.start
        assertEquals(3, unwrapped.lineCount)
        assertTrue(original.contains("\n" + " ".repeat(header) + "  second"))
        assertTrue(unwrapped.getCursorRect(original.indexOf("second")).left > unwrapped.getCursorRect(header).left)
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
        compose.waitUntil { controller.state.value.softWrap }
        val wrapped = record().logLayout()
        val changed = wrapped.layoutInput.text.text
        assertTrue(changed.endsWith("first\n  second\nthird"))
        assertEquals(3, wrapped.lineCount)
        assertTrue(wrapped.getCursorRect(changed.indexOf("second")).left < 30f)
        assertEquals("first\n  second\nthird", controller.state.value.visible.single().message)
    }

    @Test fun savedToggleSurvivesRecreatingTheAppAndSettingsNavigation() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        val create: (AdbGateway) -> LogcatController = { gateway ->
            val store = DesktopViewSettings(Preferences.userRoot().node(node.absolutePath()))
            LogcatController(gateway, initialSoftWrap = store.softWrap(), saveSoftWrap = store::saveSoftWrap)
        }
        try {
            withLog("Synthetic long value ".repeat(60), createController = create) { controller ->
                compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOff().performClick() }
                compose.waitUntil { controller.state.value.softWrap }
                assertTrue(DesktopViewSettings(node).softWrap())
                compose.onNodeWithTag("settings").performClick()
                compose.onNodeWithTag("close-settings").performClick()
                compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOn() }
                assertTrue(record().logLayout().lineCount > 1)
            }
            withLog("Synthetic long value ".repeat(60), createController = create) { controller ->
                compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOn().performClick() }
                compose.waitUntil { !controller.state.value.softWrap }
                assertFalse(DesktopViewSettings(node).softWrap())
                assertEquals(1, record().logLayout().lineCount)
            }
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }

    @Test fun failedPreferenceSaveIsVisibleAndDoesNotPretendWrappingChanged() {
        var fail = true
        withLog("Synthetic message", createController = { LogcatController(it, saveSoftWrap = { if (fail) error("Synthetic disk failure") }) }) { controller ->
            compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
            compose.onNodeWithTag("view-settings-error").assertTextContains("Synthetic disk failure", substring = true)
            compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOff() }
            assertFalse(controller.state.value.softWrap)
            compose.runOnIdle { fail = false }
            compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
            compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOn() }
            compose.onNodeWithTag("view-settings-error").assertDoesNotExist()
        }
    }

    @Test fun horizontalEdgeDragExtendsSelectionWithoutOpeningDetails() = withLog("Synthetic ".repeat(500)) {
        val text = record().logLayout().layoutInput.text.text
        val from = text.indexOf("Synthetic ")
        val start = caret(from)
        compose.mainClock.autoAdvance = false
        list().performMouseInput { moveTo(start); press(); moveTo(Offset(width - 1f, start.y), delayMillis = 100) }
        compose.mainClock.advanceTimeBy(1_200)
        list().performMouseInput { release() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(axis().value() > 500f)
        val selected = record().fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(from, selected.start)
        assertEquals(text.substring(selected.start, selected.end), copy())
        compose.onNodeWithTag("log-detail").assertDoesNotExist()
    }

    @Test fun aVeryWideUnwrappedLineStaysReachableWithoutAnOversizedComposeLayout() = withLog("x".repeat(60_000) + "END_MARKER") { controller ->
        assertFalse(controller.state.value.effectiveSoftWrap)
        assertEquals(1, record().logLayout().lineCount)
        assertTrue(record().logLayout().multiParagraph.width * record().fetchSemanticsNode().config[LogLayoutScaleKey] > 262_143f)
        assertTrue(record().fetchSemanticsNode().boundsInRoot.width <= 1060f)
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(axis().maxValue(), 0f) }
        compose.waitForIdle()
        val text = record().logLayout().layoutInput.text.text
        select(text.indexOf("END_MARKER"), text.length)
        capture("log-extreme-unwrapped")
        assertEquals("END_MARKER", copy())
    }

    @Test fun oversizedLogicalLineForcesWrappingUntilItLeavesTheVisibleData() = withLog("x".repeat(FORCE_SOFT_WRAP_LENGTH + 1)) { controller ->
        assertTrue(controller.state.value.softWrapForced)
        assertFalse(controller.state.value.softWrap)
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOn().assertIsNotEnabled() }
        compose.onNodeWithTag("soft-wrap-required").assertIsDisplayed()
        assertTrue(record().logLayout().lineCount > 100)
        compose.onNodeWithTag("log-horizontal-scrollbar").assertDoesNotExist()
        controller.clearView()
        compose.waitUntil { controller.state.value.visible.isEmpty() }
        compose.inLogViewSettings { onNodeWithTag("soft-wrap").assertIsOff().assertIsEnabled() }
        compose.onNodeWithTag("soft-wrap-required").assertDoesNotExist()
    }

    @Test fun resizingReflowsTheWholeTextStreamWithoutChangingSelectionOrCopiedText() {
        val width = mutableStateOf(1280.dp)
        withLog("paragraph segment ".repeat(140), width = 1280, contentWidth = width) { controller ->
            compose.inLogViewSettings { onNodeWithTag("soft-wrap").performClick() }
            compose.waitUntil { controller.state.value.softWrap }
            val text = record().logLayout().layoutInput.text.text
            val from = text.indexOf("paragraph")
            select(from, from + "paragraph".length)
            val lines = record().logLayout().lineCount
            compose.runOnIdle { width.value = 1060.dp }
            assertTrue(record().logLayout().lineCount > lines)
            assertEquals(text, record().logLayout().layoutInput.text.text)
            assertEquals("paragraph", copy())
            assertTrue(record().logLayout().getLineLeft(1) < 2f)
        }
    }
}