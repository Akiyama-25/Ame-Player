package Akari.NCM.player.player.video

import kotlin.math.abs

enum class DynamicBgSourceType {
    NONE,
    DYNAMIC_COVER,
    OFFICIAL_MV
}

enum class PlayerVisualMode {
    AUDIO_COVER,
    CANVAS,
    INLINE_MV
}

/**
 * 播放页视觉呈现模式纯函数判定（单解码器互斥）：
 * - 优先判定同页 16:9 内嵌 MV（进入后立即压制 Canvas 与静态封面）
 * - 其次仅当动态背景开启、非歌词展开态且首帧已渲染时进入 Canvas 9:16 铺底态（隐藏 1:1 静态封面）
 * - 其余情况一律回退为标准 1:1 专辑封面态，避免无片源或首帧未就绪时出现空白区
 */
internal fun resolvePlayerVisualMode(
    isInlineMvRequested: Boolean,
    hasActiveMv: Boolean,
    isDynamicVideoModeEnabled: Boolean,
    isCanvasFirstFrameRendered: Boolean,
    isLyricsExpanded: Boolean,
    dynamicBgSourceType: DynamicBgSourceType = DynamicBgSourceType.DYNAMIC_COVER
): PlayerVisualMode = when {
    isInlineMvRequested && hasActiveMv -> PlayerVisualMode.INLINE_MV
    !isLyricsExpanded &&
        isDynamicVideoModeEnabled &&
        isCanvasFirstFrameRendered &&
        dynamicBgSourceType == DynamicBgSourceType.DYNAMIC_COVER -> PlayerVisualMode.CANVAS
    else -> PlayerVisualMode.AUDIO_COVER
}

/**
 * 顶部 Canvas 快捷开关胶囊显隐判定：
 * 仅在非歌词展开、非歌词复制、非内嵌 MV 且当前曲目确实具备可用 Canvas / 动态背景素材时显示。
 */
internal fun shouldShowTopCanvasToggle(
    isLyricsMode: Boolean,
    isLyricCopyMode: Boolean,
    isInlineMvVisual: Boolean,
    hasCanvasAsset: Boolean
): Boolean = !isLyricsMode && !isLyricCopyMode && !isInlineMvVisual && hasCanvasAsset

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
    const val INITIAL_SYNC_SEEK_THRESHOLD_MS = 250L
    const val MAX_INITIAL_SYNC_ATTEMPTS = 2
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
        currentVideoSpeed: Float = 1.0f,
        hardSeekThresholdMs: Long = HARD_SEEK_THRESHOLD_MS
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
            absDiff > hardSeekThresholdMs -> BgSyncAction.SeekTo(targetPos)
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
