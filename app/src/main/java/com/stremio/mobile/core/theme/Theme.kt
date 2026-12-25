package com.stremio.mobile.core.theme

import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.lightColorScheme
import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.stremio.mobile.R

private fun colorScheme(theme: AppThemeColors): ColorScheme {
    val base = if (theme.isLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = theme.accent,
        onPrimary = OnAccent,
        secondary = theme.accent,
        onSecondary = OnAccent,
        background = theme.background,
        onBackground = theme.text,
        surface = theme.card,
        onSurface = theme.text,
        onSurfaceVariant = MutedText,
        surfaceContainerLowest = theme.background,
        surfaceContainerLow = theme.card,
        surfaceContainer = theme.card,
        surfaceContainerHigh = theme.card,
        surfaceContainerHighest = theme.border.copy(alpha = 0.6f).compositeOver(theme.card),
        outline = overlayTint(0.3f),
        outlineVariant = overlayTint(0.15f),
    )
}

@OptIn(ExperimentalTextApi::class)
private fun createVariableFontFamily(resId: Int) = FontFamily(
    Font(resId = resId, weight = FontWeight(400), variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(resId = resId, weight = FontWeight(500), variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(resId = resId, weight = FontWeight(600), variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(resId = resId, weight = FontWeight(700), variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(resId = resId, weight = FontWeight(800), variationSettings = FontVariation.Settings(FontVariation.weight(800))),
)

enum class AppFont(val displayName: String, val resId: Int) {
    PLUS_JAKARTA_SANS("Plus Jakarta Sans", R.font.plus_jakarta_sans),
    INTER("Inter", R.font.inter),
    GEIST("Geist", R.font.geist),
    DM_SANS("DM Sans", R.font.dm_sans),
    FIGTREE("Figtree", R.font.figtree),
    ROBOTO_FLEX("Roboto Flex", R.font.roboto_flex);

    val fontFamily: FontFamily by lazy {
        createVariableFontFamily(resId)
    }
}

fun getTypography(fontFamily: FontFamily): Typography {
    val base = Typography()
    return base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = fontFamily),
        displayMedium = base.displayMedium.copy(fontFamily = fontFamily),
        displaySmall = base.displaySmall.copy(fontFamily = fontFamily),
        headlineLarge = base.headlineLarge.copy(fontFamily = fontFamily),
        headlineMedium = base.headlineMedium.copy(fontFamily = fontFamily),
        headlineSmall = base.headlineSmall.copy(fontFamily = fontFamily),
        titleLarge = base.titleLarge.copy(fontFamily = fontFamily),
        titleMedium = base.titleMedium.copy(fontFamily = fontFamily),
        titleSmall = base.titleSmall.copy(fontFamily = fontFamily),
        bodyLarge = base.bodyLarge.copy(fontFamily = fontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = fontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = fontFamily),
        labelLarge = base.labelLarge.copy(fontFamily = fontFamily),
        labelMedium = base.labelMedium.copy(fontFamily = fontFamily),
        labelSmall = base.labelSmall.copy(fontFamily = fontFamily),
    )
}

@Composable
fun StremioMobileTheme(appFont: AppFont = AppFont.PLUS_JAKARTA_SANS, content: @Composable () -> Unit) {
    val typography = remember(appFont) { getTypography(appFont.fontFamily) }
    val theme = AppThemes.current
    val view = LocalView.current
    LaunchedEffect(theme) {
        // Dark clock and icons in the system bars when the theme is light.
        (view.context as? Activity)?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = theme.isLight
            controller.isAppearanceLightNavigationBars = theme.isLight
        }
    }
    MaterialTheme(
        colorScheme = remember(theme) { colorScheme(theme) },
        typography = typography,
        content = content,
    )
}

