package Akari.NCM.player.core.together

import java.net.URLDecoder
import kotlin.math.abs

/**
 * 解析后的邀请链接参数。
 */
data class ParsedListenInviteLink(
    val roomId: String,
    val inviterId: String?,
    val kind: ListenTogetherRoomKind
)

/**
 * 网易云一起听邀请链接、私信 nativeUrl 与易盾 v3 checkToken 解析工具（纯 Kotlin，便于 JVM 单元测试）。
 */
object ListenTogetherLinkParser {

    private val DUN_V3_REGEX = Regex("""null\(\[(\d+),\d+,"([^"]+)"\]\)""")
    private val ROOM_ID_REGEX = Regex("""(?:^|[?&])roomId=([^&#\s]+)""", RegexOption.IGNORE_CASE)
    private val INVITER_ID_REGEX = Regex("""(?:^|[?&])inviter(?:U?id|Id)=([^&#\s]+)""", RegexOption.IGNORE_CASE)
    private val IS_FLT_TRUE_REGEX = Regex("""(?:^|[?&])isFLT=true(?:$|[&#\s])""", RegexOption.IGNORE_CASE)
    private val PLAIN_ROOM_ID_REGEX = Regex("""^[A-Za-z0-9_-]{4,64}$""")

    /**
     * 解析易盾 v3 JSONP 响应：null([200,0,"<token>"])
     */
    fun parseDunCheckTokenV3(body: String): String? {
        val match = DUN_V3_REGEX.find(body.trim()) ?: return null
        if (match.groupValues[1] != "200") return null
        return match.groupValues[2].takeIf { it.isNotBlank() }
    }

    /**
     * 解析私信卡片 nativeUrl（常被双重 URL 编码）、H5 分享链接或纯 roomId。
     * 注意：isFLT=true 为网易云“跟听”协议，不适用本一起听流程，直接返回 null。
     */
    fun parseInviteOrRoomInput(
        rawInput: String,
        fallbackKind: ListenTogetherRoomKind = ListenTogetherRoomKind.DUO,
        fallbackInviterId: String? = null
    ): ParsedListenInviteLink? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val decoded = decodeRepeatedly(trimmed, maxRounds = 3)
        if (IS_FLT_TRUE_REGEX.containsMatchIn(decoded)) {
            return null
        }

        val roomIdFromQuery = ROOM_ID_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.trim()
        if (!roomIdFromQuery.isNullOrBlank()) {
            val inviter = INVITER_ID_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: fallbackInviterId?.takeIf { it.isNotBlank() }
            val detectedKind = when {
                decoded.contains("multishare", ignoreCase = true) ||
                    decoded.contains("multiListenTogether", ignoreCase = true) ||
                    decoded.contains("inviterUid=", ignoreCase = true) -> ListenTogetherRoomKind.MULTI
                decoded.contains("listenTogether", ignoreCase = true) ||
                    decoded.contains("listen-together", ignoreCase = true) -> ListenTogetherRoomKind.DUO
                else -> fallbackKind
            }
            return ParsedListenInviteLink(
                roomId = roomIdFromQuery,
                inviterId = inviter,
                kind = detectedKind
            )
        }

        if (PLAIN_ROOM_ID_REGEX.matches(trimmed)) {
            return ParsedListenInviteLink(
                roomId = trimmed,
                inviterId = fallbackInviterId?.takeIf { it.isNotBlank() },
                kind = fallbackKind
            )
        }

        return null
    }

    internal fun decodeRepeatedly(input: String, maxRounds: Int = 3): String {
        var current = input
        repeat(maxRounds) {
            val next = runCatching { URLDecoder.decode(current, "UTF-8") }.getOrDefault(current)
            if (next == current) return current
            current = next
        }
        return current
    }
}

/**
 * 播放进度漂移校正决策结果。
 */
sealed class DriftCorrectionAction {
    data object None : DriftCorrectionAction()
    data class HardSeek(val targetPositionMs: Long) : DriftCorrectionAction()
}

/**
 * 一起听播放进度外推与漂移校正策略（针对 Ame Player USB 独占 Bit-Perfect 模式专项优化）。
 */
object ListenTogetherSyncPolicy {
    const val NORMAL_HARD_SEEK_THRESHOLD_MS = 1_500L
    const val USB_BIT_PERFECT_HARD_SEEK_THRESHOLD_MS = 2_200L
    const val MIN_SEEK_COOLDOWN_MS = 3_000L

    /**
     * 基于单调时钟推算当前应处的目标播放位置。
     */
    fun estimateTargetPositionMs(
        anchorPositionMs: Long,
        anchorElapsedMs: Long,
        nowElapsedMs: Long,
        isPlaying: Boolean,
        durationMs: Long = 0L
    ): Long {
        val safeAnchor = anchorPositionMs.coerceAtLeast(0L)
        val rawTarget = if (isPlaying) {
            val delta = (nowElapsedMs - anchorElapsedMs).coerceAtLeast(0L)
            safeAnchor + delta
        } else {
            safeAnchor
        }
        return if (durationMs > 0L) rawTarget.coerceIn(0L, durationMs) else rawTarget
    }

    /**
     * 决定是否需要执行硬 seek 对齐。
     * 注意：在 USB 独占 Bit-Perfect 模式下采用更宽松的死区且绝不做变速重采样，
     * 避免破坏 bit-perfect 采样率直通或造成频繁音频中断。
     */
    fun evaluateDriftCorrection(
        localPositionMs: Long,
        targetPositionMs: Long,
        isUsbBitPerfect: Boolean,
        nowElapsedMs: Long,
        lastSeekElapsedMs: Long,
        forceAlign: Boolean = false
    ): DriftCorrectionAction {
        val driftMs = abs(localPositionMs - targetPositionMs)
        if (forceAlign) {
            return if (driftMs >= 250L) {
                DriftCorrectionAction.HardSeek(targetPositionMs.coerceAtLeast(0L))
            } else {
                DriftCorrectionAction.None
            }
        }

        if (lastSeekElapsedMs > 0L && (nowElapsedMs - lastSeekElapsedMs) < MIN_SEEK_COOLDOWN_MS) {
            return DriftCorrectionAction.None
        }

        val threshold = if (isUsbBitPerfect) {
            USB_BIT_PERFECT_HARD_SEEK_THRESHOLD_MS
        } else {
            NORMAL_HARD_SEEK_THRESHOLD_MS
        }

        return if (driftMs > threshold) {
            DriftCorrectionAction.HardSeek(targetPositionMs.coerceAtLeast(0L))
        } else {
            DriftCorrectionAction.None
        }
    }
}
