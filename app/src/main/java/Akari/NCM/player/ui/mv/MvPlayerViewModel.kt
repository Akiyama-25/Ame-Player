package Akari.NCM.player.ui.mv

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.MvDetail
import Akari.NCM.player.core.MvResolution
import Akari.NCM.player.core.MvStreamUrl
import Akari.NCM.player.core.loudness.EbuR128Calculator
import Akari.NCM.player.core.loudness.LoudnessData
import Akari.NCM.player.core.loudness.LoudnessNormalizationState
import Akari.NCM.player.core.loudness.LoudnessSource
import Akari.NCM.player.core.loudness.TrackLoudnessScanner
import Akari.NCM.player.data.LoudnessManager
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.data.UserSessionManager
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.player.LoudnessAudioProcessor
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.player.video.PlayerDynamicBgController
import android.app.Application
import android.content.Context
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    val isCalculatingLoudness: Boolean = false,
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 16,
    val videoHeight: Int = 9,
    val errorMessage: String? = null,
    val loudnessState: LoudnessNormalizationState = LoudnessNormalizationState(
        isEnabled = ThemePrefs.volumeNormalizationEnabled,
        targetLufs = ThemePrefs.effectiveTargetLoudnessLufs,
        isNegativeGainOnly = ThemePrefs.loudnessNegativeGainOnly
    )
)

/**
 * 为 MV 响度预扫描选择最省流且音轨一致的探测清晰度：
 * 同首 MV 各清晰度复用相同主音轨，优先采用 >= 480P 的最低可用清晰度（避免拉取 1080P 大码率视频分片），大幅缩短开播前计算等待。
 */
internal fun selectMvLoudnessProbeResolution(
    currentResolution: Int,
    availableResolutions: List<Int>
): Int {
    if (currentResolution <= MvResolution.P480.value) return currentResolution
    val valid = availableResolutions.filter { it > 0 }.sorted()
    if (valid.isEmpty()) return currentResolution
    return valid.firstOrNull { it >= MvResolution.P480.value } ?: valid.first()
}

/**
 * 按与音乐播放完全一致的 EBU R128 目标响度与峰值限幅参数计算 MV 响度均衡状态。
 */
internal fun computeMvLoudnessState(
    enabled: Boolean,
    targetLufs: Float,
    peakLimitEnabled: Boolean,
    negativeGainOnly: Boolean,
    loudness: LoudnessData?,
    title: String?
): LoudnessNormalizationState {
    if (!enabled) {
        return LoudnessNormalizationState(
            isEnabled = false,
            targetLufs = targetLufs,
            currentMediaTitle = title,
            isNegativeGainOnly = negativeGainOnly
        )
    }
    if (loudness != null && loudness.source.isKnownValid) {
        val gain = EbuR128Calculator.computeGain(
            loudness = loudness,
            targetLufs = targetLufs,
            peakLimitEnabled = peakLimitEnabled,
            negativeGainOnly = negativeGainOnly
        )
        return LoudnessNormalizationState(
            isEnabled = true,
            targetLufs = targetLufs,
            currentMediaTitle = title,
            sourceLoudnessLufs = loudness.integratedLufs,
            sourcePeakDb = loudness.peakDb,
            appliedGainDb = gain.effectiveGainDb,
            linearMultiplier = gain.linearMultiplier,
            isPeakLimited = gain.isPeakLimited,
            source = loudness.source,
            isNegativeGainOnly = negativeGainOnly
        )
    }
    return LoudnessNormalizationState(
        isEnabled = true,
        targetLufs = targetLufs,
        currentMediaTitle = title,
        source = LoudnessSource.REALTIME_AGC,
        isNegativeGainOnly = negativeGainOnly
    )
}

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

    private val mvLoudnessAudioProcessor = LoudnessAudioProcessor().apply {
        allowStreamingAutoLock = false
    }
    private var currentMvLoudnessData: LoudnessData? = null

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
                isLoading = if (playbackState == Player.STATE_READY && !_uiState.value.isCalculatingLoudness) {
                    false
                } else {
                    _uiState.value.isLoading
                }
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
                isCalculatingLoudness = false,
                isBuffering = false,
                errorMessage = "MV 播放失败：${error.errorCodeName}"
            )
        }
    }

    init {
        coordinator.onEnterMv()
        applyLoudnessSettingsFromPrefs()
        observeMusicLoudnessPreferences()
        ensurePlayer()
        startProgressTicker()
    }

    private fun observeMusicLoudnessPreferences() {
        viewModelScope.launch {
            merge(
                ThemePrefs.volumeNormalizationFlow,
                ThemePrefs.targetLoudnessFlow,
                ThemePrefs.loudnessPeakLimitFlow,
                ThemePrefs.loudnessNegativeGainOnlyFlow,
                ThemePrefs.loudnessOffsetModeFlow,
                ThemePrefs.loudnessOffsetPercentFlow,
                ThemePrefs.loudnessOffsetTenthsDbFlow
            ).collect {
                applyLoudnessSettingsFromPrefs()
            }
        }
    }

    private fun applyLoudnessSettingsFromPrefs() {
        val enabled = ThemePrefs.volumeNormalizationEnabled
        val effectiveTargetLufs = ThemePrefs.effectiveTargetLoudnessLufs
        val peakLimit = ThemePrefs.loudnessPeakLimitEnabled
        val negativeOnly = ThemePrefs.loudnessNegativeGainOnly
        mvLoudnessAudioProcessor.updateSettings(
            enabled = enabled,
            target = effectiveTargetLufs,
            peakLimit = peakLimit,
            negativeGainOnly = negativeOnly,
            usbExclusiveBypass = false
        )
        _uiState.value = _uiState.value.copy(
            loudnessState = computeMvLoudnessState(
                enabled = enabled,
                targetLufs = effectiveTargetLufs,
                peakLimitEnabled = peakLimit,
                negativeGainOnly = negativeOnly,
                loudness = currentMvLoudnessData,
                title = _uiState.value.title.ifBlank { null }
            )
        )
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val renderersFactory = object : DefaultRenderersFactory(getApplication()) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                // 关闭浮点输出直通，确保 Media3 DefaultAudioSink 严格执行自定义 LoudnessAudioProcessor
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(mvLoudnessAudioProcessor))
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(false)
                    .build()
            }
        }.setEnableDecoderFallback(true)
        return ExoPlayer.Builder(getApplication(), renderersFactory)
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

    private suspend fun resolveMvLoudnessBlocking(
        mvId: Long,
        stream: MvStreamUrl,
        availableBrs: List<Int>
    ): LoudnessData? {
        val mvMediaKey = buildMvLoudnessMediaKey(mvId)
        val cached = withContext(Dispatchers.IO) {
            playerEngine.loudnessManager.getCachedLoudnessByKey(
                sourcePlatform = LoudnessManager.PLATFORM_NETEASE_MV,
                mediaId = mvMediaKey
            )
        }
        if (cached != null) {
            AppLogger.i(
                "[AME_MV_LOUDNESS]",
                "Hit P0 cache for mvId=$mvId: ${cached.integratedLufs} LUFS (${cached.source.label})"
            )
            return cached
        }

        val probeUrl = withContext(Dispatchers.IO) {
            val probeBr = selectMvLoudnessProbeResolution(stream.resolution, availableBrs)
            if (probeBr != stream.resolution && probeBr > 0) {
                runCatching { ncmApi.getMvUrl(mvId, probeBr)?.url?.takeIf { it.isNotBlank() } }
                    .getOrNull()
                    ?: stream.url
            } else {
                stream.url
            }
        }

        val measured = withTimeoutOrNull(MV_LOUDNESS_SCAN_TIMEOUT_MS) {
            val sparsePrimary = TrackLoudnessScanner.scanTrackSparse11x3s(
                context = getApplication(),
                dataSource = probeUrl
            )?.loudnessData
            if (sparsePrimary != null) return@withTimeoutOrNull sparsePrimary

            if (probeUrl != stream.url) {
                val sparseMain = TrackLoudnessScanner.scanTrackSparse11x3s(
                    context = getApplication(),
                    dataSource = stream.url
                )?.loudnessData
                if (sparseMain != null) return@withTimeoutOrNull sparseMain
            }

            TrackLoudnessScanner.scanTrackFast(
                context = getApplication(),
                dataSource = probeUrl
            ) ?: if (probeUrl != stream.url) {
                TrackLoudnessScanner.scanTrackFast(
                    context = getApplication(),
                    dataSource = stream.url
                )
            } else {
                null
            }
        }

        if (measured != null && measured.source.isKnownValid) {
            withContext(Dispatchers.IO) {
                playerEngine.loudnessManager.saveLoudness(
                    mediaId = mvMediaKey,
                    data = measured,
                    sourcePlatform = LoudnessManager.PLATFORM_NETEASE_MV
                )
            }
            AppLogger.i(
                "[AME_MV_LOUDNESS]",
                "Computed loudness for mvId=$mvId: ${measured.integratedLufs} LUFS, peak=${measured.peakDb} dBTP (${measured.source.label})"
            )
        } else {
            AppLogger.w(
                "[AME_MV_LOUDNESS]",
                "Loudness scan unavailable for mvId=$mvId, falling back to Tier 3 realtime AGC"
            )
        }
        return measured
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
                isCalculatingLoudness = false,
                errorMessage = "无效的 MV ID"
            )
            return
        }
        loadJob?.cancel()
        exoPlayer?.playWhenReady = false
        currentMvLoudnessData = null

        loadJob = viewModelScope.launch {
            _uiState.value = MvPlayerUiState(
                mvId = mvId,
                title = fallbackTitle,
                artistName = fallbackArtist,
                isLoading = true,
                isCalculatingLoudness = false,
                loudnessState = computeMvLoudnessState(
                    enabled = ThemePrefs.volumeNormalizationEnabled,
                    targetLufs = ThemePrefs.effectiveTargetLoudnessLufs,
                    peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                    negativeGainOnly = ThemePrefs.loudnessNegativeGainOnly,
                    loudness = null,
                    title = fallbackTitle.ifBlank { null }
                )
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

            val resolvedTitle = detail?.name?.ifBlank { fallbackTitle } ?: fallbackTitle
            val resolvedArtist = detail?.artistName?.ifBlank { fallbackArtist } ?: fallbackArtist

            if (stream == null || stream.url.isBlank()) {
                _uiState.value = _uiState.value.copy(
                    detail = detail,
                    title = resolvedTitle,
                    artistName = resolvedArtist,
                    availableResolutions = availableBrs,
                    simiMvs = simiMvs,
                    isLoading = false,
                    isCalculatingLoudness = false,
                    errorMessage = "未能获取 MV 播放地址"
                )
                return@launch
            }

            val loudnessEnabled = ThemePrefs.volumeNormalizationEnabled
            _uiState.value = _uiState.value.copy(
                detail = detail,
                title = resolvedTitle,
                artistName = resolvedArtist,
                availableResolutions = availableBrs,
                currentResolution = stream.resolution,
                simiMvs = simiMvs,
                durationMs = detail?.durationMs ?: 0L,
                isLoading = true,
                isCalculatingLoudness = loudnessEnabled,
                errorMessage = null
            )

            // 严格等待响度计算完成后再准备并起播，确保首帧音频即应用与音乐一致的目标响度增益
            val mvMediaKey = buildMvLoudnessMediaKey(mvId)
            val measuredLoudness = if (loudnessEnabled) {
                resolveMvLoudnessBlocking(mvId = mvId, stream = stream, availableBrs = availableBrs)
            } else {
                null
            }
            currentMvLoudnessData = measuredLoudness
            val enabledNow = ThemePrefs.volumeNormalizationEnabled
            val effectiveTargetLufs = ThemePrefs.effectiveTargetLoudnessLufs
            val peakLimit = ThemePrefs.loudnessPeakLimitEnabled
            val negativeOnly = ThemePrefs.loudnessNegativeGainOnly
            mvLoudnessAudioProcessor.updateSettings(
                enabled = enabledNow,
                target = effectiveTargetLufs,
                peakLimit = peakLimit,
                negativeGainOnly = negativeOnly,
                usbExclusiveBypass = false
            )
            mvLoudnessAudioProcessor.resetForTrack(mvMediaKey, measuredLoudness)

            _uiState.value = _uiState.value.copy(
                isCalculatingLoudness = false,
                isLoading = false,
                loudnessState = computeMvLoudnessState(
                    enabled = enabledNow,
                    targetLufs = effectiveTargetLufs,
                    peakLimitEnabled = peakLimit,
                    negativeGainOnly = negativeOnly,
                    loudness = measuredLoudness,
                    title = resolvedTitle.ifBlank { null }
                )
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
        player.playWhenReady = false

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBuffering = true, errorMessage = null)
            val stream = withContext(Dispatchers.IO) { ncmApi.getMvUrl(currentMvId, resolution) }
            if (stream == null || stream.url.isBlank()) {
                _uiState.value = _uiState.value.copy(
                    isBuffering = false,
                    errorMessage = "切换 ${resolution}P 失败"
                )
                player.playWhenReady = shouldPlay
                return@launch
            }

            val mvMediaKey = buildMvLoudnessMediaKey(currentMvId)
            val enabledNow = ThemePrefs.volumeNormalizationEnabled
            if (enabledNow && currentMvLoudnessData == null) {
                _uiState.value = _uiState.value.copy(isCalculatingLoudness = true)
                currentMvLoudnessData = resolveMvLoudnessBlocking(
                    mvId = currentMvId,
                    stream = stream,
                    availableBrs = _uiState.value.availableResolutions
                )
            }
            mvLoudnessAudioProcessor.updateSettings(
                enabled = enabledNow,
                target = ThemePrefs.effectiveTargetLoudnessLufs,
                peakLimit = ThemePrefs.loudnessPeakLimitEnabled,
                negativeGainOnly = ThemePrefs.loudnessNegativeGainOnly,
                usbExclusiveBypass = false
            )
            mvLoudnessAudioProcessor.resetForTrack(mvMediaKey, currentMvLoudnessData)

            _uiState.value = _uiState.value.copy(
                currentResolution = stream.resolution,
                isCalculatingLoudness = false,
                loudnessState = computeMvLoudnessState(
                    enabled = enabledNow,
                    targetLufs = ThemePrefs.effectiveTargetLoudnessLufs,
                    peakLimitEnabled = ThemePrefs.loudnessPeakLimitEnabled,
                    negativeGainOnly = ThemePrefs.loudnessNegativeGainOnly,
                    loudness = currentMvLoudnessData,
                    title = _uiState.value.title.ifBlank { null }
                )
            )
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
        if (_uiState.value.isCalculatingLoudness) return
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

    companion object {
        private const val MV_LOUDNESS_SCAN_TIMEOUT_MS = 15_000L

        internal fun buildMvLoudnessMediaKey(mvId: Long): String = "mv_$mvId"
    }
}
