package Akari.NCM.player.data.recognition

import Akari.NCM.player.MainActivity
import Akari.NCM.player.R
import Akari.NCM.player.core.AppLogger
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 专用于设备内播放音频捕获（`AudioPlaybackCapture`）的前台服务。
 *
 * Android 10+ 要求 `AudioPlaybackCapture` 关联 `MediaProjection`，
 * Android 14+ (API 34+) 强制要求在调用 `getMediaProjection()` 之前启动
 * `foregroundServiceType="mediaProjection"` 前台服务并注册 `MediaProjection.Callback`。
 * 识别结束或取消后会立即释放投影并自动停止服务，绝不驻留后台。
 */
class AudioCaptureForegroundService : Service() {

    private var activeProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseProjection()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                ensureChannel()
                val notification = buildNotification()
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } catch (e: Exception) {
                    AppLogger.e(TAG, "Failed to enter foreground for MediaProjection", e)
                    pendingResult?.complete(null)
                    pendingResult = null
                    stopSelf()
                    return START_NOT_STICKY
                }

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    AppLogger.w(TAG, "Invalid MediaProjection resultCode=$resultCode")
                    pendingResult?.complete(null)
                    pendingResult = null
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }

                try {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(resultCode, resultData)
                    if (projection == null) {
                        pendingResult?.complete(null)
                        pendingResult = null
                        stopForegroundCompat()
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    val cb = object : MediaProjection.Callback() {
                        override fun onStop() {
                            AppLogger.i(TAG, "MediaProjection stopped by system/user")
                            onProjectionRevoked?.invoke()
                            releaseProjection()
                            stopForegroundCompat()
                            stopSelf()
                        }
                    }
                    projection.registerCallback(cb, Handler(Looper.getMainLooper()))
                    activeProjection = projection
                    projectionCallback = cb
                    pendingResult?.complete(projection)
                    pendingResult = null
                } catch (e: Exception) {
                    AppLogger.e(TAG, "Failed to acquire MediaProjection", e)
                    pendingResult?.complete(null)
                    pendingResult = null
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseProjection()
        pendingResult?.complete(null)
        pendingResult = null
        super.onDestroy()
    }

    private fun releaseProjection() {
        val proj = activeProjection
        val cb = projectionCallback
        activeProjection = null
        projectionCallback = null
        if (proj != null) {
            runCatching {
                if (cb != null) proj.unregisterCallback(cb)
            }
            runCatching { proj.stop() }
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "听歌识曲设备内录",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "捕获设备内部播放音频以进行听歌识曲，识别结束后自动关闭"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ame_status)
            .setContentTitle("听歌识曲中")
            .setContentText("正在捕获设备内部播放音频...")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .build()
    }

    companion object {
        private const val TAG = "AME_AUDIO_CAPTURE_SVC"
        private const val CHANNEL_ID = "ame_audio_recognition"
        private const val NOTIFICATION_ID = 4107

        private const val ACTION_START = "Akari.NCM.player.action.START_AUDIO_CAPTURE"
        private const val ACTION_STOP = "Akari.NCM.player.action.STOP_AUDIO_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        private var isRunning: Boolean = false

        @Volatile
        private var pendingResult: CompletableDeferred<MediaProjection?>? = null

        @Volatile
        private var onProjectionRevoked: (() -> Unit)? = null

        suspend fun acquireProjection(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            onRevoked: () -> Unit = {}
        ): MediaProjection? {
            pendingResult?.cancel()
            val deferred = CompletableDeferred<MediaProjection?>()
            pendingResult = deferred
            onProjectionRevoked = onRevoked
            isRunning = true

            val intent = Intent(context, AudioCaptureForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            ContextCompat.startForegroundService(context, intent)
            val result = withTimeoutOrNull(8_000L) { deferred.await() }
            if (result == null) {
                isRunning = false
            }
            return result
        }

        fun stop(context: Context) {
            onProjectionRevoked = null
            pendingResult?.complete(null)
            pendingResult = null
            if (!isRunning) return
            isRunning = false
            runCatching {
                val intent = Intent(context, AudioCaptureForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}
