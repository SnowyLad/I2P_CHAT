package org.i2pchat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

fun accentColor(name: String): Color = when (name) {
    "blue" -> Color(0xFF4F8DF7)
    "teal" -> Color(0xFF22A699)
    "amber" -> Color(0xFFE0A13A)
    "rose" -> Color(0xFFE15D83)
    else -> Color(0xFF8B5CF6)
}

@Composable
fun outgoingBrush(): Brush = Brush.linearGradient(
    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)),
)

val AvatarPalette = listOf(
    Color(0xFFE5714E), Color(0xFF7C5CFC), Color(0xFF2FA9A0), Color(0xFFD4559B),
    Color(0xFF4C8DF6), Color(0xFFE0A13A), Color(0xFF58B368),
)

@Composable
fun I2PTheme(theme: String, accent: String, content: @Composable () -> Unit) {
    val primary = accentColor(accent)
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val scheme = if (dark) darkColorScheme(
        primary = primary, onPrimary = Color.White,
        primaryContainer = primary.copy(alpha = 0.34f), onPrimaryContainer = Color(0xFFECE6F7),
        background = Color(0xFF17121F), onBackground = Color(0xFFECE6F7),
        surface = Color(0xFF1F1829), onSurface = Color(0xFFECE6F7),
        surfaceVariant = Color(0xFF2A2136), onSurfaceVariant = Color(0xFF9A8FB0),
        outline = Color(0xFF3A3049), error = Color(0xFFFF6B7A),
    ) else lightColorScheme(
        primary = primary, onPrimary = Color.White,
        primaryContainer = primary.copy(alpha = 0.18f), onPrimaryContainer = Color(0xFF2A0A5E),
        background = Color(0xFFF6F3FB), onBackground = Color(0xFF1C1626),
        surface = Color.White, onSurface = Color(0xFF1C1626),
        surfaceVariant = Color(0xFFECE6F5), onSurfaceVariant = Color(0xFF6B6080),
        outline = Color(0xFFD9D0E8), error = Color(0xFFD32F4A),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
