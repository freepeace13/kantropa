package dev.kinbasco.karaoke.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Same colours as the Guest page (resources/guest/style.css). Always dark: it's a karaoke screen. */
private val Colors = darkColorScheme(
    primary = Color(0xFFC3EC52),
    onPrimary = Color(0xFF16180D),
    secondaryContainer = Color(0xFF282A33),
    onSecondaryContainer = Color(0xFFEEEEF3),
    background = Color(0xFF121318),
    onBackground = Color(0xFFEEEEF3),
    surface = Color(0xFF121318),
    onSurface = Color(0xFFEEEEF3),
    onSurfaceVariant = Color(0xFFB4B4C2),
    surfaceContainerLow = Color(0xFF1C1D24),
    surfaceContainer = Color(0xFF30323D),
    surfaceContainerHigh = Color(0xFF282A33),
    surfaceContainerHighest = Color(0xFF343642),
    outline = Color(0xFF757888),
    outlineVariant = Color(0xFF282A33),
    error = Color(0xFFFFA69E),
    onError = Color(0xFF35090A),
    inverseSurface = Color(0xFFEEEEF3),
    inverseOnSurface = Color(0xFF16180D),
    inversePrimary = Color(0xFF3F5200),
)

@Composable
fun KaraokeTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
