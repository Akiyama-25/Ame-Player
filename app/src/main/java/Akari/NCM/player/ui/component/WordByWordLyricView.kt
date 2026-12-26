package Akari.NCM.player.ui.component

import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.WordInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * 逐字/逐词高精度卡拉OK流光歌词组件 (Material 3 Expressive 色彩增强版)
 *
 * - 已播放部分使用经对比度校验的强调色 [activeColor]
 * - 未播放部分使用纯黑或纯白 [inactiveColor]
 * - 可选开启 [strokeEnabled] 白底描边 + 柔和阴影，供桌面歌词悬浮窗在纯白界面上清晰可读
 * - 通过 [positionProvider] 将高频播放进度读取延迟至 Draw 阶段（clipRect 双层扫色），
 *   避免 60~120Hz 逐帧 Compose 重组、文本重排与 Brush/Shader 分配。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordByWordLyricView(
    line: LyricLine,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 22.sp,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    lineHeight: TextUnit = 30.sp,
    activeColor: Color = Color(0xFFCFBCFF),
    inactiveColor: Color = Color.White,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    hasWordTimestamps: Boolean = line.hasWordTimestamps,
    fallbackLineDurationMs: Long = 3600L,
    fontFamily: FontFamily? = null,
    strokeEnabled: Boolean = false,
    strokeColor: Color = Color(0xCC121218),
    strokeWidthPx: Float = 6f
) {
    val effectiveWords = remember(line, hasWordTimestamps) {
        if (hasWordTimestamps && line.hasWordTimestamps) {
            line.words
        } else {
            emptyList()
        }
    }

    val textAlign = when (horizontalAlignment) {
        Alignment.CenterHorizontally -> TextAlign.Center
        Alignment.End -> TextAlign.End
        else -> TextAlign.Start
    }

    val horizontalArrangement = when (horizontalAlignment) {
        Alignment.CenterHorizontally -> Arrangement.Center
        Alignment.End -> Arrangement.End
        else -> Arrangement.Start
    }

    val baseStyle = LocalTextStyle.current
    val strokeStyle = remember(baseStyle, strokeEnabled, strokeWidthPx, strokeColor) {
        if (strokeEnabled && strokeWidthPx > 0f) {
            baseStyle.copy(
                drawStyle = Stroke(width = strokeWidthPx, join = StrokeJoin.Round),
                shadow = Shadow(
                    color = strokeColor.copy(alpha = (strokeColor.alpha * 0.7f).coerceIn(0f, 1f)),
                    offset = Offset(0f, 2f),
                    blurRadius = 6f
                )
            )
        } else {
            null
        }
    }

    if (effectiveWords.isEmpty()) {
        val trimmed = line.text.trim()
        Box(modifier = modifier, contentAlignment = when (horizontalAlignment) {
            Alignment.CenterHorizontally -> Alignment.Center
            Alignment.End -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        }) {
            if (strokeStyle != null) {
                Text(
                    text = trimmed,
                    fontSize = fontSize,
                    fontWeight = fontWeight,
                    fontFamily = fontFamily,
                    color = strokeColor,
                    lineHeight = lineHeight,
                    textAlign = textAlign,
                    style = strokeStyle,
                    modifier = Modifier.clearAndSetSemantics { }
                )
            }
            Text(
                text = trimmed,
                fontSize = fontSize,
                fontWeight = fontWeight,
                fontFamily = fontFamily,
                color = activeColor,
                lineHeight = lineHeight,
                textAlign = textAlign
            )
        }
        return
    }

    FlowRow(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.Center
    ) {
        effectiveWords.forEach { word ->
            WordItem(
                word = word,
                lineTimeMs = line.timeMs,
                positionProvider = positionProvider,
                fontSize = fontSize,
                fontWeight = fontWeight,
                lineHeight = lineHeight,
                activeColor = activeColor,
                inactiveColor = inactiveColor,
                fontFamily = fontFamily,
                strokeStyle = strokeStyle,
                strokeColor = strokeColor
            )
        }
    }
}

/**
 * 桌面歌词专用带描边逐字渲染封装。
 */
@Composable
fun StrokedWordByWordLyricView(
    line: LyricLine,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 18.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    lineHeight: TextUnit = 26.sp,
    activeColor: Color = Color(0xFFCFBCFF),
    inactiveColor: Color = Color.White,
    strokeEnabled: Boolean = true,
    strokeColor: Color = Color(0xCC121218),
    strokeWidthPx: Float = 6f,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    fontFamily: FontFamily? = null
) {
    WordByWordLyricView(
        line = line,
        positionProvider = positionProvider,
        modifier = modifier,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = lineHeight,
        activeColor = activeColor,
        inactiveColor = inactiveColor,
        horizontalAlignment = horizontalAlignment,
        fontFamily = fontFamily,
        strokeEnabled = strokeEnabled,
        strokeColor = strokeColor,
        strokeWidthPx = strokeWidthPx
    )
}

/**
 * 兼容旧版直接传入 [currentPositionMs] 的调用签名。
 */
@Composable
fun WordByWordLyricView(
    line: LyricLine,
    currentPositionMs: Long,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 22.sp,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    lineHeight: TextUnit = 30.sp,
    activeColor: Color = Color(0xFFCFBCFF),
    inactiveColor: Color = Color.White,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    hasWordTimestamps: Boolean = line.words.isNotEmpty(),
    fallbackLineDurationMs: Long = 3600L
) {
    WordByWordLyricView(
        line = line,
        positionProvider = { currentPositionMs },
        modifier = modifier,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = lineHeight,
        activeColor = activeColor,
        inactiveColor = inactiveColor,
        horizontalAlignment = horizontalAlignment,
        hasWordTimestamps = hasWordTimestamps,
        fallbackLineDurationMs = fallbackLineDurationMs
    )
}

@Composable
private fun WordItem(
    word: WordInfo,
    lineTimeMs: Long,
    positionProvider: () -> Long,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    lineHeight: TextUnit,
    activeColor: Color,
    inactiveColor: Color,
    fontFamily: FontFamily? = null,
    strokeStyle: androidx.compose.ui.text.TextStyle? = null,
    strokeColor: Color = Color.Transparent
) {
    val wordStart = lineTimeMs + word.startOffsetMs
    val wordDuration = word.durationMs.coerceAtLeast(1L)

    Box {
        // 可选描边层（用于桌面歌词在亮色/纯白界面上的高对比度可读性）
        if (strokeStyle != null) {
            Text(
                text = word.text,
                fontSize = fontSize,
                fontWeight = fontWeight,
                fontFamily = fontFamily,
                color = strokeColor,
                lineHeight = lineHeight,
                style = strokeStyle,
                modifier = Modifier.clearAndSetSemantics { }
            )
        }
        // 底层未播放文字（纯黑/纯白），保留语义节点供无障碍与 UI 测试读取
        Text(
            text = word.text,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            color = inactiveColor,
            lineHeight = lineHeight
        )
        // 上层已播放强调色文字：仅在 Draw 阶段读取 positionProvider 并按进度水平裁剪，零重组、零 Brush 分配
        Text(
            text = word.text,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            color = activeColor,
            lineHeight = lineHeight,
            modifier = Modifier
                .clearAndSetSemantics { }
                .drawWithContent {
                    val pos = positionProvider()
                    val progress = ((pos - wordStart).toFloat() / wordDuration).coerceIn(0f, 1f)
                    if (progress > 0f) {
                        if (progress >= 1f) {
                            drawContent()
                        } else {
                            clipRect(right = size.width * progress) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                }
        )
    }
}
