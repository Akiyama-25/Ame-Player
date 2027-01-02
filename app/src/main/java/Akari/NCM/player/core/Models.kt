package Akari.NCM.player.core

import kotlinx.serialization.Serializable

sealed class PlayableMedia {
    abstract val id: String
    abstract val title: String
    abstract val artist: String
    abstract val album: String
    abstract val coverUrl: String?
    abstract val durationMs: Long

    data class LocalNcm(
        override val id: String,
        override val title: String,
        override val artist: String,
        override val album: String,
        override val coverUrl: String? = null,
        override val durationMs: Long = 0L,
        val uri: String,  // content:// or file:// URI
        val format: AudioFormat = AudioFormat.MP3,
        override val isNcm: Boolean = false,  // true = needs NCM decryption
        val albumId: Long = 0L,
        val artistsList: List<NcmArtistBrief> = emptyList(),
        val hasEmbeddedNcmMetadata: Boolean = false
    ) : PlayableMedia()

    data class Online(
        override val id: String,
        override val title: String,
        override val artist: String,
        override val album: String,
        override val coverUrl: String? = null,
        override val durationMs: Long = 0L,
        val fee: Int = 0,
        val pl: Int? = null,
        val dl: Int? = null,
        val fl: Int? = null,
        val st: Int? = null,
        val alias: String? = null,
        val transName: String? = null,
        val matchedLyric: String? = null,
        val albumId: Long = 0L,
        val artistsList: List<NcmArtistBrief> = emptyList(),
        val mvId: Long = 0L,
        val isCloudDrive: Boolean = false,
        val isCloudUnmatched: Boolean = false,
        val cloudFileId: Long = 0L
    ) : PlayableMedia()

    val isLocal: Boolean get() = this is LocalNcm
    val isOnline: Boolean get() = this is Online
    open val isNcm: Boolean get() = false

    /**
     * 带副标题/翻译名的完整展示歌名。
     */
    val displayTitle: String get() {
        val sub = when (this) {
            is Online -> transName?.takeIf { it.isNotBlank() } ?: alias?.takeIf { it.isNotBlank() }
            else -> null
        }
        return if (!sub.isNullOrBlank() && !title.contains(sub)) "$title ($sub)" else title
    }

    fun encodeUri(): String = when (this) {
        is LocalNcm -> uri  // Return the original content:// or file:// URI directly
        is Online -> buildString {
            append(id)
            append("?fee=").append(fee)
            pl?.let { append("&pl=").append(it) }
            dl?.let { append("&dl=").append(it) }
            fl?.let { append("&fl=").append(it) }
            st?.let { append("&st=").append(it) }
        }
    }
}

enum class AudioFormat(val mimeType: String, val extension: String) {
    MP3("audio/mpeg", "mp3"),
    FLAC("audio/flac", "flac")
}

@Serializable
enum class VipTier(val level: Int, val label: String, val badgeText: String) {
    NONE(0, "普通用户", ""),
    VIP(1, "黑胶 VIP", "VIP"),
    SVIP(2, "黑胶 SVIP", "SVIP")
}

@Serializable
data class NcmArtistBrief(
    val id: Long = 0L,
    val name: String
)

fun PlayableMedia.extractArtistCandidates(): List<NcmArtistBrief> {
    val explicit = when (this) {
        is PlayableMedia.Online -> artistsList
        is PlayableMedia.LocalNcm -> artistsList
    }
    if (explicit.isNotEmpty()) {
        return explicit.filter { it.name.isNotBlank() }
    }
    return artist.split('/', ',')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .map { NcmArtistBrief(id = 0L, name = it) }
}

enum class QualityLevel(
    val value: String,
    val label: String,
    val description: String = "",
    val requiredVipTier: VipTier = VipTier.NONE,
    val isSpecial: Boolean = false
) {
    // ── 特殊音质（位于列表最上端，按特殊链路排序）──
    DOLBY("dolby", "杜比全景音", "Dolby Atmos · 三维空间全景音效", VipTier.SVIP, isSpecial = true),
    VIVID("vivid", "臻音全景音", "空间全景臻音 · 沉浸式全景声场", VipTier.SVIP, isSpecial = true),
    SKY("sky", "沉浸环绕音", "多声道沉浸环绕声场体验", VipTier.SVIP, isSpecial = true),

    // ── 普通音质（按高品质到低品质排序）──
    JYMASTER("jymaster", "超清母带", "24-bit / 192 kHz · 录音室母带级重制", VipTier.SVIP, isSpecial = false),
    JYEFFECT("jyeffect", "高清臻音", "24-bit / 96 kHz · 高清空间臻音增强", VipTier.VIP, isSpecial = false),
    HIRES("hires", "Hi-Res 高解析", "FLAC 24-bit / up to 192 kHz · 高解析度无损音频", VipTier.VIP, isSpecial = false),
    LOSSLESS("lossless", "无损音质 (FLAC)", "FLAC 16-bit / 44.1 kHz · CD 级无损音质", VipTier.VIP, isSpecial = false),
    EXHIGH("exhigh", "极高音质 (320k)", "320 kbps MP3 · 高保真立体声，均衡推荐", VipTier.NONE, isSpecial = false),
    STANDARD("standard", "标准音质", "128 kbps MP3 · 极速缓冲与节省流量", VipTier.NONE, isSpecial = false);

    companion object {
        /** 普通音质回退链路：超清母带 > 高清臻音 > Hi-Res > 无损 > 极高 > 标准 */
        val NORMAL_CHAIN: List<QualityLevel> = listOf(
            JYMASTER,
            JYEFFECT,
            HIRES,
            LOSSLESS,
            EXHIGH,
            STANDARD
        )

        /** 特殊音质回退链路：杜比全景音 > 臻音全景音 > 沉浸环绕音 */
        val SPECIAL_CHAIN: List<QualityLevel> = listOf(
            DOLBY,
            VIVID,
            SKY
        )

        /** 特殊音质回退到普通链路的允许起点选项：高清臻音 / Hi-Res / 无损 */
        val SPECIAL_FALLBACK_OPTIONS: List<QualityLevel> = listOf(
            JYEFFECT,
            HIRES,
            LOSSLESS
        )

        val DEFAULT_SPECIAL_FALLBACK: QualityLevel = HIRES

        /** 音质选项统一展示顺序：特殊音质在最上端，普通音质由高到低排列 */
        val DISPLAY_ORDERED: List<QualityLevel> = SPECIAL_CHAIN + NORMAL_CHAIN

        fun displayOrderIndex(level: QualityLevel): Int {
            val idx = DISPLAY_ORDERED.indexOf(level)
            return if (idx >= 0) idx else Int.MAX_VALUE
        }

        fun fromValueOrNull(value: String?): QualityLevel? {
            val normalized = value?.trim()?.lowercase() ?: return null
            if (normalized.isEmpty()) return null
            return entries.find { it.value.equals(normalized, ignoreCase = true) }
        }

        fun fromValue(value: String): QualityLevel {
            return fromValueOrNull(value) ?: EXHIGH
        }

        fun displayLabelFor(rawLevel: String?): String {
            return when (rawLevel?.trim()?.lowercase()) {
                "standard" -> STANDARD.label
                "higher" -> "较高音质 (192k)"
                "exhigh" -> EXHIGH.label
                "lossless" -> LOSSLESS.label
                "hires" -> HIRES.label
                "jyeffect" -> JYEFFECT.label
                "vivid" -> VIVID.label
                "dolby" -> DOLBY.label
                "sky" -> SKY.label
                "jymaster" -> JYMASTER.label
                else -> rawLevel?.takeIf { it.isNotBlank() } ?: EXHIGH.label
            }
        }
    }
}


@Serializable
data class NcmMetadata(
    val musicId: Long = 0L,
    val musicName: String = "Unknown",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val albumPic: String = "",
    val format: String = "",
    val duration: Long = 0L
)
