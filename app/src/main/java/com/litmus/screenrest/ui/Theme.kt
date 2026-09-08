package com.litmus.screenrest.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF246B4C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8EAD6),
    onPrimaryContainer = Color(0xFF0B3B27),
    secondary = Color(0xFF53645A),
    secondaryContainer = Color(0xFFD7E7DC),
    tertiary = Color(0xFF44617A),
    tertiaryContainer = Color(0xFFD0E5F7),
    background = Color(0xFFF7F9F6),
    surface = Color(0xFFF7F9F6),
    surfaceVariant = Color(0xFFE2E9E3),
    outline = Color(0xFF727973),
    error = Color(0xFFBA1A1A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD5AD),
    onPrimary = Color(0xFF063820),
    primaryContainer = Color(0xFF145134),
    secondary = Color(0xFFBACBBF),
    tertiary = Color(0xFFACCBE8),
    background = Color(0xFF101512),
    surface = Color(0xFF101512)
)

@Composable
fun ScreenRestTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content
    )
}

