package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val RelayLightColorScheme = lightColorScheme(
    primary = RelayBlueLight,
    onPrimary = Color.White,
    primaryContainer = RelayBlueContainerLight,
    onPrimaryContainer = RelayOnBlueContainerLight,
    secondary = RelayGreenLight,
    onSecondary = Color.White,
    secondaryContainer = RelayGreenContainerLight,
    onSecondaryContainer = RelayOnGreenContainerLight,
    background = RelayBgLight,
    onBackground = RelayTextPrimaryLight,
    surface = RelaySurfaceLight,
    onSurface = RelayTextPrimaryLight,
    surfaceVariant = RelaySurfaceHighLight,
    onSurfaceVariant = RelayTextSecondaryLight,
    surfaceContainerLowest = RelaySurfaceLight,
    surfaceContainerLow = RelaySurfaceLowLight,
    surfaceContainer = RelaySurfaceLight,
    surfaceContainerHigh = RelaySurfaceHighLight,
    surfaceContainerHighest = RelaySurfaceHighLight,
    outline = RelayOutlineLight,
    outlineVariant = RelayHairlineLight,
    error = RelayErrorLight,
    onError = Color.White,
)

private val RelayDarkColorScheme = darkColorScheme(
    primary = RelayBlueDark,
    onPrimary = Color.White,
    primaryContainer = RelayBlueContainerDark,
    onPrimaryContainer = RelayOnBlueContainerDark,
    secondary = RelayGreenDark,
    onSecondary = Color(0xFF002B11),
    secondaryContainer = RelayGreenContainerDark,
    onSecondaryContainer = RelayOnGreenContainerDark,
    background = RelayBgDark,
    onBackground = RelayTextPrimaryDark,
    surface = RelaySurfaceDark,
    onSurface = RelayTextPrimaryDark,
    surfaceVariant = RelaySurfaceHighDark,
    onSurfaceVariant = RelayTextSecondaryDark,
    surfaceContainerLowest = RelayBgDark,
    surfaceContainerLow = RelaySurfaceLowDark,
    surfaceContainer = RelaySurfaceDark,
    surfaceContainerHigh = RelaySurfaceHighDark,
    surfaceContainerHighest = RelaySurfaceHighDark,
    outline = RelayOutlineDark,
    outlineVariant = RelayHairlineDark,
    error = RelayErrorDark,
    onError = Color.White,
)

val RelayShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun RelayTheme(
    themeMode: String = "system",
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val colorScheme = if (darkTheme) RelayDarkColorScheme else RelayLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = RelayTypography,
        shapes = RelayShapes,
        content = content,
    )
}
