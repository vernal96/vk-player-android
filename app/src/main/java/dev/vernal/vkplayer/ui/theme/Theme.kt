package dev.vernal.vkplayer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val scheme = darkColorScheme(
    primary = Color(0xFF72A8FF),
    onPrimary = Color(0xFF08152A),
    background = Color(0xFF10121A),
    surface = Color(0xFF171A25),
    surfaceVariant = Color(0xFF222637),
    onSurface = Color(0xFFF2F3FA),
    onSurfaceVariant = Color(0xFFACB2C6),
)

@Composable
fun VkPlayerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
