package com.loomix.yejian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 页见 PageLens 品牌色：暖纸底、墨蓝字、青绿强调、朱砂点缀。 */
val Ink = Color(0xFF1E2A2F)
val InkSoft = Color(0xFF5A686E)
val Paper = Color(0xFFF5F1E8)
val PaperDeep = Color(0xFFE8E1D3)
val Panel = Color(0xFFFBF9F4)
val Accent = Color(0xFF1F6F6B)
val AccentSoft = Color(0xFFDCEBE8)
val Seal = Color(0xFFC2553D)
val DividerColor = Color(0xFFE2DBCB)

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = AccentSoft,
    onPrimaryContainer = Ink,
    secondary = Seal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF6DDD6),
    onSecondaryContainer = Ink,
    background = Paper,
    onBackground = Ink,
    surface = Panel,
    onSurface = Ink,
    surfaceVariant = PaperDeep,
    onSurfaceVariant = InkSoft,
    outline = DividerColor,
)

@Composable
fun PageLensTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, typography = Typography(), content = content)
}
