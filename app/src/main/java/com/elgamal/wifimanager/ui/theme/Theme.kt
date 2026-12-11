package com.elgamal.wifimanager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Purple = Color(0xFF7C4DFF)
val PurpleLight = Color(0xFFB39DFF)
val Blue = Color(0xFF2F80FF)
val BlueLight = Color(0xFF7FB2FF)
val Danger = Color(0xFFFF4D5E)
val Good = Color(0xFF2ED47A)
val Warn = Color(0xFFFFB020)

private val DarkColors = darkColorScheme(
    primary = PurpleLight,
    onPrimary = Color(0xFF1B0F3D),
    primaryContainer = Color(0xFF3A2A7A),
    onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = BlueLight,
    onSecondary = Color(0xFF00224D),
    secondaryContainer = Color(0xFF173B72),
    onSecondaryContainer = Color(0xFFD7E5FF),
    tertiary = Color(0xFF6EE7F9),
    background = Color(0xFF0E0F1A),
    onBackground = Color(0xFFE7E7F2),
    surface = Color(0xFF141626),
    onSurface = Color(0xFFE7E7F2),
    surfaceVariant = Color(0xFF1E2136),
    onSurfaceVariant = Color(0xFFB9BCD6),
    surfaceContainer = Color(0xFF1A1C2E),
    surfaceContainerHigh = Color(0xFF22253B),
    outline = Color(0xFF3A3E5C),
    error = Danger,
    onError = Color.White
)

private val LightColors = lightColorScheme(
    primary = Purple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8E0FF),
    onPrimaryContainer = Color(0xFF22005D),
    secondary = Blue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE8FF),
    onSecondaryContainer = Color(0xFF001A43),
    tertiary = Color(0xFF00838F),
    background = Color(0xFFF6F5FB),
    onBackground = Color(0xFF15161F),
    surface = Color.White,
    onSurface = Color(0xFF15161F),
    surfaceVariant = Color(0xFFEDEBF6),
    onSurfaceVariant = Color(0xFF55576B),
    surfaceContainer = Color(0xFFF0EEF8),
    surfaceContainerHigh = Color(0xFFE9E6F4),
    outline = Color(0xFFC9C6DA),
    error = Color(0xFFD32F45),
    onError = Color.White
)

@Composable
fun RouterTheme(mode: String, content: @Composable () -> Unit) {
    val dark = when (mode) { "light" -> false; "system" -> isSystemInDarkTheme(); else -> true }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = Typography(), content = content)
}
