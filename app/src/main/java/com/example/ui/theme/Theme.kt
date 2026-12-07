package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkPinkOnBlackScheme = darkColorScheme(
    primary = DarkPinkPrimary,
    onPrimary = DarkPinkOnPrimary,
    primaryContainer = DarkPinkContainer,
    onPrimaryContainer = DarkPinkOnContainer,
    secondary = DeepRoseSecondary,
    onSecondary = DeepRoseOnSecondary,
    secondaryContainer = DeepRoseContainer,
    onSecondaryContainer = DeepRoseOnContainer,
    tertiary = ProfitEmeraldTertiary,
    onTertiary = ProfitEmeraldOnTertiary,
    tertiaryContainer = ProfitEmeraldContainer,
    onTertiaryContainer = ProfitEmeraldOnContainer,
    background = BlackBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerLow = DarkSurface,
    surfaceContainerHigh = DarkSurfaceVariant,
    outline = DarkOutline,
    error = ErrorRedDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AfiliaBotTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkPinkOnBlackScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
