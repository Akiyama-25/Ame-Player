package Akari.NCM.player.player.video

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioQualityClassifier
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.data.DynamicBgSourcePriority
import Akari.NCM.player.data.PlayerBackgroundMode
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.AmePlayerEngine
import android.content.Context
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class DynamicBgUiState(
    val activeSongId: String? = null,
    val sourceType: DynamicBgSourceType = DynamicBgSourceType.NONE,
    val isFirstFrameRendered: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isVideoReady: Boolean = false
)

internal data class DynamicBgTrackTarget(
    val songId: String,
    val knownMvId: Long
)

/**
 * 为动态视频背景解析可用的网易云歌曲 ID 与已知 MV ID。
 * 同时兼容在线流曲目 ([PlayableMedia.Online]) 以及云端歌单中的本地已下载曲目 ([PlayableMedia.LocalNcm])。
 */
internal fun resolveDynamicBgTrackTarget(
    media: PlayableMedia?,
    playlistSourceType: PlaylistSourceType,
    fallbackSongId: String? = null
): DynamicBgTrackTarget? {
    val songId = AudioQualityClassifier.extractValidNcmSongId(
        media = media,
        playlistSourceType = playlistSourceType,
        downloadedSongId = fallbackSongId
    ) ?: return null
    val knownMvId = (media as? PlayableMedia.Online)?.mvId?.takeIf { it > 0L } ?: 0L
    return DynamicBgTrackTarget(songId = songId, knownMvId = knownMvId)
}

/**
 * 播放页 Spotify 式动态视频背景控制器。
 * - 使用完全禁音轨（C.TRACK_TYPE_AUDIO disabled + volume=0f + handleAudioFocus=false）的独立 ExoPlayer，
 *   对 AmePlayerEngine 无损输出、USB 独占直通与系统音频焦点 100% 零影响；
 * - 仅在 PlayerScreen 可见且未进入独立 MV 页时解码，收起或切后台 3 秒后立即 clearMediaItems 释放硬解资源。
 */
@UnstableApi
@Singleton
class PlayerDynamicBgController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ncmApi: NcmApi,
    private val sessionManager: UserSessionManager,
    private val videoCacheManager: VideoCacheManager,
    private val playerEngine: AmePlayerEngine
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var bgPlayer: ExoPlayer? = null
    private var attachedTextureView: TextureView? = null
    private var loadJob: Job? = null
    private var syncJob: Job? = null
    private var releaseJob: Job? = null

    private var isPlayerScreenVisible = false
    private var isSuppressedByMv = false
    private var loadedKey: String? = null
    private var activeTarget: DynamicBgTrackTarget? = null
    private var activePreferredRes: MvResolution = MvResolution.P720
    private var lastFallbackMediaId: String? = null
    private var lastFallbackSongId: String? = null
    private var currentSourceType: DynamicBgSourceType = DynamicBgSourceType.NONE
    private var currentVideoDurationMs: Long = 0L

    private val _uiState = MutableStateFlow(DynamicBgUiState())
    val uiState: StateFlow<DynamicBgUiState> = _uiState.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            AppLogger.i(
                "[AME_DYNAMIC_BG]",
                "First frame rendered: songId=${_uiState.value.activeSongId}, source=$currentSourceType"
            )
            _uiState.value = _uiState.value.copy(
                isFirstFrameRendered = true,
                isVideoReady = true
            )
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _uiState.value = _uiState.value.copy(
                    videoWidth = videoSize.width,
                    videoHeight = videoSize.height
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val dur = bgPlayer?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
            if (dur > 0L) {
                currentVideoDurationMs = dur
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val failedSource = currentSourceType
            val target = activeTarget
            AppLogger.w(
                "[AME_DYNAMIC_BG]",
                "Bg ExoPlayer error (source=$failedSource, songId=${target?.songId}): ${error.errorCodeName} - ${error.message}"
            )
            if (failedSource == DynamicBgSourceType.DYNAMIC_COVER &&
                ThemePrefs.dynamicBgSourcePriority == DynamicBgSourcePriority.DYNAMIC_COVER_THEN_MV &&
                target != null &&
                shouldRunNow()
            ) {
                loadFallbackOfficialMv(target, activePreferredRes)
            } else {
                clearActiveVideo()
            }
        }
    }

    fun attachTextureView(textureView: TextureView?) {
        attachedTextureView = textureView
        bgPlayer?.setVideoTextureView(textureView)
    }

    fun detachTextureView(textureView: TextureView) {
        if (attachedTextureView === textureView) {
            attachedTextureView = null
            bgPlayer?.clearVideoTextureView(textureView)
        }
    }

    fun setPlayerScreenVisible(visible: Boolean) {
        if (isPlayerScreenVisible == visible) return
        isPlayerScreenVisible = visible
        evaluateLifecycle()
    }

    fun setSuppressedByMv(suppressed: Boolean) {
        if (isSuppressedByMv == suppressed) return
        isSuppressedByMv = suppressed
        evaluateLifecycle()
    }

    fun onTrackOrSettingsChanged(media: PlayableMedia?, resolvedSongId: String? = null) {
        if (media != null && !resolvedSongId.isNullOrBlank()) {
            lastFallbackMediaId = media.id
            lastFallbackSongId = resolvedSongId
        }
        if (!shouldRunNow()) {
            pauseAndScheduleDecoderRelease()
            return
        }
        val effectiveFallbackSongId = resolvedSongId
            ?: if (media != null && media.id == lastFallbackMediaId) lastFallbackSongId else null
        val target = resolveDynamicBgTrackTarget(
            media = media,
            playlistSourceType = playerEngine.playlistSourceType.value,
            fallbackSongId = effectiveFallbackSongId
        )
        if (target == null) {
            AppLogger.d(
                "[AME_DYNAMIC_BG]",
                "Skip dynamic bg: no valid NCM songId for media=${media?.javaClass?.simpleName}(id=${media?.id})"
            )
            clearActiveVideo()
            return
        }

        val isWifi = sessionManager.isWifiConnected()
        if (!isWifi && !ThemePrefs.dynamicBgAllowCellular) {
            AppLogger.d("[AME_DYNAMIC_BG]", "Skip dynamic bg on cellular (songId=${target.songId})")
            clearActiveVideo()
            return
        }

        val priority = ThemePrefs.dynamicBgSourcePriority
        val preferredRes = sessionManager.getActiveDynamicBgResolution(isWifi)
        val requestKey = "${target.songId}|${target.knownMvId}|${priority.key}|${preferredRes.value}"
        if (loadedKey == requestKey && bgPlayer != null && currentSourceType != DynamicBgSourceType.NONE) {
            syncPlayState()
            if (syncJob?.isActive != true) {
                startSyncLoop()
            }
            return
        }

        loadJob?.cancel()
        loadJob = mainScope.launch {
            _uiState.value = DynamicBgUiState(activeSongId = target.songId)
            val resolved = withContext(Dispatchers.IO) {
                resolveDynamicBgSource(target, priority, preferredRes)
            }
            if (!shouldRunNow()) return@launch
            if (resolved == null) {
                AppLogger.i(
                    "[AME_DYNAMIC_BG]",
                    "No dynamic bg video available for songId=${target.songId}, priority=${priority.key}"
                )
                clearActiveVideo()
                return@launch
            }

            startResolvedSource(
                target = target,
                preferredRes = preferredRes,
                requestKey = requestKey,
                resolved = resolved
            )
        }
    }

    private fun loadFallbackOfficialMv(target: DynamicBgTrackTarget, preferredRes: MvResolution) {
        loadJob?.cancel()
        loadJob = mainScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                tryOfficialMv(target, preferredRes)
            }
            if (!shouldRunNow()) return@launch
            if (resolved == null) {
                clearActiveVideo()
                return@launch
            }
            val requestKey = "${target.songId}|${target.knownMvId}|${ThemePrefs.dynamicBgSourcePriority.key}|${preferredRes.value}"
            startResolvedSource(
                target = target,
                preferredRes = preferredRes,
                requestKey = requestKey,
                resolved = resolved
            )
        }
    }

    private fun startResolvedSource(
        target: DynamicBgTrackTarget,
        preferredRes: MvResolution,
        requestKey: String,
        resolved: ResolvedBgSource
    ) {
        loadedKey = requestKey
        activeTarget = target
        activePreferredRes = preferredRes
        currentSourceType = resolved.sourceType
        currentVideoDurationMs = resolved.durationMs
        AppLogger.i(
            "[AME_DYNAMIC_BG]",
            "Loading dynamic bg: songId=${target.songId}, source=${resolved.sourceType}, cacheKey=${resolved.cacheKey}"
        )
        _uiState.value = DynamicBgUiState(
            activeSongId = target.songId,
            sourceType = resolved.sourceType,
            isFirstFrameRendered = false,
            isVideoReady = false
        )

        val player = ensurePlayer()
        val mediaItem = MediaItem.Builder()
            .setUri(resolved.url)
            .setCustomCacheKey(resolved.cacheKey)
            .build()
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.setPlaybackParameters(PlaybackParameters(1.0f))
        player.setMediaItem(mediaItem)
        player.prepare()
        syncPlayState()
        startSyncLoop()
    }

    private data class ResolvedBgSource(
        val url: String,
        val cacheKey: String,
        val sourceType: DynamicBgSourceType,
        val durationMs: Long
    )

    private suspend fun tryDynamicCover(songId: String): ResolvedBgSource? {
        val cover = runCatching { ncmApi.getSongDynamicCover(songId) }.getOrNull() ?: return null
        if (cover.videoUrl.isBlank()) return null
        return ResolvedBgSource(
            url = cover.videoUrl,
            cacheKey = VideoCacheManager.buildDynamicCoverCacheKey(songId),
            sourceType = DynamicBgSourceType.DYNAMIC_COVER,
            durationMs = cover.durationMs
        )
    }

    private suspend fun tryOfficialMv(
        target: DynamicBgTrackTarget,
        preferredRes: MvResolution
    ): ResolvedBgSource? {
        val mvId = if (target.knownMvId > 0L) target.knownMvId else ncmApi.resolveMvIdForSong(target.songId)
        if (mvId <= 0L) return null
        val detail = runCatching { ncmApi.getMvDetail(mvId) }.getOrNull()
        val availableBrs = detail?.availableResolutions.orEmpty()
            .ifEmpty { MvResolution.ORDERED_DESC.map { it.value } }
        val targetBr = MvResolution.resolveBestAvailable(
            preferred = preferredRes,
            availableBrs = availableBrs
        )
        val stream = runCatching { ncmApi.getMvUrl(mvId, targetBr) }.getOrNull()
            ?: availableBrs.firstNotNullOfOrNull { altBr ->
                if (altBr == targetBr) null else runCatching { ncmApi.getMvUrl(mvId, altBr) }.getOrNull()
            }
            ?: return null
        if (stream.url.isBlank()) return null
        return ResolvedBgSource(
            url = stream.url,
            cacheKey = VideoCacheManager.buildMvCacheKey(mvId, stream.resolution),
            sourceType = DynamicBgSourceType.OFFICIAL_MV,
            durationMs = detail?.durationMs ?: 0L
        )
    }

    private suspend fun resolveDynamicBgSource(
        target: DynamicBgTrackTarget,
        priority: DynamicBgSourcePriority,
        preferredRes: MvResolution
    ): ResolvedBgSource? {
        return when (priority) {
            DynamicBgSourcePriority.DYNAMIC_COVER_THEN_MV ->
                tryDynamicCover(target.songId) ?: tryOfficialMv(target, preferredRes)
            DynamicBgSourcePriority.DYNAMIC_COVER_ONLY -> tryDynamicCover(target.songId)
            DynamicBgSourcePriority.MV_ONLY -> tryOfficialMv(target, preferredRes)
        }
    }

    private fun shouldRunNow(): Boolean {
        return isPlayerScreenVisible &&
            !isSuppressedByMv &&
            ThemePrefs.playerBackgroundMode == PlayerBackgroundMode.DYNAMIC_VIDEO
    }

    private fun evaluateLifecycle() {
        if (shouldRunNow()) {
            releaseJob?.cancel()
            releaseJob = null
            onTrackOrSettingsChanged(playerEngine.currentMedia.value)
        } else {
            pauseAndScheduleDecoderRelease()
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        bgPlayer?.let {
            attachedTextureView?.let { tv -> it.setVideoTextureView(tv) }
            return it
        }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(videoCacheManager.createVideoMediaSourceFactory(context))
            .build()
            .apply {
                // 彻底禁用音轨与音频焦点，避免创建 AudioTrack 干扰无损与 USB 独占通道
                setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(playerListener)
                attachedTextureView?.let { setVideoTextureView(it) }
                bgPlayer = this
            }
    }

    private fun syncPlayState() {
        val player = bgPlayer ?: return
        val shouldPlay = shouldRunNow() && playerEngine.isPlaying.value
        player.playWhenReady = shouldPlay
    }

    private fun startSyncLoop() {
        syncJob?.cancel()
        syncJob = mainScope.launch {
            while (isActive && shouldRunNow()) {
                val player = bgPlayer
                if (player != null) {
                    val isMusicPlaying = playerEngine.isPlaying.value
                    if (player.playWhenReady != isMusicPlaying) {
                        player.playWhenReady = isMusicPlaying
                    }
                    if (isMusicPlaying) {
                        val action = MvBgSyncPolicy.computeBgSyncAction(
                            sourceType = currentSourceType,
                            songPositionMs = playerEngine.currentPositionMs.value,
                            videoPositionMs = player.currentPosition,
                            songDurationMs = playerEngine.durationMs.value,
                            videoDurationMs = currentVideoDurationMs.takeIf { it > 0L }
                                ?: player.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
                            currentVideoSpeed = player.playbackParameters.speed
                        )
                        when (action) {
                            is BgSyncAction.SeekTo -> {
                                player.seekTo(action.positionMs)
                                if (player.playbackParameters.speed != 1.0f) {
                                    player.setPlaybackParameters(PlaybackParameters(1.0f))
                                }
                            }
                            is BgSyncAction.AdjustSpeed -> {
                                player.setPlaybackParameters(PlaybackParameters(action.speed))
                            }
                            BgSyncAction.RestoreNormalSpeed -> {
                                player.setPlaybackParameters(PlaybackParameters(1.0f))
                            }
                            BgSyncAction.NoOp -> Unit
                        }
                    }
                }
                delay(500L)
            }
        }
    }

    private fun pauseAndScheduleDecoderRelease() {
        syncJob?.cancel()
        syncJob = null
        loadJob?.cancel()
        loadJob = null
        bgPlayer?.pause()

        releaseJob?.cancel()
        releaseJob = mainScope.launch {
            delay(DECODER_RELEASE_DELAY_MS)
            if (!shouldRunNow()) {
                clearActiveVideo()
            }
        }
    }

    private fun clearActiveVideo() {
        syncJob?.cancel()
        syncJob = null
        loadedKey = null
        activeTarget = null
        currentSourceType = DynamicBgSourceType.NONE
        currentVideoDurationMs = 0L
        bgPlayer?.let { player ->
            runCatching {
                player.stop()
                player.clearMediaItems()
            }.onFailure { e ->
                AppLogger.w("[AME_DYNAMIC_BG]", "clearMediaItems failed: ${e.message}")
            }
        }
        _uiState.value = DynamicBgUiState()
    }

    fun release() {
        clearActiveVideo()
        bgPlayer?.removeListener(playerListener)
        bgPlayer?.release()
        bgPlayer = null
    }

    companion object {
        private const val DECODER_RELEASE_DELAY_MS = 3_000L
    }
}
