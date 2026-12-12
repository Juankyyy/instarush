package com.instarush.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Esquema propio coherente con la identidad anterior (verde profundo +
 * lima), tipografía del sistema. Los valores son tokens de Material 3:
 * Compose no conoce WebView ni OkHttp, solo consume UiState.
 */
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

@Composable
fun InstaRushTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content,
    )
}
