package Akari.NCM.player.player.floating

import Akari.NCM.player.R
import Akari.NCM.player.data.ThemePrefs
import android.app.PendingIntent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 系统控制中心「桌面歌词」快捷磁贴。
 * - 未开启时点击开启悬浮窗（若未授予悬浮窗权限则跳转系统授权页）；
 * - 锁定态下点击直接解锁（副标题提示「已锁定 · 点击解锁」）；
 * - 开启且未锁定时点击关闭悬浮窗。
 */
@UnstableApi
@AndroidEntryPoint
class FloatingLyricTileService : TileService() {

    @Inject
    lateinit var floatingLyricController: FloatingLyricController

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val enabled = ThemePrefs.floatingLyricEnabled
        val locked = ThemePrefs.floatingLyricLocked

        when {
            !enabled -> {
                if (!floatingLyricController.hasOverlayPermission()) {
                    val intent = floatingLyricController.createOverlayPermissionIntent()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val pi = PendingIntent.getActivity(
                            this,
                            201,
                            intent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                        )
                        startActivityAndCollapse(pi)
                    } else {
                        @Suppress("DEPRECATION")
                        startActivityAndCollapse(intent)
                    }
                    return
                }
                floatingLyricController.setEnabled(true)
            }
            locked -> {
                floatingLyricController.setLocked(false)
            }
            else -> {
                floatingLyricController.setEnabled(false)
            }
        }
        syncTileState()
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val enabled = ThemePrefs.floatingLyricEnabled
        val locked = ThemePrefs.floatingLyricLocked
        val hasPermission = floatingLyricController.hasOverlayPermission()

        tile.icon = Icon.createWithResource(this, R.drawable.ic_ame_status)
        tile.label = "桌面歌词"
        tile.state = if (enabled && hasPermission) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasPermission -> "需要悬浮窗权限"
                enabled && locked -> "已锁定 · 点击解锁"
                enabled -> "已开启"
                else -> "已关闭"
            }
        }
        tile.updateTile()
    }
}
