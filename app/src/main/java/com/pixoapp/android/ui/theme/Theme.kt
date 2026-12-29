package com.pixoapp.android.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val PixoDarkColorScheme = darkColorScheme(
    primary = PixoBlue, secondary = PixoViolet, tertiary = PixoTeal,
    background = PixoNight, surface = PixoSurfaceDark,
    surfaceVariant = PixoSurfaceVariantDark, outline = PixoOutlineDark,
    onPrimary = Color(0xFF06202A), onSecondary = Color.White,
    onBackground = PixoTextLight, onSurface = PixoTextLight,
)
private val PixoLightColorScheme = lightColorScheme(
    primary = Color(0xFF2563EB), secondary = PixoViolet, tertiary = PixoTeal,
    background = PixoDay, surface = PixoSurfaceLight,
    onPrimary = Color.White, onSecondary = Color.White,
    onBackground = PixoTextDark, onSurface = PixoTextDark,
)
private val accentColors = listOf(
    Color(0xFF54DDF2), Color(0xFF7C83FF), Color(0xFF22C58B),
    Color(0xFFFF9F43), Color(0xFFFF6B9A), Color(0xFFE0B84F),
)

object PixoThemePreferences {
    var mode by mutableStateOf("dark")
        private set
    var accentIndex by mutableIntStateOf(0)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences("pixo_appearance", Context.MODE_PRIVATE)
        mode = prefs.getString("theme_mode", "dark") ?: "dark"
        accentIndex = prefs.getInt("accent_index", 0).coerceIn(0, accentColors.lastIndex)
    }

    fun update(context: Context, newMode: String = mode, newAccentIndex: Int = accentIndex) {
        mode = newMode
        accentIndex = newAccentIndex.coerceIn(0, accentColors.lastIndex)
        context.getSharedPreferences("pixo_appearance", Context.MODE_PRIVATE).edit()
            .putString("theme_mode", mode)
            .putInt("accent_index", accentIndex)
            .apply()
    }
}

@Composable
fun PixoGITheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    androidx.compose.runtime.LaunchedEffect(context) { PixoThemePreferences.load(context) }
    val dark = when (PixoThemePreferences.mode) {
        "light" -> false
        "system" -> systemDark
        else -> true
    }
    val base = if (dark) PixoDarkColorScheme else PixoLightColorScheme
    val accent = accentColors[PixoThemePreferences.accentIndex]
    MaterialTheme(
        colorScheme = base.copy(
            primary = accent,
            secondary = if (PixoThemePreferences.accentIndex == 1) PixoBlue else PixoViolet,
        ),
        content = content,
    )
}
