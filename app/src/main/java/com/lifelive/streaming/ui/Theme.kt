package com.lifelive.streaming.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Studio {
    val Bg = Color(0xFF0A0C11)
    val Panel = Color(0xFF131720)
    val PanelHi = Color(0xFF1B2030)
    val Line = Color(0xFF262C3A)
    val Text = Color(0xFFF2F4F8)
    val Muted = Color(0xFF8A93A6)
    val Red = Color(0xFFE5243B)
    val RedDeep = Color(0xFF3A0E16)
    val Green = Color(0xFF21C46B)
    val GreenDeep = Color(0xFF0D3320)
    val Amber = Color(0xFFF5A524)
    val Blue = Color(0xFF3D8BFF)
    val Mono = FontFamily.Monospace
}

private val scheme = darkColorScheme(
    primary = Studio.Red,
    onPrimary = Color.White,
    secondary = Studio.Green,
    background = Studio.Bg,
    onBackground = Studio.Text,
    surface = Studio.Panel,
    onSurface = Studio.Text,
    surfaceVariant = Studio.PanelHi,
    onSurfaceVariant = Studio.Muted,
    outline = Studio.Line,
    error = Studio.Red,
)

private val typography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, letterSpacing = 0.5.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 0.8.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
)

@Composable
fun LifeLiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
