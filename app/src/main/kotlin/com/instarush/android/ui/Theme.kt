package com.instarush.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.instarush.android.R

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFB9F47B),
    onPrimary = Color(0xFF172015),
    primaryContainer = Color(0xFF24351F),
    onPrimaryContainer = Color(0xFFD9F7B8),
    secondary = Color(0xFFA8C69F),
    onSecondary = Color(0xFF12200F),
    background = Color(0xFF101510),
    onBackground = Color(0xFFF2F5EF),
    surface = Color(0xFF172015),
    onSurface = Color(0xFFF2F5EF),
    surfaceVariant = Color(0xFF1C251B),
    onSurfaceVariant = Color(0xFFABBAA7),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF3E6B1F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB9F47B),
    onPrimaryContainer = Color(0xFF172015),
    secondary = Color(0xFF4E6351),
    background = Color(0xFFF4F7F0),
    onBackground = Color(0xFF172015),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF172015),
    surfaceVariant = Color(0xFFDFE8D8),
    onSurfaceVariant = Color(0xFF43503F),
)

@OptIn(ExperimentalTextApi::class)
private val SpaceGrotesk = FontFamily(
    listOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(
            resId = R.font.space_grotesk,
            weight = weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
        )
    },
)

private val InstaRushTypography = with(Typography()) {
    copy(
        displayLarge = displayLarge.copy(fontFamily = SpaceGrotesk),
        displayMedium = displayMedium.copy(fontFamily = SpaceGrotesk),
        displaySmall = displaySmall.copy(fontFamily = SpaceGrotesk),
        headlineLarge = headlineLarge.copy(fontFamily = SpaceGrotesk),
        headlineMedium = headlineMedium.copy(fontFamily = SpaceGrotesk),
        headlineSmall = headlineSmall.copy(fontFamily = SpaceGrotesk),
        titleLarge = titleLarge.copy(fontFamily = SpaceGrotesk),
        titleMedium = titleMedium.copy(fontFamily = SpaceGrotesk),
        titleSmall = titleSmall.copy(fontFamily = SpaceGrotesk),
        bodyLarge = bodyLarge.copy(fontFamily = SpaceGrotesk),
        bodyMedium = bodyMedium.copy(fontFamily = SpaceGrotesk),
        bodySmall = bodySmall.copy(fontFamily = SpaceGrotesk),
        labelLarge = labelLarge.copy(fontFamily = SpaceGrotesk),
        labelMedium = labelMedium.copy(fontFamily = SpaceGrotesk),
        labelSmall = labelSmall.copy(fontFamily = SpaceGrotesk),
    )
}

@Composable
fun InstaRushTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = InstaRushTypography,
        content = content,
    )
}
