package com.loomix.yejian.ui

import com.loomix.yejian.AppTooltip
import com.loomix.yejian.rememberBrandLogo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.loomix.yejian.PlatformVerticalScrollbar

enum class PdfIcon {
    Open, Save, ChevronLeft, ChevronRight, ZoomIn, ZoomOut, RotateLeft, RotateRight,
    ArrowUp, ArrowDown, Delete, Extract, BlankPage, PageSize, Flatten, Shield, Lock, Info,
    Sign, Watermark, HeaderFooter, Redact, Compress, Image, Text, ImagesToPdf, Ocr,
    Sidebar, Search, Outline, Annot, Pages, Close, Check, Warning, About, Wrench, Fit,
    Folder, Mail, Link, Print, FitWidth, ActualSize, Menu, Hand, Select, Plus, FirstPage, LastPage, ChevronDown,
    Undo, Redo, Word, Excel, Ppt, LongImage, ExtractText, Merge, ExtractImage, Crop, InsertPage, ReplacePage, SplitPages, Shape,
}

/** 记录当前输入方式：只有键盘导航（Tab/方向键等）时才显示焦点框，鼠标点击不再残留青框。 */
object InputModality {
    var keyboardMode by mutableStateOf(false)
}

@Composable
fun PdfIcon(
    icon: PdfIcon,
    tint: Color = Ink,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = description ?: icon.name },
    ) {
        val s = this.size.minDimension / 24f
        val sw = 1.8f * s
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, Offset(x1 * s, y1 * s), Offset(x2 * s, y2 * s), sw, StrokeCap.Round)
        }
        fun box(x: Float, y: Float, w: Float, h: Float, filled: Boolean = false) {
            drawRoundRect(
                color = tint,
                topLeft = Offset(x * s, y * s),
                size = Size(w * s, h * s),
                cornerRadius = CornerRadius(2.2f * s),
                style = if (filled) Fill else stroke,
            )
        }
        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) {
            drawCircle(
                color = tint,
                radius = r * s,
                center = Offset(cx * s, cy * s),
                style = if (filled) Fill else stroke,
            )
        }
        fun path(points: List<Pair<Float, Float>>, closed: Boolean = false, fill: Boolean = false) {
            if (points.isEmpty()) return
            val p = Path()
            p.moveTo(points[0].first * s, points[0].second * s)
            for (i in 1 until points.size) p.lineTo(points[i].first * s, points[i].second * s)
            if (closed) p.close()
            drawPath(p, tint, style = if (fill) Fill else stroke)
        }
        when (icon) {
            PdfIcon.Menu -> {
                line(4f, 7f, 20f, 7f)
                line(4f, 12f, 20f, 12f)
                line(4f, 17f, 20f, 17f)
            }
            PdfIcon.Open -> path(listOf(3f to 7f, 10f to 7f, 12f to 9f, 21f to 9f, 18f to 19f, 4f to 19f), closed = true)
            PdfIcon.Save -> {
                box(4f, 4f, 16f, 16f)
                line(8f, 4f, 8f, 10f)
                line(8f, 10f, 16f, 10f)
                box(8f, 14f, 8f, 6f)
            }
            PdfIcon.ChevronLeft -> path(listOf(15f to 5f, 8f to 12f, 15f to 19f))
            PdfIcon.ChevronRight -> path(listOf(9f to 5f, 16f to 12f, 9f to 19f))
            PdfIcon.ZoomIn -> {
                circle(11f, 11f, 6.5f)
                line(16f, 16f, 21f, 21f)
                line(8f, 11f, 14f, 11f)
                line(11f, 8f, 11f, 14f)
            }
            PdfIcon.ZoomOut -> {
                circle(11f, 11f, 6.5f)
                line(16f, 16f, 21f, 21f)
                line(8f, 11f, 14f, 11f)
            }
            PdfIcon.RotateLeft -> {
                path(listOf(5f to 9f, 4f to 5f, 8f to 5f))
                path(listOf(5f to 9f, 9f to 5f, 14f to 5f, 19f to 9f, 19f to 15f, 14f to 19f, 8f to 19f))
                line(10f, 12f, 15f, 12f)
            }
            PdfIcon.RotateRight -> {
                path(listOf(19f to 9f, 20f to 5f, 16f to 5f))
                path(listOf(19f to 9f, 15f to 5f, 10f to 5f, 5f to 9f, 5f to 15f, 10f to 19f, 16f to 19f))
                line(9f, 12f, 14f, 12f)
            }
            PdfIcon.ArrowUp -> {
                line(12f, 20f, 12f, 5f)
                path(listOf(7f to 10f, 12f to 5f, 17f to 10f))
            }
            PdfIcon.ArrowDown -> {
                line(12f, 4f, 12f, 19f)
                path(listOf(7f to 14f, 12f to 19f, 17f to 14f))
            }
            PdfIcon.Delete -> {
                line(5f, 7f, 19f, 7f)
                path(listOf(9f to 7f, 9f to 4f, 15f to 4f, 15f to 7f))
                path(listOf(7f to 7f, 8f to 20f, 16f to 20f, 17f to 7f))
            }
            PdfIcon.Extract -> {
                box(4f, 3f, 11f, 18f)
                line(13f, 12f, 21f, 12f)
                path(listOf(18f to 9f, 21f to 12f, 18f to 15f))
            }
            PdfIcon.BlankPage -> {
                box(5f, 3f, 14f, 18f)
                line(12f, 8f, 12f, 16f)
                line(8f, 12f, 16f, 12f)
            }
            PdfIcon.PageSize -> {
                box(4f, 4f, 16f, 16f)
                path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
                path(listOf(15f to 20f, 20f to 20f, 20f to 15f))
            }
            PdfIcon.Flatten -> {
                box(4f, 3f, 16f, 5f)
                box(6f, 10f, 12f, 5f)
                box(8f, 16f, 8f, 4f)
            }
            PdfIcon.Shield -> {
                path(listOf(12f to 3f, 20f to 6f, 19f to 14f, 12f to 21f, 5f to 14f, 4f to 6f), closed = true)
                path(listOf(8f to 12f, 11f to 15f, 16f to 9f))
            }
            PdfIcon.Lock -> {
                box(5f, 11f, 14f, 9f)
                path(listOf(8f to 11f, 8f to 8f, 10f to 6f, 14f to 6f, 16f to 8f, 16f to 11f))
                line(12f, 14f, 12f, 17f)
            }
            PdfIcon.Info, PdfIcon.About -> {
                circle(12f, 12f, 9f)
                line(12f, 11f, 12f, 17f)
                circle(12f, 8f, 1.1f, filled = true)
            }
            PdfIcon.Sign -> {
                path(listOf(4f to 19f, 6f to 14f, 15f to 5f, 19f to 9f, 10f to 18f, 4f to 19f))
                line(14f, 6f, 18f, 10f)
            }
            PdfIcon.Watermark -> {
                box(4f, 3f, 16f, 18f)
                path(listOf(8f to 15f, 12f to 7f, 16f to 15f))
                line(10f, 12f, 14f, 12f)
            }
            PdfIcon.HeaderFooter -> {
                box(4f, 3f, 16f, 18f)
                line(7f, 7f, 17f, 7f)
                line(7f, 17f, 17f, 17f)
                line(7f, 12f, 15f, 12f)
            }
            PdfIcon.Redact -> box(3f, 7f, 18f, 10f, filled = true)
            PdfIcon.Compress -> {
                path(listOf(4f to 4f, 9f to 9f))
                path(listOf(4f to 9f, 9f to 9f, 9f to 4f))
                path(listOf(20f to 20f, 15f to 15f))
                path(listOf(20f to 15f, 15f to 15f, 15f to 20f))
            }
            PdfIcon.Image -> {
                box(3f, 4f, 18f, 16f)
                circle(8f, 9f, 2f)
                path(listOf(4f to 17f, 10f to 12f, 14f to 15f, 18f to 11f, 21f to 14f))
            }
            PdfIcon.Text -> {
                line(5f, 7f, 19f, 7f)
                line(5f, 12f, 19f, 12f)
                line(5f, 17f, 14f, 17f)
            }
            PdfIcon.ImagesToPdf -> {
                box(3f, 5f, 12f, 13f)
                circle(7f, 9f, 1.5f)
                path(listOf(3f to 15f, 7f to 12f, 10f to 14f, 13f to 11f, 15f to 13f))
                box(11f, 9f, 10f, 12f)
            }
            PdfIcon.Ocr -> {
                path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
                path(listOf(15f to 4f, 20f to 4f, 20f to 9f))
                path(listOf(20f to 15f, 20f to 20f, 15f to 20f))
                path(listOf(9f to 20f, 4f to 20f, 4f to 15f))
                line(8f, 10f, 16f, 10f)
                line(8f, 14f, 14f, 14f)
            }
            PdfIcon.Sidebar -> {
                box(3f, 4f, 18f, 16f)
                line(9f, 4f, 9f, 20f)
            }
            PdfIcon.Search -> {
                circle(11f, 11f, 6.5f)
                line(16f, 16f, 21f, 21f)
            }
            PdfIcon.Outline -> {
                line(4f, 6f, 6f, 6f)
                line(9f, 6f, 20f, 6f)
                line(4f, 12f, 6f, 12f)
                line(9f, 12f, 20f, 12f)
                line(4f, 18f, 6f, 18f)
                line(9f, 18f, 20f, 18f)
            }
            PdfIcon.Annot -> {
                path(listOf(4f to 5f, 20f to 5f, 20f to 16f, 12f to 16f, 8f to 20f, 8f to 16f, 4f to 16f), closed = true)
                line(8f, 10f, 16f, 10f)
            }
            PdfIcon.Pages -> {
                box(5f, 3f, 10f, 15f)
                box(9f, 7f, 10f, 14f)
            }
            PdfIcon.Close -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            PdfIcon.Check -> path(listOf(5f to 12f, 10f to 17f, 20f to 7f))
            PdfIcon.Warning -> {
                path(listOf(12f to 3f, 22f to 20f, 2f to 20f), closed = true)
                line(12f, 9f, 12f, 14f)
                circle(12f, 17f, 1f, filled = true)
            }
            PdfIcon.Wrench -> {
                path(listOf(14f to 4f, 20f to 10f, 16f to 14f, 13f to 11f, 8f to 18f, 6f to 20f, 4f to 18f, 6f to 16f, 12f to 9f, 10f to 8f), closed = true)
                circle(16.5f, 7.5f, 2.8f)
            }
            PdfIcon.Fit -> {
                path(listOf(4f to 9f, 4f to 4f, 9f to 4f))
                path(listOf(15f to 4f, 20f to 4f, 20f to 9f))
                path(listOf(20f to 15f, 20f to 20f, 15f to 20f))
                path(listOf(9f to 20f, 4f to 20f, 4f to 15f))
            }
            PdfIcon.Folder -> path(listOf(3f to 6f, 9f to 6f, 11f to 8f, 21f to 8f, 21f to 19f, 3f to 19f), closed = true)
            PdfIcon.Mail -> {
                box(3f, 5f, 18f, 14f)
                path(listOf(3f to 7f, 12f to 13f, 21f to 7f))
            }
            PdfIcon.Link -> {
                path(listOf(10f to 14f, 7f to 17f, 5f to 15f, 10f to 10f))
                path(listOf(14f to 10f, 17f to 7f, 19f to 9f, 14f to 14f))
                line(9f, 15f, 15f, 9f)
            }
            PdfIcon.Print -> {
                box(3f, 8f, 18f, 8f)
                box(7f, 4f, 10f, 5f)
                box(7f, 14f, 10f, 6f)
                circle(18f, 11f, 1.2f, filled = true)
            }
            PdfIcon.FitWidth -> {
                box(3f, 4f, 18f, 16f)
                line(7f, 12f, 17f, 12f)
                path(listOf(7f to 12f, 10f to 9f))
                path(listOf(7f to 12f, 10f to 15f))
                path(listOf(17f to 12f, 14f to 9f))
                path(listOf(17f to 12f, 14f to 15f))
            }
            PdfIcon.ActualSize -> {
                box(6f, 3f, 12f, 18f)
                line(9f, 8f, 15f, 8f)
                line(9f, 12f, 15f, 12f)
                line(9f, 16f, 13f, 16f)
            }
            PdfIcon.Hand -> {
                path(listOf(7f to 12f, 7f to 7f), closed = false)
                line(9.5f, 12f, 9.5f, 4.5f)
                line(12f, 12f, 12f, 3.5f)
                line(14.5f, 12f, 14.5f, 5f)
                line(17f, 12f, 17f, 7.5f)
                path(listOf(7f to 12f, 5f to 11f, 4.5f to 13f, 7f to 18f, 10f to 20.5f, 15f to 20.5f, 18.5f to 17f, 18.5f to 12f))
            }
            PdfIcon.Select -> {
                path(listOf(5f to 3f, 5f to 18f, 9f to 14f, 12f to 21f, 15f to 19f, 12f to 13f, 18f to 12f), closed = true)
            }
            PdfIcon.Plus -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            PdfIcon.FirstPage -> {
                line(7f, 5f, 7f, 19f)
                path(listOf(16f to 5f, 9.5f to 12f, 16f to 19f))
            }
            PdfIcon.LastPage -> {
                line(17f, 5f, 17f, 19f)
                path(listOf(8f to 5f, 14.5f to 12f, 8f to 19f))
            }
            PdfIcon.ChevronDown -> {
                path(listOf(6f to 9f, 12f to 15f, 18f to 9f))
            }
            PdfIcon.Undo -> {
                path(listOf(9f to 7f, 5f to 11f, 9f to 15f))
                path(listOf(5f to 11f, 13f to 11f, 17f to 13f, 19f to 17f, 19f to 20f))
            }
            PdfIcon.Redo -> {
                path(listOf(15f to 7f, 19f to 11f, 15f to 15f))
                path(listOf(19f to 11f, 11f to 11f, 7f to 13f, 5f to 17f, 5f to 20f))
            }
            PdfIcon.Word -> {
                box(4f, 3f, 16f, 18f)
                path(listOf(8f to 9f, 10f to 16f, 12f to 11f, 14f to 16f, 16f to 9f))
            }
            PdfIcon.Excel -> {
                box(4f, 3f, 16f, 18f)
                line(8f, 9f, 16f, 16f)
                line(16f, 9f, 8f, 16f)
            }
            PdfIcon.Ppt -> {
                box(4f, 3f, 16f, 18f)
                line(8f, 16f, 8f, 13f)
                line(12f, 16f, 12f, 10f)
                line(16f, 16f, 16f, 12f)
            }
            PdfIcon.LongImage -> {
                box(7f, 3f, 10f, 18f)
                line(12f, 7f, 12f, 16f)
                path(listOf(9f to 13f, 12f to 16f, 15f to 13f))
            }
            PdfIcon.ExtractText -> {
                box(4f, 3f, 11f, 18f)
                line(7f, 8f, 12f, 8f)
                line(7f, 12f, 12f, 12f)
                line(14f, 12f, 21f, 12f)
                path(listOf(18f to 9f, 21f to 12f, 18f to 15f))
            }
            PdfIcon.Merge -> {
                box(3f, 6f, 9f, 13f)
                box(12f, 5f, 9f, 13f)
                line(7f, 12f, 17f, 12f)
                path(listOf(14f to 9f, 17f to 12f, 14f to 15f))
            }
            PdfIcon.ExtractImage -> {
                box(3f, 4f, 13f, 12f)
                circle(7f, 8f, 1.5f)
                path(listOf(3f to 14f, 7f to 11f, 10f to 13f, 13f to 10f, 16f to 12f))
                line(19f, 8f, 19f, 17f)
                path(listOf(16f to 14f, 19f to 17f, 22f to 14f))
            }
            PdfIcon.Crop -> {
                path(listOf(6f to 3f, 6f to 18f, 21f to 18f))
                path(listOf(3f to 6f, 18f to 6f, 18f to 21f))
            }
            PdfIcon.InsertPage -> {
                box(5f, 3f, 14f, 18f)
                line(12f, 8f, 12f, 16f)
                line(8f, 12f, 16f, 12f)
            }
            PdfIcon.ReplacePage -> {
                box(3f, 4f, 9f, 12f)
                box(12f, 8f, 9f, 12f)
                line(8f, 18f, 16f, 18f)
                path(listOf(13f to 15f, 16f to 18f, 13f to 21f))
            }
            PdfIcon.SplitPages -> {
                box(3f, 4f, 7f, 16f)
                box(14f, 4f, 7f, 16f)
                line(12f, 4f, 12f, 8f)
                line(12f, 10f, 12f, 14f)
                line(12f, 16f, 12f, 20f)
            }
            PdfIcon.Shape -> {
                box(3f, 4f, 10f, 10f)
                circle(16f, 16f, 5f)
            }
        }
    }
}

/** PagesPDF 品牌标识：与桌面图标、安装器共用同一张 app-icon.png，保证内外一致。 */
@Composable
fun BrandLogo(size: Dp = 28.dp, modifier: Modifier = Modifier) {
    val logo = rememberBrandLogo()
    if (logo != null) {
        Image(
            bitmap = logo,
            contentDescription = "PagesPDF",
            modifier = modifier.size(size),
            contentScale = ContentScale.Fit,
        )
        return
    }
    val shape = RoundedCornerShape(size * 0.24f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFFFF0ED), Color(0xFFFFD8D1)),
                ),
            )
            .border(1.dp, BrandLine, shape),
    ) {
        // 资源缺失时使用与真实图标同色系的几何占位，不再回退成带文字的旧方块。
        Canvas(Modifier.size(size * 0.58f)) {
            val w = this.size.width
            val h = this.size.height
            val strokeWidth = w * 0.11f
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(w * 0.22f, h * 0.10f),
                size = Size(w * 0.58f, h * 0.80f),
                cornerRadius = CornerRadius(w * 0.10f),
                style = Stroke(width = strokeWidth),
            )
            drawLine(Color.White, Offset(w * 0.36f, h * 0.36f), Offset(w * 0.66f, h * 0.36f), strokeWidth, StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.36f, h * 0.56f), Offset(w * 0.62f, h * 0.56f), strokeWidth, StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.36f, h * 0.74f), Offset(w * 0.54f, h * 0.74f), strokeWidth, StrokeCap.Round)
        }
    }
}

/** 通用悬停/按下反馈：用于导航项、列表行、图标按钮。 */
@Composable
fun Modifier.appClickable(
    onClick: () -> Unit,
    enabled: Boolean = true,
    shape: RoundedCornerShape = RoundedCornerShape(4.dp),
    selected: Boolean = false,
    selectedColor: Color = AccentSoft,
    baseColor: Color = Color.Transparent,
    hoverColor: Color = Hover,
    pressedColor: Color = Pressed,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val background = when {
        !enabled -> baseColor
        pressed -> pressedColor
        hovered -> hoverColor
        selected -> selectedColor
        else -> baseColor
    }
    return this
        .clip(shape)
        .background(background)
        .then(if (focused && enabled && InputModality.keyboardMode) Modifier.border(1.5.dp, Accent, shape) else Modifier)
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick,
        )
}

private class DialogActionHolder {
    var action: (() -> Unit)? = null
}

private val LocalDialogPrimaryAction = compositionLocalOf<DialogActionHolder?> { null }

private class DialogFocusCoordinator {
    var firstFieldRequested = false
    var multilineOwner: Any? = null
}

private val LocalDialogFocusCoordinator = compositionLocalOf<DialogFocusCoordinator?> { null }

/** 对话框内统一的错误提示槽：ErrorLine 把提示写入此处，由 DialogShell 固定在底部按钮上方展示。 */
class DialogErrorState {
    var message by mutableStateOf<String?>(null)
}

val LocalDialogErrorSink = compositionLocalOf<DialogErrorState?> { null }

/** 对话框忙碌态：忙碌时禁止 Esc / 点击遮罩 / 右上角 X 关闭，避免后台内核任务仍在写文件。 */
private val LocalDialogBusy = compositionLocalOf { false }

enum class AppButtonStyle { Primary, Secondary, Ghost, Danger }

@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: AppButtonStyle = AppButtonStyle.Secondary,
    enabled: Boolean = true,
    height: Dp = 32.dp,
    leadingIcon: PdfIcon? = null,
) {
    val shape = RoundedCornerShape(4.dp)
    val dialogBusy = LocalDialogBusy.current
    val effectiveEnabled = enabled && !(dialogBusy && (text == "取消" || text == "关闭" || text == "返回"))
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val background = when {
        !effectiveEnabled -> PaperDeep
        pressed -> when (style) {
            AppButtonStyle.Primary -> AccentPressed
            AppButtonStyle.Danger -> Color(0xFFAE2F26)
            else -> Pressed
        }
        hovered -> when (style) {
            AppButtonStyle.Primary -> AccentHover
            AppButtonStyle.Danger -> Color(0xFFD44A40)
            AppButtonStyle.Ghost -> Hover
            else -> Hover
        }
        style == AppButtonStyle.Primary -> Accent
        style == AppButtonStyle.Danger -> Seal
        style == AppButtonStyle.Ghost -> Color.Transparent
        else -> Color.White
    }
    val foreground = when {
        !effectiveEnabled -> InkFaint
        style == AppButtonStyle.Primary || style == AppButtonStyle.Danger -> Color.White
        style == AppButtonStyle.Ghost -> Accent
        else -> Ink
    }
    val keyboardFocus = focused && InputModality.keyboardMode
    val borderModifier = when {
        keyboardFocus -> Modifier.border(1.5.dp, if (style == AppButtonStyle.Primary) AccentFocus else Accent, shape)
        style == AppButtonStyle.Secondary && effectiveEnabled -> Modifier.border(1.dp, FieldBorder, shape)
        else -> Modifier
    }
    val dialogPrimary = LocalDialogPrimaryAction.current
    DisposableEffect(dialogPrimary, style, effectiveEnabled, onClick) {
        if (dialogPrimary != null && style == AppButtonStyle.Primary) {
            dialogPrimary.action = { if (effectiveEnabled) onClick() }
            onDispose { dialogPrimary.action = null }
        } else {
            onDispose { }
        }
    }
    Row(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(background)
            .then(borderModifier)
            .focusable(enabled = effectiveEnabled, interactionSource = interaction)
            .pointerHoverIcon(if (effectiveEnabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = effectiveEnabled,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dialogBusy && style == AppButtonStyle.Primary) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.92f),
                strokeWidth = 1.6.dp,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        if (leadingIcon != null) {
            PdfIcon(leadingIcon, tint = foreground, size = 15.dp, description = null)
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = text,
            color = foreground,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = if (style == AppButtonStyle.Primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun RibbonCommand(
    label: String,
    icon: PdfIcon,
    onClick: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false,
    danger: Boolean = false,
    shortcut: String? = null,
    modifier: Modifier = Modifier,
) {
    val tint = when {
        !enabled -> InkFaint.copy(alpha = 0.55f)
        active -> if (danger) Seal else Accent
        else -> Ink
    }
    val tooltip = if (shortcut != null) "$label（$shortcut）" else label
    AppTooltip(tooltip) {
        Column(
            modifier = modifier
            .width(60.dp)
            .height(60.dp)
            .appClickable(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(UiRadii.Control),
                selected = active,
                selectedColor = if (danger) DangerSoft else AccentSoft,
                hoverColor = if (danger) DangerSoft.copy(alpha = 0.72f) else Hover,
                pressedColor = if (danger) Color(0xFFF6D9D5) else Pressed,
            )
            .padding(horizontal = 2.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        PdfIcon(icon, tint = tint, size = 21.dp, description = label)
        Spacer(Modifier.height(2.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 11.sp,
                lineHeight = 13.5.sp,
                color = tint.copy(alpha = if (enabled) 1f else 0.72f),
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun RibbonGroup(title: String, content: @Composable RowScope.() -> Unit) {
    // 金山 PDF 风格：不显示分组小标题，只用分隔线区分命令组，图标与文字居中更清爽。
    Row(
        modifier = Modifier.height(60.dp).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        content = content,
    )
}

@Composable
fun RibbonSeparator() {
    Box(Modifier.padding(horizontal = 3.dp).width(1.dp).height(40.dp).background(DividerColor))
}

@Composable
fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    onFocus: (() -> Unit)? = null,
    highlighted: Boolean = false,
    error: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val fieldId = remember { Any() }
    val focusCoordinator = LocalDialogFocusCoordinator.current
    LaunchedEffect(Unit) {
        if (enabled && focusCoordinator != null && !focusCoordinator.firstFieldRequested) {
            focusCoordinator.firstFieldRequested = true
            kotlinx.coroutines.delay(80)
            runCatching { fieldFocus.requestFocus() }
        }
    }
    Column(modifier) {
        if (label.isNotBlank()) {
            Text(
                label,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = when {
                    error != null -> Seal
                    highlighted || focused -> Accent
                    else -> InkSoft
                },
                modifier = Modifier.padding(bottom = 4.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val shape = RoundedCornerShape(4.dp)
        val borderColor = when {
            !enabled -> DividerSoft
            error != null -> Seal
            focused || highlighted -> Accent
            else -> FieldBorder
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = TextStyle(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = if (enabled) Ink else InkSoft,
            ),
            cursorBrush = SolidColor(Accent),
            visualTransformation = if (password && !showPassword) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (singleLine) 36.dp else 72.dp)
                .focusRequester(fieldFocus)
                .onFocusChanged { state ->
                    val isFocused = state.isFocused
                    if (isFocused && !focused) onFocus?.invoke()
                    if (focusCoordinator != null) {
                        if (isFocused && !singleLine) focusCoordinator.multilineOwner = fieldId
                        if (!isFocused && focusCoordinator.multilineOwner === fieldId) focusCoordinator.multilineOwner = null
                    }
                    focused = isFocused
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .background(if (enabled) Color.White else PaperDeep)
                        .border(if (focused || highlighted || error != null) 1.5.dp else 1.dp, borderColor, shape)
                        .padding(horizontal = 9.dp, vertical = if (singleLine) 0.dp else 7.dp),
                    contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotBlank()) {
                        Text(
                            text = placeholder,
                            fontSize = 12.sp,
                            color = InkFaint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = if (password) 42.dp else 0.dp),
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().padding(end = if (password) 42.dp else 0.dp),
                        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
                    ) {
                        inner()
                    }
                    if (password) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(38.dp)
                                .height(28.dp)
                                .appClickable(
                                    onClick = { showPassword = !showPassword },
                                    shape = RoundedCornerShape(3.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (showPassword) "隐藏" else "显示",
                                fontSize = 10.5.sp,
                                color = Accent,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            },
        )
        if (error != null) {
            Text(
                text = error,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = Seal,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SegmentedChoice(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, FieldBorder, RoundedCornerShape(4.dp))
            .background(Color.White)
            .padding(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .appClickable(
                        onClick = { onSelect(index) },
                        shape = RoundedCornerShape(3.dp),
                        selected = selected,
                        selectedColor = AccentSoft,
                        hoverColor = Hover,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = if (selected) Accent else InkSoft,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
fun CheckRow(text: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier = modifier
            .appClickable(
                onClick = { onChange(!checked) },
                shape = RoundedCornerShape(4.dp),
            )
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(3.dp)
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(shape)
                .background(if (checked) Accent else Color.White)
                .border(1.dp, if (checked) Accent else FieldBorder, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) PdfIcon(PdfIcon.Check, tint = Color.White, size = 11.dp)
        }
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = Ink)
    }
}

@Composable
fun InfoCard(
    text: String,
    tone: Color = InfoTone,
    modifier: Modifier = Modifier,
) {
    val background = when (tone) {
        Seal -> DangerSoft
        SuccessTone -> SuccessSoft
        WarningTone -> WarningSoft
        else -> InfoSoft
    }
    val border = when (tone) {
        Seal -> DangerBorder
        SuccessTone -> SuccessBorder
        WarningTone -> WarningBorder
        else -> InfoBorder
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .border(1.dp, border, RoundedCornerShape(4.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        PdfIcon(PdfIcon.Info, tint = tone, size = 15.dp)
        Spacer(Modifier.width(7.dp))
        Text(text, fontSize = 12.sp, color = tone, lineHeight = 17.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun DialogShell(
    title: String,
    onDismiss: () -> Unit,
    width: Dp = 620.dp,
    busy: Boolean = false,
    footer: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val actionHolder = remember { DialogActionHolder() }
        val focusCoordinator = remember { DialogFocusCoordinator() }
        val errorState = remember { DialogErrorState() }
        val rootFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(120)
            if (!focusCoordinator.firstFieldRequested) runCatching { rootFocus.requestFocus() }
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.16f)).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val dialogWidth = minOf(width, maxWidth)
            val dialogMaxHeight = maxHeight
            CompositionLocalProvider(
                LocalDialogPrimaryAction provides actionHolder,
                LocalDialogFocusCoordinator provides focusCoordinator,
                LocalDialogErrorSink provides errorState,
                LocalDialogBusy provides busy,
            ) {
                Surface(
                    modifier = Modifier
                        .width(dialogWidth)
                        .heightIn(max = dialogMaxHeight)
                        .focusRequester(rootFocus)
                        .focusable()
                        .onKeyEvent { event ->
                            // 冒泡阶段处理 Enter：焦点在取消按钮、复选框等子控件上时先由子控件处理，避免误触主按钮。
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            if (event.key != Key.Enter && event.key != Key.NumPadEnter) return@onKeyEvent false
                            val action = actionHolder.action
                            if (action != null && !busy && focusCoordinator.multilineOwner == null) {
                                action()
                                true
                            } else {
                                false
                            }
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (event.key == Key.Escape) {
                                if (!busy) onDismiss()
                                true
                            } else {
                                false
                            }
                        },
                    shape = RoundedCornerShape(8.dp),
                    color = Color.White,
                    shadowElevation = 20.dp,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(46.dp).padding(start = 20.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                title,
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .appClickable(
                                        onClick = { if (!busy) onDismiss() },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(4.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                PdfIcon(
                                    PdfIcon.Close,
                                    tint = if (busy) InkFaint.copy(alpha = 0.5f) else InkSoft,
                                    size = 16.dp,
                                    description = "关闭",
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                        val scroll = rememberScrollState()
                        val errorMessage = errorState.message
                        val bodyMaxHeight = (dialogMaxHeight - 100.dp - if (errorMessage != null) 44.dp else 0.dp)
                            .coerceAtLeast(140.dp)
                        Box(Modifier.fillMaxWidth().heightIn(max = bodyMaxHeight)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(scroll)
                                    .padding(horizontal = 20.dp, vertical = 16.dp),
                                content = content,
                            )
                            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                                PlatformVerticalScrollbar(
                                    scrollState = scroll,
                                    modifier = Modifier.fillMaxHeight().padding(vertical = 3.dp),
                                )
                            }
                        }
                        if (errorMessage != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(DangerSoft)
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                PdfIcon(PdfIcon.Warning, tint = Seal, size = 15.dp)
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = errorMessage,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = Seal,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(DividerColor))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                            content = footer,
                        )
                    }
                }
            }
        }
    }
}

/** 通用二次确认对话框：用于删除页面、删除已插入内容等破坏性、不可撤销的操作。 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确定",
    cancelText: String = "取消",
    danger: Boolean = true,
    busy: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    DialogShell(
        title = title,
        onDismiss = onDismiss,
        width = 460.dp,
        busy = busy,
        footer = {
            AppButton(cancelText, onDismiss, enabled = !busy)
            AppButton(
                text = confirmText,
                onClick = onConfirm,
                style = if (danger) AppButtonStyle.Danger else AppButtonStyle.Primary,
                enabled = !busy,
            )
        },
    ) {
        InfoCard(message, tone = if (danger) Seal else InfoTone)
    }
}

/** 轻量完成提示：浅色卡片 + 绿色图标，悬浮在页面底部，避免深色条遮挡文档。 */
@Composable
fun ToastCard(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.widthIn(max = 520.dp),
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, DividerColor),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(17.dp).clip(RoundedCornerShape(9.dp)).background(AccentSoft),
                contentAlignment = Alignment.Center,
            ) {
                PdfIcon(PdfIcon.Check, tint = Accent, size = 11.dp)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                color = Ink,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(bottom = 6.dp),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = Ink,
    )
}
