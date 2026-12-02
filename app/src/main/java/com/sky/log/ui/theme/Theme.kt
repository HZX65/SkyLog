package com.sky.log.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.sky.log.data.ThemeMode

private val DarkColors = darkColorScheme(
    primary = SkyCyan,
    onPrimary = Color(0xFF00212B),
    primaryContainer = Color(0xFF0B4A5E),
    onPrimaryContainer = Color(0xFFC4F2FF),
    secondary = SkyBlue,
    onSecondary = Color(0xFF002B4A),
    secondaryContainer = Color(0xFF173A57),
    onSecondaryContainer = Color(0xFFD4E9FF),
    tertiary = SkyViolet,
    onTertiary = Color(0xFF2B1B5E),
    tertiaryContainer = Color(0xFF413277),
    onTertiaryContainer = Color(0xFFE8DEFF),
    background = NightBackground,
    onBackground = NightText,
    surface = NightSurface,
    onSurface = NightText,
    surfaceVariant = NightSurfaceVariant,
    onSurfaceVariant = NightTextMuted,
    surfaceTint = SkyCyan,
    inverseSurface = NightText,
    inverseOnSurface = Color(0xFF1A2738),
    inversePrimary = DayPrimary,
    outline = NightOutline,
    outlineVariant = Color(0xFF1E2C40),
    error = NightError,
    onError = Color(0xFF3A0008),
    errorContainer = Color(0xFF5C1420),
    onErrorContainer = Color(0xFFFFD9DD),
    scrim = Color(0xFF000000),
)

private val LightColors = lightColorScheme(
    primary = DayPrimary,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA8EDFF),
    onPrimaryContainer = Color(0xFF001F27),
    secondary = DaySecondary,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3E8FF),
    onSecondaryContainer = Color(0xFF001D33),
    tertiary = DayTertiary,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE9DDFF),
    onTertiaryContainer = Color(0xFF1E0A46),
    background = DayBackground,
    onBackground = DayText,
    surface = DaySurface,
    onSurface = DayText,
    surfaceVariant = DaySurfaceVariant,
    onSurfaceVariant = DayTextMuted,
    surfaceTint = DayPrimary,
    inverseSurface = Color(0xFF26313D),
    inverseOnSurface = Color(0xFFF0F4F8),
    inversePrimary = SkyCyan,
    outline = Color(0xFF70849B),
    outlineVariant = Color(0xFFC5D4E3),
    error = DayError,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color(0xFF000000),
)

private val SkyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SkyLogTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SkyTypography,
        shapes = SkyShapes,
        content = content,
    )
}
