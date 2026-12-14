package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.WordInfo
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTimelineModeTest {

    @Test
    fun `纯单句时间轴歌词判定为无逐字播放时间轴`() {
        val lrc = """
            [00:01.00]第一句歌词
            [00:05.50]第二句歌词
        """.trimIndent()
        val parsedLines = LrcParser.parse(lrc)
        val result = LyricResult(lines = parsedLines, source = LyricSource.ONLINE)

        assertFalse(result.hasWordTimestamps)
        assertTrue(result.lines.all { !it.hasWordTimestamps })
        assertTrue(result.lines.all { it.words.isEmpty() })
    }

    @Test
    fun `包含YRC逐字时间轴判定为具备逐字播放时间轴`() {
        val yrc = "[0,3000](0,500,0)Hello(500,500,0)World"
        val parsedLines = YrcLyricParser.parse(yrc)
        val result = LyricResult(lines = parsedLines, source = LyricSource.YRC)

        assertTrue(result.hasWordTimestamps)
        assertTrue(result.lines.first().hasWordTimestamps)
        assertEquals(2, result.lines.first().words.size)
    }

    @Test
    fun `单行歌词对象正确反映逐字时间轴状态`() {
        val lineWithoutWords = LyricLine(timeMs = 1000L, text = "普通单句歌词")
        assertFalse(lineWithoutWords.hasWordTimestamps)

        val lineWithWords = LyricLine(
            timeMs = 1000L,
            text = "逐字歌词",
            words = listOf(WordInfo("逐", 0L, 200L), WordInfo("字", 200L, 200L))
        )
        assertTrue(lineWithWords.hasWordTimestamps)
    }

    @Test
    fun `部分行缺失逐字信息的逐词歌词整体仍具备逐字能力但单行独立区分`() {
        val lines = listOf(
            LyricLine(timeMs = 1000L, text = "伴奏/间奏", words = emptyList()),
            LyricLine(
                timeMs = 5000L,
                text = "唱词",
                words = listOf(WordInfo("唱", 0L, 300L), WordInfo("词", 300L, 300L))
            )
        )
        val result = LyricResult(lines = lines, source = LyricSource.TTML)

        assertTrue(result.hasWordTimestamps)
        assertFalse(lines[0].hasWordTimestamps)
        assertTrue(lines[1].hasWordTimestamps)
    }

    @Test
    fun `仅包含零时长占位词的行不被判定为具备逐字时间轴`() {
        val zeroDurationLine = LyricLine(
            timeMs = 17000L,
            text = "この画に飽きても",
            words = listOf(WordInfo("こ", 0L, 0L), WordInfo("の", 0L, 0L))
        )
        val result = LyricResult(lines = listOf(zeroDurationLine), source = LyricSource.YRC)

        assertFalse(zeroDurationLine.hasWordTimestamps)
        assertFalse(result.hasWordTimestamps)
    }

    @Test
    fun `在线纯LRC歌词含长间奏时保持行级模式不合成伪逐字时间轴`() {
        val data = NcmApi.NcmLyricData(
            lrc = """
                [00:00.50]ソット スレ違イ
                [00:17.00]この画に飽きても
                [00:32.50]次の歌詞
            """.trimIndent(),
            tlyric = """
                [00:00.50]悄悄地 擦肩而过
                [00:17.00]就算对这幅画感到厌倦
                [00:32.50]下一句歌词
            """.trimIndent(),
            yrc = null,
            romalrc = """
                [00:00.50]sotto surechigai
                [00:17.00]kono e ni akitemo
                [00:32.50]tsugi no kashi
            """.trimIndent()
        )

        val result = LyricsManager.parseNcmLyricData(data)

        assertEquals(LyricSource.ONLINE, result.source)
        assertFalse(result.hasWordTimestamps)
        assertTrue(result.hasTranslation)
        assertTrue(result.hasRomaji)
        assertEquals(3, result.lines.size)
        assertTrue(result.lines.all { it.words.isEmpty() && !it.hasWordTimestamps })
        assertEquals("就算对这幅画感到厌倦", result.lines[1].translation)
        assertEquals("kono e ni akitemo", result.lines[1].romaji)
        assertEquals("kono e ni akitemo", result.lines[1].roma)
    }

    @Test
    fun `网易云YRC无有效逐字时间轴时降级为普通ONLINE行级歌词`() {
        val data = NcmApi.NcmLyricData(
            lrc = "[00:17.00]この画に飽きても",
            yrc = "[17000,15000](17000,0,0)この画に飽きても",
            romalrc = "[00:17.00]kono e ni akitemo"
        )

        val result = LyricsManager.parseNcmLyricData(data)

        assertEquals(LyricSource.ONLINE, result.source)
        assertFalse(result.hasWordTimestamps)
        assertEquals("kono e ni akitemo", result.lines.single().romaji)
    }

    @Test
    fun `网易云YRC优先对齐ytlrc与yromalrc并支持YRC格式与LRC格式回退`() {
        val data = NcmApi.NcmLyricData(
            yrc = """
                [1000,2000](1000,500,0)こ(1500,500,0)の
                [5000,2000](5000,600,0)歌(5600,600,0)を
            """.trimIndent(),
            ytlrc = "[00:01.000]这首(YRC翻译)",
            tlyric = """
                [00:01.00]这首(旧翻译)
                [00:05.00]歌声
            """.trimIndent(),
            yromalrc = "[1000,2000](1000,500,0)ko (1500,500,0)no",
            romalrc = """
                [00:01.00]ko no fallback
                [00:05.12]uta wo
            """.trimIndent()
        )

        val result = LyricsManager.parseNcmLyricData(data)

        assertEquals(LyricSource.YRC, result.source)
        assertTrue(result.hasWordTimestamps)
        assertTrue(result.hasTranslation)
        assertTrue(result.hasRomaji)
        assertEquals(2, result.lines.size)

        // 第一行优先命中 ytlrc 和 YRC 格式 yromalrc
        assertEquals("这首(YRC翻译)", result.lines[0].translation)
        assertEquals("ko no", result.lines[0].romaji)
        // 第二行 ytlrc / yromalrc 缺失，回退到 tlyric / romalrc（含 ±500ms 容错）
        assertEquals("歌声", result.lines[1].translation)
        assertEquals("uta wo", result.lines[1].romaji)
    }

    @Test
    fun `LrcParser合并罗马音按最接近时间戳匹配且尊重overwriteExisting`() {
        val original = listOf(
            LyricLine(timeMs = 1000L, text = "第一句", romaji = "preset"),
            LyricLine(timeMs = 2000L, text = "第二句")
        )
        val romajiCandidates = listOf(
            LyricLine(timeMs = 1000L, text = "override"),
            LyricLine(timeMs = 1600L, text = "farther"),
            LyricLine(timeMs = 2100L, text = "closer")
        )

        val mergedNoOverwrite = LrcParser.mergeWithRomaji(original, romajiCandidates, overwriteExisting = false)
        assertEquals("preset", mergedNoOverwrite[0].romaji)
        assertEquals("closer", mergedNoOverwrite[1].romaji)

        val mergedOverwrite = LrcParser.mergeWithRomaji(original, romajiCandidates, overwriteExisting = true)
        assertEquals("override", mergedOverwrite[0].romaji)
        assertEquals("closer", mergedOverwrite[1].romaji)
    }

    @Test
    fun `LyricLine的romaji字段保持JSON序列化向后兼容`() {
        val json = Json { ignoreUnknownKeys = true }
        val legacyJson = """{"timeMs":1000,"text":"歌"}"""
        val decodedLegacy = json.decodeFromString<LyricLine>(legacyJson)
        assertNull(decodedLegacy.romaji)
        assertFalse(decodedLegacy.hasRomaji)

        val legacyWithRomaJson = """{"timeMs":1000,"text":"歌","roma":"uta"}"""
        val decodedRoma = json.decodeFromString<LyricLine>(legacyWithRomaJson)
        assertEquals("uta", decodedRoma.romaji)
        assertEquals("uta", decodedRoma.roma)
        assertTrue(decodedRoma.hasRomaji)

        val encoded = json.encodeToString(LyricLine(timeMs = 1000L, text = "歌", romaji = "uta"))
        assertTrue(encoded.contains("\"roma\":\"uta\""))
        assertEquals("uta", json.decodeFromString<LyricLine>(encoded).romaji)
    }
}