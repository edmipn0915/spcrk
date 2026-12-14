package com.spcrk.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

data class GlowColors(
    val start: Color,
    val end: Color
)

val LocalGlassTint = staticCompositionLocalOf<Color?> { null }
val LocalGlowColors = staticCompositionLocalOf { GlowColors(DarkGlowStart, DarkGlowEnd) }
val LocalSuccessColor = staticCompositionLocalOf { DarkSuccess }

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    background = Color.Transparent,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    surfaceTint = DarkPrimary,
    inverseSurface = DarkOnBackground,
    inverseOnSurface = DarkBackground,
    inversePrimary = DarkPrimary,
    scrim = Color.Black
)

/**
 * 全 App 主題：**固定深色**（白色/淺色主題已移除）。
 *
 * 保留 `selectedColor`（主色）與 `fontSize`（字體縮放）設定；不再有 light/dark 分支，
 * 也不跟隨系統淺色，避免系統停在淺色模式時整個 App 被洗白。
 */
@Composable
fun VideoDownloaderTheme(
    dynamicColor: Boolean = false,
    selectedColor: Color? = null,
    fontSize: Int = 14,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            dynamicDarkColorScheme(context)
        }
        selectedColor != null -> applyAccentColor(DarkColorScheme, selectedColor, darkTheme = true)
        else -> DarkColorScheme
    }

    val glassTint = DarkSurfaceGlass
    val borderColor = DarkBorder
    val accent = selectedColor ?: DarkPrimary
    val glowColors = GlowColors(accent, DarkGlowEnd)
    val successColor = DarkSuccess

    val typography = scaledTypography(Typography, fontSize / 14f)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            // 状态栏/导航栏设为透明 + edge-to-edge，让页面延伸到状态栏后并上移标题
            val window = (view.context as Activity).window
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            val controller = WindowCompat.getInsetsController(window, view)
            // 固定深色：狀態欄/導覽列圖示一律用淺色
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    CompositionLocalProvider(
        LocalSurfaceGlass provides glassTint,
        LocalBorderColor provides borderColor,
        LocalGlowColors provides glowColors,
        LocalSuccessColor provides successColor
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

/**
 * 將使用者選擇的主色套用到 ColorScheme 的 primary / secondary / tertiary 系列。
 * onPrimary 依主色亮度自動選擇黑/白，確保可讀性。
 */
internal fun applyAccentColor(base: ColorScheme, accent: Color, darkTheme: Boolean): ColorScheme {
    val onAccent = if (accent.luminance() > 0.5f) Color.Black else Color.White
    val container = accent.copy(alpha = if (darkTheme) 0.25f else 0.15f)
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = container,
        onPrimaryContainer = accent.copy(alpha = if (darkTheme) 0.9f else 0.8f),
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = container,
        onSecondaryContainer = accent.copy(alpha = if (darkTheme) 0.9f else 0.8f),
        tertiary = accent,
        onTertiary = onAccent,
        surfaceTint = accent
    )
}

/**
 * 按比例縮放整個 Typography 的字體大小（字體大小設置）。
 * scale == 1f 時直接回傳原物件，避免無意義的重新建構。
 */
internal fun scaledTypography(base: Typography, scale: Float): Typography {
    if (scale == 1f) return base
    fun scaled(style: TextStyle) = style.copy(fontSize = (style.fontSize.value * scale).sp)
    return base.copy(
        displayLarge = scaled(base.displayLarge),
        displayMedium = scaled(base.displayMedium),
        displaySmall = scaled(base.displaySmall),
        headlineLarge = scaled(base.headlineLarge),
        headlineMedium = scaled(base.headlineMedium),
        headlineSmall = scaled(base.headlineSmall),
        titleLarge = scaled(base.titleLarge),
        titleMedium = scaled(base.titleMedium),
        titleSmall = scaled(base.titleSmall),
        bodyLarge = scaled(base.bodyLarge),
        bodyMedium = scaled(base.bodyMedium),
        bodySmall = scaled(base.bodySmall),
        labelLarge = scaled(base.labelLarge),
        labelMedium = scaled(base.labelMedium),
        labelSmall = scaled(base.labelSmall)
    )
}
