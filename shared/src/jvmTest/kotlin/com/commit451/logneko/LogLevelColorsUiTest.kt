package com.commit451.logneko

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

/** Production UI with synthetic records; override only the OS theme, not the app's colors. */
@Suppress("DEPRECATION") // Compose exposes this test-only OS-theme override as an internal API.
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
@RunWith(Parameterized::class)
class LogLevelColorsUiTest(private val dark: Boolean, private val level: LogLevel, expectedArgb: Long) {
    private val expected = Color(expectedArgb)
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "dark={0}, level={1}")
        fun palettes(): List<Array<Any>> = listOf(false, true).flatMap { dark ->
            LogLevel.entries.map { level ->
                val color = when (level) {
                    LogLevel.VERBOSE, LogLevel.UNKNOWN -> if (dark) 0xFFA5B5AD else 0xFF4E6154
                    LogLevel.DEBUG -> if (dark) 0xFF9BBDF4 else 0xFF315F9D
                    LogLevel.INFO -> if (dark) 0xFFF6D76B else 0xFF7A5900
                    LogLevel.WARN -> if (dark) 0xFFF0A45D else 0xFF984800
                    LogLevel.ERROR, LogLevel.FATAL -> if (dark) 0xFFFF9691 else 0xFFCD0000
                }
                arrayOf<Any>(dark, level, color)
            }
        }
    }

    @Test fun severityColorsSurviveSelectionWrappingAndHiddenMetadataWithoutDetailsUi() = runDesktopComposeUiTest(width = 1060, height = 640) {
        val fixture = LogEntry(0, "11-17 12:00:00.123", 451, 452, level, "SyntheticColor",
            "Synthetic ${level.label} message " + "continued text ".repeat(24) + "\n    second line",
            packageName = "synthetic.example")
        val gateway = object : AdbGateway {
            override suspend fun resolve(override: String) = "/synthetic/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("synthetic-colors", "device", "Synthetic_device"))
            override fun lines(adb: String, serial: String) = emptyFlow<String>()
            override fun records(adb: String, serial: String) = flow { emit(fixture); awaitCancellation() }
            override suspend fun clear(adb: String, serial: String) = Unit
        }
        val controller = LogcatController(gateway, initialVisibleColumns = LogColumn.entries.toSet())
        var copied = ""
        try {
            controller.toggleFollow()
            setContent {
                CompositionLocalProvider(LocalSystemTheme provides if (dark) SystemTheme.Dark else SystemTheme.Light) {
                    App(controller, onCopy = { copied = it })
                }
            }
            controller.configureAdb()
            waitUntil(timeoutMillis = 10_000) { controller.state.value.visible.size == 1 }
            val record = onNodeWithTag("log-text-0", useUnmergedTree = true)
            val metadataColor = if (dark) Color(0xFFA5B5AD) else Color(0xFF4E6154)
            fun assertRecordColors() {
                val layout = record.logLayout()
                LogColumn.entries.forEach { column ->
                    val range = layout.columnRange(column) ?: return@forEach
                    val color = when (column) {
                        LogColumn.LEVEL, LogColumn.TAG, LogColumn.MESSAGE -> expected
                        else -> metadataColor
                    }
                    assertTextColor(layout, range, color, "${level.letter} ${column.label}")
                }
            }
            assertRecordColors()
            assertEquals(2, record.logLayout().lineCount, "Hard newlines remain intact before soft wrapping")
            onNodeWithTag("log-0").performMouseInput { click() }
            onNodeWithTag("log-0").assertIsNotSelected()
            onNodeWithTag("log-detail").assertDoesNotExist()
            onNodeWithTag("log-list").selectAllLogRecords()
            onNodeWithTag("log-0").assertIsSelected()
            assertRecordColors() // Selecting a row must not replace the severity foreground.
            onNodeWithTag("copy-selection").performClick()
            assertEquals(controller.state.value.visible.single().asText(), copied)

            onNodeWithTag("soft-wrap").performClick()
            waitUntil { controller.state.value.softWrap }
            assertTrue(record.logLayout().lineCount > 2, "The fixture must actually soft-wrap")
            assertRecordColors()

            // A message remains colored even when the level and tag columns are hidden.
            onNodeWithTag("settings").performClick()
            for (column in listOf(LogColumn.LEVEL, LogColumn.TAG)) {
                onNodeWithTag("column-toggle-${column.key}").performScrollTo().performClick()
            }
            onNodeWithTag("close-settings").performClick()
            assertNull(record.logLayout().columnRange(LogColumn.LEVEL))
            assertNull(record.logLayout().columnRange(LogColumn.TAG))
            assertRecordColors()
            onNodeWithTag("log-detail").assertDoesNotExist()
            if (level == LogLevel.INFO) {
                val image = File("build/reports/tests/log-colors-${if (dark) "dark" else "light"}.png").apply { parentFile.mkdirs() }
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", image)
            }
        } finally { controller.close() }
    }

    private fun assertTextColor(layout: TextLayoutResult, range: TextRange, expected: Color, label: String) {
        assertFalse(range.collapsed, "$label must contain text")
        for (offset in range.start until range.end) {
            val actual = layout.layoutInput.text.spanStyles.fold(layout.layoutInput.style.color) { color, span ->
                if (offset in span.start until span.end && span.item.color != Color.Unspecified) span.item.color else color
            }
            assertEquals(expected, actual, "$label foreground at character $offset (dark=$dark)")
        }
    }
}
