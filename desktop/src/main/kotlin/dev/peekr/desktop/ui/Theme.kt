package dev.peekr.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import dev.peekr.protocol.LogLevel

private val PeekrColors = darkColorScheme(
    primary = Color(0xFF8AA4FF),
    onPrimary = Color(0xFF0E1530),
    secondary = Color(0xFF7FD6C2),
    background = Color(0xFF15171C),
    onBackground = Color(0xFFE3E6ED),
    surface = Color(0xFF1B1E25),
    onSurface = Color(0xFFE3E6ED),
    surfaceVariant = Color(0xFF242832),
    onSurfaceVariant = Color(0xFFA9B0BE),
    outline = Color(0xFF353A46),
    outlineVariant = Color(0xFF2A2E38),
    error = Color(0xFFFF7A7A),
)

object PeekrPalette {
    val success = Color(0xFF6FD08C)
    val warning = Color(0xFFF2C14E)
    val danger = Color(0xFFFF7A7A)
    val info = Color(0xFF8AA4FF)
    val muted = Color(0xFF7D8494)
    val selection = Color(0xFF2C3550)

    fun level(level: LogLevel): Color = when (level) {
        LogLevel.VERBOSE -> muted
        LogLevel.DEBUG -> Color(0xFF9DB4D8)
        LogLevel.INFO -> success
        LogLevel.WARN -> warning
        LogLevel.ERROR -> danger
        LogLevel.ASSERT -> Color(0xFFE48BFF)
    }

    fun status(code: Int?): Color = when {
        code == null -> muted
        code < 300 -> success
        code < 400 -> info
        code < 500 -> warning
        else -> danger
    }
}

val Mono = FontFamily.Monospace

@Composable
fun PeekrTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PeekrColors, content = content)
}
