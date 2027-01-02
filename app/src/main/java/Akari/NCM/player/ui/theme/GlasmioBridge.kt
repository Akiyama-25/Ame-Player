package Akari.NCM.player.ui.theme

import Akari.NCM.player.data.ContrastLevel
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.neoruaa.glasmio.core.DefaultGlassDiffusion
import io.github.neoruaa.glasmio.core.GlasmioShapes
import io.github.neoruaa.glasmio.core.GlasmioTheme
import io.github.neoruaa.glasmio.core.GlassAppearance
import io.github.neoruaa.glasmio.core.GlassColors
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 标记当前组合树是否处于 Glasmio 液态玻璃模式（已开启设置且系统版本 >= Android 12 / API 31）。
 */
val LocalGlasmioEnabled = staticCompositionLocalOf { false }

/**
 * Glasmio 渲染框架需要 Android 12 (API 31) 及以上版本（API 31–32 使用标准模糊，API 33+ 使用 AGSL 折射）。
 */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
fun supportsGlasmioPlatform(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * 确保 [foreground] 在 [backgrounds] 中的所有表面上均满足至少 [minRatio] 的 WCAG 对比度。
 */
fun ensureContrastAcross(
    foreground: Color,
    backgrounds: List<Color>,
    minRatio: Float = 4.5f,
    preferChroma: Boolean = true
): Color {
    if (backgrounds.isEmpty()) return foreground
    if (backgrounds.all { contrastRatio(foreground, it) >= minRatio }) {
        return foreground
    }

    val avgLum = backgrounds.map { it.luminance() }.average().toFloat()
    val worstBg = if (avgLum <= 0.42f) {
        backgrounds.maxBy { it.luminance() }
    } else {
        backgrounds.minBy { it.luminance() }
    }

    val adjusted = ensureContrast(
        foreground = foreground,
        background = worstBg,
        minRatio = minRatio,
        preferChroma = preferChroma
    )
    if (backgrounds.all { contrastRatio(adjusted, it) >= minRatio }) {
        return adjusted
    }

    val candidates = listOf(adjusted, Color.White, Color.Black)
    return candidates.maxBy { candidate ->
        backgrounds.minOf { bg -> contrastRatio(candidate, bg) }
    }
}

/**
 * 根据应用现有强调色计算用于 GlasmioSwitch 开启轨道的强调色：
 * - 沿用现有取色（壁纸动态取色 / 自定义强调色 / 歌曲封面取色）的色相与彩度；
 * - 同时确保白色滑块在轨道上清晰可见，且轨道相对卡片/页面背景具有明确辨识度。
 */
fun resolveGlasmioSwitchOnTint(
    accentColor: Color,
    isDark: Boolean,
    background: Color
): Color {
    val hsl = colorToHsl(accentColor)
    val isAchromatic = hsl.s < 6f
    val targetSat = if (isAchromatic) 0f else hsl.s.coerceIn(48f, 92f)
    val preferredL = if (isAchromatic) 44f else hsl.l.coerceIn(28f, 56f)

    var bestSatisfying: Color? = null
    var bestSatisfyingDist = Float.MAX_VALUE

    var fallbackColor = hslToColor(hsl.h, targetSat, preferredL)
    var fallbackMinRatio = -1f

    val minThumbContrast = 2.8f
    val minBgContrast = 2.4f

    var l = 20f
    while (l <= 66f) {
        val candidate = hslToColor(hsl.h, targetSat, l)
        val thumbRatio = contrastRatio(Color.White, candidate)
        val bgRatio = contrastRatio(candidate, background)
        val worst = min(thumbRatio, bgRatio)
        if (worst > fallbackMinRatio) {
            fallbackMinRatio = worst
            fallbackColor = candidate
        }
        if (thumbRatio >= minThumbContrast && bgRatio >= minBgContrast) {
            val dist = abs(l - preferredL)
            if (dist < bestSatisfyingDist) {
                bestSatisfyingDist = dist
                bestSatisfying = candidate
            }
        }
        l += 2f
    }

    return bestSatisfying ?: fallbackColor
}

/**
 * 根据现有强调色解析 Glasmio Prominent 玻璃容器色，确保按钮相对背景可见且内部高对比前景可读。
 */
private fun resolveGlasmioProminentContainer(
    accentColor: Color,
    darkTheme: Boolean,
    background: Color,
    contrastLevel: ContrastLevel
): Color {
    val minBgRatio = max(contrastLevel.minControlContrast, 3.0f)
    val minFgRatio = max(contrastLevel.minTextContrast, 4.5f)
    val hsl = colorToHsl(accentColor)
    val isAchromatic = isNearlyAchromatic(hsl)
    val sat = if (isAchromatic) 0f else hsl.s.coerceIn(45f, 92f)

    val initialL = if (darkTheme) {
        (56f + contrastLevel.levelValue * 8f).coerceIn(48f, 68f)
    } else {
        (40f - contrastLevel.levelValue * 8f).coerceIn(28f, 46f)
    }

    var bestSatisfying: Color? = null
    var bestSatisfyingDist = Float.MAX_VALUE
    var bestFallback = hslToColor(hsl.h, sat, initialL)
    var bestFallbackScore = -1f

    var l = 14f
    while (l <= 88f) {
        val candidate = hslToColor(hsl.h, sat, l)
        val bgRatio = contrastRatio(candidate, background)
        val fgRatio = max(contrastRatio(Color.White, candidate), contrastRatio(Color.Black, candidate))
        val score = min(bgRatio / minBgRatio, fgRatio / minFgRatio)
        if (score > bestFallbackScore) {
            bestFallbackScore = score
            bestFallback = candidate
        }
        if (bgRatio >= minBgRatio && fgRatio >= minFgRatio) {
            val dist = abs(l - initialL)
            if (dist < bestSatisfyingDist) {
                bestSatisfyingDist = dist
                bestSatisfying = candidate
            }
        }
        l += 2f
    }

    return bestSatisfying ?: ensureContrast(
        foreground = bestFallback,
        background = background,
        minRatio = minBgRatio,
        preferChroma = !isAchromatic
    )
}

private fun isNearlyAchromatic(hsl: HslColor): Boolean = hsl.s < 6f

/**
 * 按当前对比度级别映射 Glasmio 材质扩散度（越高越雾面清晰，增强文字可读性）。
 */
fun buildAmeGlassAppearance(contrastLevel: ContrastLevel): GlassAppearance = GlassAppearance(
    liquidGlassEnabled = true,
    reduceTransparency = false,
    adaptiveColorScheme = false,
    glassDiffusion = when (contrastLevel) {
        ContrastLevel.STANDARD -> DefaultGlassDiffusion
        ContrastLevel.MEDIUM -> 0.68f
        ContrastLevel.HIGH -> 0.85f
    }
)

/**
 * 基于 Ame-Player 现有 Material 3 Expressive 配色方案（壁纸动态取色 / 自定义强调色 / 色彩变体 / 对比度级别）
 * 构建严格校验 WCAG 可见度与对比度的 [GlassColors]。
 */
fun buildAmeGlassColors(
    colorScheme: ColorScheme,
    darkTheme: Boolean,
    contrastLevel: ContrastLevel
): GlassColors {
    val cLevel = contrastLevel.levelValue
    val groupedBg = colorScheme.background
    val elevatedBg = colorScheme.surfaceContainerLow

    val containerAlpha = if (darkTheme) {
        (0.58f + cLevel * 0.16f).coerceIn(0.58f, 0.78f)
    } else {
        (0.72f + cLevel * 0.14f).coerceIn(0.72f, 0.88f)
    }
    val containerBase = if (darkTheme) {
        colorScheme.surfaceContainerHigh
    } else {
        colorScheme.surfaceContainerLowest
    }
    val container = containerBase.copy(alpha = containerAlpha)
    val effectiveGlassSurface = blend(containerBase, groupedBg, 1f - containerAlpha)
    val surfaces = listOf(groupedBg, elevatedBg, effectiveGlassSurface)

    val minTextRatio = max(contrastLevel.minTextContrast, 4.5f)
    val safeAccent = ensureContrastAcross(
        foreground = colorScheme.primary,
        backgrounds = surfaces,
        minRatio = minTextRatio,
        preferChroma = true
    )
    val safeContent = ensureContrastAcross(
        foreground = colorScheme.onSurface,
        backgrounds = surfaces,
        minRatio = max(minTextRatio, 7.0f),
        preferChroma = false
    )
    val safeSecondary = ensureContrastAcross(
        foreground = colorScheme.onSurfaceVariant,
        backgrounds = surfaces,
        minRatio = max(contrastLevel.minControlContrast, 4.5f),
        preferChroma = false
    )
    val prominentContainer = resolveGlasmioProminentContainer(
        accentColor = colorScheme.primary,
        darkTheme = darkTheme,
        background = groupedBg,
        contrastLevel = contrastLevel
    )
    val subtleStroke = if (darkTheme) {
        Color.White.copy(alpha = (0.22f + cLevel * 0.14f).coerceIn(0.22f, 0.38f))
    } else if (groupedBg.luminance() > 0.85f) {
        colorScheme.outlineVariant.copy(alpha = (0.52f + cLevel * 0.22f).coerceIn(0.52f, 0.78f))
    } else {
        Color.White.copy(alpha = 0.74f)
    }
    val separator = colorScheme.outlineVariant.copy(alpha = (0.45f + cLevel * 0.25f).coerceIn(0.45f, 0.75f))
    val tertiaryContent = safeContent.copy(alpha = if (darkTheme) 0.48f else 0.44f)
    val destructive = ensureContrastAcross(
        foreground = colorScheme.error,
        backgrounds = surfaces,
        minRatio = 4.5f,
        preferChroma = true
    )

    return GlassColors(
        isDark = darkTheme,
        accent = safeAccent,
        content = safeContent,
        secondaryContent = safeSecondary,
        container = container,
        prominentContainer = prominentContainer,
        subtleStroke = subtleStroke,
        groupedBackground = groupedBg,
        elevatedBackground = elevatedBg,
        separator = separator,
        tertiaryContent = tertiaryContent,
        destructive = destructive
    )
}

/**
 * 基于播放页专辑封面取色结果 [PlayerExpressivePalette] 构建高对比度的 [GlassColors]。
 */
fun buildPlayerGlassColors(
    palette: PlayerExpressivePalette,
    contrastLevel: ContrastLevel
): GlassColors {
    val isDark = !palette.isLightBackground
    val cLevel = contrastLevel.levelValue
    val containerAlpha = if (isDark) {
        (0.56f + cLevel * 0.16f).coerceIn(0.56f, 0.76f)
    } else {
        (0.70f + cLevel * 0.14f).coerceIn(0.70f, 0.86f)
    }
    val containerBase = if (isDark) {
        blend(palette.cardSurfaceColor, Color(0xFF1A1A22), 0.35f)
    } else {
        blend(palette.cardSurfaceColor, Color.White, 0.55f)
    }
    val container = containerBase.copy(alpha = containerAlpha)
    val effectiveGlassSurface = blend(containerBase, palette.effectiveBackgroundColor, 1f - containerAlpha)
    val surfaces = listOf(palette.effectiveBackgroundColor, palette.cardSurfaceColor, effectiveGlassSurface)

    val minTextRatio = max(contrastLevel.minTextContrast, 4.5f)
    val safeAccent = ensureContrastAcross(
        foreground = palette.playedLyricColor,
        backgrounds = surfaces,
        minRatio = minTextRatio,
        preferChroma = true
    )
    val safeContent = ensureContrastAcross(
        foreground = palette.primaryTextColor,
        backgrounds = surfaces,
        minRatio = max(minTextRatio, 7.0f),
        preferChroma = false
    )
    val safeSecondary = ensureContrastAcross(
        foreground = palette.secondaryTextColor,
        backgrounds = surfaces,
        minRatio = max(contrastLevel.minControlContrast, 4.5f),
        preferChroma = false
    )
    val subtleStroke = if (isDark) {
        Color.White.copy(alpha = (0.24f + cLevel * 0.14f).coerceIn(0.24f, 0.40f))
    } else {
        palette.cardOutlineColor.copy(alpha = (0.55f + cLevel * 0.22f).coerceIn(0.55f, 0.80f))
    }
    val destructive = ensureContrastAcross(
        foreground = if (isDark) Color(0xFFFF6961) else Color(0xFFD32F2F),
        backgrounds = surfaces,
        minRatio = 4.5f,
        preferChroma = true
    )

    return GlassColors(
        isDark = isDark,
        accent = safeAccent,
        content = safeContent,
        secondaryContent = safeSecondary,
        container = container,
        prominentContainer = palette.primaryButtonContainer,
        subtleStroke = subtleStroke,
        groupedBackground = palette.effectiveBackgroundColor,
        elevatedBackground = palette.cardSurfaceColor,
        separator = palette.cardOutlineColor.copy(alpha = 0.55f),
        tertiaryContent = safeContent.copy(alpha = if (isDark) 0.50f else 0.46f),
        destructive = destructive
    )
}

/**
 * 隔离在 API 31+ 调用路径中的 Glasmio 主题宿主，保留 Material 3 Expressive 动效并提供默认背景采样层。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun AmeGlasmioThemeHost(
    darkTheme: Boolean,
    colorScheme: ColorScheme,
    typography: Typography,
    contrastLevel: ContrastLevel,
    systemBarController: SystemBarAppearanceController,
    content: @Composable () -> Unit
) {
    val glassColors = remember(colorScheme, darkTheme, contrastLevel) {
        buildAmeGlassColors(
            colorScheme = colorScheme,
            darkTheme = darkTheme,
            contrastLevel = contrastLevel
        )
    }
    val glassAppearance = remember(contrastLevel) {
        buildAmeGlassAppearance(contrastLevel)
    }
    val glasmioShapes = remember { GlasmioShapes() }
    val materialShapes = remember(glasmioShapes) { glasmioShapes.materialShapes() }

    GlasmioTheme(
        isDark = darkTheme,
        colorScheme = colorScheme,
        typography = typography,
        colors = glassColors,
        appearance = glassAppearance,
        shapes = glasmioShapes
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = materialShapes,
            typography = typography
        ) {
            CompositionLocalProvider(
                LocalGlasmioEnabled provides true,
                LocalContentColor provides glassColors.content,
                LocalSystemBarAppearanceController provides systemBarController
            ) {
                GlasmioBackdropHost(
                    sampledColor = colorScheme.background,
                    modifier = Modifier.fillMaxSize()
                ) {
                    content()
                }
            }
        }
    }
}
