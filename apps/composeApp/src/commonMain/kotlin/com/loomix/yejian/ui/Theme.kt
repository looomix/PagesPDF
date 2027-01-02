package com.loomix.yejian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** PagesPDF 品牌色：红色品牌点缀、白色面板、浅灰工作区、墨色文字。 */
val AccentHover = Color(0xFFB6352F)
val AccentFocus = Color(0xFF8F2823)

/** 统一圆角尺度：控件 4dp、卡片 6dp、对话框 8dp、胶囊 13dp。 */
object UiRadii {
    val Control = 4.dp
    val Card = 6.dp
    val Dialog = 8.dp
    val Pill = 13.dp
}
val Ink = Color(0xFF1F262B)
val InkSoft = Color(0xFF606A73)
val InkFaint = Color(0xFF9099A3)
val Paper = Color(0xFFFFFFFF)
val PaperDeep = Color(0xFFF1F3F5)
val Panel = Color(0xFFFFFFFF)
val RibbonSurface = Color(0xFFFAFBFC)
val RailSurface = Color(0xFFF7F8FA)
val Accent = Color(0xFFC9403A)
val AccentSoft = Color(0xFFFBEAE8)
val AccentPressed = Color(0xFFF4D6D2)
val Brand = Color(0xFFE86A5E)
val BrandSoft = Color(0xFFFFE7E3)
val BrandDeep = Color(0xFFC9473C)
val BrandLine = Color(0xFFF3B9B1)
val Seal = Color(0xFFC8382E)
val DividerColor = Color(0xFFE3E6EB)
val DividerSoft = Color(0xFFEEF0F3)
val Hover = Color(0xFFF1F4F7)
val Pressed = Color(0xFFE7ECF1)
val FieldBorder = Color(0xFFD7DCE2)
val SuccessTone = Color(0xFF1E7E34)
val SuccessSoft = Color(0xFFEAF5EC)
val SuccessBorder = Color(0xFFBFDCC6)
val WarningTone = Color(0xFFB45F06)
val WarningSoft = Color(0xFFFFF4E5)
val WarningBorder = Color(0xFFF3D3A6)
val InfoTone = Color(0xFF1F5FA8)
val InfoSoft = Color(0xFFEEF5FC)
val InfoBorder = Color(0xFFC5DCF3)
val DangerSoft = Color(0xFFFDEEEC)
val DangerBorder = Color(0xFFF1C4BF)

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = AccentSoft,
    onPrimaryContainer = Ink,
    secondary = Brand,
    onSecondary = Color.White,
    secondaryContainer = BrandSoft,
    onSecondaryContainer = Ink,
    background = PaperDeep,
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
