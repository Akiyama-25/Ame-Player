package Akari.NCM.player.player.floating

import Akari.NCM.player.R
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.ui.floating.FloatingLyricOverlayContent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * 悬浮窗窗口标志计算纯函数（便于单元测试验证锁定穿透标志）。
 */
fun computeFloatingLyricWindowFlags(isLocked: Boolean): Int {
    val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
    return if (isLocked) {
        baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    } else {
        baseFlags
    }
}

/**
 * 悬浮窗是否应当展示的决策纯函数（综合用户开关、权限、亮屏、暂停自动隐藏、播放页避让与 MV 页避让）。
 */
fun shouldShowFloatingLyricOverlay(
    enabled: Boolean,
    hasOverlayPermission: Boolean,
    isScreenInteractive: Boolean,
    isSuppressedByMv: Boolean,
    isInPlayerScreen: Boolean,
    autoHideInPlayerScreen: Boolean,
    isHiddenByPauseTimeout: Boolean
): Boolean {
    if (!enabled || !hasOverlayPermission || !isScreenInteractive || isSuppressedByMv) return false
    if (isInPlayerScreen && autoHideInPlayerScreen) return false
    if (isHiddenByPauseTimeout) return false
    return true
}

/**
 * 桌面歌词悬浮窗核心控制器。
 * 由 [Akari.NCM.player.player.AmePlaybackService] 绑定生命周期保活，
 * 负责 WindowManager 窗口创建/销毁、拖拽缩放持久化、锁定穿透、熄屏停帧、通知栏解锁通道与 MV/播放页智能避让。
 */
@Singleton
class FloatingLyricController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playerEngine: AmePlayerEngine
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager: WindowManager? =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var overlayView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var stateObserverJob: Job? = null
    private var pauseHideJob: Job? = null
    private var isBoundToHost = false
    private var isReceiverRegistered = false

    private val _isSuppressedByMv = MutableStateFlow(false)
    val isSuppressedByMv: StateFlow<Boolean> = _isSuppressedByMv.asStateFlow()

    private val _isInPlayerScreen = MutableStateFlow(false)
    private val _isScreenInteractive = MutableStateFlow(true)
    private val _isHiddenByPauseTimeout = MutableStateFlow(false)

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    _isScreenInteractive.value = false
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    _isScreenInteractive.value = true
                }
                ACTION_UNLOCK_FLOATING_LYRIC -> {
                    setLocked(false)
                }
            }
        }
    }

    fun hasOverlayPermission(): Boolean {
        return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    fun createOverlayPermissionIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun bindHost() {
        if (isBoundToHost) {
            refreshOverlayState()
            return
        }
        isBoundToHost = true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        _isScreenInteractive.value = pm?.isInteractive != false
        registerSystemReceiver()
        startStateObservers()
        refreshOverlayState()
    }

    fun unbindHost() {
        if (!isBoundToHost) return
        isBoundToHost = false
        stateObserverJob?.cancel()
        stateObserverJob = null
        pauseHideJob?.cancel()
        pauseHideJob = null
        unregisterSystemReceiver()
        cancelUnlockNotification()
        removeOverlayWindow()
        playerEngine.isFloatingLyricActive = false
    }

    fun setEnabled(enabled: Boolean) {
        ThemePrefs.floatingLyricEnabled = enabled
        if (enabled && !isBoundToHost) {
            bindHost()
        } else {
            refreshOverlayState()
        }
    }

    fun setLocked(locked: Boolean) {
        ThemePrefs.floatingLyricLocked = locked
        if (locked) {
            ThemePrefs.floatingLyricExpanded = false
            showUnlockNotification()
        } else {
            cancelUnlockNotification()
        }
        updateWindowLockFlags(locked)
    }

    fun setSuppressedByMv(suppressed: Boolean) {
        _isSuppressedByMv.value = suppressed
        refreshOverlayState()
    }

    fun setPlayerScreenVisible(visible: Boolean) {
        _isInPlayerScreen.value = visible
        refreshOverlayState()
    }

    private fun startStateObservers() {
        stateObserverJob?.cancel()
        stateObserverJob = mainScope.launch {
            launch {
                combine(
                    playerEngine.isPlaying,
                    ThemePrefs.floatingLyricAutoHideOnPauseFlow
                ) { playing, autoHide ->
                    playing to autoHide
                }.collect { (playing, autoHide) ->
                    pauseHideJob?.cancel()
                    if (playing || !autoHide) {
                        _isHiddenByPauseTimeout.value = false
                    } else {
                        pauseHideJob = launch {
                            delay(PAUSE_AUTO_HIDE_DELAY_MS)
                            _isHiddenByPauseTimeout.value = true
                        }
                    }
                }
            }

            launch {
                combine(
                    ThemePrefs.floatingLyricEnabledFlow,
                    ThemePrefs.floatingLyricLockedFlow,
                    ThemePrefs.floatingLyricAutoHideInPlayerScreenFlow,
                    _isScreenInteractive,
                    _isSuppressedByMv,
                    _isInPlayerScreen,
                    _isHiddenByPauseTimeout
                ) { values ->
                    val enabled = values[0] as Boolean
                    val locked = values[1] as Boolean
                    val autoHidePlayer = values[2] as Boolean
                    val interactive = values[3] as Boolean
                    val suppressedMv = values[4] as Boolean
                    val inPlayer = values[5] as Boolean
                    val pauseHidden = values[6] as Boolean
                    OverlayVisibilitySnapshot(
                        enabled = enabled,
                        locked = locked,
                        autoHidePlayer = autoHidePlayer,
                        interactive = interactive,
                        suppressedMv = suppressedMv,
                        inPlayer = inPlayer,
                        pauseHidden = pauseHidden
                    )
                }.collect { snap ->
                    applyVisibilitySnapshot(snap)
                }
            }
        }
    }

    private data class OverlayVisibilitySnapshot(
        val enabled: Boolean,
        val locked: Boolean,
        val autoHidePlayer: Boolean,
        val interactive: Boolean,
        val suppressedMv: Boolean,
        val inPlayer: Boolean,
        val pauseHidden: Boolean
    )

    private fun refreshOverlayState() {
        mainScope.launch {
            applyVisibilitySnapshot(
                OverlayVisibilitySnapshot(
                    enabled = ThemePrefs.floatingLyricEnabled,
                    locked = ThemePrefs.floatingLyricLocked,
                    autoHidePlayer = ThemePrefs.floatingLyricAutoHideInPlayerScreen,
                    interactive = _isScreenInteractive.value,
                    suppressedMv = _isSuppressedByMv.value,
                    inPlayer = _isInPlayerScreen.value,
                    pauseHidden = _isHiddenByPauseTimeout.value
                )
            )
        }
    }

    private fun applyVisibilitySnapshot(snap: OverlayVisibilitySnapshot) {
        val hasPerm = hasOverlayPermission()
        if (!snap.enabled || !hasPerm) {
            cancelUnlockNotification()
            removeOverlayWindow()
            playerEngine.isFloatingLyricActive = false
            return
        }

        val visible = shouldShowFloatingLyricOverlay(
            enabled = snap.enabled,
            hasOverlayPermission = hasPerm,
            isScreenInteractive = snap.interactive,
            isSuppressedByMv = snap.suppressedMv,
            isInPlayerScreen = snap.inPlayer,
            autoHideInPlayerScreen = snap.autoHidePlayer,
            isHiddenByPauseTimeout = snap.pauseHidden
        )

        playerEngine.isFloatingLyricActive = visible

        if (visible) {
            ensureOverlayWindowAttached()
            overlayView?.visibility = View.VISIBLE
            lifecycleOwner?.onResume()
            updateWindowLockFlags(snap.locked)
            if (snap.locked) showUnlockNotification() else cancelUnlockNotification()
        } else {
            overlayView?.visibility = View.GONE
            lifecycleOwner?.onStop()
        }
    }

    private fun ensureOverlayWindowAttached() {
        if (overlayView != null) return
        val wm = windowManager ?: return
        if (!hasOverlayPermission()) return

        val owner = OverlayLifecycleOwner().apply { onCreate() }
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val displayHeight = context.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val yFraction = if (isLandscape) ThemePrefs.floatingLyricLandscapeYFraction else ThemePrefs.floatingLyricPortraitYFraction

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            computeFloatingLyricWindowFlags(ThemePrefs.floatingLyricLocked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (displayHeight * yFraction).roundToInt()
        }

        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val media by playerEngine.currentMedia.collectAsState()
                val currentLine by playerEngine.currentLyricState.collectAsState()
                val lyricsResult by playerEngine.currentLyricsResult.collectAsState()
                val playing by playerEngine.isPlaying.collectAsState()
                val posMs by playerEngine.currentPositionMs.collectAsState()
                val durMs by playerEngine.durationMs.collectAsState()

                FloatingLyricOverlayContent(
                    currentMedia = media,
                    currentLine = currentLine,
                    allLines = lyricsResult.lines,
                    isPlaying = playing,
                    positionMs = posMs,
                    durationMs = durMs,
                    onDragWindowBy = { dx, dy -> dragWindowBy(dx, dy) },
                    onResizeCompactBy = { dwDp, dhDp ->
                        ThemePrefs.floatingLyricCompactWidthDp = (ThemePrefs.floatingLyricCompactWidthDp + dwDp).coerceIn(200f, 440f)
                        ThemePrefs.floatingLyricCompactHeightDp = (ThemePrefs.floatingLyricCompactHeightDp + dhDp).coerceIn(44f, 180f)
                    },
                    onToggleExpanded = {
                        ThemePrefs.floatingLyricExpanded = !ThemePrefs.floatingLyricExpanded
                    },
                    onLockOverlay = { setLocked(true) },
                    onCloseOverlay = { setEnabled(false) },
                    onTogglePlayPause = { playerEngine.togglePlayPause() },
                    onSkipPrevious = { playerEngine.skipToPrevious() },
                    onSkipNext = { playerEngine.skipToNext() },
                    onSeekTo = { target -> playerEngine.seekTo(target) }
                )
            }
        }

        runCatching {
            wm.addView(view, params)
            overlayView = view
            lifecycleOwner = owner
            layoutParams = params
            owner.onResume()
        }.onFailure { e ->
            AppLogger.w("[AME_FLOATING_LYRIC]", "Failed to attach overlay window: ${e.message}")
            owner.onDestroy()
        }
    }

    private fun dragWindowBy(dx: Float, dy: Float) {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics
        val minY = (metrics.heightPixels * 0.03f).roundToInt()
        val maxY = (metrics.heightPixels * 0.85f).roundToInt()
        params.x = (params.x + dx.roundToInt()).coerceIn(-metrics.widthPixels / 2, metrics.widthPixels / 2)
        params.y = (params.y + dy.roundToInt()).coerceIn(minY, maxY)
        runCatching { wm.updateViewLayout(view, params) }

        val fraction = (params.y.toFloat() / metrics.heightPixels.coerceAtLeast(1)).coerceIn(0.02f, 0.85f)
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape) {
            ThemePrefs.floatingLyricLandscapeYFraction = fraction
        } else {
            ThemePrefs.floatingLyricPortraitYFraction = fraction
        }
    }

    private fun updateWindowLockFlags(locked: Boolean) {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val newFlags = computeFloatingLyricWindowFlags(locked)
        if (params.flags != newFlags) {
            params.flags = newFlags
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    private fun removeOverlayWindow() {
        val wm = windowManager
        val view = overlayView
        overlayView = null
        layoutParams = null
        lifecycleOwner?.onDestroy()
        lifecycleOwner = null
        if (wm != null && view != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
    }

    private fun showUnlockNotification() {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(UNLOCK_CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    UNLOCK_CHANNEL_ID,
                    "桌面歌词快捷解锁",
                    NotificationManager.IMPORTANCE_MIN
                ).apply { setShowBadge(false) }
                nm.createNotificationChannel(ch)
            }
            val unlockIntent = Intent(ACTION_UNLOCK_FLOATING_LYRIC).setPackage(context.packageName)
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                UNLOCK_NOTIFICATION_ID,
                unlockIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, UNLOCK_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_ame_status)
                .setContentTitle("桌面歌词已锁定")
                .setContentText("点击此处解锁桌面歌词悬浮窗")
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .build()
            nm.notify(UNLOCK_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelUnlockNotification() {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(UNLOCK_NOTIFICATION_ID)
        }
    }

    private fun registerSystemReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(ACTION_UNLOCK_FLOATING_LYRIC)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                systemReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true
        }
    }

    private fun unregisterSystemReceiver() {
        if (!isReceiverRegistered) return
        runCatching { context.unregisterReceiver(systemReceiver) }
        isReceiverRegistered = false
    }

    companion object {
        const val ACTION_UNLOCK_FLOATING_LYRIC = "Akari.NCM.player.action.UNLOCK_FLOATING_LYRIC"
        private const val UNLOCK_CHANNEL_ID = "ame_floating_lyric_unlock"
        private const val UNLOCK_NOTIFICATION_ID = 2008
        private const val PAUSE_AUTO_HIDE_DELAY_MS = 10_000L
    }
}
