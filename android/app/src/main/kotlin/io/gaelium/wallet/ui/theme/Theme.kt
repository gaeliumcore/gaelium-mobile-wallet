package io.gaelium.wallet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = GaeliumAccent,
    secondary = GaeliumGrey,
    background = GaeliumBlack,
    surface = GaeliumBlack,
    onPrimary = GaeliumBlack,
    onSecondary = GaeliumWhite,
    onBackground = GaeliumWhite,
    onSurface = GaeliumWhite
)

private val LightColorScheme = lightColorScheme(
    primary = GaeliumAccent,
    secondary = GaeliumGrey,
    background = GaeliumWhite,
    surface = GaeliumWhite,
    onPrimary = GaeliumWhite,
    onSecondary = GaeliumBlack,
    onBackground = GaeliumBlack,
    onSurface = GaeliumBlack
)

@Composable
fun GaeliumWalletTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
