package dev.tessera.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Ink on plain paper, so that the widgets bring the colour. */
private val Dark = darkColorScheme(
    primary = Color(0xFFF2F2F6), onPrimary = Color(0xFF17171C),
    primaryContainer = Color(0xFF2E2E37), onPrimaryContainer = Color(0xFFF2F2F6),
    secondaryContainer = Color(0xFF2A2A33), onSecondaryContainer = Color(0xFFF2F2F6),
    background = Color(0xFF101014), onBackground = Color(0xFFF2F2F6),
    surface = Color(0xFF101014), onSurface = Color(0xFFF2F2F6),
    surfaceVariant = Color(0xFF1D1D23), onSurfaceVariant = Color(0xFFABABB8),
    surfaceContainerLow = Color(0xFF16161B), surfaceContainer = Color(0xFF1A1A20),
    surfaceContainerHigh = Color(0xFF22222A), surfaceContainerHighest = Color(0xFF2A2A33),
    outline = Color(0xFF60606D), outlineVariant = Color(0xFF33333D),
    inverseSurface = Color(0xFFF2F2F6), inverseOnSurface = Color(0xFF17171C),
    tertiary = Color(0xFFB9B4FF), error = Color(0xFFFF8A80), onError = Color(0xFF3B0A0A),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1B1B22), onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E4EB), onPrimaryContainer = Color(0xFF1B1B22),
    secondaryContainer = Color(0xFFE4E4EB), onSecondaryContainer = Color(0xFF1B1B22),
    background = Color(0xFFF6F6F9), onBackground = Color(0xFF1B1B22),
    surface = Color(0xFFF6F6F9), onSurface = Color(0xFF1B1B22),
    surfaceVariant = Color(0xFFEBEBF0), onSurfaceVariant = Color(0xFF5C5C69),
    surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerHighest = Color(0xFFE4E4EB),
    outline = Color(0xFF8B8B98), outlineVariant = Color(0xFFD6D6DF),
    inverseSurface = Color(0xFF1B1B22), inverseOnSurface = Color(0xFFF6F6F9),
    tertiary = Color(0xFF4B3FCB), error = Color(0xFFB3261E), onError = Color.White,
)

@Composable
fun TesseraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
