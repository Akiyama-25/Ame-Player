package Akari.NCM.player.ui.component

import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.WordInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * 逐字/逐词高精度卡拉OK流光歌词组件 (Material 3 Expressive 色彩增强版)
 *
 * - 已播放部分使用经对比度校验的强调色 [activeColor]
 * - 未播放部分使用纯黑或纯白 [inactiveColor]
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
    hasWordTimestamps: Boolean = line.words.isNotEmpty(),
    fallbackLineDurationMs: Long = 3600L
) {
    val effectiveWords = remember(line, hasWordTimestamps, fallbackLineDurationMs) {
        if (hasWordTimestamps && line.words.isNotEmpty()) {
            line.words
        } else {
            val trimmed = line.text.trim()
            if (trimmed.isEmpty()) {
                emptyList()
            } else {
                val chars = trimmed.map { it.toString() }
                val totalDur = fallbackLineDurationMs.coerceIn(800L, 10000L)
                val step = (totalDur / chars.size.coerceAtLeast(1)).coerceAtLeast(40L)
                chars.mapIndexed { idx, ch ->
                    WordInfo(
                        text = ch,
                        startOffsetMs = idx * step,
                        durationMs = step
                    )
                }
            }
        }
    }

    if (effectiveWords.isEmpty()) {
        Text(
            text = line.text.trim(),
            fontSize = fontSize,
            fontWeight = fontWeight,
            color = activeColor,
            lineHeight = lineHeight,
            textAlign = if (horizontalAlignment == Alignment.CenterHorizontally) TextAlign.Center else TextAlign.Start,
            modifier = modifier
        )
        return
    }

    FlowRow(
        modifier = modifier,
        horizontalArrangement = if (horizontalAlignment == Alignment.CenterHorizontally) Arrangement.Center else Arrangement.Start,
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
                inactiveColor = inactiveColor
            )
        }
    }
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
    inactiveColor: Color
) {
    val wordStart = lineTimeMs + word.startOffsetMs
    val wordDuration = word.durationMs.coerceAtLeast(1L)

    Box {
        // 底层未播放文字（纯黑/纯白），保留语义节点供无障碍与 UI 测试读取
        Text(
            text = word.text,
            fontSize = fontSize,
            fontWeight = fontWeight,
            color = inactiveColor,
            lineHeight = lineHeight
        )
        // 上层已播放强调色文字：仅在 Draw 阶段读取 positionProvider 并按进度水平裁剪，零重组、零 Brush 分配
        Text(
            text = word.text,
            fontSize = fontSize,
            fontWeight = fontWeight,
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
