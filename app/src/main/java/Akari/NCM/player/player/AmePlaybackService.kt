package Akari.NCM.player.player

import Akari.NCM.player.MainActivity
import Akari.NCM.player.R
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.player.floating.FloatingLyricController
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * 前台媒体播放服务。
 * 共用 [AmePlayerEngine] 内部的 ExoPlayer 实例构建 [MediaSession]，
 * 通过 Media3 [DefaultMediaNotificationProvider] 与系统级 [MediaSession] 自动驱动
 * 系统媒体控制实时窗 / 超级岛 / 流体云 / 原子岛 / Now Bar（封面、进度条及上一曲/播放暂停/下一曲快捷控制）。
 */
@UnstableApi
@AndroidEntryPoint
class AmePlaybackService : MediaSessionService() {

    @Inject
    lateinit var playerEngine: AmePlayerEngine

    @Inject
    lateinit var floatingLyricController: FloatingLyricController

    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        val sessionPlayer = object : ForwardingPlayer(playerEngine.player) {
            override fun getAvailableCommands(): Player.Commands {
                val base = super.getAvailableCommands()
                return if (mediaItemCount > 0) {
                    base.buildUpon()
                        .add(Player.COMMAND_PLAY_PAUSE)
                        .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_TO_NEXT)
                        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                        .build()
                } else {
                    base
                }
            }

            override fun isCommandAvailable(command: Int): Boolean {
                if (mediaItemCount > 0 && (
                        command == Player.COMMAND_PLAY_PAUSE ||
                        command == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM ||
                        command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                        command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ||
                        command == Player.COMMAND_SEEK_TO_NEXT ||
                        command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                    )
                ) {
                    return true
                }
                return super.isCommandAvailable(command)
            }

            override fun hasPreviousMediaItem(): Boolean =
                mediaItemCount > 0 || super.hasPreviousMediaItem()

            override fun hasNextMediaItem(): Boolean =
                mediaItemCount > 0 || super.hasNextMediaItem()

            override fun play() {
                playerEngine.play()
            }

            override fun pause() {
                playerEngine.pause()
            }

            override fun seekTo(positionMs: Long) {
                playerEngine.seekTo(positionMs)
            }

            override fun seekToNext() {
                playerEngine.skipToNext()
            }

            override fun seekToNextMediaItem() {
                playerEngine.skipToNext()
            }

            override fun seekToPrevious() {
                playerEngine.skipToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                playerEngine.skipToPrevious()
            }

            override fun getPlaybackState(): Int {
                val state = super.getPlaybackState()
                // 当已加载媒体曲目时，若处于 IDLE 或 ENDED 停止状态，向 MediaSession 报告 STATE_READY，
                // 确保系统媒体控制组件在播放停止/暂停时持续驻留在系统锁屏与通知栏播放控件上，绝不自动消失
                return if ((state == Player.STATE_IDLE || state == Player.STATE_ENDED) && mediaItemCount > 0) {
                    Player.STATE_READY
                } else {
                    state
                }
            }
        }

        val session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra("open_player", true)
                    },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setBitmapLoader(CoilSessionBitmapLoader(this, serviceScope))
            .build()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_ame_status)
            }

        setMediaNotificationProvider(notificationProvider)

        mediaSession = session
        // 显式注册 MediaSession，确保 MediaNotificationManager 与系统媒体控制器（超级岛/流体云/实况窗）立即生效
        addSession(session)
        floatingLyricController.bindHost()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val isForegroundRequest = intent?.action == ACTION_START_FOREGROUND_PLAYBACK
        if (isForegroundRequest) {
            // 通过 MediaSessionService 原生 MediaStyle 通知晋升前台服务，
            // 严禁使用普通 NotificationCompat 覆盖 NOTIFICATION_ID，避免踢出系统媒体播放控件。
            mediaSession?.let { session ->
                onUpdateNotification(session, /* startInForegroundRequired = */ true)
            }
        }
        AppLogger.i(
            "[AME_SERVICE]",
            "onStartCommand action=${intent?.action}, fgRequest=$isForegroundRequest, mediaCount=${playerEngine.player.mediaItemCount}"
        )
        return START_STICKY
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val player = session.player
        val isInterTrackWaiting = playerEngine.isInterTrackWaitingActive
        val isActivelyPlaying = shouldKeepForeground(
            playWhenReady = player.playWhenReady,
            playbackState = player.playbackState,
            isInterTrackWaiting = isInterTrackWaiting
        )
        val requireForeground = startInForegroundRequired || isActivelyPlaying
        AppLogger.i(
            "[AME_SERVICE]",
            "onUpdateNotification req=$startInForegroundRequired -> effective=$requireForeground, playWhenReady=${player.playWhenReady}, state=${player.playbackState}, interTrackWaiting=$isInterTrackWaiting"
        )
        runCatching {
            super.onUpdateNotification(session, requireForeground)
        }.onFailure { e ->
            AppLogger.w("[AME_SERVICE]", "onUpdateNotification failed: ${e.message}", e)
            if (requireForeground) {
                ensureFallbackMediaStyleForeground(session)
            }
        }
    }

    private fun ensureFallbackMediaStyleForeground(session: MediaSession) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "媒体播放",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
            val current = playerEngine.currentMedia.value
            val contentIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("open_player", true)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_ame_status)
                .setContentTitle(current?.title?.ifBlank { "Ame Player" } ?: "Ame Player")
                .setContentText(current?.artist?.ifBlank { "正在播放" } ?: "正在播放")
                .setContentIntent(contentIntent)
                .setStyle(MediaStyleNotificationHelper.MediaStyle(session))
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()

            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        }.onFailure { e ->
            AppLogger.w("[AME_SERVICE]", "ensureFallbackMediaStyleForeground failed: ${e.message}", e)
        }
    }

    override fun onDestroy() {
        floatingLyricController.unbindHost()
        serviceScope.cancel()
        // 只释放 MediaSession，不释放 ExoPlayer（由 AmePlayerEngine 管理）
        mediaSession?.let {
            removeSession(it)
            it.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player ?: playerEngine.player
        val isActivelyPlaying = player.mediaItemCount > 0 &&
            shouldKeepForeground(
                playWhenReady = player.playWhenReady,
                playbackState = player.playbackState,
                isInterTrackWaiting = playerEngine.isInterTrackWaitingActive
            )

        if (isActivelyPlaying && ThemePrefs.keepPlayingOnTaskRemoved) {
            AppLogger.i("[AME_SERVICE]", "onTaskRemoved: active playback detected, keeping foreground service alive")
            return
        }

        super.onTaskRemoved(rootIntent)
        runCatching {
            playerEngine.pause()
            pauseAllPlayersAndStopSelf()
            stopForeground(STOP_FOREGROUND_REMOVE)
            mediaSession?.let {
                removeSession(it)
                it.release()
            }
            mediaSession = null
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    /**
     * 使用 Coil 与本地安全解码器为 MediaSession 加载非硬件封面 Bitmap，
     * 确保各定制系统（Xiaomi HyperOS 超级岛 / ColorOS 流体云 / OriginOS 原子岛 / One UI Now Bar）
     * 均能正常展示右侧高清封面并提取卡片动态背景色。
     */
    private class CoilSessionBitmapLoader(
        private val context: Context,
        private val scope: CoroutineScope
    ) : BitmapLoader {

        override fun supportsMimeType(mimeType: String): Boolean = true

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
            val future = SettableFuture.create<Bitmap>()
            scope.launch {
                val bitmap = MediaMetadataHelper.decodeSafeBitmap(data)
                if (bitmap != null) {
                    future.set(bitmap)
                } else {
                    AppLogger.w("[AME_ONLINE_PLAY]", "CoilSessionBitmapLoader.decodeBitmap failed (bytes=${data.size})")
                    future.setException(IllegalArgumentException("Failed to decode artwork byte array"))
                }
            }
            return future
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            val future = SettableFuture.create<Bitmap>()
            scope.launch {
                try {
                    val bitmap: Bitmap? = when (uri.scheme) {
                        "file" -> {
                            val file = File(uri.path ?: "")
                            if (file.exists()) {
                                val bytes = file.readBytes()
                                MediaMetadataHelper.decodeSafeBitmap(bytes).also { decoded ->
                                    if (decoded == null) {
                                        val headHex = bytes.take(8).joinToString("") { "%02x".format(it) }
                                        AppLogger.w(
                                            "[AME_ONLINE_PLAY]",
                                            "CoilSessionBitmapLoader.decodeSafeBitmap null for $uri (bytes=${bytes.size}, head=$headHex)"
                                        )
                                    }
                                }
                            } else null
                        }
                        "content" -> {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                MediaMetadataHelper.decodeSafeBitmap(stream.readBytes())
                            }
                        }
                        else -> {
                            val optimizedUrl = MediaMetadataHelper.optimizeNeteaseCoverUrl(uri.toString())
                            val request = ImageRequest.Builder(context)
                                .data(optimizedUrl)
                                .size(Size(512, 512))
                                .allowHardware(false)
                                .build()
                            (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                        }
                    }
                    if (bitmap != null) {
                        future.set(bitmap)
                    } else {
                        AppLogger.w("[AME_ONLINE_PLAY]", "CoilSessionBitmapLoader.loadBitmap returned null for $uri")
                        future.setException(IllegalStateException("Null bitmap loaded for $uri"))
                    }
                } catch (e: Exception) {
                    AppLogger.w("[AME_ONLINE_PLAY]", "CoilSessionBitmapLoader.loadBitmap failed for $uri: ${e.message}")
                    future.setException(e)
                }
            }
            return future
        }
    }

    companion object {
        const val CHANNEL_ID = "ame_playback"
        const val NOTIFICATION_ID = 2001
        const val ACTION_START_FOREGROUND_PLAYBACK = "Akari.NCM.player.action.START_FOREGROUND_PLAYBACK"

        internal fun shouldKeepForeground(
            playWhenReady: Boolean,
            playbackState: Int,
            isInterTrackWaiting: Boolean
        ): Boolean = (playWhenReady || isInterTrackWaiting) &&
            playbackState != Player.STATE_IDLE &&
            playbackState != Player.STATE_ENDED
    }
}
