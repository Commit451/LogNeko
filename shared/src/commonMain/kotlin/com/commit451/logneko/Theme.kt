package com.commit451.logneko

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

private val DarkColors = darkColorScheme(
    primary = Color(0xFF72DEBC), onPrimary = Color(0xFF08392D), primaryContainer = Color(0xFF194D3F),
    onPrimaryContainer = Color(0xFFB7F4DD), secondary = Color(0xFFACCAC2),
    secondaryContainer = Color(0xFF304D41), onSecondaryContainer = Color(0xFFC8EBD9),
    background = Color(0xFF101513), onBackground = Color(0xFFE1E8E3),
    surface = Color(0xFF101513), onSurface = Color(0xFFE1E8E3),
    surfaceVariant = Color(0xFF28332E), onSurfaceVariant = Color(0xFFA5B5AD),
    surfaceContainerLowest = Color(0xFF0C110F), surfaceContainerLow = Color(0xFF151C18),
    surfaceContainer = Color(0xFF1A231E), surfaceContainerHigh = Color(0xFF222D27),
    surfaceContainerHighest = Color(0xFF2D3932), surfaceTint = Color(0xFF72DEBC),
    outline = Color(0xFF6B7D72), outlineVariant = Color(0xFF303D35), error = Color(0xFFFFB4AB),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF126C50), onPrimary = Color.White, primaryContainer = Color(0xFFC3F0DA),
    onPrimaryContainer = Color(0xFF053A2B), secondary = Color(0xFF47665B),
    secondaryContainer = Color(0xFFD4E9DB), onSecondaryContainer = Color(0xFF183D2A),
    background = Color(0xFFF7FAF6), onBackground = Color(0xFF18221C),
    surface = Color(0xFFF7FAF6), onSurface = Color(0xFF18221C),
    surfaceVariant = Color(0xFFDEE8DF), onSurfaceVariant = Color(0xFF4E6154),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F5EE),
    surfaceContainer = Color(0xFFEAF1E7), surfaceContainerHigh = Color(0xFFE3EBE0),
    surfaceContainerHighest = Color(0xFFDBE5D8), surfaceTint = Color(0xFF126C50),
    outline = Color(0xFF708375), outlineVariant = Color(0xFFCAD6C9),
)

@Composable
fun LogcatTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

@Composable
internal fun levelColor(level: LogLevel): Color {
    val dark = isSystemInDarkTheme()
    // Keep severity hues independent of the app's green accent, with darker text on light surfaces.
    return when (level) {
        LogLevel.VERBOSE, LogLevel.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
        LogLevel.DEBUG -> if (dark) Color(0xFF9BBDF4) else Color(0xFF315F9D)
        LogLevel.INFO -> if (dark) Color(0xFFF6D76B) else Color(0xFF7A5900)
        LogLevel.WARN -> if (dark) Color(0xFFF0A45D) else Color(0xFF984800)
        LogLevel.ERROR, LogLevel.FATAL -> if (dark) Color(0xFFFF9691) else Color(0xFFCD0000)
    }
}

internal val Mono = FontFamily.Monospace
