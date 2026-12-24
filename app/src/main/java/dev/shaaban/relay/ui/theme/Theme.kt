package dev.shaaban.relay.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColorScheme = lightColorScheme(
    primary = Charcoal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3E3E3),
    onPrimaryContainer = Charcoal,
    secondary = Color(0xFF5E5E5E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E8E8),
    onSecondaryContainer = Charcoal,
    tertiary = Color(0xFF8A8A8A),
    onTertiary = Color.White,
    background = OffWhite,
    onBackground = Charcoal,
    surface = OffWhite,
    onSurface = Charcoal,
    surfaceVariant = Color(0xFFE4E4E4),
    onSurfaceVariant = Color(0xFF5C5C5C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF1F1F1),
    surfaceContainerHigh = Color(0xFFEBEBEB),
    surfaceContainerHighest = Color(0xFFE4E4E4),
    outline = Color(0xFF8E8E8E),
    outlineVariant = Color(0xFFD0D0D0),
)

private val DarkColorScheme = darkColorScheme(
    primary = OffWhite,
    onPrimary = Charcoal,
    primaryContainer = Color(0xFF2E2E2E),
    onPrimaryContainer = OffWhite,
    secondary = Color(0xFFBDBDBD),
    onSecondary = Charcoal,
    secondaryContainer = Color(0xFF333333),
    onSecondaryContainer = Color(0xFFEDEDED),
    tertiary = Color(0xFF9E9E9E),
    onTertiary = Charcoal,
    background = Color(0xFF171717),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF171717),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF2E2E2E),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceContainerLowest = Color(0xFF141414),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Charcoal,
    surfaceContainerHigh = Color(0xFF262626),
    surfaceContainerHighest = Color(0xFF2E2E2E),
    outline = Color(0xFF707070),
    outlineVariant = Color(0xFF3A3A3A),
)

@Composable
fun RelayTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content,
    )
}
