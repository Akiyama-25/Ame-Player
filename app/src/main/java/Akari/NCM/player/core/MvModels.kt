package Akari.NCM.player.core

import kotlinx.serialization.Serializable

enum class MvResolution(
    val value: Int,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    P1080(1080, "1080P 超清", "1080P", "全高清画质 · 最佳观影细节"),
    P720(720, "720P 高清", "720P", "高清画质 · 清晰度与加载速度均衡"),
    P480(480, "480P 标清", "480P", "流畅画质 · 节省移动网络流量"),
    P240(240, "240P 极速", "240P", "极低码率 · 弱网环境秒开");

    companion object {
        val ORDERED_DESC: List<MvResolution> = listOf(P1080, P720, P480, P240)

        fun fromValue(br: Int): MvResolution = entries.find { it.value == br } ?: P1080

        /**
         * 按用户期望清晰度向下回退匹配可用最高档位；
         * 若所有可用档位均高于期望，则取最低可用档。
         */
        fun resolveBestAvailable(preferred: MvResolution, availableBrs: List<Int>): Int {
            val sorted = availableBrs.filter { it > 0 }.distinct().sortedDescending()
            if (sorted.isEmpty()) return preferred.value
            return sorted.firstOrNull { it <= preferred.value } ?: sorted.last()
        }
    }
}

@Serializable
data class MvDetail(
    val id: Long,
    val name: String,
    val artistName: String,
    val artistId: Long = 0L,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val playCount: Long = 0L,
    val publishTime: String = "",
    val description: String = "",
    val availableResolutions: List<Int> = emptyList()
)

@Serializable
data class MvStreamUrl(
    val mvId: Long,
    val url: String,
    val resolution: Int,
    val sizeBytes: Long = 0L,
    val fee: Int = 0
)

@Serializable
data class SongDynamicCover(
    val songId: String,
    val videoUrl: String,
    val durationMs: Long = 0L
)
