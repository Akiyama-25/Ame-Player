package Akari.NCM.player.player.video

import kotlin.math.abs

enum class DynamicBgSourceType {
    NONE,
    DYNAMIC_COVER,
    OFFICIAL_MV
}

sealed class BgSyncAction {
    data object NoOp : BgSyncAction()
    data class SeekTo(val positionMs: Long) : BgSyncAction()
    data class AdjustSpeed(val speed: Float) : BgSyncAction()
    data object RestoreNormalSpeed : BgSyncAction()
}

/**
 * 播放页动态视频背景音画同步纯函数策略。
 * - 动态封面短片：静音无限循环，不做时间轴强同步（始终返回 NoOp）。
 * - 官方 MV：
 *   - 若 `|mvDurationMs - songDurationMs| <= 20_000L`，启用智能追帧：
 *     - `|diff| > 2_000L` → SeekTo(songPositionMs)
 *     - `300L < |diff| <= 2_000L` → 倍速微调至 1.05f（视频落后）或 0.95f（视频超前）
 *     - `|diff| <= 100L` 且当前倍速非 1.0f → RestoreNormalSpeed
 *   - 若时长差 `> 20_000L`（例如长剧情前奏 MV），放弃硬同步，自然循环播放避免画面频繁跳帧。
 */
object MvBgSyncPolicy {
    const val MAX_SYNCABLE_DURATION_DIFF_MS = 20_000L
    const val HARD_SEEK_THRESHOLD_MS = 2_000L
    const val SPEED_ADJUST_THRESHOLD_MS = 300L
    const val NORMAL_SPEED_RESTORE_THRESHOLD_MS = 100L
    const val CATCH_UP_SPEED = 1.05f
    const val SLOW_DOWN_SPEED = 0.95f

    fun isSyncEligible(
        sourceType: DynamicBgSourceType,
        mvDurationMs: Long,
        songDurationMs: Long
    ): Boolean {
        if (sourceType != DynamicBgSourceType.OFFICIAL_MV) return false
        if (mvDurationMs <= 0L || songDurationMs <= 0L) return false
        return abs(mvDurationMs - songDurationMs) <= MAX_SYNCABLE_DURATION_DIFF_MS
    }

    fun computeBgSyncAction(
        sourceType: DynamicBgSourceType,
        songPositionMs: Long,
        videoPositionMs: Long,
        songDurationMs: Long,
        videoDurationMs: Long,
        currentVideoSpeed: Float = 1.0f
    ): BgSyncAction {
        if (!isSyncEligible(sourceType, videoDurationMs, songDurationMs)) {
            return if (abs(currentVideoSpeed - 1.0f) > 0.001f) {
                BgSyncAction.RestoreNormalSpeed
            } else {
                BgSyncAction.NoOp
            }
        }

        val targetPos = songPositionMs.coerceIn(0L, videoDurationMs.coerceAtLeast(0L))
        val diff = targetPos - videoPositionMs // > 0 表示视频落后，< 0 表示视频超前
        val absDiff = abs(diff)

        return when {
            absDiff > HARD_SEEK_THRESHOLD_MS -> BgSyncAction.SeekTo(targetPos)
            absDiff > SPEED_ADJUST_THRESHOLD_MS -> {
                val desiredSpeed = if (diff > 0L) CATCH_UP_SPEED else SLOW_DOWN_SPEED
                if (abs(currentVideoSpeed - desiredSpeed) > 0.001f) {
                    BgSyncAction.AdjustSpeed(desiredSpeed)
                } else {
                    BgSyncAction.NoOp
                }
            }
            absDiff <= NORMAL_SPEED_RESTORE_THRESHOLD_MS && abs(currentVideoSpeed - 1.0f) > 0.001f -> {
                BgSyncAction.RestoreNormalSpeed
            }
            else -> BgSyncAction.NoOp
        }
    }
}
