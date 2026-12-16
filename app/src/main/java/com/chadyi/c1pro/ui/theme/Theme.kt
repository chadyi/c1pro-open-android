package com.chadyi.c1pro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Minimalist editorial light design palette inspired by Orca / Linear / Apple Voice Memos.
 * Restrained monochrome ink with purposeful semantic accents only.
 */
object AppColors {
    val Background = Color(0xFFF6F6F8)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFEEEEF1)
    val Hairline = Color(0xFFE7E8EC)
    val Border = Color(0xFFE7E8EC)

    val Ink = Color(0xFF111214)
    val TextPrimary = Color(0xFF111214)
    val TextSecondary = Color(0xFF565B66)
    val TextTertiary = Color(0xFF8F95A3)

    // Primary interactive accent is crisp Obsidian Ink; link/speaker uses restrained Cobalt
    val Primary = Color(0xFF111214)
    val PrimaryContainer = Color(0xFFEEEEF1)
    val LinkBlue = Color(0xFF2563EB)
    val LinkBlueBg = Color(0xFFEFF6FF)
    val AccentTeal = Color(0xFF0F766E)

    val HighlightAmber = Color(0xFFC27803)
    val HighlightAmberBg = Color(0xFFFEF8EC)
    val SuccessGreen = Color(0xFF16A34A)
    val SuccessGreenBg = Color(0xFFECFDF3)
    val DangerRed = Color(0xFFDC2626)
    val DangerRedBg = Color(0xFFFEF2F2)
    val RecordCrimson = Color(0xFFE5484D)
}

private val LightColorScheme = lightColorScheme(
    primary = AppColors.Ink,
    onPrimary = Color.White,
    primaryContainer = AppColors.SurfaceMuted,
    onPrimaryContainer = AppColors.Ink,
    secondary = AppColors.AccentTeal,
    onSecondary = Color.White,
    tertiary = AppColors.HighlightAmber,
    onTertiary = Color.White,
    background = AppColors.Background,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Surface,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.SurfaceMuted,
    onSurfaceVariant = AppColors.TextSecondary,
    outline = AppColors.Hairline,
    outlineVariant = AppColors.Hairline,
    error = AppColors.DangerRed,
    onError = Color.White
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
        color = AppColors.TextPrimary
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
        color = AppColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.TextPrimary
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        color = AppColors.TextPrimary
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Normal,
        color = AppColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
        color = AppColors.TextSecondary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
        color = AppColors.TextTertiary
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium
    )
)

@Composable
fun C1ProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        typography = AppTypography,
        content = content
    )
}
