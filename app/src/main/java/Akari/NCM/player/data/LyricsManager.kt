package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.LyricLine
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.data.ttml.AmllLyricsClient
import Akari.NCM.player.data.ttml.LyricsCache
import Akari.NCM.player.data.ttml.TtmlLyricParser
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LyricResult(
    val lines: List<LyricLine>,
    val source: LyricSource
) {
    /**
     * 当前歌曲是否包含真实逐字播放时间轴（非仅单句时间轴）
     */
    val hasWordTimestamps: Boolean
        get() = lines.any { it.hasWordTimestamps }

    /**
     * 当前歌曲是否包含翻译歌词
     */
    val hasTranslation: Boolean
        get() = lines.any { it.hasTranslation }

    /**
     * 当前歌曲是否包含罗马音/注音歌词
     */
    val hasRomaji: Boolean
        get() = lines.any { it.hasRomaji }
}

class LyricsManager(
    private val context: Context,
    private val ncmApi: NcmApi,
    private val amllLyricsClient: AmllLyricsClient = AmllLyricsClient(LyricsCache(context.cacheDir))
) {

    /**
     * 按播放歌单来源加载歌词：
     * - 本地歌单（PlaylistSourceType.LOCAL）：仅通过音频文件名匹配同目录 .ttml / .lrc 文件，不读内嵌、不联网搜索或拉取云端歌词。
     * - 云端歌单（PlaylistSourceType.ONLINE）：
     *   1. 若匹配到本地文件，优先读取本地文件自身的内嵌歌词元数据；
     *   2. 其次按精确云端歌曲 ID 读取云端歌词（AMLL TTML -> 网易云 YRC -> LRC + 翻译 + 罗马音）；
     *   3. 严禁通过歌曲名搜索歌词。
     */
    suspend fun loadLyrics(
        media: PlayableMedia,
        sourceType: PlaylistSourceType = PlaylistSourceType.NONE
    ): LyricResult = withContext(Dispatchers.IO) {
        val effectiveSource = when (sourceType) {
            PlaylistSourceType.ONLINE -> PlaylistSourceType.ONLINE
            PlaylistSourceType.LOCAL -> PlaylistSourceType.LOCAL
            PlaylistSourceType.NONE -> if (media is PlayableMedia.Online) PlaylistSourceType.ONLINE else PlaylistSourceType.LOCAL
        }

        // === 分支 1：本地歌单播放 ===
        // - 若为已嵌入网易云元数据的本地曲目（hasEmbeddedNcmMetadata = true）：优先直读文件内嵌歌词与翻译，缺失时回退同目录同名歌词文件；
        // - 普通未嵌入本地文件：严格保持仅按文件名匹配同目录 .ttml / .lrc 文件，不读内嵌、不查云端。
        if (effectiveSource == PlaylistSourceType.LOCAL) {
            if (media is PlayableMedia.LocalNcm) {
                val uri = Uri.parse(media.uri)
                if (media.hasEmbeddedNcmMetadata) {
                    val embeddedMerged = loadEmbeddedLyricsWithTranslation(uri, media.isNcm)
                    if (embeddedMerged.isNotEmpty()) {
                        AppLogger.d("LyricsManager", "Local playlist loaded embedded NCM lyrics for ${media.title}")
                        return@withContext LyricResult(embeddedMerged, LyricSource.EMBEDDED)
                    }
                }
                val sibling = LocalMediaMetadataHelper.findSiblingLyrics(context, uri, media.title)
                if (sibling != null) {
                    val (content, src) = sibling
                    val parsed = if (src == LyricSource.TTML) {
                        TtmlLyricParser.parse(content)
                    } else {
                        LrcParser.parse(content)
                    }
                    if (parsed.isNotEmpty()) {
                        AppLogger.d("LyricsManager", "Local playlist matched sibling ${src.name} by filename for ${media.title}")
                        return@withContext LyricResult(parsed, src)
                    }
                }
            }
            return@withContext LyricResult(emptyList(), LyricSource.NONE)
        }

        // === 分支 2：云端歌单播放 ===
        // 第 1 优先：若存在本地文件，优先读取本地文件自身内嵌歌词元数据
        if (media is PlayableMedia.LocalNcm) {
            val uri = Uri.parse(media.uri)
            val embeddedMerged = loadEmbeddedLyricsWithTranslation(uri, media.isNcm)
            if (embeddedMerged.isNotEmpty()) {
                AppLogger.d("LyricsManager", "Cloud playlist loaded local embedded lyrics for ${media.title}")
                return@withContext LyricResult(embeddedMerged, LyricSource.EMBEDDED)
            }
        }

        // 第 2 优先：按精确云端歌曲 ID 读取云端歌词（严禁按歌曲名搜索；未匹配云盘私有曲目跳过正版 ID 查询）
        val onlineSongId: String? = when (media) {
            is PlayableMedia.Online -> if (media.isCloudUnmatched) null else media.id
            is PlayableMedia.LocalNcm -> {
                val idAsLong = media.id.toLongOrNull()
                if (idAsLong != null && idAsLong > 0L) {
                    media.id
                } else if (media.isNcm) {
                    val ncmMeta = NcmDataSource.scanMetadata(context.contentResolver, Uri.parse(media.uri))
                    ncmMeta?.first?.musicId?.takeIf { it > 0L }?.toString()
                } else {
                    null
                }
            }
        }

        if (!onlineSongId.isNullOrBlank()) {
            val songIdLong = onlineSongId.toLongOrNull()
            if (songIdLong != null && songIdLong > 0L) {
                val ttmlXml = amllLyricsClient.fetch(songIdLong)
                if (!ttmlXml.isNullOrBlank()) {
                    val parsed = TtmlLyricParser.parse(ttmlXml)
                    if (parsed.isNotEmpty()) {
                        val result = LyricResult(parsed, LyricSource.TTML)
                        AppLogger.d(
                            "LyricsManager",
                            "Fetched AMLL TTML lyrics by exact ID for ${media.title} (id=$songIdLong, words=${result.hasWordTimestamps}, romaji=${result.hasRomaji})"
                        )
                        return@withContext result
                    }
                }
            }

            val lyricData = ncmApi.getLyric(onlineSongId)
            if (lyricData != null) {
                val onlineResult = parseNcmLyricData(lyricData)
                if (onlineResult.lines.isNotEmpty()) {
                    val kind = if (onlineResult.source == LyricSource.YRC) "online YRC lyrics" else "online lyrics"
                    AppLogger.d(
                        "LyricsManager",
                        "Fetched $kind by exact ID for ${media.title} (words=${onlineResult.hasWordTimestamps}, trans=${onlineResult.hasTranslation}, romaji=${onlineResult.hasRomaji})"
                    )
                    return@withContext onlineResult
                }
            }
        }

        // 不通过歌曲名搜索歌词，精确 ID 未命中直接返回无歌词
        LyricResult(emptyList(), LyricSource.NONE)
    }

    companion object {
        /**
         * 将网易云 `getLyric` 返回的原始歌词数据解析并合并为 [LyricResult]。
         *
         * - 仅当 `yrc` 包含至少一行真实有效的逐字时间轴时才启用 [LyricSource.YRC]；
         *   优先以 `ytlrc` / `yromalrc` 对齐翻译与罗马音，不足部分回退 `tlyric` / `romalrc`。
         * - 普通 LRC 路径严禁合成伪逐字时间轴（保持 `words = emptyList()`，`hasWordTimestamps == false`），
         *   优先以 `tlyric` / `romalrc` 对齐翻译与罗马音，缺失时回退 `ytlrc` / `yromalrc`。
         */
        fun parseNcmLyricData(lyricData: NcmApi.NcmLyricData): LyricResult {
            val yrcParsed = if (!lyricData.yrc.isNullOrBlank()) {
                YrcLyricParser.parse(lyricData.yrc)
            } else {
                emptyList()
            }

            if (yrcParsed.any { it.hasWordTimestamps }) {
                val ytlrcParsed = LrcParser.parseCompanionTrack(lyricData.ytlrc)
                val tlyricParsed = LrcParser.parseCompanionTrack(lyricData.tlyric)
                val yromaParsed = LrcParser.parseCompanionTrack(lyricData.yromalrc)
                val romaParsed = LrcParser.parseCompanionTrack(lyricData.romalrc)

                var merged = LrcParser.mergeWithTranslation(yrcParsed, ytlrcParsed, overwriteExisting = true)
                merged = LrcParser.mergeWithTranslation(merged, tlyricParsed, overwriteExisting = false)
                merged = LrcParser.mergeWithRomaji(merged, yromaParsed, overwriteExisting = true)
                merged = LrcParser.mergeWithRomaji(merged, romaParsed, overwriteExisting = false)
                return LyricResult(merged, LyricSource.YRC)
            }

            val mainParsed = LrcParser.parse(lyricData.lrc).ifEmpty {
                // 若主 lrc 为空而 yrc 仅含行级文本（无有效逐字时间轴），降级为纯行级歌词
                yrcParsed.map { it.copy(words = emptyList()) }
            }
            if (mainParsed.isNotEmpty()) {
                val tlyricParsed = LrcParser.parseCompanionTrack(lyricData.tlyric)
                val ytlrcParsed = LrcParser.parseCompanionTrack(lyricData.ytlrc)
                val romaParsed = LrcParser.parseCompanionTrack(lyricData.romalrc)
                val yromaParsed = LrcParser.parseCompanionTrack(lyricData.yromalrc)

                var merged = LrcParser.mergeWithTranslation(mainParsed, tlyricParsed, overwriteExisting = true)
                merged = LrcParser.mergeWithTranslation(merged, ytlrcParsed, overwriteExisting = false)
                merged = LrcParser.mergeWithRomaji(merged, romaParsed, overwriteExisting = true)
                merged = LrcParser.mergeWithRomaji(merged, yromaParsed, overwriteExisting = false)
                return LyricResult(merged, LyricSource.ONLINE)
            }

            return LyricResult(emptyList(), LyricSource.NONE)
        }
    }

    private fun loadEmbeddedLyricsWithTranslation(uri: Uri, isNcm: Boolean): List<LyricLine> {
        val embeddedRaw = LocalMediaMetadataHelper.extractEmbeddedLyrics(context, uri, isNcm)
            ?: return emptyList()
        val parsed = if (embeddedRaw.contains("<tt", ignoreCase = true) && embeddedRaw.contains("<p", ignoreCase = true)) {
            TtmlLyricParser.parse(embeddedRaw)
        } else {
            LrcParser.parse(embeddedRaw)
        }
        if (parsed.isEmpty()) return emptyList()
        val embeddedTrans = AudioMetadataEmbedder.extractEmbeddedTranslatedLyrics(context, uri, isNcm)
        if (!embeddedTrans.isNullOrBlank()) {
            val transParsed = LrcParser.parse(embeddedTrans)
            if (transParsed.isNotEmpty()) {
                return LrcParser.mergeWithTranslation(parsed, transParsed)
            }
        }
        return parsed
    }
}