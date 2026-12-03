package dev.sonolink.checkgames.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Green card-table felt. */
val Felt = Color(0xFF0B3D2A)

/** Slightly lighter felt for cards areas and surfaces. */
val FeltLight = Color(0xFF14573D)

/** Kiroween accent. */
val Pumpkin = Color(0xFFFF7A1A)

private val CheckColors = darkColorScheme(
    primary = Pumpkin,
    onPrimary = Color(0xFF2B1300),
    secondary = Color(0xFFB8E0C8),
    onSecondary = Color(0xFF00210F),
    background = Felt,
    onBackground = Color(0xFFE8F2EC),
    surface = FeltLight,
    onSurface = Color(0xFFE8F2EC),
    surfaceVariant = Color(0xFF1E6B4C),
    onSurfaceVariant = Color(0xFFCFE3D8),
)

/** Material 3 dark theme of Check Games: green felt with a pumpkin-orange accent. */
@Composable
fun CheckGamesTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CheckColors, content = content)
}
