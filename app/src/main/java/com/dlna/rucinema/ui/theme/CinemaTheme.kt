package com.dlna.rucinema.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object CinemaColors {
    // 2026 Deep OLED Obsidian & Spatial Glass surfaces
    val Background = Color(0xFF05070C)
    val Surface = Color(0xFF0D121C)
    val SurfaceElevated = Color(0xFF161E2E)
    val SurfaceCard = Color(0xFF101724)
    val GlassDock = Color(0xCC0F1522)
    val GlassPill = Color(0xB3090D16)
    val GlassStroke = Color(0x1FFFFFFF)
    val GlassStrokeBright = Color(0x38FFFFFF)

    // Accents
    val Crimson = Color(0xFFE50914)
    val CrimsonBright = Color(0xFFFF2E3B)
    val Gold = Color(0xFFFBBF24)
    val IceBlue = Color(0xFF38BDF8)
    val Violet = Color(0xFFA78BFA)
    val Emerald = Color(0xFF34D399)

    // Typography & 2026 High-Contrast Focus (Luminous White pill + Deep Ink text)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val FocusFill = Color(0xFFF8FAFC)
    val FocusInk = Color(0xFF06090F)
    val FocusBorder = Color(0xFFFFFFFF)

    fun ambientAura(seed: Int): Brush {
        val auras = listOf(
            listOf(Color(0x38E50914), Color(0x1838BDF8), Color.Transparent),
            listOf(Color(0x336366F1), Color(0x1AEC4899), Color.Transparent),
            listOf(Color(0x300EA5E9), Color(0x1834D399), Color.Transparent),
            listOf(Color(0x33F59E0B), Color(0x18EF4444), Color.Transparent),
            listOf(Color(0x338B5CF6), Color(0x1806B6D4), Color.Transparent)
        )
        val picked = auras[(seed and Int.MAX_VALUE) % auras.size]
        return Brush.radialGradient(colors = picked)
    }
}

private val CinemaColorScheme = darkColorScheme(
    primary = CinemaColors.Crimson,
    onPrimary = Color.White,
    secondary = CinemaColors.Gold,
    onSecondary = Color.Black,
    tertiary = CinemaColors.IceBlue,
    background = CinemaColors.Background,
    onBackground = CinemaColors.TextPrimary,
    surface = CinemaColors.Surface,
    onSurface = CinemaColors.TextPrimary,
    surfaceVariant = CinemaColors.SurfaceElevated,
    onSurfaceVariant = CinemaColors.TextSecondary
)

@Composable
fun RuCinemaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CinemaColorScheme,
        content = content
    )
}
