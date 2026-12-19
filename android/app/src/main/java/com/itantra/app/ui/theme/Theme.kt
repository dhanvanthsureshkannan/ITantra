package com.itantra.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Design tokens from the iTantra mockups and logo. */
object C {
    val Bg = Color(0xFF070B14)
    val BgDeep = Color(0xFF02040C)
    val Surface = Color(0xFF0F1626)
    val Surface2 = Color(0xFF131C30)
    val Border = Color(0xFF1C2840)
    val Cyan = Color(0xFF22D3EE)
    val Mint = Color(0xFF2EE6C5)
    val LogoCyan = Color(0xFF00E5FF)
    val LogoBlue = Color(0xFF0A84FF)
    val TabBlue = Color(0xFF2563EB)
    val Green = Color(0xFF22C55E)
    val Amber = Color(0xFFFACC15)
    val Red = Color(0xFFFF3B4E)
    val RedDeep = Color(0xFF2A0D14)
    val Text = Color(0xFFFFFFFF)
    val Text2 = Color(0xFF8A94A6)
    val Disabled = Color(0xFF3A4458)

    val brand = Brush.linearGradient(listOf(LogoCyan, LogoBlue))
    val ptt = Brush.linearGradient(listOf(Cyan, Mint))
}

private val scheme = darkColorScheme(
    primary = C.Cyan,
    onPrimary = C.BgDeep,
    secondary = C.Mint,
    background = C.Bg,
    onBackground = C.Text,
    surface = C.Surface,
    onSurface = C.Text,
    surfaceVariant = C.Surface2,
    onSurfaceVariant = C.Text2,
    outline = C.Border,
    error = C.Red,
)

private val type = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp),
    labelSmall = TextStyle(fontSize = 12.sp),
)

@Composable
fun ITantraTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val dark = isSystemInDarkTheme()   // iTantra is always dark
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
