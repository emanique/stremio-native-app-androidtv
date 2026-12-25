package com.stremio.mobile.core.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** Shared horizontal screen gutter so Home/Discover/Library/Search align to the same left edge. */
val ScreenGutter = 16.dp

/** Space reserved at the bottom of scrollable content so the last row clears the floating bottom bar. */
val BottomBarSpace = 96.dp

// Colours of the selected theme (Settings -> Interface -> Theme).
val StremioBackground: Color get() = AppThemes.current.background
val SearchBackground: Color get() = AppThemes.current.border
val CardFallback: Color get() = AppThemes.current.card
val AccentPurple: Color get() = AppThemes.current.accent
val TextPrimary: Color get() = AppThemes.current.text
val MutedText: Color get() = AppThemes.current.run { text.copy(alpha = 0.7f).compositeOver(card) }
val GlassSurface: Color get() = AppThemes.current.border.copy(alpha = 0.72f)

/** Text and icons on top of [AccentPurple]. */
val OnAccent: Color get() = if (AccentPurple.luminance() > 0.45f) Color(0xFF141414) else Color.White

/** Dialogs and bottom sheets. */
val DialogSurface: Color get() = AppThemes.current.card

/** A faint layer over the background, for buttons, tracks and borders. */
fun overlayTint(alpha: Float): Color = TextPrimary.copy(alpha = alpha)

/** Secondary accent used by the web client for primary "play" affordances. */
val AccentGreen = Color(0xFF22B365)

// The player and the login page stay dark in every theme.
val DarkBackground = Color(0xFF050515)
val DarkMutedText = Color(0xFFB9B5C6)
val DarkGlassSurface = Color(0xB72A2935)

/** stremio-web's root background: a diagonal gradient between the theme's two background colours. */
val StremioBackgroundBrush: Brush
    get() = Brush.linearGradient(
        colors = AppThemes.current.run { listOf(background, backgroundSecondary) },
    )
