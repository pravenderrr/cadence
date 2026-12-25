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

    @Test
    fun pickOnAccentColorSelectsHigherContrastForegroundForMidToneAccents() {
        // Mid-tone dynamic teal (#009688) has contrast ~3.7 vs white and higher (~5.1) vs #111113.
        val midTone = Color(0xFF009688)
        val whiteContrast = contrastRatio(Color.White, midTone)
        val darkInk = Color(0xFF111113)
        val darkContrast = contrastRatio(darkInk, midTone)
        assertTrue("Expected mid-tone contrast vs white in 3.2..4.49, was $whiteContrast", whiteContrast in 3.2..4.49)
        assertTrue("Expected #111113 to beat white contrast on $midTone", darkContrast > whiteContrast)
        assertTrue("Expected #111113 chosen for $midTone", pickOnAccentColor(midTone) == darkInk)

        // Deep indigo passes >= 4.5 with white.
        val deepIndigo = Color(0xFF1A237E)
        assertTrue("Expected white contrast >= 4.5 on $deepIndigo", contrastRatio(Color.White, deepIndigo) >= 4.5)
        assertTrue("Expected white chosen for $deepIndigo", pickOnAccentColor(deepIndigo) == Color.White)

        // Bright yellow should select dark ink.
        val brightYellow = Color(0xFFFFEA00)
        assertTrue("Expected #111113 chosen for $brightYellow", pickOnAccentColor(brightYellow) == darkInk)
    }
}
