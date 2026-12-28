package com.shanji.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ============================================================================
 * 闪记 · Apple 设计系统（v1.23）
 *
 * 依据：Apple Human Interface Guidelines（dickwu/apple-design-skill 收录版）
 *   - color.md：语义色，不硬编码系统色到内容层；浅/深两套同时成立
 *   - typography.md：iOS Large 默认字阶 + 官方 tracking；正文 17pt、最小 11pt
 *   - layout.md：16pt 边距、44pt 触控目标、safe area
 *   - sheets.md：一次只显示一个 sheet；复杂表单用全屏模态
 *   - tab-bars.md：底栏只做导航；filled 图标 + 单词标签
 *
 * 颜色全部取 iOS system color 的浅色/深色对：内容层用 label/secondaryLabel，
 * 容器层用 systemGroupedBackground / secondarySystemGroupedBackground。
 * ========================================================================== */

// ---- 浅色语义色（保留旧常量名，调用点不用改）----
val Primary: Color
    @Composable get() = MaterialTheme.colorScheme.primary
val PrimarySoft: Color
    @Composable get() = MaterialTheme.colorScheme.primaryContainer
val PrimaryDeep = Color(0xFF09090A)
val Green = Color(0xFF387450)
val Amber = Color(0xFFA76522)
val Red = Color(0xFFC34444)
val Text1 = Color(0xFF141415)
val Text2 = Color(0xFF68686D)
val Bg = Color(0xFFF5F5F6)
val CardBg = Color.White
val BorderSubtle = Color(0xFFE4E4E6)
val ChipGray = Color(0xFFEAEAEC)

val PrimaryDark = Color(0xFFF7F7F7)
val RedDark = Color(0xFFFF7474)
val GreenDark = Color(0xFF98BD8E)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF19191B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDEDEF),
    onPrimaryContainer = PrimaryDeep,
    secondary = Green,
    onSecondary = Color.White,
    tertiary = Amber,
    background = Bg,
    onBackground = Text1,
    surface = CardBg,
    onSurface = Text1,
    surfaceVariant = ChipGray,
    onSurfaceVariant = Text2,
    outline = BorderSubtle,
    outlineVariant = BorderSubtle,
    inversePrimary = Color(0xFFF4F4F5),
    inverseSurface = Color(0xFF28282B),
    error = Red,
    onError = Color.White
)

private val DarkScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = Color(0xFF141414),
    primaryContainer = Color(0xFF303033),
    onPrimaryContainer = Color(0xFFEEEEEF),
    secondary = GreenDark,
    onSecondary = Color.Black,
    tertiary = Amber,
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF98989D),
    outline = Color(0xFF38383A),
    outlineVariant = Color(0xFF2C2C2E),
    error = RedDark,
    onError = Color.White
)

/**
 * iOS 字阶（Large / 默认）：
 * Large Title 34、Title1 28、Title2 22、Title3 20、Headline 17 Semibold、
 * Body 17、Callout 16、Subhead 15、Footnote 13、Caption 12/11。
 * tracking 取 typography.md 的 SF Pro 表（17pt −0.43、34pt +0.40、13pt −0.08…）。
 */
@OptIn(ExperimentalTextApi::class)
private fun TextStyle.ios(): TextStyle = copy(
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

private fun ts(size: Int, weight: FontWeight = FontWeight.Normal, line: Int, tracking: Double = 0.0) =
    TextStyle(
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        letterSpacing = tracking.sp
    ).ios()

private val AppTypography = Typography(
    displayLarge = ts(34, FontWeight.Bold, 41, 0.40),      // Large Title
    displayMedium = ts(28, FontWeight.Bold, 34, 0.36),     // Title 1
    displaySmall = ts(22, FontWeight.Bold, 28, 0.35),      // Title 2
    headlineLarge = ts(20, FontWeight.SemiBold, 25, 0.38), // Title 3
    headlineMedium = ts(17, FontWeight.SemiBold, 22, -0.43), // Headline
    headlineSmall = ts(17, FontWeight.SemiBold, 22, -0.43),
    titleLarge = ts(20, FontWeight.SemiBold, 25, 0.38),
    titleMedium = ts(17, FontWeight.SemiBold, 22, -0.43),
    titleSmall = ts(15, FontWeight.SemiBold, 20, -0.23),
    bodyLarge = ts(17, FontWeight.Normal, 22, -0.43),      // Body
    bodyMedium = ts(15, FontWeight.Normal, 20, -0.23),     // Subhead
    bodySmall = ts(13, FontWeight.Normal, 18, -0.08),      // Footnote
    labelLarge = ts(17, FontWeight.SemiBold, 22, -0.43),   // 按钮
    labelMedium = ts(15, FontWeight.Medium, 20, -0.23),
    labelSmall = ts(12, FontWeight.Medium, 16, 0.0)        // Caption
)

/** 连续圆角近似值：iOS 卡片 10–12pt、大卡片 16–20pt */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

/** 外观三态：跟随系统 / 浅色 / 深色，存 SharedPreferences（Snapshot state 驱动重组） */
object ThemeMode {
    const val PREFS = "shanji_theme"
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    private val state = androidx.compose.runtime.mutableStateOf<String?>(null)

    fun get(context: android.content.Context): String {
        state.value?.let { return it }
        val saved = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getString("mode", SYSTEM) ?: SYSTEM
        state.value = saved
        return saved
    }

    fun set(context: android.content.Context, mode: String) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString("mode", mode).apply()
        state.value = mode
    }
}

@Composable
fun ShanJiTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val mode = ThemeMode.get(context)
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        (context as? android.app.Activity)?.window?.let { window ->
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = AppTypography,
            shapes = AppShapes,
        content = content
    )
}
