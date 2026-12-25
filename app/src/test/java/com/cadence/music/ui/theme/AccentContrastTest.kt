package com.cadence.music.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentContrastTest {

    @Test
    fun clampedAccentTextPassesWcagAaOnDarkCanvasAndSurface() {
        val candidates = listOf(
            Color(0xFF0A0A12),
            Color(0xFF1A237E),
            Color(0xFF004D40),
            Color(0xFFFF2D55),
            Color(0xFFFFEA00)
        )
        candidates.forEach { seed ->
            val clamped = clampAccentForContrast(
                candidate = seed,
                canvas = DarkCadenceColors.canvas,
                elevatedSurface = DarkCadenceColors.elevatedSurface,
                isDark = true,
                fallback = DarkCadenceColors.accentText
            )
            assertTrue(
                "Expected >= 4.5 on dark canvas for $seed -> $clamped",
                contrastRatio(clamped, DarkCadenceColors.canvas) >= 4.5
            )
            assertTrue(
                "Expected >= 4.5 on dark surface for $seed -> $clamped",
                contrastRatio(clamped, DarkCadenceColors.elevatedSurface) >= 4.5
            )
        }
    }

    @Test
    fun clampedAccentTextPassesWcagAaOnLightCanvasAndSurface() {
        val candidates = listOf(
            Color(0xFFFFFF99),
            Color(0xFF90CAF9),
            Color(0xFFFF80AB),
            Color(0xFFFA243C),
            Color(0xFF002171)
        )
        candidates.forEach { seed ->
            val clamped = clampAccentForContrast(
                candidate = seed,
                canvas = LightCadenceColors.canvas,
                elevatedSurface = LightCadenceColors.elevatedSurface,
                isDark = false,
                fallback = LightCadenceColors.accentText
            )
            assertTrue(
                "Expected >= 4.5 on light canvas for $seed -> $clamped",
                contrastRatio(clamped, LightCadenceColors.canvas) >= 4.5
            )
            assertTrue(
                "Expected >= 4.5 on light surface for $seed -> $clamped",
                contrastRatio(clamped, LightCadenceColors.elevatedSurface) >= 4.5
            )
        }
    }
}
