package Akari.NCM.player.ui.component

import Akari.NCM.player.data.ContrastLevel
import Akari.NCM.player.ui.theme.LocalGlasmioEnabled
import Akari.NCM.player.ui.theme.PlayerExpressivePalette
import Akari.NCM.player.ui.theme.buildPlayerGlassColors
import Akari.NCM.player.ui.theme.ensureContrast
import Akari.NCM.player.ui.theme.resolveGlasmioSwitchOnTint
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.capsule.ContinuousRoundedRectangle
import com.kyant.shapes.Capsule
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.glass.GlasmioToolbarActionGroup
import io.github.neoruaa.glasmio.glass.GlasmioToolbarActionStyle
import io.github.neoruaa.glasmio.glass.GlassEmphasis
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.ui.CompactBottomControlSize
import io.github.neoruaa.glasmio.ui.GlasmioCard
import io.github.neoruaa.glasmio.ui.GlasmioIconButton
import io.github.neoruaa.glasmio.ui.GlasmioNavigationBar
import io.github.neoruaa.glasmio.ui.GlasmioNavigationBarStyle
import io.github.neoruaa.glasmio.ui.GlasmioNavigationIcon
import io.github.neoruaa.glasmio.ui.GlasmioSlider
import io.github.neoruaa.glasmio.ui.GlasmioSliderTrackConfiguration
import io.github.neoruaa.glasmio.ui.GlasmioSwitch
import io.github.neoruaa.glasmio.ui.GlasmioTabItem

/**
 * 统一自适应开关：
 * - 开启 Glasmio（API 31+）时渲染 [GlasmioSwitch]，开启轨道色沿用当前取色逻辑并保证白色滑块与背景对比度；
 * - 未开启时保持 Material 3 [Switch]。
 */
@Composable
fun AmeSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColorOverride: Color? = null,
    backgroundForContrast: Color? = null,
    colors: SwitchColors? = null
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioSwitchImpl(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            accentColorOverride = accentColorOverride,
            backgroundForContrast = backgroundForContrast
        )
    } else {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            colors = colors ?: SwitchDefaults.colors()
        )
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioSwitchImpl(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
    accentColorOverride: Color?,
    backgroundForContrast: Color?
) {
    val glassColors = LocalGlassColors.current
    val resolvedAccent = accentColorOverride ?: glassColors.accent
    val resolvedBg = backgroundForContrast ?: glassColors.elevatedBackground
    val safeOnTint = remember(resolvedAccent, glassColors.isDark, resolvedBg) {
        resolveGlasmioSwitchOnTint(
            accentColor = resolvedAccent,
            isDark = glassColors.isDark,
            background = resolvedBg
        )
    }
    GlasmioSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange ?: {},
        modifier = modifier,
        enabled = enabled && onCheckedChange != null,
        onTintColor = safeOnTint
    )
}

/**
 * 统一自适应滑块：
 * - 开启 Glasmio（API 31+）时渲染 [GlasmioSlider]，轨道色沿用当前强调色并支持弹性透镜交互；
 * - 未开启时保持 Material 3 [Slider]。
 */
@Composable
fun AmeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    activeTrackColor: Color? = null,
    inactiveTrackColor: Color? = null,
    useParentBackdrop: Boolean = false,
    colors: SliderColors? = null
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioSliderImpl(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            activeTrackColor = activeTrackColor,
            inactiveTrackColor = inactiveTrackColor,
            useParentBackdrop = useParentBackdrop
        )
    } else {
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            colors = colors ?: SliderDefaults.colors()
        )
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioSliderImpl(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    activeTrackColor: Color?,
    inactiveTrackColor: Color?,
    useParentBackdrop: Boolean
) {
    val glassColors = LocalGlassColors.current
    val safeStart = if (valueRange.start.isFinite()) valueRange.start else 0f
    val safeEnd = if (valueRange.endInclusive.isFinite() && valueRange.endInclusive > safeStart) {
        valueRange.endInclusive
    } else {
        safeStart + 1f
    }
    val safeRange = safeStart..safeEnd
    val safeValue = (if (value.isFinite()) value else safeStart).coerceIn(safeStart, safeEnd)
    val trackConfig = remember(steps) {
        if (steps in 1..10) {
            GlasmioSliderTrackConfiguration(
                numberOfTicks = steps + 2,
                allowsTickValuesOnly = true
            )
        } else {
            null
        }
    }
    val snappedOnValueChange: (Float) -> Unit = { raw ->
        val clamped = raw.coerceIn(safeStart, safeEnd)
        val emitted = if (steps > 10) {
            val intervals = steps + 1
            val stepIndex = kotlin.math.round(((clamped - safeStart) / (safeEnd - safeStart)) * intervals)
                .toInt()
                .coerceIn(0, intervals)
            safeStart + (safeEnd - safeStart) * (stepIndex.toFloat() / intervals.toFloat())
        } else {
            clamped
        }
        onValueChange(emitted)
    }
    val resolvedActive = activeTrackColor ?: glassColors.accent
    val resolvedInactive = inactiveTrackColor ?: Color.Unspecified

    if (useParentBackdrop) {
        GlasmioSlider(
            value = safeValue,
            onValueChange = snappedOnValueChange,
            modifier = modifier,
            valueRange = safeRange,
            enabled = enabled,
            backdrop = LocalGlassBackdrop.current,
            trackConfiguration = trackConfig,
            minimumTrackTintColor = resolvedActive,
            maximumTrackTintColor = resolvedInactive,
            onValueChangeFinished = onValueChangeFinished
        )
    } else {
        GlasmioSlider(
            value = safeValue,
            onValueChange = snappedOnValueChange,
            modifier = modifier,
            valueRange = safeRange,
            enabled = enabled,
            trackConfiguration = trackConfig,
            minimumTrackTintColor = resolvedActive,
            maximumTrackTintColor = resolvedInactive,
            onValueChangeFinished = onValueChangeFinished
        )
    }
}

/**
 * 统一自适应卡片容器：
 * - 开启 Glasmio（API 31+）时使用 [GlasmioCard]，提供连续曲率圆角并为内部开关/滑块注册控制透镜背景；
 * - 未开启时使用标准 Material 3 [Surface]。
 */
@Composable
fun AmeAdaptiveGroupCard(
    modifier: Modifier = Modifier,
    materialShape: Shape = RoundedCornerShape(22.dp),
    materialColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioCardImpl(
            modifier = modifier,
            content = content
        )
    } else {
        Surface(
            shape = materialShape,
            color = materialColor,
            tonalElevation = 1.dp,
            modifier = modifier
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content
            )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioCardImpl(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    GlasmioCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

/**
 * 分层背景采样宿主：
 * - 开启 Glasmio（API 31+）时通过 [GlasmioBackdropHost] 隔离被采样滚动内容与悬浮玻璃浮层；
 * - 未开启时退化为普通 [Box]。
 */
@Composable
fun AmeGlasmioBackdropContainer(
    modifier: Modifier = Modifier,
    sampledContent: @Composable BoxScope.() -> Unit,
    overlayContent: @Composable BoxScope.() -> Unit
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioBackdropContainerImpl(
            modifier = modifier,
            sampledContent = sampledContent,
            overlayContent = overlayContent
        )
    } else {
        Box(modifier = modifier) {
            sampledContent()
            overlayContent()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioBackdropContainerImpl(
    modifier: Modifier,
    sampledContent: @Composable BoxScope.() -> Unit,
    overlayContent: @Composable BoxScope.() -> Unit
) {
    val parentBackdrop = LocalGlassBackdrop.current
    GlasmioBackdropHost(
        modifier = modifier,
        sampledContent = {
            CompositionLocalProvider(LocalGlassBackdrop provides parentBackdrop) {
                sampledContent()
            }
        },
        overlayContent = { overlayContent() }
    )
}

/**
 * 弹窗 / 底部面板独立窗口的背景采样宿主，确保独立 Window 内的 Glasmio 控件正常采样而不发生跨窗异常。
 */
@Composable
fun AmeGlasmioDialogBackdrop(
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioDialogBackdropImpl(
            backgroundColor = backgroundColor,
            modifier = modifier,
            content = content
        )
    } else {
        Box(modifier = modifier, content = content)
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioDialogBackdropImpl(
    backgroundColor: Color,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    GlasmioBackdropHost(
        sampledColor = backgroundColor,
        modifier = modifier,
        overlayContent = { content() }
    )
}

/**
 * 播放页专属 Glasmio 背景采样宿主：
 * 将模糊专辑封面/动态视频/纯色背景放入 sampledContent，在 overlayContent 中注入基于封面取色
 * 且经过 WCAG 对比度校验的 [LocalGlassColors]。
 */
@Composable
fun AmeGlasmioPlayerBackdrop(
    palette: PlayerExpressivePalette,
    contrastLevel: ContrastLevel,
    modifier: Modifier = Modifier,
    backgroundContent: @Composable BoxScope.() -> Unit,
    foregroundContent: @Composable BoxScope.() -> Unit
) {
    if (LocalGlasmioEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AmeGlasmioPlayerBackdropImpl(
            palette = palette,
            contrastLevel = contrastLevel,
            modifier = modifier,
            backgroundContent = backgroundContent,
            foregroundContent = foregroundContent
        )
    } else {
        Box(modifier = modifier) {
            backgroundContent()
            foregroundContent()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun AmeGlasmioPlayerBackdropImpl(
    palette: PlayerExpressivePalette,
    contrastLevel: ContrastLevel,
    modifier: Modifier,
    backgroundContent: @Composable BoxScope.() -> Unit,
    foregroundContent: @Composable BoxScope.() -> Unit
) {
    val parentBackdrop = LocalGlassBackdrop.current
    val playerGlassColors = remember(palette, contrastLevel) {
        buildPlayerGlassColors(palette = palette, contrastLevel = contrastLevel)
    }
    GlasmioBackdropHost(
        modifier = modifier,
        sampledContent = {
            CompositionLocalProvider(LocalGlassBackdrop provides parentBackdrop) {
                backgroundContent()
            }
        },
        overlayContent = {
            CompositionLocalProvider(
                LocalGlassColors provides playerGlassColors,
                LocalContentColor provides playerGlassColors.content
            ) {
                foregroundContent()
            }
        }
    )
}

/**
 * Glasmio 顶部工具栏按钮组（用于首页顶栏 / 设置顶栏）。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioToolbarGroup(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    GlasmioToolbarActionGroup(
        modifier = modifier,
        style = GlasmioToolbarActionStyle.Merged,
        content = content
    )
}

/**
 * Glasmio 圆形玻璃图标按钮。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    selected: Boolean = false,
    tintOverride: Color? = null
) {
    val glassColors = LocalGlassColors.current
    val resolvedTint = tintOverride ?: if (selected) glassColors.accent else glassColors.content
    GlasmioIconButton(
        onClick = onClick,
        modifier = modifier,
        size = size,
        emphasis = GlassEmphasis.Regular
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Glasmio 悬浮底栏（竖屏紧凑形态），沿用当前强调色与高对比度前景色，并保留无障碍描述与点击切换。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioBottomNavigationBar(
    hasApi: Boolean,
    selectedTab: Int,
    onSelectHome: () -> Unit,
    onReselectHome: () -> Unit,
    onSelectPlaylists: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items = remember(hasApi) {
        buildList {
            if (hasApi) {
                add(
                    GlasmioTabItem(
                        key = 0,
                        label = "首页",
                        symbol = SfSymbol.House,
                        contentDescription = "用户首页"
                    )
                )
            }
            add(
                GlasmioTabItem(
                    key = 1,
                    label = "我的",
                    symbol = SfSymbol.PersonFilled,
                    contentDescription = "我的"
                )
            )
        }
    }
    val iconOverrides: Map<Int, GlasmioNavigationIcon> = remember {
        mapOf(
            0 to { iconMod, iconSize, tint ->
                Icon(
                    imageVector = Icons.Rounded.Home,
                    contentDescription = null,
                    tint = tint,
                    modifier = iconMod.size(iconSize.coerceAtMost(24.dp))
                )
            },
            1 to { iconMod, iconSize, tint ->
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = tint,
                    modifier = iconMod.size(iconSize.coerceAtMost(24.dp))
                )
            }
        )
    }
    val compactProgress = remember { mutableFloatStateOf(0f) }
    val barWidth = if (items.size <= 1) 132.dp else 224.dp

    GlasmioNavigationBar(
        items = items,
        selectedKey = if (hasApi) selectedTab else 1,
        onSelected = { key ->
            if (key == 0) onSelectHome() else onSelectPlaylists()
        },
        onReselect = { key ->
            if (key == 0) onReselectHome()
        },
        onExpand = {},
        compactProgress = compactProgress,
        compactSize = CompactBottomControlSize,
        modifier = modifier
            .width(barWidth)
            .testTag("main_bottom_nav_bar"),
        backdrop = LocalGlassBackdrop.current,
        style = GlasmioNavigationBarStyle.Portrait,
        iconOverrides = iconOverrides
    )
}

/**
 * Glasmio 侧边导航胶囊（平板/横屏形态），保持与 NavigationRail 一致的左侧竖排位置与语义标签。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioNavRail(
    hasApi: Boolean,
    selectedTab: Int,
    onSelectHome: () -> Unit,
    onSelectPlaylists: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glassColors = LocalGlassColors.current
    Column(
        modifier = modifier
            .padding(start = 12.dp, top = 16.dp, bottom = 16.dp)
            .testTag("main_nav_rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassSurface(
            shape = ContinuousRoundedRectangle(28.dp),
            backdrop = LocalGlassBackdrop.current,
            emphasis = GlassEmphasis.Regular
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (hasApi) {
                    GlasmioIconButton(
                        onClick = onSelectHome,
                        emphasis = if (selectedTab == 0) GlassEmphasis.Prominent else GlassEmphasis.Regular,
                        size = 46.dp,
                        modifier = Modifier.testTag("nav_tab_home")
                    ) {
                        val tint = if (selectedTab == 0) {
                            ensureContrast(LocalContentColor.current, glassColors.prominentContainer, 4.5f, preferChroma = false)
                        } else {
                            glassColors.content
                        }
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = "用户首页",
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                GlasmioIconButton(
                    onClick = onSelectPlaylists,
                    emphasis = if (selectedTab == 1) GlassEmphasis.Prominent else GlassEmphasis.Regular,
                    size = 46.dp,
                    modifier = Modifier.testTag("nav_tab_playlists")
                ) {
                    val tint = if (selectedTab == 1) {
                        ensureContrast(LocalContentColor.current, glassColors.prominentContainer, 4.5f, preferChroma = false)
                    } else {
                        glassColors.content
                    }
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = "我的",
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * 播放页可复用 Glasmio 玻璃按钮表面（用于播放/暂停、上一曲/下一曲、底部操作栏胶囊等）。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioControlSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = Capsule(),
    prominent: Boolean = false,
    tintColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier,
        backdrop = LocalGlassBackdrop.current,
        shape = shape,
        emphasis = if (prominent) GlassEmphasis.Prominent else GlassEmphasis.Regular,
        navigationSurfaceColor = tintColor,
        onClick = onClick,
        content = content
    )
}

/**
 * 胶囊形液态玻璃装饰壳（用于悬浮迷你播放条或底部工具条等）。
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
fun AmeGlasmioCapsuleContainer(
    modifier: Modifier = Modifier,
    tintColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier,
        backdrop = LocalGlassBackdrop.current,
        shape = Capsule(),
        emphasis = GlassEmphasis.Regular,
        navigationSurfaceColor = tintColor,
        content = content
    )
}
