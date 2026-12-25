package com.cadence.music.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class CadenceExtraColors(
    val accent: Color,
    val accentText: Color,
    val canvas: Color,
    val elevatedSurface: Color,
    val glassSurface: Color,
    val hairline: Color,
    val secondaryText: Color,
    val tertiaryText: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
    val isDark: Boolean
)

val DarkCadenceColors = CadenceExtraColors(
    accent = Color(0xFFFF2D55),
    accentText = Color(0xFFFF3B60),
    canvas = Color(0xFF000000),
    elevatedSurface = Color(0xFF1C1C1E),
    glassSurface = Color(0xFC121214),
    hairline = Color(0x22FFFFFF),
    secondaryText = Color(0xFF98989F),
    tertiaryText = Color(0xFF8E8E93),
    shimmerBase = Color(0xFF1C1C1E),
    shimmerHighlight = Color(0xFF2C2C2E),
    isDark = true
)

val LightCadenceColors = CadenceExtraColors(
    accent = Color(0xFFFA243C),
    accentText = Color(0xFFC9002B),
    canvas = Color(0xFFFFFFFF),
    elevatedSurface = Color(0xFFF2F2F7),
    glassSurface = Color(0xFCF7F7FA),
    hairline = Color(0x1C000000),
    secondaryText = Color(0xFF6E6E73),
    tertiaryText = Color(0xFF6D6D72),
    shimmerBase = Color(0xFFE5E5EA),
    shimmerHighlight = Color(0xFFF2F2F7),
    isDark = false
)

val LocalCadenceColors = staticCompositionLocalOf { DarkCadenceColors }

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFF2D55),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF420816),
    onPrimaryContainer = Color(0xFFFFB2BE),
    secondary = Color(0xFFBF5AF2),
    onSecondary = Color.White,
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF98989F),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0C0C0E),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF2C2C2E),
    outline = Color(0xFF3A3A3C),
    outlineVariant = Color(0x1FFFFFFF)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFFA243C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD9),
    onPrimaryContainer = Color(0xFF410008),
    secondary = Color(0xFF5E5CE6),
    onSecondary = Color.White,
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF111113),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111113),
    surfaceVariant = Color(0xFFF2F2F7),
    onSurfaceVariant = Color(0xFF6E6E73),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFEBEBF0),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    outline = Color(0xFFC7C7CC),
    outlineVariant = Color(0x1A000000)
)

private val SafePlatformTextStyle = PlatformTextStyle(includeFontPadding = true)

val CadenceTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.6).sp,
        platformStyle = SafePlatformTextStyle
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
        platformStyle = SafePlatformTextStyle
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp,
        platformStyle = SafePlatformTextStyle
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        platformStyle = SafePlatformTextStyle
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        platformStyle = SafePlatformTextStyle
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        platformStyle = SafePlatformTextStyle
    )
)

val CadenceShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun CadenceTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extras = if (darkTheme) DarkCadenceColors else LightCadenceColors

    CompositionLocalProvider(LocalCadenceColors provides extras) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CadenceTypography,
            shapes = CadenceShapes,
            content = content
        )
    }
}
