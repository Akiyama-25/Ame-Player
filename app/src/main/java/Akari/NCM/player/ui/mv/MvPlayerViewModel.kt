package Akari.NCM.player.ui.mv

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.MvDetail
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.player.video.PlayerDynamicBgController
import android.app.Application
import android.view.SurfaceView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class MvPlayerUiState(
    val mvId: Long = 0L,
    val title: String = "",
    val artistName: String = "",
    val detail: MvDetail? = null,
    val simiMvs: List<MvDetail> = emptyList(),
    val availableResolutions: List<Int> = emptyList(),
    val currentResolution: Int = MvResolution.P1080.value,
    val isLoading: Boolean = true,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 16,
    val videoHeight: Int = 9,
    val errorMessage: String? = null
)

/**
 * 主音频引擎与 MV 播放页之间的协调纯逻辑（便于单元测试验证进入暂停、退出按原状态恢复与画质切换状态）。
 */
internal class MvEngineCoordinator(
    private val isMusicPlayingProvider: () -> Boolean,
    private val pauseMusic: () -> Unit,
    private val resumeMusic: () -> Unit,
    private val setFloatingLyricSuppressed: (Boolean) -> Unit,
    private val setDynamicBgSuppressed: (Boolean) -> Unit,
    private val shouldAutoResumeMusicOnExit: () -> Boolean
) {
    var wasMusicPlayingOnEnter: Boolean = false
        private set
    private var entered = false

    fun onEnterMv() {
        if (entered) return
        entered = true
        wasMusicPlayingOnEnter = isMusicPlayingProvider()
        if (wasMusicPlayingOnEnter) {
            pauseMusic()
        }
        setFloatingLyricSuppressed(true)
        setDynamicBgSuppressed(true)
    }

    fun onExitMv() {
        if (!entered) return
        entered = false
        setFloatingLyricSuppressed(false)
        setDynamicBgSuppressed(false)
        if (wasMusicPlayingOnEnter && shouldAutoResumeMusicOnExit()) {
            resumeMusic()
        }
    }
}

@UnstableApi
@HiltViewModel
class MvPlayerViewModel @Inject constructor(
    application: Application,
    private val ncmApi: NcmApi,
    private val sessionManager: UserSessionManager,
    private val videoCacheManager: VideoCacheManager,
    private val playerEngine: AmePlayerEngine,
    private val floatingLyricController: FloatingLyricController,
    private val dynamicBgController: PlayerDynamicBgController
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(MvPlayerUiState())
    val uiState: StateFlow<MvPlayerUiState> = _uiState.asStateFlow()

    private val coordinator = MvEngineCoordinator(
        isMusicPlayingProvider = { playerEngine.isPlaying.value },
        pauseMusic = { playerEngine.pause() },
        resumeMusic = { playerEngine.play() },
        setFloatingLyricSuppressed = { floatingLyricController.setSuppressedByMv(it) },
        setDynamicBgSuppressed = { dynamicBgController.setSuppressedByMv(it) },
        shouldAutoResumeMusicOnExit = { sessionManager.isMvAutoResumeMusicOnExitEnabled() }
    )

    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var loadJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.value = _uiState.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayer ?: return
            val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: _uiState.value.durationMs
            _uiState.value = _uiState.value.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING,
                durationMs = dur,
                isLoading = if (playbackState == Player.STATE_READY) false else _uiState.value.isLoading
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

        override fun onPlayerError(error: PlaybackException) {
            AppLogger.w("[AME_MV]", "ExoPlayer playback error: ${error.message}")
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isBuffering = false,
                errorMessage = "MV 播放失败：${error.errorCodeName}"
            )
        }
    }

    init {
        coordinator.onEnterMv()
        ensurePlayer()
        startProgressTicker()
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        return ExoPlayer.Builder(getApplication())
            .setMediaSourceFactory(videoCacheManager.createVideoMediaSourceFactory(getApplication()))
            .build()
            .apply {
                setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                setHandleAudioBecomingNoisy(true)
                addListener(playerListener)
                exoPlayer = this
            }
    }

    fun attachSurfaceView(surfaceView: SurfaceView?) {
        exoPlayer?.setVideoSurfaceView(surfaceView)
    }

    fun detachSurfaceView(surfaceView: SurfaceView) {
        exoPlayer?.clearVideoSurfaceView(surfaceView)
    }

    fun loadMv(
        mvId: Long,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
        initialPositionMs: Long = 0L
    ) {
        if (mvId <= 0L) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = "无效的 MV ID"
            )
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = MvPlayerUiState(
                mvId = mvId,
                title = fallbackTitle,
                artistName = fallbackArtist,
                isLoading = true
            )

            val detailDeferred = async(Dispatchers.IO) { ncmApi.getMvDetail(mvId) }
            val simiDeferred = async(Dispatchers.IO) { ncmApi.getSimiMvs(mvId) }

            val detail = detailDeferred.await()
            val preferredRes = sessionManager.getActiveMvResolution()
            val availableBrs = detail?.availableResolutions.orEmpty()
                .ifEmpty { MvResolution.ORDERED_DESC.map { it.value } }
            val resolvedBr = MvResolution.resolveBestAvailable(preferredRes, availableBrs)

            val stream = withContext(Dispatchers.IO) {
                ncmApi.getMvUrl(mvId, resolvedBr)
                    ?: availableBrs.firstNotNullOfOrNull { altBr ->
                        if (altBr == resolvedBr) null else ncmApi.getMvUrl(mvId, altBr)
                    }
            }
            val simiMvs = simiDeferred.await()

            if (stream == null || stream.url.isBlank()) {
                _uiState.value = _uiState.value.copy(
                    detail = detail,
                    title = detail?.name?.ifBlank { fallbackTitle } ?: fallbackTitle,
                    artistName = detail?.artistName?.ifBlank { fallbackArtist } ?: fallbackArtist,
                    availableResolutions = availableBrs,
                    simiMvs = simiMvs,
                    isLoading = false,
                    errorMessage = "未能获取 MV 播放地址"
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(
                detail = detail,
                title = detail?.name?.ifBlank { fallbackTitle } ?: fallbackTitle,
                artistName = detail?.artistName?.ifBlank { fallbackArtist } ?: fallbackArtist,
                availableResolutions = availableBrs,
                currentResolution = stream.resolution,
                simiMvs = simiMvs,
                durationMs = detail?.durationMs ?: 0L,
                isLoading = false,
                errorMessage = null
            )

            val player = ensurePlayer()
            val mediaItem = MediaItem.Builder()
                .setUri(stream.url)
                .setCustomCacheKey(VideoCacheManager.buildMvCacheKey(mvId, stream.resolution))
                .build()
            player.setMediaItem(mediaItem)
            player.prepare()
            if (initialPositionMs > 0L) {
                player.seekTo(initialPositionMs)
            }
            player.playWhenReady = true
        }
    }

    fun switchResolution(resolution: Int, rememberAsDefault: Boolean = false) {
        val currentMvId = _uiState.value.mvId
        if (currentMvId <= 0L || resolution == _uiState.value.currentResolution) return

        if (rememberAsDefault) {
            sessionManager.saveActiveMvResolution(MvResolution.fromValue(resolution))
        }

        val player = ensurePlayer()
        val resumePos = player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = player.playWhenReady

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBuffering = true, errorMessage = null)
            val stream = withContext(Dispatchers.IO) { ncmApi.getMvUrl(currentMvId, resolution) }
            if (stream == null || stream.url.isBlank()) {
                _uiState.value = _uiState.value.copy(
                    isBuffering = false,
                    errorMessage = "切换 ${resolution}P 失败"
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(currentResolution = stream.resolution)
            val mediaItem = MediaItem.Builder()
                .setUri(stream.url)
                .setCustomCacheKey(VideoCacheManager.buildMvCacheKey(currentMvId, stream.resolution))
                .build()
            player.setMediaItem(mediaItem)
            player.prepare()
            player.seekTo(resumePos)
            player.playWhenReady = shouldPlay
        }
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(1L))
        player.seekTo(clamped)
        _uiState.value = _uiState.value.copy(currentPositionMs = clamped)
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val player = exoPlayer
                if (player != null) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val buf = player.bufferedPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: _uiState.value.durationMs
                    _uiState.value = _uiState.value.copy(
                        currentPositionMs = pos,
                        bufferedPositionMs = buf,
                        durationMs = dur
                    )
                }
                delay(250L)
            }
        }
    }

    override fun onCleared() {
        progressJob?.cancel()
        loadJob?.cancel()
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
        coordinator.onExitMv()
        super.onCleared()
    }
}
