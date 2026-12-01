package Akari.NCM.player.core.recognition

import Akari.NCM.player.core.PlayableMedia

/**
 * 听歌识曲音频来源模式
 */
enum class AudioRecognitionSource(val label: String) {
    MICROPHONE("环境音"),
    INTERNAL_PLAYBACK("设备内录"),
    MEDIA_FILE("音视频文件")
}

/**
 * 网易云听歌识曲单条命中结果
 */
data class RecognizedSongMatch(
    val song: PlayableMedia.Online,
    val startTimeMs: Long = 0L,
    val score: Double? = null
)

/**
 * 网易云 `/api/music/audio/match` 接口解析结果
 */
data class AudioMatchApiResult(
    val matches: List<RecognizedSongMatch> = emptyList(),
    val httpStatus: Int = 200,
    val apiCode: Int = 200,
    val message: String? = null
)

/**
 * 本地音视频文件元信息与波形预览数据（供 15 秒内自由裁剪 UI 使用）
 */
data class TrimmedMediaInfo(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val durationMs: Long,
    val sampleRate: Int,
    val channelCount: Int,
    val waveformAmplitudes: List<Float>
)

/**
 * 解码后的单声道浮点 PCM 音频片段
 */
data class DecodedAudioClip(
    val pcm: FloatArray,
    val sampleRate: Int,
    val durationSec: Double
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodedAudioClip) return false
        return sampleRate == other.sampleRate &&
            durationSec == other.durationSec &&
            pcm.contentEquals(other.pcm)
    }

    override fun hashCode(): Int {
        var result = pcm.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + durationSec.hashCode()
        return result
    }
}
