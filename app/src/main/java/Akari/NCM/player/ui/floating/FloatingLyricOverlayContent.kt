package Akari.NCM.player.ui.floating

import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.data.CustomFontManager
import Akari.NCM.player.data.FloatingLyricAlignment
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.ui.component.StrokedWordByWordLyricView
import Akari.NCM.player.ui.component.rememberSmoothPosition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * 收起态三层自适应排版可见性计算结果（纯数据，便于单元测试验证）。
 */
data class CompactLyricLayerVisibility(
    val showRomajiLayer: Boolean,
    val showMainLayer: Boolean,
    val showTranslationLayer: Boolean
)

/**
 * 根据悬浮窗当前高度（dp）、用户开关与当前唱句是否含罗马音/翻译，计算收起态三层排版降级策略：
 * - 单行高度（< 68dp）：仅展示主歌词
 * - 两行高度（68dp..104dp）：主歌词 + 翻译（无翻译时退化展示罗马音）
 * - 三行及以上（>= 105dp）：完整呈现 发音（罗马音）+ 主歌词 + 翻译
 */
fun resolveCompactVisibleLayers(
    compactHeightDp: Float,
    showRomajiPref: Boolean,
    showTranslationPref: Boolean,
    hasRomaji: Boolean,
    hasTranslation: Boolean
): CompactLyricLayerVisibility {
    val canRomaji = showRomajiPref && hasRomaji
    val canTrans = showTranslationPref && hasTranslation
    return when {
        compactHeightDp < 68f -> CompactLyricLayerVisibility(
            showRomajiLayer = false,
            showMainLayer = true,
            showTranslationLayer = false
        )
        compactHeightDp < 105f -> CompactLyricLayerVisibility(
            showRomajiLayer = !canTrans && canRomaji,
            showMainLayer = true,
            showTranslationLayer = canTrans
        )
        else -> CompactLyricLayerVisibility(
            showRomajiLayer = canRomaji,
            showMainLayer = true,
            showTranslationLayer = canTrans
        )
    }
}

@Composable
fun FloatingLyricOverlayContent(
    currentMedia: PlayableMedia?,
    currentLine: LyricLine?,
    allLines: List<LyricLine>,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onDragWindowBy: (dx: Float, dy: Float) -> Unit,
    onResizeCompactBy: (dwDp: Float, dhDp: Float) -> Unit,
    onToggleExpanded: () -> Unit,
    onLockOverlay: () -> Unit,
    onCloseOverlay: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit
) {
    val locked by ThemePrefs.floatingLyricLockedFlow.collectAsState()
    val expanded by ThemePrefs.floatingLyricExpandedFlow.collectAsState()
    val fontSizeSp by ThemePrefs.floatingLyricFontSizeSpFlow.collectAsState()
    val fontWeightInt by ThemePrefs.floatingLyricFontWeightFlow.collectAsState()
    val strokeEnabled by ThemePrefs.floatingLyricStrokeEnabledFlow.collectAsState()
    val strokeWidthDp by ThemePrefs.floatingLyricStrokeWidthDpFlow.collectAsState()
    val bgAlpha by ThemePrefs.floatingLyricBgAlphaFlow.collectAsState()
    val textAlignment by ThemePrefs.floatingLyricTextAlignmentFlow.collectAsState()
    val showTranslation by ThemePrefs.floatingLyricShowTranslationFlow.collectAsState()
    val showRomaji by ThemePrefs.floatingLyricShowRomajiFlow.collectAsState()
    val customActiveColorLong by ThemePrefs.floatingLyricCustomActiveColorFlow.collectAsState()
    val customInactiveColorLong by ThemePrefs.floatingLyricCustomInactiveColorFlow.collectAsState()
    val customStrokeColorLong by ThemePrefs.floatingLyricCustomStrokeColorFlow.collectAsState()
    val compactWidthDp by ThemePrefs.floatingLyricCompactWidthDpFlow.collectAsState()
    val compactHeightDp by ThemePrefs.floatingLyricCompactHeightDpFlow.collectAsState()
    val expandedHeightDp by ThemePrefs.floatingLyricExpandedHeightDpFlow.collectAsState()
    val customFontFamily by CustomFontManager.currentFontFamilyFlow.collectAsState()

    val smoothPos by rememberSmoothPosition(
        positionMs = positionMs,
        isPlaying = isPlaying,
        durationMs = durationMs,
        enabled = isPlaying && currentLine != null
    )

    val activeColor = Color(customActiveColorLong)
    val inactiveColor = Color(customInactiveColorLong)
    val strokeColor = Color(customStrokeColorLong)
    val fontWeight = FontWeight(fontWeightInt.coerceIn(400, 900))
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { strokeWidthDp.dp.toPx() }

    val horizontalAlignment = when (textAlignment) {
        FloatingLyricAlignment.START -> Alignment.Start
        FloatingLyricAlignment.CENTER -> Alignment.CenterHorizontally
        FloatingLyricAlignment.END -> Alignment.End
    }
    val textAlign = when (textAlignment) {
        FloatingLyricAlignment.START -> TextAlign.Start
        FloatingLyricAlignment.CENTER -> TextAlign.Center
        FloatingLyricAlignment.END -> TextAlign.End
    }

    var showMiniToolbar by remember { mutableStateOf(false) }
    var toolbarInteractionTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(showMiniToolbar, toolbarInteractionTick, locked) {
        if (locked) {
            showMiniToolbar = false
            return@LaunchedEffect
        }
        if (showMiniToolbar) {
            delay(3000L)
            showMiniToolbar = false
        }
    }

    if (expanded && !locked) {
        ExpandedFloatingLyricCard(
            widthDp = compactWidthDp.coerceAtLeast(300f),
            heightDp = expandedHeightDp,
            currentMedia = currentMedia,
            currentLine = currentLine,
            allLines = allLines,
            isPlaying = isPlaying,
            positionMs = smoothPos,
            durationMs = durationMs,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
            fontSizeSp = fontSizeSp,
            fontWeight = fontWeight,
            fontFamily = customFontFamily,
            showTranslation = showTranslation,
            showRomaji = showRomaji,
            onDragWindowBy = onDragWindowBy,
            onCollapse = onToggleExpanded,
            onLock = onLockOverlay,
            onClose = onCloseOverlay,
            onTogglePlayPause = onTogglePlayPause,
            onSkipPrevious = onSkipPrevious,
            onSkipNext = onSkipNext,
            onSeekTo = onSeekTo
        )
    } else {
        CompactFloatingLyricView(
            widthDp = compactWidthDp,
            heightDp = compactHeightDp,
            currentMedia = currentMedia,
            currentLine = currentLine,
            smoothPosProvider = { smoothPos },
            locked = locked,
            showMiniToolbar = showMiniToolbar,
            fontSizeSp = fontSizeSp,
            fontWeight = fontWeight,
            fontFamily = customFontFamily,
            strokeEnabled = strokeEnabled,
            strokeColor = strokeColor,
            strokeWidthPx = strokeWidthPx,
            bgAlpha = bgAlpha,
            activeColor = activeColor,
            inactiveColor = inactiveColor,
            horizontalAlignment = horizontalAlignment,
            textAlign = textAlign,
            showTranslation = showTranslation,
            showRomaji = showRomaji,
            onTapBody = {
                if (!locked) {
                    showMiniToolbar = !showMiniToolbar
                    toolbarInteractionTick++
                }
            },
            onToolbarTouch = { toolbarInteractionTick++ },
            onDragWindowBy = onDragWindowBy,
            onResizeBy = onResizeCompactBy,
            onExpand = onToggleExpanded,
            onLock = onLockOverlay,
            onClose = onCloseOverlay
        )
    }
}

@Composable
private fun CompactFloatingLyricView(
    widthDp: Float,
    heightDp: Float,
    currentMedia: PlayableMedia?,
    currentLine: LyricLine?,
    smoothPosProvider: () -> Long,
    locked: Boolean,
    showMiniToolbar: Boolean,
    fontSizeSp: Float,
    fontWeight: FontWeight,
    fontFamily: FontFamily?,
    strokeEnabled: Boolean,
    strokeColor: Color,
    strokeWidthPx: Float,
    bgAlpha: Float,
    activeColor: Color,
    inactiveColor: Color,
    horizontalAlignment: Alignment.Horizontal,
    textAlign: TextAlign,
    showTranslation: Boolean,
    showRomaji: Boolean,
    onTapBody: () -> Unit,
    onToolbarTouch: () -> Unit,
    onDragWindowBy: (Float, Float) -> Unit,
    onResizeBy: (Float, Float) -> Unit,
    onExpand: () -> Unit,
    onLock: () -> Unit,
    onClose: () -> Unit
) {
    val density = LocalDensity.current
    val layers = resolveCompactVisibleLayers(
        compactHeightDp = heightDp,
        showRomajiPref = showRomaji,
        showTranslationPref = showTranslation,
        hasRomaji = currentLine?.hasRomaji == true,
        hasTranslation = currentLine?.hasTranslation == true
    )

    val effectiveBgAlpha = if (showMiniToolbar && !locked) maxOf(bgAlpha, 0.55f) else bgAlpha

    Column(
        modifier = Modifier
            .width(widthDp.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF101116).copy(alpha = effectiveBgAlpha))
            .then(
                if (!locked) {
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { onTapBody() })
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onDragWindowBy(dragAmount.x, dragAmount.y)
                            }
                        }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("floating_lyric_compact_root"),
        horizontalAlignment = horizontalAlignment
    ) {
        AnimatedVisibility(
            visible = showMiniToolbar && !locked,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC1A1C24))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("floating_lyric_mini_toolbar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { onToolbarTouch(); onExpand() },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "展开", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = {
                        onToolbarTouch()
                        ThemePrefs.floatingLyricFontSizeSp = (ThemePrefs.floatingLyricFontSizeSp - 2f).coerceAtLeast(12f)
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Text("A-", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(
                    onClick = {
                        onToolbarTouch()
                        ThemePrefs.floatingLyricFontSizeSp = (ThemePrefs.floatingLyricFontSizeSp + 2f).coerceAtMost(32f)
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Text("A+", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(
                    onClick = {
                        onToolbarTouch()
                        ThemePrefs.floatingLyricStrokeEnabled = !ThemePrefs.floatingLyricStrokeEnabled
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Rounded.FormatSize,
                        contentDescription = "描边开关",
                        tint = if (strokeEnabled) activeColor else Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = {
                        onToolbarTouch()
                        ThemePrefs.floatingLyricShowTranslation = !ThemePrefs.floatingLyricShowTranslation
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Rounded.Translate,
                        contentDescription = "翻译开关",
                        tint = if (showTranslation) activeColor else Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = { onLock() },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = "锁定穿透", tint = Color.White, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = { onClose() },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭悬浮窗", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = if (showMiniToolbar && !locked) 14.dp else 0.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = horizontalAlignment
            ) {
                if (currentLine != null) {
                    if (layers.showRomajiLayer && !currentLine.romaji.isNullOrBlank()) {
                        StrokedSecondaryText(
                            text = currentLine.romaji.trim(),
                            fontSizeSp = (fontSizeSp * 0.68f).coerceAtLeast(10f),
                            color = inactiveColor.copy(alpha = 0.88f),
                            strokeEnabled = strokeEnabled,
                            strokeColor = strokeColor,
                            strokeWidthPx = strokeWidthPx * 0.72f,
                            textAlign = textAlign,
                            fontFamily = fontFamily,
                            modifier = Modifier.testTag("floating_lyric_romaji")
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }

                    StrokedWordByWordLyricView(
                        line = currentLine,
                        positionProvider = smoothPosProvider,
                        fontSize = fontSizeSp.sp,
                        fontWeight = fontWeight,
                        lineHeight = (fontSizeSp * 1.32f).sp,
                        activeColor = activeColor,
                        inactiveColor = inactiveColor,
                        strokeEnabled = strokeEnabled,
                        strokeColor = strokeColor,
                        strokeWidthPx = strokeWidthPx,
                        horizontalAlignment = horizontalAlignment,
                        fontFamily = fontFamily,
                        modifier = Modifier.testTag("floating_lyric_main")
                    )

                    if (layers.showTranslationLayer && !currentLine.translation.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        StrokedSecondaryText(
                            text = currentLine.translation.trim(),
                            fontSizeSp = (fontSizeSp * 0.74f).coerceAtLeast(11f),
                            color = inactiveColor.copy(alpha = 0.92f),
                            strokeEnabled = strokeEnabled,
                            strokeColor = strokeColor,
                            strokeWidthPx = strokeWidthPx * 0.78f,
                            textAlign = textAlign,
                            fontFamily = fontFamily,
                            modifier = Modifier.testTag("floating_lyric_translation")
                        )
                    }
                } else {
                    val fallbackText = currentMedia?.let { "${it.title} - ${it.artist}" } ?: "Ame Player"
                    StrokedSecondaryText(
                        text = fallbackText,
                        fontSizeSp = fontSizeSp,
                        color = activeColor,
                        strokeEnabled = strokeEnabled,
                        strokeColor = strokeColor,
                        strokeWidthPx = strokeWidthPx,
                        textAlign = textAlign,
                        fontFamily = fontFamily,
                        modifier = Modifier.testTag("floating_lyric_fallback")
                    )
                }
            }

            // 右下角缩放把手（工具条可见且未锁定时展示）
            if (showMiniToolbar && !locked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.25f))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onToolbarTouch()
                                val dwDp = with(density) { dragAmount.x.toDp().value }
                                val dhDp = with(density) { dragAmount.y.toDp().value }
                                onResizeBy(dwDp, dhDp)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = "缩放大小",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StrokedSecondaryText(
    text: String,
    fontSizeSp: Float,
    color: Color,
    strokeEnabled: Boolean,
    strokeColor: Color,
    strokeWidthPx: Float,
    textAlign: TextAlign,
    fontFamily: FontFamily?,
    modifier: Modifier = Modifier
) {
    val baseStyle = LocalTextStyle.current
    val strokeStyle = remember(baseStyle, strokeEnabled, strokeWidthPx, strokeColor) {
        if (strokeEnabled && strokeWidthPx > 0f) {
            baseStyle.copy(
                drawStyle = Stroke(width = strokeWidthPx, join = StrokeJoin.Round),
                shadow = Shadow(
                    color = strokeColor.copy(alpha = (strokeColor.alpha * 0.65f).coerceIn(0f, 1f)),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f
                )
            )
        } else null
    }

    Box(modifier = modifier) {
        if (strokeStyle != null) {
            Text(
                text = text,
                fontSize = fontSizeSp.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = fontFamily,
                color = strokeColor,
                textAlign = textAlign,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = strokeStyle,
                modifier = Modifier.clearAndSetSemantics { }
            )
        }
        Text(
            text = text,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = fontFamily,
            color = color,
            textAlign = textAlign,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ExpandedFloatingLyricCard(
    widthDp: Float,
    heightDp: Float,
    currentMedia: PlayableMedia?,
    currentLine: LyricLine?,
    allLines: List<LyricLine>,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    activeColor: Color,
    inactiveColor: Color,
    fontSizeSp: Float,
    fontWeight: FontWeight,
    fontFamily: FontFamily?,
    showTranslation: Boolean,
    showRomaji: Boolean,
    onDragWindowBy: (Float, Float) -> Unit,
    onCollapse: () -> Unit,
    onLock: () -> Unit,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit
) {
    val listState = rememberLazyListState()
    val currentIndex = remember(allLines, currentLine) {
        if (currentLine == null) -1
        else allLines.indexOfFirst { it.timeMs == currentLine.timeMs && it.text == currentLine.text }
    }

    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0 && currentIndex < allLines.size) {
            runCatching {
                listState.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
            }
        }
    }

    Column(
        modifier = Modifier
            .width(widthDp.dp)
            .height(heightDp.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xEB15161E))
            .padding(12.dp)
            .testTag("floating_lyric_expanded_root")
    ) {
        // 顶部拖拽与播控头
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onDragWindowBy(dragAmount.x, dragAmount.y)
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.1f))
            ) {
                if (!currentMedia?.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = currentMedia?.coverUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = currentMedia?.title?.ifBlank { "Ame Player" } ?: "Ame Player",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = currentMedia?.artist.orEmpty(),
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onCollapse, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "收起", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onLock, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Lock, contentDescription = "锁定", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }

        // 迷你播控与进度条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onSkipPrevious, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一首", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = activeColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "下一首", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            val safeDuration = durationMs.coerceAtLeast(1L)
            Slider(
                value = (positionMs.coerceIn(0L, safeDuration).toFloat() / safeDuration.toFloat()),
                onValueChange = { fraction ->
                    onSeekTo((fraction * safeDuration).toLong())
                },
                colors = SliderDefaults.colors(
                    thumbColor = activeColor,
                    activeTrackColor = activeColor,
                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 多行滚动歌词，点击任意带时间戳行直接跳转
        if (allLines.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无歌词",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("floating_lyric_expanded_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(allLines, key = { idx, item -> "${item.timeMs}_$idx" }) { index, line ->
                    val isActive = index == currentIndex
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSeekTo(line.timeMs) }
                            .background(if (isActive) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        if (showRomaji && !line.romaji.isNullOrBlank()) {
                            Text(
                                text = line.romaji.trim(),
                                color = Color.White.copy(alpha = if (isActive) 0.78f else 0.45f),
                                fontSize = (fontSizeSp * 0.65f).coerceAtLeast(10f).sp,
                                fontFamily = fontFamily
                            )
                        }
                        Text(
                            text = line.text.trim(),
                            color = if (isActive) activeColor else inactiveColor.copy(alpha = 0.62f),
                            fontSize = (if (isActive) fontSizeSp * 0.92f else fontSizeSp * 0.8f).coerceIn(12f, 22f).sp,
                            fontWeight = if (isActive) fontWeight else FontWeight.Normal,
                            fontFamily = fontFamily
                        )
                        if (showTranslation && !line.translation.isNullOrBlank()) {
                            Text(
                                text = line.translation.trim(),
                                color = Color.White.copy(alpha = if (isActive) 0.82f else 0.48f),
                                fontSize = (fontSizeSp * 0.7f).coerceAtLeast(11f).sp,
                                fontFamily = fontFamily
                            )
                        }
                    }
                }
            }
        }
    }
}
