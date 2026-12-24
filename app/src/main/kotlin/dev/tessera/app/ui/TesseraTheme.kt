package dev.tessera.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF7CFFB2), onPrimary = Color(0xFF00391C),
    primaryContainer = Color(0xFF1D3A2A), onPrimaryContainer = Color(0xFFB9FFD3),
    secondaryContainer = Color(0xFF26272B), onSecondaryContainer = Color(0xFFF4F4F5),
    background = Color(0xFF0C0C0E), onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF0C0C0E), onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF1C1D20), onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLow = Color(0xFF111214), surfaceContainer = Color(0xFF151619),
    surfaceContainerHigh = Color(0xFF1C1D20), surfaceContainerHighest = Color(0xFF26272B),
    outline = Color(0xFF52525B), outlineVariant = Color(0xFF2E3036),
    inverseSurface = Color(0xFF26272B), inverseOnSurface = Color(0xFFF4F4F5),
    tertiary = Color(0xFFA5B4FC), error = Color(0xFFF87171), onError = Color(0xFF3B0A0A),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0B6B3A), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF7DF), onPrimaryContainer = Color(0xFF00210F),
    secondaryContainer = Color(0xFFE9E9EC), onSecondaryContainer = Color(0xFF18181B),
    background = Color(0xFFFAFAFA), onBackground = Color(0xFF18181B),
    surface = Color(0xFFFAFAFA), onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFEFEFF1), onSurfaceVariant = Color(0xFF5B5C64),
    surfaceContainerLow = Color(0xFFF5F5F7), surfaceContainer = Color(0xFFF1F1F3),
    surfaceContainerHigh = Color(0xFFE9E9EC), surfaceContainerHighest = Color(0xFFE1E1E5),
    outline = Color(0xFF8E8F97), outlineVariant = Color(0xFFD9D9DE),
    tertiary = Color(0xFF4338CA), error = Color(0xFFB91C1C), onError = Color.White,
)

@Composable
fun TesseraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
