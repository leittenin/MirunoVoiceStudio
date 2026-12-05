package com.miruno.voicestudio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E2FF),
    onPrimaryContainer = Color(0xFF1E1A6B),
    secondary = Color(0xFFFF7A59),
    onSecondary = Color.White,
    background = Color(0xFFF7F7FB),
    onBackground = Color(0xFF16161D),
    surface = Color.White,
    onSurface = Color(0xFF16161D),
    surfaceVariant = Color(0xFFEFEFF6),
    onSurfaceVariant = Color(0xFF5A5A6E),
    outlineVariant = Color(0xFFE2E2EC),
    error = Color(0xFFC62828),
    errorContainer = Color(0xFFFDECEC),
    onErrorContainer = Color(0xFF5F1111),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA5A1FF),
    onPrimary = Color(0xFF1B1464),
    primaryContainer = Color(0xFF2E2A7A),
    onPrimaryContainer = Color(0xFFE4E2FF),
    secondary = Color(0xFFFF9F85),
    onSecondary = Color(0xFF4A1607),
    background = Color(0xFF111118),
    onBackground = Color(0xFFEDEDF4),
    surface = Color(0xFF1A1A24),
    onSurface = Color(0xFFEDEDF4),
    surfaceVariant = Color(0xFF262633),
    onSurfaceVariant = Color(0xFFB4B4C6),
    outlineVariant = Color(0xFF2F2F3D),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF4A1515),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun MirunoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
