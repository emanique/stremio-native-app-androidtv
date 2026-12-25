package com.stremio.mobile.core.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

data class AppThemeColors(
    val id: String,
    val name: String,
    val accent: Color,
    val background: Color,
    val backgroundSecondary: Color,
    val card: Color,
    val border: Color,
    val text: Color,
) {
    val isLight: Boolean get() = background.luminance() > 0.4f
}

/**
 * Theme list shared with the Windows app and the web player: same ids, names, order and colours.
 * The choice is kept on this device, outside the session preferences that a logout clears.
 */
object AppThemes {
    val ALL = listOf(
        AppThemeColors("blueberry", "Blueberry", Color(0xFF7B5BF5), Color(0xFF0C0B11), Color(0xFF1A173E), Color(0xFF0F0D20), Color(0xFF2C2A3B), Color(0xE6FFFFFF)),
        AppThemeColors("night", "Night", Color(0xFF7B5BF5), Color(0xFF0C0B11), Color(0xFF1D1B25), Color(0xFF100F16), Color(0xFF2C2B31), Color(0xFFF9F9F9)),
        AppThemeColors("ocean", "Ocean", Color(0xFF5B7FF5), Color(0xFF040E1C), Color(0xFF1E324B), Color(0xFF08101D), Color(0xFF252C37), Color(0xFFF9F9F9)),
        AppThemeColors("lime", "Lime", Color(0xFFD1F600), Color(0xFF020302), Color(0xFF101200), Color(0xFF151713), Color(0xFF30322F), Color(0xFFF9F9F9)),
        AppThemeColors("vulcano", "Vulcano", Color(0xFFBB3D24), Color(0xFF080302), Color(0xFF200808), Color(0xFF1D0908), Color(0xFF372625), Color(0xFFF9F9F9)),
        AppThemeColors("paper", "Paper", Color(0xFF7B5BF5), Color(0xFFBDBDBD), Color(0xFFF7F4F4), Color(0xFFE8E8E8), Color(0xFFCFCFCF), Color(0xFF161616)),
        AppThemeColors("dracula", "Dracula Dark", Color(0xFFBD93F9), Color(0xFF282A36), Color(0xFF44475A), Color(0xFF21222C), Color(0xFF6272A4), Color(0xFFF8F8F2)),
        AppThemeColors("nord", "Nordic Frost (Nord)", Color(0xFF88C0D0), Color(0xFF2E3440), Color(0xFF3B4252), Color(0xFF434C5E), Color(0xFF4C566A), Color(0xFFECEFF4)),
        AppThemeColors("catppuccin", "Catppuccin Mocha", Color(0xFFCBA6F7), Color(0xFF1E1E2E), Color(0xFF181825), Color(0xFF313244), Color(0xFF45475A), Color(0xFFCDD6F4)),
        AppThemeColors("tokyo-night", "Tokyo Night", Color(0xFF7AA2F7), Color(0xFF1A1B26), Color(0xFF24283B), Color(0xFF1F2335), Color(0xFF414868), Color(0xFFC0CAF5)),
        AppThemeColors("cyberpunk", "Cyberpunk Neon", Color(0xFFFF007F), Color(0xFF0D0221), Color(0xFF02010A), Color(0xFF190A38), Color(0xFF2B0B57), Color(0xFF00F5D4)),
        AppThemeColors("rose-pine", "Rose Pine Moon", Color(0xFFEA9A97), Color(0xFF232136), Color(0xFF2A273F), Color(0xFF393552), Color(0xFF44415A), Color(0xFFE0DEF4)),
        AppThemeColors("gruvbox", "Gruvbox Dark", Color(0xFFFE8019), Color(0xFF1D2021), Color(0xFF282828), Color(0xFF3C3836), Color(0xFF504945), Color(0xFFEBDBB2)),
        AppThemeColors("midnight-blue", "Midnight Blue Studio", Color(0xFF3B82F6), Color(0xFF0B132B), Color(0xFF1C2541), Color(0xFF111B36), Color(0xFF1E294B), Color(0xFFFFFFFF)),
        AppThemeColors("emerald", "Emerald Cyber", Color(0xFF10B981), Color(0xFF064E3B), Color(0xFF047857), Color(0xFF065F46), Color(0xFF059669), Color(0xFFFFFFFF)),
        AppThemeColors("sunset-crimson", "Sunset Crimson", Color(0xFFF43F5E), Color(0xFF4C0519), Color(0xFF881337), Color(0xFF9F1239), Color(0xFFBE123C), Color(0xFFFFFFFF)),
        AppThemeColors("snow", "Snow Light Mode", Color(0xFF6366F1), Color(0xFFF8FAFC), Color(0xFFE2E8F0), Color(0xFFFFFFFF), Color(0xFFCBD5E1), Color(0xFF0F172A)),
        AppThemeColors("cream-coral", "Cream & Coral Warm", Color(0xFFF97316), Color(0xFFFAFAF9), Color(0xFFF5F5F4), Color(0xFFFFFFFF), Color(0xFFE7E5E4), Color(0xFF1C1917)),
        AppThemeColors("oled", "OLED Pitch Black", Color(0xFFA855F7), Color(0xFF000000), Color(0xFF121212), Color(0xFF181818), Color(0xFF282828), Color(0xFFFFFFFF)),
        AppThemeColors("christmas", "Christmas", Color(0xFFFFD38A), Color(0xFF051314), Color(0xFF0D3730), Color(0xFF0C2623), Color(0xFF293F3B), Color(0xFFFFF9EB)),
        AppThemeColors("newyear", "New Year", Color(0xFFF8D598), Color(0xFF060B1B), Color(0xFF142246), Color(0xFF101933), Color(0xFF2D344A), Color(0xFFFFFBF3)),
        AppThemeColors("valentine", "Valentine's Day", Color(0xFFFFB9B6), Color(0xFF130C1A), Color(0xFF2D1729), Color(0xFF241423), Color(0xFF3E2F3C), Color(0xFFFFF7F5)),
        AppThemeColors("easter", "Easter", Color(0xFF9BE8CC), Color(0xFF100D20), Color(0xFF231937), Color(0xFF1E1630), Color(0xFF393148), Color(0xFFFFF9F6)),
        AppThemeColors("solstice", "Solstice", Color(0xFFFFCF78), Color(0xFF0B1126), Color(0xFF1B203F), Color(0xFF161C37), Color(0xFF32374D), Color(0xFFFFFAEF)),
        AppThemeColors("halloween", "Halloween", Color(0xFFFFBA68), Color(0xFF100C1E), Color(0xFF251937), Color(0xFF1F162F), Color(0xFF3A3146), Color(0xFFFFF8EF)),
    )

    private const val PREFERENCES = "interface_theme"
    private const val KEY = "id"

    /** Read by the colours in Colors.kt, so a change recomposes everything that uses them. */
    var current: AppThemeColors by mutableStateOf(ALL.first())
        private set

    fun byId(id: String?): AppThemeColors = ALL.firstOrNull { it.id == id } ?: ALL.first()

    fun load(context: Context) {
        current = byId(preferences(context).getString(KEY, null))
    }

    fun select(context: Context, id: String) {
        current = byId(id)
        preferences(context).edit().putString(KEY, current.id).apply()
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
