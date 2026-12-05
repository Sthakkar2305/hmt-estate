package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val WhiteLightColorScheme = lightColorScheme(
    primary = VastumEmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = PureBlackText,
    secondary = VastumTerracottaSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = PureBlackText,
    tertiary = VastumGoldTertiary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF3CC),
    onTertiaryContainer = PureBlackText,
    background = PureWhiteBackground,
    onBackground = PureBlackText,
    surface = PureWhiteCard,
    onSurface = PureBlackText,
    surfaceVariant = SoftWhiteSurface,
    onSurfaceVariant = CharcoalSecondaryText,
    outline = LightBorderOutline,
    error = Color(0xFFC62828),
    onError = Color.White
)

private val HighContrastDarkColorScheme = darkColorScheme(
    primary = VastumEmeraldBright,
    onPrimary = PureBlackText,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = PureWhiteText,
    secondary = VastumTerracottaBright,
    onSecondary = PureBlackText,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = PureWhiteText,
    tertiary = VastumGoldBright,
    onTertiary = PureBlackText,
    tertiaryContainer = Color(0xFF4D3B00),
    onTertiaryContainer = PureWhiteText,
    background = DeepDarkBackground,
    onBackground = PureWhiteText,
    surface = DarkElevatedCard,
    onSurface = PureWhiteText,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = OffWhiteSecondaryText,
    outline = DarkBorderOutline,
    error = Color(0xFFFF6E6E),
    onError = PureBlackText
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) HighContrastDarkColorScheme else WhiteLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
