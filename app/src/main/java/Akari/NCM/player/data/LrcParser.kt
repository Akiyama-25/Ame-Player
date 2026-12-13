package Akari.NCM.player.data

import Akari.NCM.player.core.LyricLine
import java.util.regex.Pattern
import kotlin.math.abs

object LrcParser {

    private val TIME_PATTERN = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[\\.\\:](\\d{1,3}))?\\]")

    fun parse(lrcContent: String?): List<LyricLine> {
        if (lrcContent.isNullOrBlank()) return emptyList()

        val lines = lrcContent.lines()
        val result = mutableListOf<LyricLine>()

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val matcher = TIME_PATTERN.matcher(trimmed)
            val timestamps = mutableListOf<Long>()

            var lastMatchEnd = 0
            while (matcher.find()) {
                val minutes = matcher.group(1)?.toLongOrNull() ?: 0L
                val seconds = matcher.group(2)?.toLongOrNull() ?: 0L
                val msGroup = matcher.group(3)
                val millis = when {
                    msGroup == null -> 0L
                    msGroup.length == 1 -> msGroup.toLong() * 100
                    msGroup.length == 2 -> msGroup.toLong() * 10
                    msGroup.length == 3 -> msGroup.toLong()
                    else -> 0L
                }

                val totalMs = (minutes * 60 + seconds) * 1000 + millis
                timestamps.add(totalMs)
                lastMatchEnd = matcher.end()
            }

            if (timestamps.isNotEmpty()) {
                val lyricText = trimmed.substring(lastMatchEnd).trim()
                if (lyricText.isNotBlank()) {
                    for (timeMs in timestamps) {
                        result.add(LyricLine(timeMs = timeMs, text = lyricText))
                    }
                }
            }
        }

        return result.sortedBy { it.timeMs }
    }

    /**
     * 自动解析伴随轨道歌词（翻译/罗马音，如 `tlyric`/`ytlrc`/`romalrc`/`yromalrc`）。
     * 同时兼容 YRC 格式（`[startMs,durationMs](...)text` 或 `[startMs,durationMs]text`）与标准 LRC 格式（`[mm:ss.xxx]text`）。
     */
    fun parseCompanionTrack(rawContent: String?): List<LyricLine> {
        if (rawContent.isNullOrBlank()) return emptyList()
        val yrcLines = YrcLyricParser.parse(rawContent)
        if (yrcLines.isNotEmpty()) return yrcLines
        return parse(rawContent)
    }

    /**
     * 合并原文歌词与翻译歌词，按时间戳精准对齐（±500ms 容错内取最接近项）
     */
    fun mergeWithTranslation(
        originalList: List<LyricLine>,
        transList: List<LyricLine>,
        overwriteExisting: Boolean = true
    ): List<LyricLine> {
        if (transList.isEmpty()) return originalList

        val transMap = transList.associateBy { it.timeMs }
        return originalList.map { mainLine ->
            if (!overwriteExisting && mainLine.hasTranslation) {
                return@map mainLine
            }
            val matchedTrans = findClosestByTime(mainLine.timeMs, transMap, transList)
            val transText = matchedTrans?.text?.trim()
            if (!transText.isNullOrBlank()) {
                mainLine.copy(translation = transText)
            } else {
                mainLine
            }
        }
    }

    /**
     * 合并原文歌词与罗马音/注音歌词，按时间戳精准对齐（±500ms 容错内取最接近项）
     */
    fun mergeWithRomaji(
        originalList: List<LyricLine>,
        romajiList: List<LyricLine>,
        overwriteExisting: Boolean = true
    ): List<LyricLine> {
        if (romajiList.isEmpty()) return originalList

        val romaMap = romajiList.associateBy { it.timeMs }
        return originalList.map { mainLine ->
            if (!overwriteExisting && mainLine.hasRomaji) {
                return@map mainLine
            }
            val matchedRoma = findClosestByTime(mainLine.timeMs, romaMap, romajiList)
            val romaText = matchedRoma?.text?.trim()
            if (!romaText.isNullOrBlank()) {
                mainLine.copy(romaji = romaText)
            } else {
                mainLine
            }
        }
    }

    private fun findClosestByTime(
        targetTimeMs: Long,
        exactMap: Map<Long, LyricLine>,
        candidates: List<LyricLine>,
        toleranceMs: Long = 500L
    ): LyricLine? {
        return exactMap[targetTimeMs]
            ?: candidates
                .filter { abs(it.timeMs - targetTimeMs) <= toleranceMs }
                .minByOrNull { abs(it.timeMs - targetTimeMs) }
    }
}
