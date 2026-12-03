package dev.sonolink.sonoclip.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Kiroween accent: a ghostly mint. */
val GhostMint = Color(0xFF7FFFD4)

private val ClipColors = darkColorScheme(
    primary = GhostMint,
    onPrimary = Color(0xFF00382B),
    secondary = Color(0xFFB4CCC4),
    onSecondary = Color(0xFF1F352E),
    background = Color(0xFF101418),
    onBackground = Color(0xFFE0E6E4),
    surface = Color(0xFF181E22),
    onSurface = Color(0xFFE0E6E4),
)

/** Material 3 dark theme of SonoClip with a ghostly mint accent. */
@Composable
fun SonoClipTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ClipColors, content = content)
}
