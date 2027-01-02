package Akari.NCM.player.core

import Akari.NCM.player.api.AvailableSongQuality
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * 统一的歌曲音质判定与展示工具。
 *
 * 设计约束：
 * - 音质档位仅在能够通过网易云音乐准确匹配时展示（格式：`<档位>-<采样率>-<位深>`）：
 *   1. 在线歌曲：直接依据服务端返回的 `qualityLevel` 映射；
 *   2. 本地歌曲：仅在获取到合法网易云歌曲 UID 并成功匹配云端可用音质列表（或已下载记录）时，
 *      结合文件实际编码/采样率/比特率/文件大小与网易云可用档位精确匹配；
 * - 无法获取歌曲 UID 或无法匹配到网易云歌曲信息时，不猜测档位，仅展示 `<采样率>-<位深>`，
 *   并在播放界面屏蔽音质切换弹窗。
 * - `localRules` 仍保留严格两两互斥的物理特征规则（供纯本地物理规格分析使用）：
 *   1. 杜比全景音：杜比编码（E-AC-3 / E-AC-3 JOC / AC-3 / AC-4）
 *   2. 沉浸环绕音：非杜比编码 且 多声道（channels > 2）
 *   3. Hi-Res    ：非杜比编码 且 非多声道（channels <= 2）且 无损格式 且 (DSD 或 (位深 >= 24-bit 且 采样率 >= 48 kHz))
 *   4. 无损      ：非杜比编码 且 非多声道（channels <= 2）且 无损格式 且 非 DSD 且 (位深 < 24-bit 或 采样率 < 48 kHz)
 *   5. 极高      ：非杜比编码 且 非多声道（channels <= 2）且 有损格式 且 比特率 >= 256 kbps
 *   6. 较高      ：非杜比编码 且 非多声道（channels <= 2）且 有损格式 且 比特率 in 160..255 kbps
 *   7. 标准      ：非杜比编码 且 非多声道（channels <= 2）且 有损格式 且 比特率 < 160 kbps
 */
enum class AudioQualityBadge(
    val key: String,
    val shortLabel: String,
    val fullLabel: String
) {
    STANDARD("standard", "标准", "标准音质"),
    HIGHER("higher", "较高", "较高音质"),
    EXHIGH("exhigh", "极高", "极高音质"),
    LOSSLESS("lossless", "无损", "无损音质"),
    HIRES("hires", "Hi-Res", "Hi-Res 高解析"),
    JYEFFECT("jyeffect", "高清臻音", "高清臻音"),
    VIVID("vivid", "臻音全景音", "臻音全景音"),
    DOLBY("dolby", "杜比全景音", "杜比全景音"),
    SKY("sky", "沉浸环绕音", "沉浸环绕音"),
    JYMASTER("jymaster", "超清母带", "超清母带")
}

data class LocalAudioFeatureSnapshot(
    val isDolbyCodec: Boolean,
    val isLosslessFormat: Boolean,
    val isKnownFormat: Boolean,
    val isDsd: Boolean = false,
    val bitDepthBits: Int,
    val sampleRateHz: Int,
    val channels: Int,
    val bitrateKbps: Int
)

data class LocalQualityRule(
    val badge: AudioQualityBadge,
    val matches: (LocalAudioFeatureSnapshot) -> Boolean
)

object AudioQualityClassifier {

    const val HIRES_MIN_SAMPLE_RATE_HZ = 48_000
    const val HIRES_MIN_BIT_DEPTH = 24
    const val EXHIGH_MIN_BITRATE_KBPS = 256
    const val HIGHER_MIN_BITRATE_KBPS = 160

    /**
     * 本地物理音频规格判定规则表：所有规则谓词严格两两互斥，任意一份合法音频特征最多命中 1 条规则。
     * 注意：Hi-Res 不设 176.4 kHz 上限，24-bit/44.1 kHz 归入无损，平台专属档位（超清母带/高清臻音/臻音全景音）
     * 仅通过网易云来源信息精确匹配。
     */
    val localRules: List<LocalQualityRule> = listOf(
        LocalQualityRule(AudioQualityBadge.DOLBY) { f ->
            f.isDolbyCodec
        },
        LocalQualityRule(AudioQualityBadge.SKY) { f ->
            !f.isDolbyCodec && f.channels > 2
        },
        LocalQualityRule(AudioQualityBadge.HIRES) { f ->
            !f.isDolbyCodec &&
                f.channels <= 2 &&
                f.isLosslessFormat &&
                (f.isDsd || (f.bitDepthBits >= HIRES_MIN_BIT_DEPTH && f.sampleRateHz >= HIRES_MIN_SAMPLE_RATE_HZ))
        },
        LocalQualityRule(AudioQualityBadge.LOSSLESS) { f ->
            !f.isDolbyCodec &&
                f.channels <= 2 &&
                f.isLosslessFormat &&
                !f.isDsd &&
                (f.bitDepthBits < HIRES_MIN_BIT_DEPTH || f.sampleRateHz < HIRES_MIN_SAMPLE_RATE_HZ)
        },
        LocalQualityRule(AudioQualityBadge.EXHIGH) { f ->
            !f.isDolbyCodec &&
                f.channels <= 2 &&
                !f.isLosslessFormat &&
                f.isKnownFormat &&
                f.bitrateKbps >= EXHIGH_MIN_BITRATE_KBPS
        },
        LocalQualityRule(AudioQualityBadge.HIGHER) { f ->
            !f.isDolbyCodec &&
                f.channels <= 2 &&
                !f.isLosslessFormat &&
                f.isKnownFormat &&
                f.bitrateKbps in HIGHER_MIN_BITRATE_KBPS until EXHIGH_MIN_BITRATE_KBPS
        },
        LocalQualityRule(AudioQualityBadge.STANDARD) { f ->
            !f.isDolbyCodec &&
                f.channels <= 2 &&
                !f.isLosslessFormat &&
                f.isKnownFormat &&
                f.bitrateKbps < HIGHER_MIN_BITRATE_KBPS
        }
    )

    fun fromOnlineLevel(rawLevel: String?): AudioQualityBadge? {
        return when (rawLevel?.trim()?.lowercase()) {
            "standard" -> AudioQualityBadge.STANDARD
            "higher" -> AudioQualityBadge.HIGHER
            "exhigh" -> AudioQualityBadge.EXHIGH
            "lossless" -> AudioQualityBadge.LOSSLESS
            "hires" -> AudioQualityBadge.HIRES
            "jyeffect" -> AudioQualityBadge.JYEFFECT
            "vivid" -> AudioQualityBadge.VIVID
            "dolby" -> AudioQualityBadge.DOLBY
            "sky" -> AudioQualityBadge.SKY
            "jymaster" -> AudioQualityBadge.JYMASTER
            else -> null
        }
    }

    fun fromQualityLevel(level: QualityLevel?): AudioQualityBadge? {
        return fromOnlineLevel(level?.value)
    }

    /**
     * 提取可信的网易云歌曲 UID（songId）。
     * 排除未嵌入元数据的本地文件临时 hashCode ID 及非正整数 ID。
     */
    fun extractValidNcmSongId(
        media: PlayableMedia?,
        playlistSourceType: PlaylistSourceType = PlaylistSourceType.LOCAL,
        downloadedSongId: String? = null
    ): String? {
        if (media == null) return null
        return when (media) {
            is PlayableMedia.Online -> {
                if (media.isCloudUnmatched) null
                else media.id.trim().takeIf { (it.toLongOrNull() ?: 0L) > 0L }
            }
            is PlayableMedia.LocalNcm -> {
                val dlId = downloadedSongId?.trim()?.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
                if (dlId != null) return dlId

                val rawId = media.id.trim()
                val numericId = rawId.toLongOrNull() ?: return null
                if (numericId <= 0L) return null
                // NcmFileScanner 对无内嵌网易云元数据的本地文件会用 uri.hashCode().toString() 填充 id
                if (rawId == media.uri.hashCode().toString()) return null

                val hasTrustedOrigin = media.hasEmbeddedNcmMetadata ||
                    media.isNcm ||
                    playlistSourceType != PlaylistSourceType.LOCAL
                if (hasTrustedOrigin) rawId else null
            }
        }
    }

    /**
     * 结合网易云该曲目的可用音质列表，根据本地文件的真实编码、声道数、采样率、比特率与文件大小
     * 准确匹配对应的网易云音质档位。无法可靠匹配时返回 null。
     */
    fun matchCloudQuality(
        formatInfo: AudioFormatInfo,
        availableQualities: List<AvailableSongQuality>,
        fallbackFormat: AudioFormat? = null,
        uriOrName: String? = null
    ): AudioQualityBadge? {
        if (availableQualities.isEmpty()) return null

        val snapshot = buildLocalFeatureSnapshot(
            formatInfo = formatInfo,
            fallbackFormat = fallbackFormat,
            uriOrName = uriOrName
        )
        if (!snapshot.isKnownFormat) return null

        val compatible = when {
            snapshot.isDolbyCodec -> availableQualities.filter { it.quality == QualityLevel.DOLBY }
            snapshot.channels > 2 -> availableQualities.filter { it.quality == QualityLevel.SKY }
            snapshot.isLosslessFormat -> availableQualities.filter {
                it.quality in LOSSLESS_CLOUD_QUALITIES
            }
            else -> availableQualities.filter {
                it.quality in LOSSY_CLOUD_QUALITIES
            }
        }
        if (compatible.isEmpty()) return null

        val localSr = snapshot.sampleRateHz
        val localBr = snapshot.bitrateKbps
        val localSize = formatInfo.fileSizeBytes

        // 对无损档位，若本地与云端均有采样率信息，要求采样率精确匹配（避免把 44.1kHz 误匹到 96kHz/192kHz 或反之）
        val srFiltered = if (snapshot.isLosslessFormat && localSr > 0) {
            val withSr = compatible.filter { it.sampleRateHz > 0 }
            if (withSr.isNotEmpty()) {
                val exact = withSr.filter { it.sampleRateHz == localSr }
                if (exact.isNotEmpty()) exact else compatible.filter { it.sampleRateHz <= 0 }
            } else {
                compatible
            }
        } else {
            compatible
        }
        if (srFiltered.isEmpty()) return null

        // 若采样率筛选后仅剩一个候选，校验码率/体积未严重偏离即可命中
        if (srFiltered.size == 1) {
            val only = srFiltered.first()
            return if (isReasonablyClose(only, snapshot, localSize)) {
                fromQualityLevel(only.quality)
            } else {
                null
            }
        }

        // 多候选（例如同为 96kHz 的高清臻音与 Hi-Res，或同为 44.1kHz 的极高与标准）：按文件大小与码率误差综合择优
        var best: AvailableSongQuality? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (candidate in srFiltered) {
            if (!isReasonablyClose(candidate, snapshot, localSize)) continue
            val score = computeCandidateDistance(candidate, localBr, localSize)
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return fromQualityLevel(best?.quality)
    }

    private fun isReasonablyClose(
        candidate: AvailableSongQuality,
        snapshot: LocalAudioFeatureSnapshot,
        localSizeBytes: Long
    ): Boolean {
        if (snapshot.isDolbyCodec || snapshot.channels > 2) return true

        val cloudBr = candidate.bitrateKbps
        val localBr = snapshot.bitrateKbps
        val cloudSize = candidate.fileSizeBytes

        if (!snapshot.isLosslessFormat) {
            // 有损格式以码率为主要判据（320k vs 128k），允许 VBR/封装开销存在适度偏差
            if (localBr > 0 && cloudBr > 0) {
                val maxAllowedDiff = max(48, (cloudBr * 0.25).toInt())
                if (abs(localBr - cloudBr) > maxAllowedDiff) return false
            }
            return true
        }

        // 无损格式：内嵌封面/歌词会带来体积与平均码率的小幅浮动（通常 < 10%~20%），放宽至 45% 防误杀
        val brTooFar = localBr > 0 && cloudBr > 0 &&
            (abs(localBr - cloudBr).toDouble() / max(localBr, cloudBr).toDouble()) > 0.45
        val sizeTooFar = localSizeBytes > 0L && cloudSize > 0L &&
            (abs(localSizeBytes - cloudSize).toDouble() / max(localSizeBytes, cloudSize).toDouble()) > 0.45
        if (brTooFar && (localSizeBytes <= 0L || cloudSize <= 0L || sizeTooFar)) {
            return false
        }
        return true
    }

    private fun computeCandidateDistance(
        candidate: AvailableSongQuality,
        localBitrateKbps: Int,
        localSizeBytes: Long
    ): Double {
        var total = 0.0
        var weight = 0.0
        val cloudSize = candidate.fileSizeBytes
        if (localSizeBytes > 0L && cloudSize > 0L) {
            val sizeErr = abs(localSizeBytes - cloudSize).toDouble() / max(localSizeBytes, cloudSize).toDouble()
            total += sizeErr * 1.2
            weight += 1.2
        }
        val cloudBr = candidate.bitrateKbps
        if (localBitrateKbps > 0 && cloudBr > 0) {
            val brErr = abs(localBitrateKbps - cloudBr).toDouble() / max(localBitrateKbps, cloudBr).toDouble()
            total += brErr
            weight += 1.0
        }
        return if (weight > 0.0) total / weight else 1.0
    }

    fun formatSampleRate(sampleRateHz: Int): String? {
        if (sampleRateHz <= 0) return null
        return if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000}kHz"
        } else {
            String.format(Locale.US, "%.1fkHz", sampleRateHz / 1000f)
        }
    }

    fun formatSampleRateBitDepth(formatInfo: AudioFormatInfo): String? {
        val sr = formatSampleRate(formatInfo.sampleRateHz) ?: return null
        val bitDepth = formatInfo.bitDepthBits.takeIf { it > 0 } ?: return null
        return "$sr-${bitDepth}bit"
    }

    /**
     * 构造统一的音质展示文案：
     * - 成功匹配到网易云档位时：`<档位>-<采样率>-<位深>`（如 `无损-44.1kHz-24bit`、`Hi-Res-96kHz-24bit`）；
     * - 无法匹配歌曲或档位时：`<采样率>-<位深>`（如 `44.1kHz-24bit`）。
     */
    fun formatDisplayLabel(
        matchedBadge: AudioQualityBadge?,
        formatInfo: AudioFormatInfo
    ): String? {
        val spec = formatSampleRateBitDepth(formatInfo)
        return when {
            matchedBadge != null && spec != null -> "${matchedBadge.shortLabel}-$spec"
            matchedBadge != null -> matchedBadge.shortLabel
            spec != null -> spec
            else -> null
        }
    }

    fun buildLocalFeatureSnapshot(
        formatInfo: AudioFormatInfo,
        fallbackFormat: AudioFormat? = null,
        uriOrName: String? = null
    ): LocalAudioFeatureSnapshot {
        val mime = formatInfo.mimeType?.trim()?.lowercase().orEmpty()
        val ext = extractLowerExtension(uriOrName)

        val isDolby = isDolbyMime(mime) || ext in DOLBY_EXTENSIONS
        val isDsd = mime.contains("dsd") || mime.contains("dsf") || ext in DSD_EXTENSIONS

        val mimeLossless: Boolean? = when {
            isDolby -> false
            mime.isEmpty() -> null
            isLosslessMime(mime) -> true
            isLossyMime(mime) -> false
            else -> null
        }

        val extLossless: Boolean? = when {
            isDolby -> false
            ext in LOSSLESS_EXTENSIONS -> true
            ext in LOSSY_EXTENSIONS -> false
            else -> null
        }

        val fallbackLossless: Boolean? = when (fallbackFormat) {
            AudioFormat.FLAC -> true
            AudioFormat.MP3 -> false
            null -> null
        }

        val resolvedLossless = mimeLossless ?: extLossless ?: fallbackLossless ?: false
        val isKnownFormat = isDolby || mimeLossless != null || extLossless != null || fallbackLossless != null

        val safeChannels = if (formatInfo.channels > 0) formatInfo.channels else 2
        val safeBitDepth = if (formatInfo.bitDepthBits > 0) formatInfo.bitDepthBits else 16
        val safeSampleRate = formatInfo.sampleRateHz.coerceAtLeast(0)
        val safeBitrate = formatInfo.bitrateKbps.coerceAtLeast(0)

        return LocalAudioFeatureSnapshot(
            isDolbyCodec = isDolby,
            isLosslessFormat = resolvedLossless,
            isKnownFormat = isKnownFormat,
            isDsd = isDsd,
            bitDepthBits = safeBitDepth,
            sampleRateHz = safeSampleRate,
            channels = safeChannels,
            bitrateKbps = safeBitrate
        )
    }

    fun classifyLocal(
        formatInfo: AudioFormatInfo,
        fallbackFormat: AudioFormat? = null,
        uriOrName: String? = null
    ): AudioQualityBadge? {
        val snapshot = buildLocalFeatureSnapshot(
            formatInfo = formatInfo,
            fallbackFormat = fallbackFormat,
            uriOrName = uriOrName
        )
        return classifySnapshot(snapshot)
    }

    fun classifySnapshot(snapshot: LocalAudioFeatureSnapshot): AudioQualityBadge? {
        return localRules.firstOrNull { it.matches(snapshot) }?.badge
    }

    /**
     * 仅返回经过网易云准确匹配的音质档位；未匹配到本地曲目时返回 null，
     * 由上层按 `<采样率>-<位深>` 展示，不再对未知本地文件猜测平台档位。
     */
    fun classify(
        media: PlayableMedia?,
        formatInfo: AudioFormatInfo,
        cloudMatchedBadge: AudioQualityBadge? = null
    ): AudioQualityBadge? {
        if (media == null) return null
        return when (media) {
            is PlayableMedia.Online -> {
                fromOnlineLevel(formatInfo.qualityLevel) ?: cloudMatchedBadge
            }
            is PlayableMedia.LocalNcm -> {
                cloudMatchedBadge ?: fromOnlineLevel(formatInfo.qualityLevel)
            }
        }
    }

    private fun isDolbyMime(mime: String): Boolean {
        return mime.contains("eac3") ||
            mime.contains("ec-3") ||
            mime.contains("ac3") ||
            mime.contains("ac-3") ||
            mime.contains("ac4") ||
            mime.contains("ac-4") ||
            mime.contains("dolby")
    }

    private fun isLosslessMime(mime: String): Boolean {
        return mime.contains("flac") ||
            mime.contains("alac") ||
            mime.contains("wav") ||
            mime.contains("aiff") ||
            mime.contains("audio/raw") ||
            mime.contains("pcm") ||
            mime.contains("ape") ||
            mime.contains("dsd") ||
            mime.contains("dsf")
    }

    private fun isLossyMime(mime: String): Boolean {
        return mime.contains("mpeg") ||
            mime.contains("mp3") ||
            mime.contains("mp4a") ||
            mime.contains("aac") ||
            mime.contains("ogg") ||
            mime.contains("opus") ||
            mime.contains("vorbis") ||
            mime.contains("mp4") ||
            mime.contains("m4a") ||
            mime.contains("wma")
    }

    private fun extractLowerExtension(uriOrName: String?): String {
        if (uriOrName.isNullOrBlank()) return ""
        val decoded = runCatching { android.net.Uri.decode(uriOrName) }.getOrDefault(uriOrName)
        val clean = decoded.substringBefore('?').substringBefore('#')
        val leaf = clean.substringAfterLast('/').substringAfterLast(':')
        val dot = leaf.lastIndexOf('.')
        if (dot < 0 || dot == leaf.lastIndex) return ""
        return leaf.substring(dot + 1).lowercase()
    }

    private val LOSSLESS_CLOUD_QUALITIES = setOf(
        QualityLevel.JYMASTER,
        QualityLevel.JYEFFECT,
        QualityLevel.HIRES,
        QualityLevel.LOSSLESS
    )
    private val LOSSY_CLOUD_QUALITIES = setOf(
        QualityLevel.EXHIGH,
        QualityLevel.STANDARD,
        QualityLevel.VIVID
    )
    private val DSD_EXTENSIONS = setOf("dsf", "dff")
    private val DOLBY_EXTENSIONS = setOf("ec3", "eac3", "ac3", "ac4")
    private val LOSSLESS_EXTENSIONS = setOf("flac", "wav", "alac", "aiff", "aif", "ape", "dsf", "dff")
    private val LOSSY_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "opus", "wma")
}
